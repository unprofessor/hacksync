package com.columnzero.hacksync;

final class GpsTime {
    /** 1980-01-06T00:00:00Z */
    private static final long GPS_EPOCH_UNIX_SECONDS = 315_964_800L;

    private GpsTime() {}

    static long toUnixNanos(long timeNanos, long fullBiasNanos, double biasNanos, int leapSeconds) {
        return timeNanos - fullBiasNanos - Math.round(biasNanos)
                + (GPS_EPOCH_UNIX_SECONDS - leapSeconds) * 1_000_000_000L;
    }
}
