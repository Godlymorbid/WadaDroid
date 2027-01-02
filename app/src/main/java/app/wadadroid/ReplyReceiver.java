// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.atomic.AtomicBoolean;

/** What the user wrote in a notification. It goes to the radio at once, without opening the app. */
public class ReplyReceiver extends BroadcastReceiver {
    static final String TEXT = "text";
    private static final int LONGEST_MS = 9000;   // Android gives 10 s

    /** Mutable, for Android puts the text in. So it names its target. */
    static PendingIntent of(Context c, String chat) {
        return PendingIntent.getBroadcast(c, 21, new Intent(c, ReplyReceiver.class).setData(Uri.fromParts("chat", chat, null)).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        Bundle b = RemoteInput.getResultsFromIntent(i);
        CharSequence said = b == null ? null : b.getCharSequence(TEXT);
        if (i.getData() == null || said == null) return;
        String chat = i.getData().getSchemeSpecificPart(), text = said.toString();
        PendingResult r = goAsync();   // Android keeps the app awake until finish()
        AtomicBoolean over = new AtomicBoolean();
        Runnable finish = () -> { if (!over.getAndSet(true)) r.finish(); };
        new Handler(Looper.getMainLooper()).postDelayed(finish, LONGEST_MS);
        MeshStore.get(c).send(chat, text, why -> {
            try { Alerts.answered(c, MeshStore.get(c).latest(), chat, text, why); } finally { finish.run(); }
        });
    }
}