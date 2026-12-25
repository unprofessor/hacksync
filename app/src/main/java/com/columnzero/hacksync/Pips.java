package com.columnzero.hacksync;

/** The audible signal as a pure function of UTC, so every sample lands on time. */
final class Pips {
    private static final long SECOND = 1_000_000_000L;
    private static final double RAMP = 0.002;

    private Pips() {}

    /** Tone length: a tick each second, pips at 55-59, a long pip on the minute. */
    static double duration(int secondOfMinute) {
        if (secondOfMinute == 0) return 0.5;
        return secondOfMinute >= 55 ? 0.1 : 0.01;
    }

    static double sample(long utcNanos) {
        int second = (int) Math.floorMod(Math.floorDiv(utcNanos, SECOND), 60L);
        double t = Math.floorMod(utcNanos, SECOND) / 1e9, d = duration(second);
        if (t >= d) return 0;
        double envelope = Math.min(1, Math.min(t, d - t) / RAMP);
        double level = second == 0 || second >= 55 ? 0.7 : 0.3;
        return level * envelope * Math.sin(2 * Math.PI * 1000 * t);
    }
}
