package com.columnzero.hacksync;

import static org.junit.Assert.*;

import org.junit.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class TimingTest {
    private static final long S = 1_000_000_000L, MS = 1_000_000L;

    private static long toNtp(long unixNanos) {
        long sec = Math.floorDiv(unixNanos, S) + 2_208_988_800L;
        return (sec << 32) | ((Math.floorMod(unixNanos, S) << 32) / S);
    }

    private static byte[] reply(long nonce, long t2, long t3) {
        ByteBuffer b = ByteBuffer.allocate(48);
        b.put(0, (byte) 0x24).put(1, (byte) 1);
        b.putLong(24, nonce).putLong(32, toNtp(t2)).putLong(40, toNtp(t3));
        return b.array();
    }

    @Test public void ntpEras() {
        for (String s : new String[] {"2026-12-24T15:26:00.5Z", "2036-02-07T06:28:20Z"}) {
            long t = Instant.parse(s).toEpochMilli() * MS;
            assertEquals(t, Ntp.toUnixNanos(toNtp(t)), 2);
        }
    }

    @Test public void ntpMidpointAndBound() throws Exception {
        long utc = Instant.parse("2026-12-24T15:26:00Z").toEpochMilli() * MS;
        // sent at 100 ms; 30 ms out, 2 ms processing, 10 ms back
        TimeEstimate e = Ntp.parse(reply(7, utc + 30 * MS, utc + 32 * MS), 7, 100 * MS, 142 * MS);
        long error = e.utcAt(100 * MS) - utc;
        assertEquals(10 * MS, error, 10);
        assertEquals(20 * MS, e.errNanos, 10);
        assertTrue(Math.abs(error) <= e.errNanos);
    }

    @Test(expected = java.io.IOException.class) public void ntpRejectsWrongNonce() throws Exception {
        Ntp.parse(reply(7, S, S), 8, 0, MS);
    }

    @Test public void ntpOverRealSocket() throws Exception {
        long shift = 1_800_000_000L * S;
        try (DatagramSocket server = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            Thread t = new Thread(() -> {
                try {
                    DatagramPacket p = new DatagramPacket(new byte[48], 48);
                    server.receive(p);
                    long now = System.nanoTime() + shift;
                    byte[] r = reply(ByteBuffer.wrap(p.getData()).getLong(40), now, now);
                    server.send(new DatagramPacket(r, 48, p.getSocketAddress()));
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            t.start();
            TimeEstimate e = Ntp.query(InetAddress.getLoopbackAddress(), server.getLocalPort(),
                    2000, System::nanoTime);
            assertTrue(Math.abs(e.utcAt(0) - shift) <= e.errNanos + 10);
        }
    }

    @Test public void selectionDropsFalseticker() {
        TimeEstimate a = new TimeEstimate(1000 * MS, 0, 20 * MS, "a");
        TimeEstimate b = new TimeEstimate(1005 * MS, 0, 10 * MS, "b");
        TimeEstimate liar = new TimeEstimate(9000 * MS, 0, MS, "liar");
        assertSame(b, Ntp.select(Arrays.asList(a, liar, b), 0));
        assertNull(Ntp.select(Arrays.asList(a, liar), 0));
        assertNull(Ntp.select(Arrays.asList(), 0));
    }

    @Test public void gpsEpochAndLeapSeconds() {
        // GPS week 2400, second 0 is 2026-01-04T00:00:00 GPS time.
        long gps = 2400L * 604_800 * S;
        long want = Instant.parse("2026-01-03T23:59:42Z").getEpochSecond() * S;
        assertEquals(want, GpsTime.toUnixNanos(5 * S, 5 * S - gps, 0.0, 18));
    }

    @Test public void satelliteSignalsMerge() {
        List<Satellite> list = new ArrayList<>();
        Satellite.add(list, new Satellite(1, 5, 41, false)); // L1
        Satellite.add(list, new Satellite(6, 5, 30, false)); // same number, other constellation
        Satellite.add(list, new Satellite(1, 5, 36, true));  // L5
        Satellite.add(list, new Satellite(1, 9, 0, false));  // not received
        assertEquals(2, list.size());
        Satellite s = Satellite.in(list, 1).get(0);
        assertEquals(41, s.dbHz, 0);
        assertTrue(s.used);
    }

    @Test public void estimateAges() {
        TimeEstimate old = new TimeEstimate(0, 0, MS, "old");
        assertEquals(MS + 3 * MS, old.errAt(100 * S));
        TimeEstimate fresh = new TimeEstimate(100 * S, 100 * S, 2 * MS, "fresh");
        assertSame(fresh, TimeEstimate.better(old, fresh, 100 * S));
        assertSame(old, TimeEstimate.better(old, fresh, S));
    }

    @Test public void contradictoryGnssIsIgnored() {
        TimeEstimate ntp = new TimeEstimate(0, 0, 10 * MS, "NTP");
        TimeEstimate good = new TimeEstimate(5 * MS, 0, MS, "GNSS");
        TimeEstimate bad = new TimeEstimate(S, 0, MS, "GNSS");
        assertSame(good, TimeEstimate.choose(ntp, good, 0));
        assertSame(ntp, TimeEstimate.choose(ntp, bad, 0));
        assertSame(bad, TimeEstimate.choose(null, bad, 0));
    }

    @Test public void pipsStartOnTheSecond() {
        long minute = 1_800_000_000L * S;
        assertEquals(0, Pips.sample(minute - 1), 0);
        assertTrue(Math.abs(Pips.sample(minute + 2_250_000)) > 0.6);
        assertTrue(Math.abs(Pips.sample(minute + 400_250_000)) > 0.6);
        assertEquals(0, Pips.sample(minute + 500 * MS), 0);
        assertEquals(0, Pips.sample(minute + 55 * S + 100 * MS), 0);
        assertEquals(0, Pips.sample(minute + 30 * S + 10 * MS), 0);
    }

    @Test public void tapsAverageOutJitter() {
        Random random = new Random(1);
        for (double truth : new double[] {-12.3, -0.4, 0, 0.7, 29.0, 29.99, 30, -29.99}) {
            TapMeter m = new TapMeter();
            for (int i = 0; i < 25; i++) {
                double watch = 600 + 5 * i;
                m.tap((long) ((watch - truth + 0.04 * random.nextGaussian()) * 1e9));
            }
            assertEquals(0, Math.IEEEremainder(truth - m.offset(), 60), 0.03);
            assertTrue(Math.abs(m.offset()) <= 30);
            assertEquals(0.008, m.standardError(), 0.004);
        }
    }
}
