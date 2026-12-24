package com.example.hacksync;

/**
 * Measures watch error by averaging taps. The first tap is made as the second
 * hand crosses 12; later taps at any five-second marker.
 */
final class TapMeter {
    private int n;
    private double mean, m2;

    void tap(long utcNanos) {
        double s = Math.floorMod(utcNanos, 60_000_000_000L) / 1e9;
        double marker = n == 0 ? 0 : 5 * Math.rint((s + mean) / 5);
        double offset = marker - s;
        offset -= 60 * Math.rint(offset / 60);
        n++;
        double delta = offset - mean;
        mean += delta / n;
        m2 += delta * (offset - mean);
    }

    void reset() { n = 0; mean = 0; m2 = 0; }

    int count() { return n; }

    /** Watch minus UTC in seconds: positive is fast. */
    double offset() { return mean; }

    double standardError() {
        return n < 2 ? Double.NaN : Math.sqrt(m2 / (n - 1) / n);
    }
}
