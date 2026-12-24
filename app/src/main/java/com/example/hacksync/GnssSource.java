package com.example.hacksync;

import android.annotation.SuppressLint;
import android.location.GnssClock;
import android.location.GnssMeasurementsEvent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.function.Consumer;

/** UTC from the GNSS receiver. Location permission must already be granted. */
final class GnssSource {
    private static final int FALLBACK_LEAP_SECONDS = 18;
    /** Assumed delivery delay when the chipset does not timestamp its output. */
    private static final long UNSTAMPED_ERR = 250_000_000L;

    private final LocationManager manager;
    private final Consumer<TimeEstimate> sink;

    private final GnssMeasurementsEvent.Callback measurements = new GnssMeasurementsEvent.Callback() {
        @Override public void onGnssMeasurementsReceived(GnssMeasurementsEvent event) {
            onClock(event.getClock());
        }
    };

    private final LocationListener fixes = new LocationListener() {
        @Override public void onLocationChanged(Location l) { onFix(l); }
        // Not default methods on API 29.
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onProviderDisabled(String provider) {}
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    };

    GnssSource(LocationManager manager, Consumer<TimeEstimate> sink) {
        this.manager = manager;
        this.sink = sink;
    }

    @SuppressLint("MissingPermission")
    void start() {
        if (!manager.getAllProviders().contains(LocationManager.GPS_PROVIDER)) return;
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000, 0f, fixes,
                Looper.getMainLooper());
        manager.registerGnssMeasurementsCallback(measurements, new Handler(Looper.getMainLooper()));
    }

    void stop() {
        manager.removeUpdates(fixes);
        manager.unregisterGnssMeasurementsCallback(measurements);
    }

    private void onClock(GnssClock c) {
        // Without a chipset-provided monotonic timestamp there is nothing
        // precise to anchor to; the fix path below covers that case.
        if (!c.hasFullBiasNanos() || !c.hasElapsedRealtimeNanos()) return;
        double biasErr = c.hasBiasUncertaintyNanos() ? c.getBiasUncertaintyNanos() : 1e6;
        double stampErr = c.hasElapsedRealtimeUncertaintyNanos()
                ? c.getElapsedRealtimeUncertaintyNanos() : 5e6;
        if (biasErr > 10e6) return; // receiver has not solved for time yet
        int leap = c.hasLeapSecond() ? c.getLeapSecond() : FALLBACK_LEAP_SECONDS;
        long utc = GpsTime.toUnixNanos(c.getTimeNanos(), c.getFullBiasNanos(),
                c.hasBiasNanos() ? c.getBiasNanos() : 0, leap);
        sink.accept(new TimeEstimate(utc, c.getElapsedRealtimeNanos(),
                (long) (biasErr + stampErr), "GNSS"));
    }

    private void onFix(Location l) {
        long err = l.hasElapsedRealtimeUncertaintyNanos()
                ? 1_000_000L + (long) l.getElapsedRealtimeUncertaintyNanos()
                : UNSTAMPED_ERR;
        long stamp = l.getElapsedRealtimeNanos();
        if (stamp <= 0) stamp = SystemClock.elapsedRealtimeNanos();
        sink.accept(new TimeEstimate(l.getTime() * 1_000_000L, stamp, err, "GNSS fix"));
    }
}
