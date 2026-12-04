package ru.ecuev.cityrayfloatingclock;
import android.content.Context;
/** Adapt original diagnostic calls to the clock's opt-in log. No track names. */
final class MediaPortLog {
    private final Context context;
    MediaPortLog(Context context) { this.context = context; }
    void event(String tag, String message) { DiagnosticLog.INSTANCE.record(context, "media_" + tag, "event", message); }
    void warn(String tag, String message) { DiagnosticLog.INSTANCE.record(context, "media_" + tag, "warning", message); }
    void error(String tag, String message, Throwable error) { DiagnosticLog.INSTANCE.error(context, "media_" + tag, "error", error, message); }
}
