// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Notifications for new messages while the app is not in sight: one per chat, gone once the app is opened.
 * Off until the user wants them, for the radio has to stay connected. Android's own settings have the two
 * kinds apart: direct messages make a sound, those to a channel or a room are quiet.
 */
final class Alerts {
    private static final String ON = "on", DIRECT = "direct", GROUP = "channels", FROM = "app.wadadroid.from";
    private static final int ID = 2, MOST = 8;   // RadioService has 1

    private static volatile boolean inSight;
    private static volatile String open = "";   // the chat on the screen
    /** What is new and not announced yet. On the store's thread only. */
    private static final List<MeshData.Message> fresh = new ArrayList<>();

    private Alerts() { }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("alerts", Context.MODE_PRIVATE); }
    private static NotificationManager manager(Context c) { return c.getSystemService(NotificationManager.class); }

    static boolean on(Context c) { return prefs(c).getBoolean(ON, false); }
    static boolean allowed(Context c) { return manager(c).areNotificationsEnabled(); }

    static void set(Context c, boolean on) {
        prefs(c).edit().putBoolean(ON, on).apply();
        if (on) kinds(c); else clear(c);
    }

    /** As the user finds them in Android's settings. What they changed there stays. */
    private static void kinds(Context c) {
        NotificationChannel direct = new NotificationChannel(DIRECT, c.getString(R.string.a_direct), NotificationManager.IMPORTANCE_HIGH);
        NotificationChannel group = new NotificationChannel(GROUP, c.getString(R.string.a_group), NotificationManager.IMPORTANCE_LOW);
        group.setDescription(c.getString(R.string.a_group_about));
        manager(c).createNotificationChannel(direct);
        manager(c).createNotificationChannel(group);
    }

    /** The app was opened: what it shows needs no notification. Or it was left. */
    static void inSight(Context c, boolean now) {
        inSight = now;
        if (now) clear(c);
    }

    /** This chat is on the screen; "": none is. */
    static void open(Context c, String chat) {
        open = chat;
        if (!chat.isEmpty()) manager(c).cancel(chat, ID);
    }

    static void clear(Context c) {
        for (StatusBarNotification s : manager(c).getActiveNotifications()) if (s.getId() == ID) manager(c).cancel(s.getTag(), ID);
    }

    // ---- on the store's own thread ----

    /** A message that was not known yet. True: {@link #show} has something to do, once the others that come with it are there. */
    static boolean got(Context c, MeshData.Message m) {
        if (m.mine || inSight || !on(c)) return false;
        fresh.add(m);
        return true;
    }

    static void show(Context c, MeshData d) {
        Map<String, Long> chats = new LinkedHashMap<>();   // and when the first new one came
        for (MeshData.Message m : fresh) chats.putIfAbsent(d.chatOf(m), m.at);   // only now: a channel may have got its name meanwhile
        fresh.clear();
        if (!inSight && on(c)) for (Map.Entry<String, Long> e : chats.entrySet()) if (!e.getKey().equals(open)) show(c, d, e.getKey(), e.getValue(), "", 0);
        if (inSight) clear(c);   // opened in this very moment
    }

    /** The user wrote an answer in the notification. why: 0, or a text that says why it was not sent. Android waits for it to change. */
    static void answered(Context c, MeshData d, String chat, String text, int why) {
        if (inSight || chat.equals(open)) { manager(c).cancel(chat, ID); return; }
        show(c, d, chat, System.currentTimeMillis(), why == 0 ? "" : text, why);
    }

    /** unsent: what the user wrote and the radio did not take, and why. */
    private static void show(Context c, MeshData d, String chat, long from, String unsent, int why) {
        // What is still there goes on; what the user wiped away does not come back.
        for (StatusBarNotification s : manager(c).getActiveNotifications())
            if (s.getId() == ID && chat.equals(s.getTag())) from = Math.min(from, s.getNotification().extras.getLong(FROM, from));
        List<MeshData.Message> all = d.since(chat, from, MOST);
        if (!unsent.isEmpty()) {
            MeshData.Message m = new MeshData.Message();
            m.mine = true;
            m.text = unsent;
            m.at = m.sent = System.currentTimeMillis();
            all.add(m);
        }
        if (all.isEmpty()) return;
        MeshData.Message last = all.get(all.size() - 1);
        MeshData.Node peer = d.peer(chat);
        boolean direct = chat.startsWith("p:") && (peer == null || peer.type != MeshData.ROOM);
        String title = d.chatName(chat);
        Bundle more = new Bundle();
        more.putLong(FROM, from);
        kinds(c);
        Notification.Action.Builder reply = new Notification.Action.Builder(null, c.getString(R.string.c_reply), ReplyReceiver.of(c, chat))
                .addRemoteInput(new RemoteInput.Builder(ReplyReceiver.TEXT).setLabel(c.getString(R.string.c_reply)).build()).setAllowGeneratedReplies(true);
        if (Build.VERSION.SDK_INT >= 28) reply.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY);
        Notification n = new Notification.Builder(c, direct ? DIRECT : GROUP).setSmallIcon(R.drawable.ic_message).setColor(0xFF19D6C2)
                .setContentTitle(title).setContentText(last.text).setStyle(style(c, d, all, direct ? null : title))
                .setWhen(MeshData.shownTime(last.at, last.sent)).setShowWhen(true).setAutoCancel(true)
                .setGroup("messages").setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE)   // a locked phone shows it as the user set Android to
                .setContentIntent(ChatScreen.open(c, chat)).addAction(reply.build()).setSubText(why == 0 ? null : c.getString(why))
                .setOnlyAlertOnce(last.mine).addExtras(more).build();
        try { manager(c).notify(chat, ID, n); } catch (RuntimeException e) { Log.w(MainActivity.TAG, "alert", e); }
        Log.i(MainActivity.TAG, "alert: " + (direct ? "direct" : "group") + ", " + all.size());   // no names, no text
    }

    @SuppressWarnings("deprecation")   // the ways of Android 8
    private static Notification.MessagingStyle style(Context c, MeshData d, List<MeshData.Message> all, String group) {
        String you = c.getString(R.string.w_you);
        boolean people = Build.VERSION.SDK_INT >= 28;
        Notification.MessagingStyle s = people ? new Notification.MessagingStyle(new Person.Builder().setName(you).build()) : new Notification.MessagingStyle(you);
        if (group != null) s.setConversationTitle(group);
        if (people) s.setGroupConversation(group != null);
        for (MeshData.Message m : all) {
            if (m.mine) { if (people) s.addMessage(m.text, m.at, (Person) null); else s.addMessage(m.text, m.at, (CharSequence) null); continue; }
            String who = !m.who.isEmpty() ? m.who : d.nameOf(m.peer);
            if (who.isEmpty()) who = group != null ? group : "?";   // without a name it would seem to be from the user
            long at = MeshData.shownTime(m.at, m.sent);
            if (people) s.addMessage(m.text, at, new Person.Builder().setName(who).setKey(who).build()); else s.addMessage(m.text, at, who);
        }
        return s;
    }
}
