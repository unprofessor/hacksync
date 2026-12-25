package com.columnzero.hacksync;

/**
 * One observation tying UTC to the phone's monotonic clock
 * (elapsedRealtimeNanos). The wall clock is never consulted.
 */
final class TimeEstimate {
    /** Allowance for the phone oscillator's frequency error between observations. */
    static final double DRIFT = 30e-6;

    final long utcNanos;      // Unix time
    final long elapsedNanos;  // monotonic time of the same instant
    final long errNanos;      // estimated error at that instant
    final String source;

    TimeEstimate(long utcNanos, long elapsedNanos, long errNanos, String source) {
        this.utcNanos = utcNanos;
        this.elapsedNanos = elapsedNanos;
        this.errNanos = errNanos;
        this.source = source;
    }

    long utcAt(long elapsed) {
        return utcNanos + (elapsed - elapsedNanos);
    }

    long errAt(long elapsed) {
        return errNanos + (long) (Math.abs(elapsed - elapsedNanos) * DRIFT);
    }

    /**
     * The tighter source, unless they contradict each other. NTP's bound is
     * backed by a majority of servers; a chipset's timestamp is only its word.
     */
    static TimeEstimate choose(TimeEstimate ntp, TimeEstimate gnss, long now) {
        if (ntp != null && gnss != null && Math.abs(ntp.utcAt(now) - gnss.utcAt(now))
                > ntp.errAt(now) + gnss.errAt(now)) {
            return ntp;
        }
        return better(ntp, gnss, now);
    }

    static TimeEstimate better(TimeEstimate a, TimeEstimate b, long now) {
        if (a == null) return b;
        if (b == null) return a;
        return b.errAt(now) <= a.errAt(now) ? b : a;
    }
}
