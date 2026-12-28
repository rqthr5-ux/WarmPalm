package cn.rq.warmpalm;

/** At most one frame per interval, irrespective of how many workers draw it. */
enum DrawingPace {
    LIGHT(200, 20), STANDARD(100, 20), HIGH(50, 20), DETAIL(34, 20),
    LIGHT_REDUCED(200, 10), REDUCED(100, 10);

    private static final long DETAIL_MS = 60_000L;
    final int intervalMs, budgetMs;

    DrawingPace(int intervalMs, int budgetMs) {
        this.intervalMs = intervalMs;
        this.budgetMs = budgetMs;
    }

    static DrawingPace requested(int rate) {
        switch (rate) {
            case 5: return LIGHT;
            case 10: return STANDARD;
            case 20: return HIGH;
            case 30: return DETAIL;
            default: return null;
        }
    }

    // Only downshift within a session, even if a later reading is cooler.
    DrawingPace adjust(int initialTenths, int tenths) {
        if (tenths - initialTenths >= 10) {
            return this == LIGHT || this == LIGHT_REDUCED ? LIGHT_REDUCED : REDUCED;
        }
        if ((this == HIGH || this == DETAIL) && tenths >= 350) return STANDARD;
        return this;
    }

    DrawingPace atElapsed(long elapsedMs) {
        return this == DETAIL && elapsedMs >= DETAIL_MS ? HIGH : this;
    }

    long sleepMs(long elapsedMs) {
        return intervalMs - Math.min(elapsedMs, budgetMs);
    }
}
