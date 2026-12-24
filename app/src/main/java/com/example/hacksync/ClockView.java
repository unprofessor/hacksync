package com.example.hacksync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.Choreographer;
import android.view.View;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Supplier;

/** Draws the time at which each frame will actually be visible. */
final class ClockView extends View {
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFF9AA0A6, AMBER = 0xFFFFB300;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Supplier<TimeEstimate> time;
    private final DateTimeFormatter clock, minute;
    private final Choreographer choreographer = Choreographer.getInstance();
    private Object vsync; // Choreographer.VsyncCallback, API 33+
    private boolean running;
    private long presentElapsed;

    private final Choreographer.FrameCallback legacy = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!running) return;
            // No presentation estimate before API 33: assume two frames of pipeline.
            float hz = getDisplay() == null ? 60f : getDisplay().getRefreshRate();
            frame(frameTimeNanos + (long) (2e9 / hz));
            choreographer.postFrameCallback(this);
        }
    };

    ClockView(Context context, Supplier<TimeEstimate> time) {
        super(context);
        this.time = time;
        boolean h24 = DateFormat.is24HourFormat(context);
        clock = DateTimeFormatter.ofPattern(h24 ? "HH:mm:ss" : "h:mm:ss", Locale.ROOT);
        minute = DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm", Locale.ROOT);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void start() {
        if (running) return;
        running = true;
        if (Build.VERSION.SDK_INT >= 33) {
            if (vsync == null) vsync = new Timeline(this);
            ((Timeline) vsync).post();
        } else {
            choreographer.postFrameCallback(legacy);
        }
    }

    void stop() { running = false; }

    private void frame(long presentMonotonic) {
        presentElapsed = presentMonotonic + SystemClock.elapsedRealtimeNanos() - System.nanoTime();
        invalidate();
    }

    @android.annotation.TargetApi(33)
    private static final class Timeline implements Choreographer.VsyncCallback {
        private final ClockView view;
        Timeline(ClockView view) { this.view = view; }
        void post() { view.choreographer.postVsyncCallback(this); }
        @Override public void onVsync(Choreographer.FrameData data) {
            if (!view.running) return;
            view.frame(data.getPreferredFrameTimeline().getExpectedPresentationTimeNanos());
            post();
        }
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), cx = w / 2;
        float r = Math.min(w * 0.44f, h * 0.31f), cy = r + h * 0.02f;
        TimeEstimate e = time.get();
        if (e == null) {
            text(c, "Waiting for a time source", cx, h / 2, w * 0.05f, GREY);
            return;
        }
        long utc = e.utcAt(presentElapsed);
        ZonedDateTime now = Instant.ofEpochSecond(Math.floorDiv(utc, 1_000_000_000L),
                Math.floorMod(utc, 1_000_000_000L)).atZone(ZoneId.systemDefault());
        double s = now.getSecond() + now.getNano() / 1e9;

        for (int i = 0; i < 60; i++) {
            boolean major = i % 5 == 0;
            paint.setColor(major ? WHITE : GREY);
            paint.setStrokeWidth(r * (major ? 0.025f : 0.01f));
            line(c, cx, cy, i * 6, r * (major ? 0.86f : 0.92f), r * 0.98f);
        }
        paint.setColor(AMBER);
        paint.setStrokeWidth(r * 0.02f);
        line(c, cx, cy, s * 6, r * 0.55f, r * 0.97f);

        int left = 60 - now.getSecond();
        text(c, String.valueOf(left), cx, cy + r * 0.16f, r * 0.5f, left <= 5 ? AMBER : WHITE);

        float y = cy + r + h * 0.11f;
        text(c, clock.format(now), cx, y, w * 0.17f, WHITE);
        text(c, "Set hands to " + minute.format(now.plusMinutes(1)),
                cx, y + h * 0.06f, w * 0.055f, AMBER);
        text(c, "Release as the sweep reaches 12", cx, y + h * 0.105f, w * 0.045f, GREY);
    }

    private void line(Canvas c, float cx, float cy, double degrees, float from, float to) {
        double a = Math.toRadians(degrees);
        float x = (float) Math.sin(a), y = (float) -Math.cos(a);
        c.drawLine(cx + x * from, cy + y * from, cx + x * to, cy + y * to, paint);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color) {
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setFontFeatureSettings("tnum");
        c.drawText(s, x, y, paint);
    }
}
