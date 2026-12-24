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
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFF9AA0A6, AMBER = 0xFFFFB300,
            GRID = 0xFF2A3238, TRACE = 0xFF5CE68A, FAULT = 0xFFFF6B5E;
    private static final long SECOND = 1_000_000_000L;
    private static final int PLOT_SECONDS = 5;
    private static final long PULSE = 100_000_000L;
    private static final int[] MS_PER_DIV = {1, 2, 5, 10, 20, 50, 100, 200, 500, 1000};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Supplier<TimeEstimate> time;
    private final Supplier<TimeEstimate[]> servers;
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

    ClockView(Context context, Supplier<TimeEstimate> time, Supplier<TimeEstimate[]> servers) {
        super(context);
        this.time = time;
        this.servers = servers;
        boolean h24 = DateFormat.is24HourFormat(context);
        clock = DateTimeFormatter.ofPattern(h24 ? "HH:mm:ss" : "h:mm:ss", Locale.ROOT);
        minute = DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm", Locale.ROOT);
        paint.setTypeface(Typeface.MONOSPACE);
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
        paint.setTextAlign(Paint.Align.CENTER);
        float w = getWidth(), h = getHeight(), cx = w / 2;
        float r = Math.min(w * 0.44f, h * 0.28f), cy = r + h * 0.02f;
        TimeEstimate e = time.get();
        if (e == null) {
            text(c, "Waiting for a time source", cx, h / 2, w * 0.05f, GREY);
            return;
        }
        long utc = e.utcAt(presentElapsed);
        ZonedDateTime now = Instant.ofEpochSecond(Math.floorDiv(utc, SECOND),
                Math.floorMod(utc, SECOND)).atZone(ZoneId.systemDefault());
        double s = now.getSecond() + now.getNano() / 1e9;

        for (int i = 0; i < 60; i++) {
            boolean major = i % 5 == 0;
            paint.setColor(major ? WHITE : GREY);
            paint.setStrokeWidth(r * (major ? 0.012f : 0.006f));
            line(c, cx, cy, i * 6, r * (major ? 0.89f : 0.93f), r * 0.98f);
            if (major) {
                double a = Math.toRadians(i * 6);
                text(c, String.valueOf(i == 0 ? 60 : i), cx + r * 0.79f * (float) Math.sin(a),
                        cy - r * 0.79f * (float) Math.cos(a) + r * 0.03f, r * 0.085f, GREY);
            }
        }
        paint.setColor(GREY);
        paint.setStrokeWidth(r * 0.006f);
        paint.setStyle(Paint.Style.STROKE);
        c.drawCircle(cx, cy, r * 0.98f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(AMBER);
        paint.setStrokeWidth(r * 0.012f);
        line(c, cx, cy, s * 6, r * 0.55f, r * 0.97f);

        int left = 60 - now.getSecond();
        text(c, String.valueOf(left), cx, cy + r * 0.16f, r * 0.5f, left <= 5 ? AMBER : WHITE);

        float y = cy + r + h * 0.11f;
        text(c, clock.format(now), cx, y, Math.min(w * 0.17f, h * 0.108f), WHITE);
        text(c, "Set hands to " + minute.format(now.plusMinutes(1)),
                cx, y + h * 0.06f, w * 0.055f, AMBER);
        text(c, "Release as the sweep reaches 12", cx, y + h * 0.105f, w * 0.04f, GREY);

        if (e.source.startsWith("GNSS")) {
            pps(c, utc, e.source, w * 0.04f, y + h * 0.13f, w * 0.96f, h * 0.99f);
        } else {
            comparison(c, e, servers.get(), w * 0.04f, y + h * 0.13f, w * 0.96f, h * 0.99f);
        }
    }

    /** Each NTP server's offset from the estimate in use, with its error bound as a bar. */
    private void comparison(Canvas c, TimeEstimate used, TimeEstimate[] samples,
            float left, float top, float right, float bottom) {
        float size = getWidth() * 0.03f;
        // Scale to the servers that agree; one that does not may run off the plot.
        double reach = 0;
        for (TimeEstimate s : samples) {
            if (s != null && agrees(s, used)) {
                reach = Math.max(reach, Math.abs(offset(s, used)) + s.errAt(presentElapsed));
            }
        }
        int perDiv = MS_PER_DIV[0];
        for (int ms : MS_PER_DIV) {
            perDiv = ms;
            if (reach <= 4e6 * ms) break;
        }

        paint.setTextAlign(Paint.Align.LEFT);
        text(c, "NTP  offset from used", left, top + size, size, TRACE);
        paint.setTextAlign(Paint.Align.RIGHT);
        text(c, perDiv + " ms/div", right, top + size, size, GREY);
        top += size * 1.6f;

        float x0 = left + size * 7, x1 = right - size * 5.5f, mid = (x0 + x1) / 2;
        paint.setStrokeWidth(2);
        for (int i = 0; i <= 8; i++) {
            float x = x0 + (x1 - x0) * i / 8;
            paint.setColor(i == 4 ? GREY : GRID);
            c.drawLine(x, top, x, bottom, paint);
        }
        paint.setColor(GRID);
        c.drawLine(x0, top, x1, top, paint);
        c.drawLine(x0, bottom, x1, bottom, paint);

        float row = (bottom - top) / samples.length, cap = row * 0.2f;
        double perNano = (x1 - x0) / (8e6 * perDiv);
        for (int i = 0; i < samples.length; i++) {
            TimeEstimate s = samples[i];
            float y = top + row * (i + 0.5f);
            int color = s == null ? GREY : s == used ? TRACE : agrees(s, used) ? WHITE : FAULT;
            String note = s == null ? "no reply" : s == used ? "used" : agrees(s, used) ? "" : "off";
            paint.setTextAlign(Paint.Align.LEFT);
            text(c, NtpSource.NAMES[i], left, y + size * 0.35f, size, color);
            paint.setTextAlign(Paint.Align.RIGHT);
            text(c, note, right, y + size * 0.35f, size, color);
            if (s == null) continue;
            double x = mid + offset(s, used) * perNano, err = s.errAt(presentElapsed) * perNano;
            float a = clamp(x - err, x0, x1), b = clamp(x + err, x0, x1);
            paint.setStrokeWidth(getWidth() * 0.004f);
            c.drawLine(a, y, b, y, paint);
            c.drawLine(a, y - cap, a, y + cap, paint);
            c.drawLine(b, y - cap, b, y + cap, paint);
            c.drawCircle(clamp(x, x0, x1), y, getWidth() * 0.008f, paint);
        }
    }

    private long offset(TimeEstimate s, TimeEstimate used) {
        return s.utcAt(presentElapsed) - used.utcAt(presentElapsed);
    }

    private boolean agrees(TimeEstimate s, TimeEstimate used) {
        return Math.abs(offset(s, used)) <= s.errAt(presentElapsed) + used.errAt(presentElapsed);
    }

    private static float clamp(double x, float min, float max) {
        return (float) Math.max(min, Math.min(max, x));
    }

    /** A 1 PPS signal drawn from the time estimate, like a scope in roll mode: now is at the right. */
    private void pps(Canvas c, long utc, String source, float left, float top, float right, float bottom) {
        float size = getWidth() * 0.03f;
        paint.setTextAlign(Paint.Align.LEFT);
        text(c, "1 PPS  " + source, left, top + size, size, TRACE);
        paint.setTextAlign(Paint.Align.RIGHT);
        text(c, "1 s/div", right, top + size, size, GREY);
        top += size * 1.6f;

        paint.setColor(GRID);
        paint.setStrokeWidth(2);
        for (int i = 0; i <= PLOT_SECONDS; i++) {
            float x = left + (right - left) * i / PLOT_SECONDS;
            c.drawLine(x, top, x, bottom, paint);
        }
        for (int i = 0; i <= 4; i++) {
            float y = top + (bottom - top) * i / 4;
            c.drawLine(left, y, right, y, paint);
        }

        float high = top + (bottom - top) / 4, low = bottom - (bottom - top) / 4;
        float perNano = (right - left) / (PLOT_SECONDS * SECOND);
        paint.setColor(TRACE);
        paint.setStrokeWidth(getWidth() * 0.004f);
        long second = Math.floorDiv(utc, SECOND) * SECOND;
        for (int i = 0; i <= PLOT_SECONDS; i++) {
            float rise = right - (utc - second + i * SECOND) * perNano;
            float fall = Math.min(right, rise + PULSE * perNano);
            float next = Math.min(right, rise + SECOND * perNano);
            if (rise >= left) c.drawLine(rise, low, rise, high, paint);
            if (fall > left) c.drawLine(Math.max(left, rise), high, fall, high, paint);
            if (fall > left && fall < right) c.drawLine(fall, high, fall, low, paint);
            if (next > left) c.drawLine(Math.max(left, fall), low, next, low, paint);
        }
    }

    private void line(Canvas c, float cx, float cy, double degrees, float from, float to) {
        double a = Math.toRadians(degrees);
        float x = (float) Math.sin(a), y = (float) -Math.cos(a);
        c.drawLine(cx + x * from, cy + y * from, cx + x * to, cy + y * to, paint);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color) {
        paint.setColor(color);
        paint.setTextSize(size);
        c.drawText(s, x, y, paint);
    }
}
