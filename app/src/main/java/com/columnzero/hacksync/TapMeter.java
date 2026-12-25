package com.columnzero.hacksync;

/**
 * Measures watch error by averaging taps. The first tap is made as the second
 * hand crosses 12; later taps at any five-second marker.
 *
 * Offsets lie on a 60 s circle. Each is averaged as its representative nearest
 * the running mean, and only the result is wrapped to +/-30 s.
 */
final class TapMeter {
    private int n;
    private double mean, m2;

    void tap(long utcNanos) {
        double s = Math.floorMod(utcNanos, 60_000_000_000L) / 1e9;
        double marker = n == 0 ? 0 : 5 * Math.rint((s + mean) / 5);
        double delta = Math.IEEEremainder(marker - s - mean, 60);
        n++;
        mean += delta / n;
        m2 += delta * delta * (n - 1) / n;
    }

    void reset() { n = 0; mean = 0; m2 = 0; }

    int count() { return n; }

    /** Watch minus UTC in seconds: positive is fast. */
    double offset() { return Math.IEEEremainder(mean, 60); }

    double standardError() {
        return n < 2 ? Double.NaN : Math.sqrt(m2 / (n - 1) / n);
    }
}
