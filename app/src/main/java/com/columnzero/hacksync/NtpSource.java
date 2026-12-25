package com.columnzero.hacksync;

import android.os.SystemClock;

import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** Polls several servers in short bursts and keeps each one's best sample. */
final class NtpSource implements Runnable {
    // Google's servers are left out: they smear leap seconds, these do not.
    private static final String[] HOSTS = {
        "time.cloudflare.com", "0.pool.ntp.org", "1.pool.ntp.org", "2.pool.ntp.org"
    };
    /** Short names for HOSTS, in the same order. */
    static final String[] NAMES = {"cloudflare", "0.pool", "1.pool", "2.pool"};
    private static final int BURST = 4;

    private final BiConsumer<TimeEstimate, TimeEstimate[]> sink;
    private final Thread thread = new Thread(this, "ntp");

    /** The sink gets the selected estimate and each server's best, null if it has not replied. */
    NtpSource(BiConsumer<TimeEstimate, TimeEstimate[]> sink) { this.sink = sink; }

    void start() { thread.start(); }
    void stop() { thread.interrupt(); }

    @Override public void run() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                boolean ok = poll();
                Thread.sleep(ok ? 300_000 : 30_000);
            }
        } catch (InterruptedException e) {
            // stopped
        }
    }

    private boolean poll() throws InterruptedException {
        InetAddress[] addresses = new InetAddress[HOSTS.length];
        TimeEstimate[] best = new TimeEstimate[HOSTS.length];
        boolean ok = false;
        for (int round = 0; round < BURST; round++) {
            if (round > 0) Thread.sleep(2_000);
            for (int i = 0; i < HOSTS.length; i++) {
                if (Thread.interrupted()) throw new InterruptedException();
                try {
                    if (addresses[i] == null) addresses[i] = InetAddress.getByName(HOSTS[i]);
                    TimeEstimate e = Ntp.query(addresses[i], 123, 1_000,
                            SystemClock::elapsedRealtimeNanos);
                    best[i] = TimeEstimate.better(best[i], e, SystemClock.elapsedRealtimeNanos());
                } catch (IOException | RuntimeException e) {
                    // this server sits out the round
                }
            }
            List<TimeEstimate> got = new ArrayList<>();
            for (TimeEstimate e : best) if (e != null) got.add(e);
            TimeEstimate chosen = Ntp.select(got, SystemClock.elapsedRealtimeNanos());
            if (chosen != null) {
                sink.accept(chosen, best.clone());
                ok = true;
            }
        }
        return ok;
    }
}
