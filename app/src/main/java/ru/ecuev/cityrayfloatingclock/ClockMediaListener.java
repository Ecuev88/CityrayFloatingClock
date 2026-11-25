package ru.ecuev.cityrayfloatingclock;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** No media notification inspection or engine creation when the overlay is disabled. */
public final class ClockMediaListener extends NotificationListenerService {
    private static ClockMediaEngine engine;
    private static ClockMediaListener connected;

    static void syncComponent(Context context, boolean enabled) {
        ComponentName name = new ComponentName(context, ClockMediaListener.class);
        android.content.pm.PackageManager pm = context.getPackageManager();
        int target = enabled ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            int current = pm.getComponentEnabledSetting(name);
            if (current == target || (!enabled && current == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)) return;
            pm.setComponentEnabledSetting(name, target, android.content.pm.PackageManager.DONT_KILL_APP);
        } catch (RuntimeException ignored) { }
    }
    // Service lifecycle and NotificationListenerService callbacks run on the main thread on Android 11.
    static void attach(ClockMediaEngine owner, Context context) {
        engine = owner;
        syncComponent(context, true);
        if (connected != null) owner.listenerChanged(connected, true);
        else if (android.os.Build.VERSION.SDK_INT >= 24) try { requestRebind(new ComponentName(context, ClockMediaListener.class)); }
        catch (RuntimeException ignored) { }
    }

    static void detach(ClockMediaEngine owner) {
        if (engine != owner) return;
        engine = null;
        ClockMediaListener listener = connected;
        connected = null;
        if (listener != null) listener.unbindSafely();
    }

    private void unbindSafely() {
        if (android.os.Build.VERSION.SDK_INT < 24) return;
        try { requestUnbind(); } catch (RuntimeException ignored) { }
    }

    @Override public void onListenerConnected() {
        if (engine == null) { unbindSafely(); return; }
        connected = this;
        engine.listenerChanged(this, true);
    }

    @Override public void onListenerDisconnected() {
        if (connected == this) connected = null;
        if (engine != null) engine.listenerChanged(this, false);
    }

    @Override public void onNotificationPosted(StatusBarNotification notification) {
        ClockMediaEngine current = engine;
        if (current == null || connected != this || notification == null) return;
        try {
            if (isMedia(notification.getNotification())) current.mediaNotificationChanged();
        } catch (RuntimeException ignored) { }
    }

    @Override public void onNotificationRemoved(StatusBarNotification notification) {
        onNotificationPosted(notification);
    }

    static boolean isMedia(Notification notification) {
        return notification != null && notification.extras != null
            && (notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
                || Notification.CATEGORY_TRANSPORT.equals(notification.category));
    }
}
