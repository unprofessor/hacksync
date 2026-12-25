package com.columnzero.hacksync;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.List;
import java.util.function.LongSupplier;

/** Minimal SNTP client, timestamped with a monotonic clock. */
final class Ntp {
    private static final long UNIX_MINUS_NTP = 2_208_988_800L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ntp() {}

    static TimeEstimate query(InetAddress host, int port, int timeoutMs, LongSupplier clock)
            throws IOException {
        byte[] req = new byte[48];
        req[0] = 0x23; // version 4, client
        // A random transmit timestamp doubles as a nonce and hides our clock.
        long nonce = RANDOM.nextLong();
        ByteBuffer.wrap(req).putLong(40, nonce);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(timeoutMs);
            socket.connect(host, port);
            DatagramPacket reply = new DatagramPacket(new byte[48], 48);
            long t1 = clock.getAsLong();
            socket.send(new DatagramPacket(req, 48));
            socket.receive(reply);
            long t4 = clock.getAsLong();
            if (reply.getLength() < 48) throw new IOException("short reply");
            return parse(reply.getData(), nonce, t1, t4);
        }
    }

    static TimeEstimate parse(byte[] data, long nonce, long t1, long t4) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(data);
        int leap = (b.get(0) >> 6) & 3, mode = b.get(0) & 7, stratum = b.get(1) & 0xff;
        if (mode != 4 || leap == 3 || stratum == 0 || stratum > 15) {
            throw new IOException("server not usable");
        }
        if (b.getLong(24) != nonce) throw new IOException("reply does not match request");
        long t2 = toUnixNanos(b.getLong(32)), t3 = toUnixNanos(b.getLong(40));
        long delay = (t4 - t1) - (t3 - t2);
        if (t3 < t2 || delay < 0) throw new IOException("inconsistent timestamps");
        long rootDelay = shortToNanos(b.getInt(4)), rootDispersion = shortToNanos(b.getInt(8));
        // Path asymmetry can hide at most half the round trip.
        long err = delay / 2 + rootDelay / 2 + rootDispersion;
        return new TimeEstimate(t2 + (t3 - t2) / 2, t1 + (t4 - t1) / 2, err, "NTP");
    }

    static long toUnixNanos(long ntp) {
        long seconds = ntp >>> 32;
        if (seconds < 0x8000_0000L) seconds += 1L << 32; // era 1, from 2036
        long fraction = ((ntp & 0xffff_ffffL) * 1_000_000_000L) >>> 32;
        return (seconds - UNIX_MINUS_NTP) * 1_000_000_000L + fraction;
    }

    private static long shortToNanos(int v) {
        return ((v & 0xffff_ffffL) * 1_000_000_000L) >>> 16;
    }

    /**
     * Marzullo-style selection: find the instant most servers' error intervals
     * agree on, then return the tightest estimate containing it. Null if there
     * is no majority.
     */
    static TimeEstimate select(List<TimeEstimate> estimates, long now) {
        TimeEstimate best = null;
        int bestVotes = 0;
        for (TimeEstimate edge : estimates) {
            long point = edge.utcAt(now) - edge.errAt(now);
            int votes = 0;
            TimeEstimate tightest = null;
            for (TimeEstimate e : estimates) {
                if (Math.abs(e.utcAt(now) - point) <= e.errAt(now)) {
                    votes++;
                    tightest = TimeEstimate.better(tightest, e, now);
                }
            }
            if (votes > bestVotes || (votes == bestVotes && tightest != null
                    && tightest.errAt(now) < best.errAt(now))) {
                bestVotes = votes;
                best = tightest;
            }
        }
        return bestVotes * 2 > estimates.size() ? best : null;
    }
}
