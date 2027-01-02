// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * Keeps the app running, with a quiet notification, while it holds a radio: Android stops an app about a minute
 * after it was left. Bluetooth and USB need no network, so neither does this. The work itself is done by {@link Radio}.
 */
public class RadioService extends Service {
    private static final String CHANNEL = "radio", STOP = "app.wadadroid.STOP";
    static final String AGAIN = "app.wadadroid.AGAIN";
    private static final int ID = 1;

    private String said = "";
    private final BroadcastReceiver lit = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) MeshStore.get(c).lit(); else MeshStore.dark = true;
        }
    };

    /** False when Android does not allow it now: the app is not in sight. */
    static boolean start(Context c) {
        try { return c.startForegroundService(new Intent(c, RadioService.class)) != null; }
        catch (IllegalStateException | SecurityException e) { Log.i(MainActivity.TAG, "radio: cannot be kept now"); return false; }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.r_channel), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.r_channel_about));
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);   // only Android can send these
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(lit, f);
        MeshStore.dark = !getSystemService(PowerManager.class).isInteractive();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && STOP.equals(i.getAction())) { Radio.get(this).pause(); stopSelf(); return START_NOT_STICKY; }
        try {   // first of all: Android gives only seconds
            Notification n = notification();
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(ID, n);
        } catch (IllegalStateException | SecurityException e) {
            Log.w(MainActivity.TAG, "radio service", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        Radio.get(this).serviceUp(this);
        return START_STICKY;
    }

    void leave() {
        if (Build.VERSION.SDK_INT >= 33) stopForeground(STOP_FOREGROUND_REMOVE); else stopForegroundOld();
        stopSelf();
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundOld() { stopForeground(true); }

    /** The notification again, if it has something new to say. */
    void show() {
        String s = words();
        if (!s.equals(said)) getSystemService(NotificationManager.class).notify(ID, notification());
    }

    private String words() {
        Radio r = Radio.get(this);
        String name = r.wantedName().isEmpty() ? getString(R.string.r_radio) : r.wantedName();
        LinkProblem p = r.problem();
        return r.isUp() ? getString(R.string.r_connected, name)
                : p == LinkProblem.BT_OFF ? getString(R.string.r_bluetooth_off)
                : p != null ? getString(R.string.r_needs_you, name) : getString(R.string.r_waiting, name);
    }

    private Notification notification() {
        said = words();
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, RadioService.class).setAction(STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_radio).setColor(0xFF19D6C2)
                .setContentTitle(said).setContentText(getString(Alerts.on(this) ? R.string.r_why_alerts : R.string.r_why)).setContentIntent(open)
                .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true).setGroup(CHANNEL).setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(null, getString(R.string.r_stop), stop).build()).build();
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(lit);
        MeshStore.get(this).lit();   // also draws what came in with the screen off
        Radio.get(this).serviceGone(this);
        super.onDestroy();
    }

    /** After the phone has started, or the app was updated; and when it is time to look for the radio again. */
    public static class Restart extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (AGAIN.equals(a)) Radio.get(c).again();
            else if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) Radio.get(c).hold();
        }
    }
}
