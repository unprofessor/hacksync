package com.columnzero.hacksync;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.SystemClock;

import java.util.function.Supplier;

/**
 * Streams continuously and uses AudioTrack's presentation timestamps to work
 * out when each frame will be heard, which cancels output latency.
 */
final class PipPlayer implements Runnable {
    private static final int RATE = 48_000, BLOCK = 480;

    private final Supplier<TimeEstimate> time;
    private final Thread thread = new Thread(this, "pips");
    private volatile boolean running = true;

    PipPlayer(Supplier<TimeEstimate> time) { this.time = time; }

    void start() { thread.start(); }
    void stop() { running = false; }

    @Override public void run() {
        int minBytes = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(minBytes, BLOCK * 2) * 2)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        try {
            track.play();
            AudioTimestamp stamp = new AudioTimestamp();
            short[] block = new short[BLOCK];
            long written = 0;
            long utcOfFrameZero = 0;
            boolean mapped = false;
            while (running) {
                long blockUtc = utcOfFrameZero + framesToNanos(written);
                // Remap only in the silent part of a second, never mid-tone.
                if (!mapped || Math.floorMod(blockUtc, 1_000_000_000L) > 600_000_000L) {
                    TimeEstimate e = time.get();
                    if (e != null && track.getTimestamp(stamp)) {
                        long elapsed = stamp.nanoTime
                                + SystemClock.elapsedRealtimeNanos() - System.nanoTime();
                        utcOfFrameZero = e.utcAt(elapsed) - framesToNanos(stamp.framePosition);
                        mapped = true;
                    }
                }
                for (int i = 0; i < BLOCK; i++) {
                    block[i] = mapped ? (short) (32767
                            * Pips.sample(utcOfFrameZero + framesToNanos(written + i))) : 0;
                }
                int n = track.write(block, 0, BLOCK);
                if (n < 0) break;
                written += n;
            }
        } finally {
            track.release();
        }
    }

    private static long framesToNanos(long frames) {
        return frames * 1_000_000_000L / RATE;
    }
}
