package ru.ecuev.cityrayfloatingclock;

/** Counts elapsed time between consecutive valid running samples in one monitor session. */
final class EngineHoursEngine {
    static final int UNKNOWN = -1;
    static final int STOP = 0;
    static final int RUN = 1;
    static final long MAX_SAMPLE_GAP_MS = 3_000L;

    private EngineHoursEngine() {}

    static final class State {
        long accumulatedMs;
        long lastElapsedMs = -1;
        int lastMode = UNKNOWN;
        long gaps;
    }

    static int modeFromSpeed(int rawSpeed) {
        if (rawSpeed < 0) return UNKNOWN;
        return rawSpeed == 0 ? STOP : RUN;
    }

    static void accept(State state, int mode, long elapsedMs) {
        if (state.lastElapsedMs >= 0) {
            long gap = elapsedMs - state.lastElapsedMs;
            if (gap < 0 || gap > MAX_SAMPLE_GAP_MS
                    || state.lastMode == UNKNOWN || mode == UNKNOWN) {
                state.gaps++;
            } else if (state.lastMode == RUN && mode == RUN) {
                state.accumulatedMs += gap;
            }
        }
        state.lastElapsedMs = elapsedMs;
        state.lastMode = mode;
    }
}
