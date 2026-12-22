package com.simon.os;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Passes the phone's own notifications to Simon OS. Android only starts this after the person allows it. */
public class SimonNotifService extends NotificationListenerService {
    static SimonNotifService inst;

    @Override public void onListenerConnected() { inst = this; MainActivity.notifsChanged(); }
    @Override public void onListenerDisconnected() { if (inst == this) inst = null; }
    @Override public void onNotificationPosted(StatusBarNotification sbn) { MainActivity.notifsChanged(); }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) { MainActivity.notifsChanged(); }

    /** Current notifications as JSON, newest first. Ongoing ones (music, USB) and group headers are left out. */
    static String snapshot() {
        JSONArray out = new JSONArray();
        SimonNotifService s = inst;
        if (s == null) return out.toString();
        try {
            StatusBarNotification[] all = s.getActiveNotifications();
            if (all == null) return out.toString();
            List<StatusBarNotification> l = new ArrayList<StatusBarNotification>();
            for (StatusBarNotification n : all) l.add(n);
            Collections.sort(l, new Comparator<StatusBarNotification>() {
                public int compare(StatusBarNotification a, StatusBarNotification b) { return Long.compare(b.getPostTime(), a.getPostTime()); }
            });
            PackageManager pm = s.getPackageManager();
            for (StatusBarNotification n : l) {
                if (out.length() >= 40) break;
                if (n.getPackageName().equals(s.getPackageName())) continue;
                Notification nf = n.getNotification();
                if (nf == null) continue;
                if ((nf.flags & Notification.FLAG_ONGOING_EVENT) != 0 || (nf.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                Bundle x = nf.extras;
                String title = text(x, Notification.EXTRA_TITLE), body = text(x, Notification.EXTRA_TEXT);
                if (body.length() == 0) body = text(x, Notification.EXTRA_BIG_TEXT);
                if (title.length() == 0 && body.length() == 0) continue;
                String label = n.getPackageName();
                try { label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(n.getPackageName(), 0))); } catch (Exception ignored) { }
                out.put(new JSONObject().put("key", n.getKey()).put("pkg", n.getPackageName()).put("app", label)
                        .put("title", title).put("text", body).put("t", n.getPostTime()));
            }
        } catch (Exception ignored) { }
        return out.toString();
    }

    private static String text(Bundle x, String k) {
        if (x == null) return "";
        CharSequence c = x.getCharSequence(k);
        return c == null ? "" : c.toString();
    }

    static void dismiss(String key) {
        try { if (inst != null) inst.cancelNotification(key); } catch (Exception ignored) { }
    }

    /** Opens whatever the notification opens. Returns false if it could not. */
    static boolean open(String key) {
        try {
            if (inst == null) return false;
            for (StatusBarNotification n : inst.getActiveNotifications()) {
                if (!n.getKey().equals(key)) continue;
                Notification nf = n.getNotification();
                if (nf.contentIntent == null) return false;
                nf.contentIntent.send();
                if ((nf.flags & Notification.FLAG_AUTO_CANCEL) != 0) inst.cancelNotification(key);
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }
}
