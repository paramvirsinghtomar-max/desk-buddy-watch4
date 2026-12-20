package com.demigod.watchbuddy;

import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

/**
 * Listens for live Wear OS / bridged phone notifications (WhatsApp, Instagram,
 * Messages, Gmail, Discord, etc.) and forwards them immediately to MainActivity
 * so Thingy pops his retro pixel speech bubble above his head!
 */
public class BuddyNotificationService extends NotificationListenerService {

    public interface Listener {
        void onNotification(String app, String title, String text);
    }

    private static volatile Listener activeListener;
    private static String lastSig = "";
    private static long lastSigAt = 0;

    public static void setListener(Listener listener) {
        activeListener = listener;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.isEmpty()) return;
        if ("com.demigod.watchbuddy".equals(pkg)
            || "android".equals(pkg)
            || "com.android.systemui".equals(pkg)
            || "com.google.android.wearable.sysui".equals(pkg)) {
            return;
        }
        if (sbn.isOngoing()) return;

        Notification n = sbn.getNotification();
        if (n == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle extras = n.extras;
        String title = "";
        String text = "";
        if (extras != null) {
            CharSequence t = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence b = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (b == null || b.length() == 0) {
                b = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            }
            if (b == null || b.length() == 0) {
                b = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
            }
            if (t != null) title = t.toString().replace('\n', ' ').trim();
            if (b != null) text = b.toString().replace('\n', ' ').trim();
        }
        if (title.isEmpty() && text.isEmpty()) return;

        long now = System.currentTimeMillis();
        String sig = pkg + "|" + title + "|" + text;
        if (sig.equals(lastSig) && (now - lastSigAt) < 2500) {
            return;
        }
        lastSig = sig;
        lastSigAt = now;

        String appName = resolveAppName(pkg);
        Listener l = activeListener;
        if (l != null) {
            l.onNotification(appName, title, text);
        }
    }

    private String resolveAppName(String pkg) {
        String p = pkg.toLowerCase(Locale.US);
        if (p.contains("whatsapp")) return "WHATSAPP";
        if (p.contains("instagram")) return "INSTAGRAM";
        if (p.contains("telegram")) return "TELEGRAM";
        if (p.contains("discord")) return "DISCORD";
        if (p.contains("snapchat")) return "SNAPCHAT";
        if (p.contains("android.gm")) return "GMAIL";
        if (p.contains("messaging") || p.contains("mms")) return "MESSAGES";
        if (p.contains("twitter") || p.equals("com.x.android")) return "X";
        if (p.contains("youtube")) return "YOUTUBE";
        if (p.contains("slack")) return "SLACK";
        if (p.contains("teams")) return "TEAMS";
        if (p.contains("calendar")) return "CALENDAR";
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence lbl = pm.getApplicationLabel(ai);
            if (lbl != null && lbl.length() > 0) {
                return lbl.toString().trim().toUpperCase(Locale.US);
            }
        } catch (Exception ignored) {}
        int idx = pkg.lastIndexOf('.');
        String tail = (idx >= 0 && idx + 1 < pkg.length()) ? pkg.substring(idx + 1) : pkg;
        return tail.toUpperCase(Locale.US);
    }
}
