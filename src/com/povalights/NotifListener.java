package com.povalights;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Forwards new, alerting notifications to the LED service. */
public class NotifListener extends NotificationListenerService {
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (sbn.isOngoing() || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if ((n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0 && sbn.getPostTime() < System.currentTimeMillis() - 5000) return;
        if (Notification.CATEGORY_CALL.equals(n.category)) return; // calls handled separately
        Ranking r = new Ranking();
        if (getCurrentRanking() != null && getCurrentRanking().getRanking(sbn.getKey(), r)
                && r.getImportance() < android.app.NotificationManager.IMPORTANCE_DEFAULT) return;
        if (!getSharedPreferences("p", MODE_PRIVATE).getBoolean("enabled", false)) return;
        try { LedService.start(this, LedService.ACTION_NOTIF); } catch (Exception ignored) {}
    }
}
