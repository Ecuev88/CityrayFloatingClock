package ru.ecuev.cityrayfloatingclock;

import android.content.Context;
import android.content.SharedPreferences;

/** Atomic (single SharedPreferences transaction) saved mileage and reference reading. */
final class MileageStore {
    private MileageStore() {}
    static final Object LOCK = new Object();
    static final String PREF = "journal_odometer";

    static final class Snapshot {
        final OdometerEngine.State state;
        final int lastRaw;
        final int lastInterval;
        final long lastReadAt;
        final boolean lastRawValid;
        final String lastEvent;
        final String lastSource;
        final String details;
        Snapshot(OdometerEngine.State s, int raw, int interval, long when,
                 boolean rawValid, String event, String source, String d) {
            state=s; lastRaw=raw;lastInterval=interval;lastReadAt=when;
            lastRawValid=rawValid;lastEvent=event;lastSource=source;details=d;
        }
    }
    static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF,Context.MODE_PRIVATE);
    }
    private static OdometerEngine.State readState(SharedPreferences p) {
        OdometerEngine.State s=new OdometerEngine.State();
        s.calibrated=p.getBoolean("calibrated",false);
        s.totalKm=p.getLong("totalKm",0);
        s.previousRemaining=p.getInt("previousRemaining",-1);
        s.intervalKm=p.getInt("intervalKm",0);
        s.pendingHigh=p.getInt("pendingHigh",-1);
        s.lastAcceptedAtMs=p.getLong("lastAcceptedAtMs",p.getLong("lastReadAt",0));
        s.reviewRequired=p.getBoolean("reviewRequired",false);
        s.reviewReason=p.getString("reviewReason","");
        s.reviewSinceMs=p.getLong("reviewSinceMs",0);
        return s;
    }
    private static void putState(SharedPreferences.Editor e, OdometerEngine.State s) {
        e.putBoolean("calibrated",s.calibrated).putLong("totalKm",s.totalKm)
                .putInt("previousRemaining",s.previousRemaining)
                .putInt("intervalKm",s.intervalKm).putInt("pendingHigh",s.pendingHigh)
                .putLong("lastAcceptedAtMs",s.lastAcceptedAtMs)
                .putBoolean("reviewRequired",s.reviewRequired)
                .putString("reviewReason",s.reviewReason)
                .putLong("reviewSinceMs",s.reviewSinceMs);
    }
    static Snapshot get(Context ctx) {
        synchronized(LOCK) {
            SharedPreferences p=prefs(ctx);
            return new Snapshot(readState(p),p.getInt("lastRaw",-1),p.getInt("lastInterval",0),
                    p.getLong("lastReadAt",0),p.getBoolean("lastRawValid",false),
                    p.getString("lastEvent","Ещё нет измерений"),p.getString("lastSource",""),
                    p.getString("details",""));
        }
    }
    static final class Measurement {
        final OdometerEngine.State before;
        final OdometerEngine.State after;
        final String event;
        final String explanation;
        final int addedKm;
        final boolean saved;

        Measurement(OdometerEngine.State before, OdometerEngine.State after, String event,
                    String explanation, int addedKm, boolean saved) {
            this.before = before;
            this.after = after;
            this.event = event;
            this.explanation = explanation;
            this.addedKm = addedKm;
            this.saved = saved;
        }
    }

    static Measurement sample(Context ctx, MaintenanceClient.Sample sample) {
        synchronized(LOCK) {
            SharedPreferences p=prefs(ctx);
            OdometerEngine.State before=readState(p);
            boolean valid=sample.valid();
            int raw=valid?sample.roundedKm():-1;
            long when=System.currentTimeMillis();
            String event;
            String explanation = "Недостоверный ответ ГУ";
            int addedKm = 0;
            OdometerEngine.State after=before;
            if(!valid) {
                event="INVALID_READ";
            } else {
                OdometerEngine.Result result=OdometerEngine.apply(before,raw,sample.intervalKm,when);
                event=result.event;
                explanation=result.explanation;
                addedKm=result.addedKm;
                after=result.state;
            }
            SharedPreferences.Editor e=p.edit();
            putState(e,after);
            e.putInt("lastRaw",raw).putInt("lastInterval",sample.intervalKm)
                .putLong("lastReadAt",when).putBoolean("lastRawValid",valid)
                .putString("lastEvent",event).putString("lastSource",sample.source)
                .putString("details",sample.detail);
            boolean saved = e.commit();
            if (!saved) android.util.Log.w("CityrayJournal", "Mileage save failed");
            return new Measurement(before, after, event, explanation, addedKm, saved);
        }
    }
    static void failure(Context ctx, String details) {
        synchronized(LOCK) {
            SharedPreferences p=prefs(ctx);
            p.edit().putLong("lastReadAt",System.currentTimeMillis())
                .putBoolean("lastRawValid",false).putString("lastEvent","READ_ERROR")
                .putString("lastSource","").putString("details",details).commit();
        }
    }
    static String calibrate(Context ctx, long newMileage, MaintenanceClient.Sample sample) {
        synchronized (LOCK) {
            if (newMileage < 0 || newMileage > 2000000L)
                return "Укажите допустимый реальный пробег в километрах";
            if (!sample.valid() || sample.roundedKm() <= 0)
                return "ГУ не вернуло достоверный ненулевой остаток до ТО. Повторите попытку";

            long now = System.currentTimeMillis();
            int raw = sample.roundedKm();
            OdometerEngine.State after = new OdometerEngine.State();
            after.calibrated = true;
            after.totalKm = newMileage;
            after.previousRemaining = raw;
            after.intervalKm = sample.intervalKm;
            after.lastAcceptedAtMs = now;

            SharedPreferences.Editor editor = prefs(ctx).edit();
            putState(editor, after);
            editor.putInt("lastRaw", raw).putInt("lastInterval", sample.intervalKm)
                .putLong("lastReadAt", now).putBoolean("lastRawValid", true)
                .putString("lastEvent", "CALIBRATED").putString("lastSource", sample.source)
                .putString("details", sample.detail);
            if (!editor.commit()) return "Не удалось сохранить пробег";
            return null;
        }
    }
}
