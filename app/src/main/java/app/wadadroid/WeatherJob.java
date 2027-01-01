// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Network;
import android.os.Build;
import android.util.Log;

import org.json.JSONException;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Fetches the forecasts that are old, once there is internet. */
public class WeatherJob extends JobService {
    static final long OLD = 50 * 60000L;
    private static final long MINUTE = 60000L, DAY = 86400000L;
    private static final int ID = 7301;

    private volatile Thread work;

    static void request(Context c, boolean now) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (!now && s.getPendingJob(ID) != null) return;   // asking again would start its waiting time over
        s.schedule(new JobInfo.Builder(ID, new ComponentName(c, WeatherJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(now ? 0 : ThreadLocalRandom.current().nextLong(5 * MINUTE))   // not all phones at once
                .setBackoffCriteria(15 * MINUTE, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    static void cancel(Context c) { c.getSystemService(JobScheduler.class).cancel(ID); }

    /** The places whose forecast is older than this many ms and may be asked for. */
    static Map<String, WeatherChoice> due(Context c, long age) {
        Map<String, WeatherChoice> all = new HashMap<>();
        long now = System.currentTimeMillis();
        for (int id : WidgetKit.ids(c, WeatherWidget.class)) {
            WeatherChoice w = Weather.choice(c, id);
            if (w == null || !w.internet) continue;
            Forecast f = Weather.saved(c, w);
            long wait = Weather.notBefore(c, w);
            // A time far ahead comes from a clock that was wrong then.
            if ((f == null || now - f.at > age || f.at > now + MINUTE) && (now >= wait || wait > now + 2 * DAY)) all.put(w.forecast(), w);
        }
        return all;
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        Network given = Build.VERSION.SDK_INT >= 28 ? p.getNetwork() : null;
        Thread t = new Thread(() -> {
            Network n = given != null ? given : Weather.network(this);
            boolean again = false;
            for (WeatherChoice w : due(this, MINUTE).values()) {
                if (work != Thread.currentThread()) return;   // stopped: Android starts it again
                long wait = Weather.notBefore(this, w);
                if (wait > System.currentTimeMillis() && wait < System.currentTimeMillis() + 2 * DAY) continue;   // told so a moment ago
                again |= !fetch(n, w);
            }
            if (work != Thread.currentThread()) return;
            WidgetBase.drawAll(this, new WeatherWidget(), MeshStore.read(this));
            jobFinished(p, again);
        }, "weather");
        work = t;
        t.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        work = null;
        return true;
    }

    /** False if it is worth another try soon. The forecast from before stays if this one fails. */
    private boolean fetch(Network n, WeatherChoice w) {
        long now = System.currentTimeMillis();
        try {
            Weather.save(this, w, Weather.get(n, w.url()), now);
            return true;
        } catch (Weather.Refused e) {
            if (e.code == 429 && e.retryAfter > 0) {
                long t = now + Math.min(e.retryAfter, DAY / 1000) * 1000 + ThreadLocalRandom.current().nextLong(MINUTE, 2 * MINUTE);
                for (WeatherChoice x : due(this, MINUTE).values()) Weather.notBefore(this, x, t);   // it counts by address, not by place
                Weather.notBefore(this, w, t);
                return true;
            }
            if (e.code != 429 && e.code < 500) {   // the question is wrong: the same one cannot help
                Weather.notBefore(this, w, now + DAY);
                return true;
            }
            return false;
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(WidgetKit.TAG, "forecast", e);
            return false;
        }
    }
}
