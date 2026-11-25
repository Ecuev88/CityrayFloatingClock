package ru.ecuev.cityrayfloatingclock;

/** Pure Java state machine. Never writes to any vehicle API. */
public final class OdometerEngine {
    // A large distance while the app was stopped can be legitimate. It is still
    // unsafe to silently attribute it to travel until the dashboard is checked.
    public static final int REVIEW_DROP_KM = 10;
    public static final int SHORT_GAP_REVIEW_KM = 3;
    public static final long SHORT_GAP_MS = 90_000L;
    public static final int RESET_CONFIRM_TOLERANCE_KM = 50;

    private OdometerEngine() {}

    public static final class State {
        public boolean calibrated;
        public long totalKm;
        public int previousRemaining = -1;
        public int intervalKm = 0;
        public int pendingHigh = -1;
        public long lastAcceptedAtMs = 0;
        public boolean reviewRequired = false;
        public String reviewReason = "";
        public long reviewSinceMs = 0;
        public State copy() {
            State s = new State();
            s.calibrated=calibrated; s.totalKm=totalKm;
            s.previousRemaining=previousRemaining; s.intervalKm=intervalKm;
            s.pendingHigh=pendingHigh; s.lastAcceptedAtMs=lastAcceptedAtMs;
            s.reviewRequired=reviewRequired; s.reviewReason=reviewReason;
            s.reviewSinceMs=reviewSinceMs;
            return s;
        }
    }

    public static final class Result {
        public final State state;
        public final String event;
        public final int addedKm;
        public final String explanation;
        public final boolean changed;
        private Result(State state,String event,int addedKm,String explanation,boolean changed) {
            this.state=state;this.event=event;this.addedKm=addedKm;
            this.explanation=explanation;this.changed=changed;
        }
    }
    public static boolean plausible(int remaining,int intervalKm) {
        int maximum=intervalKm>0 && intervalKm<=50000 ? intervalKm+1000 : 50000;
        return remaining>=0 && remaining<=maximum;
    }
    private static Result warning(State s,int remaining,int drop,long now,String reason) {
        s.reviewRequired=true;
        s.reviewReason=reason+" (остаток ТО: "+s.previousRemaining+" → "+remaining+
                " км, разница "+drop+" км). Сверьте общий пробег с приборной панелью и выполните ручную привязку.";
        s.reviewSinceMs=now;
        s.pendingHigh=-1;
        // Do NOT advance the reference point. No distance is credited until calibration.
        return new Result(s,"REVIEW_REQUIRED",0,s.reviewReason,true);
    }

    /** The wall-clock timestamp comes from the caller and is persisted in the state. */
    public static Result apply(State old,int remaining,int intervalKm,long nowMs) {
        State s=old.copy();
        int interval=intervalKm>0 && intervalKm<=50000 ? intervalKm : s.intervalKm;
        if (!plausible(remaining,interval))
            return new Result(s,"INVALID",0,"Недопустимый остаток до ТО",false);
        if (!s.calibrated)
            return new Result(s,"NOT_CALIBRATED",0,"Сначала задайте реальный пробег",false);
        if (s.reviewRequired)
            return new Result(s,"REVIEW_REQUIRED",0,s.reviewReason,false);
        if (s.previousRemaining<0) {
            s.previousRemaining=remaining;s.intervalKm=interval;s.pendingHigh=-1;
            s.lastAcceptedAtMs=nowMs;
            return new Result(s,"INITIAL",0,"Первичная привязка остатка ТО",true);
        }
        if (remaining==0 && s.previousRemaining>20)
            return new Result(s,"SUSPECT_ZERO",0,"Ноль вдали от конца интервала: игнорируется",false);
        if (interval>0 && s.intervalKm>0 && interval!=s.intervalKm) {
            return warning(s,remaining,Math.abs(s.previousRemaining-remaining),nowMs,
                    "Изменился сервисный интервал "+s.intervalKm+" → "+interval+" км");
        }
        if (s.intervalKm==0 && interval>0) s.intervalKm=interval;
        if (remaining>s.previousRemaining) {
            if (s.pendingHigh>=0 && remaining<=s.pendingHigh &&
                    remaining>=s.pendingHigh-RESET_CONFIRM_TOLERANCE_KM) {
                int sinceFirstHigh=s.pendingHigh-remaining;
                if (s.totalKm>Long.MAX_VALUE-sinceFirstHigh)
                    return new Result(old.copy(),"OVERFLOW",0,"Переполнение счётчика",false);
                s.totalKm+=sinceFirstHigh;
                s.previousRemaining=remaining;
                s.pendingHigh=-1;
                s.lastAcceptedAtMs=nowMs;
                return new Result(s,"RESET_CONFIRMED",sinceFirstHigh,
                        "Подтверждён новый интервал ТО; начислено только "+sinceFirstHigh+
                        " км после первого нового показания. Возможен пропуск километров до сброса.",true);
            }
            s.pendingHigh=remaining;
            return new Result(s,"RESET_SUSPECTED",0,"Остаток вырос: повторная проверка",true);
        }
        boolean pendingDiscarded=s.pendingHigh>=0;
        s.pendingHigh=-1;
        int drop=s.previousRemaining-remaining;
        if (drop==0) {
            if (pendingDiscarded) s.lastAcceptedAtMs=nowMs;
            return new Result(s,pendingDiscarded?"RESET_REJECTED":"UNCHANGED",0,
                    pendingDiscarded?"Ложный рост остатка отвергнут":"Без изменений",pendingDiscarded);
        }
        long elapsed=nowMs-s.lastAcceptedAtMs;
        // Long jumps are suspect even if the app was off for hours: we cannot know
        // whether service reset, a faulty reading, or real driving caused the jump.
        // During active polling, even 3 km in <90s merits review.
        boolean huge=drop>=REVIEW_DROP_KM;
        boolean unexpectedlyFast=(s.lastAcceptedAtMs>0 && elapsed>0 &&
                elapsed<SHORT_GAP_MS && drop>=SHORT_GAP_REVIEW_KM);
        if (huge || unexpectedlyFast) {
            String reason=huge?"Крупное изменение остатка до ТО":"Слишком быстрое изменение остатка до ТО";
            if(elapsed>0) reason+=" за "+(elapsed/1000L)+" сек.";
            return warning(s,remaining,drop,nowMs,reason);
        }
        if (s.totalKm>Long.MAX_VALUE-drop)
            return new Result(s,"OVERFLOW",0,"Переполнение счётчика",false);
        s.totalKm+=drop;
        s.previousRemaining=remaining;
        s.lastAcceptedAtMs=nowMs;
        return new Result(s,"DISTANCE_ADDED",drop,
                "Остаток ТО уменьшился на "+drop+" км",true);
    }
}
