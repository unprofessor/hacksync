package com.columnzero.hacksync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.location.GnssStatus;
import android.os.Build;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * The dial. For setting, it draws the time at which each frame will actually be
 * visible. For checking, it holds still and shows the watch error measured so far.
 */
final class ClockView extends View {
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFF9AA0A6, AMBER = 0xFFFFB300,
            GRID = 0xFF2A3238, TRACE = 0xFF5CE68A, FAULT = 0xFFFF6B5E;
    private static final long SECOND = 1_000_000_000L;
    private static final int MIN_DBHZ = 10, MAX_DBHZ = 50;
    private static final float NOTE = 6.4f; // width of a plot's right-hand notes, in text sizes
    // SBAS and the regional systems are left out: they add little to a fix.
    private static final int[] CONSTELLATIONS = {GnssStatus.CONSTELLATION_GPS,
            GnssStatus.CONSTELLATION_GALILEO, GnssStatus.CONSTELLATION_GLONASS,
            GnssStatus.CONSTELLATION_BEIDOU};
    private static final String[] CONSTELLATION_NAMES = {"GPS", "Galileo", "GLONASS", "BeiDou"};
    private static final int[] MS_PER_DIV = {1, 2, 5, 10, 20, 50, 100, 200, 500, 1000};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Supplier<TimeEstimate> time;
    private final Supplier<TimeEstimate[]> servers;
    private final Supplier<List<Satellite>> sky;
    private final TapMeter meter;
    private final DateTimeFormatter clock, minute;
    private final Choreographer choreographer = Choreographer.getInstance();
    private Object vsync; // Choreographer.VsyncCallback, API 33+
    private boolean running, checking;
    private String tapSource = "";
    private Boolean gnssPlot; // null until chosen: follow the source in use
    private float plotTop = Float.MAX_VALUE;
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

    ClockView(Context context, Supplier<TimeEstimate> time, Supplier<TimeEstimate[]> servers,
            Supplier<List<Satellite>> sky, TapMeter meter) {
        super(context);
        this.time = time;
        this.servers = servers;
        this.sky = sky;
        this.meter = meter;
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

    void setChecking(boolean checking) {
        this.checking = checking;
        invalidate();
    }

    /** Shows the error of the source that timed the last tap. Fixed until the next one. */
    void tapped(TimeEstimate used, long elapsed) {
        tapSource = String.format(Locale.ROOT, "%s \u00b1 %.1f ms", used.source,
                used.errAt(elapsed) / 1e6);
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (checking || event.getY() < plotTop) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    /** Swaps the plot. */
    @Override public boolean performClick() {
        super.performClick();
        TimeEstimate e = time.get();
        if (checking || e == null) return false;
        gnssPlot = !showsGnss(e);
        invalidate();
        return true;
    }

    private boolean showsGnss(TimeEstimate used) {
        return gnssPlot != null ? gnssPlot : isGnss(used);
    }

    private static boolean isGnss(TimeEstimate e) { return e.source.startsWith("GNSS"); }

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
        if (checking) {
            check(c, cx, cy, r, w, h, e != null);
            return;
        }
        if (e == null) {
            text(c, "Waiting for a time source", cx, h / 2, w * 0.05f, GREY);
            return;
        }
        long utc = e.utcAt(presentElapsed);
        ZonedDateTime now = Instant.ofEpochSecond(Math.floorDiv(utc, SECOND),
                Math.floorMod(utc, SECOND)).atZone(ZoneId.systemDefault());
        double s = now.getSecond() + now.getNano() / 1e9;

        dial(c, cx, cy, r, i -> String.valueOf(i == 0 ? 60 : i));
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

        plotTop = y + h * 0.12f;
        if (showsGnss(e)) {
            satellites(c, sky.get(), w * 0.04f, y + h * 0.13f, w * 0.96f, h * 0.99f);
        } else {
            comparison(c, e, servers.get(), w * 0.04f, y + h * 0.13f, w * 0.96f, h * 0.99f);
        }
    }

    private void dial(Canvas c, float cx, float cy, float r, IntFunction<String> numeral) {
        for (int i = 0; i < 60; i++) {
            boolean major = i % 5 == 0;
            paint.setColor(major ? WHITE : GREY);
            paint.setStrokeWidth(r * (major ? 0.012f : 0.006f));
            line(c, cx, cy, i * 6, r * (major ? 0.89f : 0.93f), r * 0.98f);
            if (major) {
                double a = Math.toRadians(i * 6);
                text(c, numeral.apply(i), cx + r * 0.79f * (float) Math.sin(a),
                        cy - r * 0.79f * (float) Math.cos(a) + r * 0.03f, r * 0.085f, GREY);
            }
        }
        paint.setColor(GREY);
        paint.setStrokeWidth(r * 0.006f);
        paint.setStyle(Paint.Style.STROKE);
        c.drawCircle(cx, cy, r * 0.98f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Watch error on a scale of -30 to +30 s, zero at the top, with its standard error. */
    private void check(Canvas c, float cx, float cy, float r, float w, float h, boolean ready) {
        dial(c, cx, cy, r, i -> i == 0 ? "0" : i == 30 ? "\u00b130"
                : i < 30 ? "+" + i : "\u2212" + (60 - i));
        int n = meter.count();
        double offset = meter.offset(), err = meter.standardError();
        if (n > 1) {
            float at = r * 0.935f, sweep = (float) (err * 6);
            paint.setColor(AMBER);
            paint.setStrokeWidth(r * 0.09f);
            paint.setStyle(Paint.Style.STROKE);
            c.drawArc(cx - at, cy - at, cx + at, cy + at,
                    (float) (offset * 6) - 90 - sweep, 2 * sweep, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        if (n > 0) {
            paint.setColor(AMBER);
            paint.setStrokeWidth(r * 0.012f);
            line(c, cx, cy, offset * 6, r * 0.55f, r * 0.98f);
        }
        String value = n == 0 ? "\u2014"
                : String.format(Locale.ROOT, n == 1 ? "%+.2f" : "%+.3f", offset);
        text(c, value, cx, cy + r * 0.05f, r * 0.24f, n == 0 ? GREY : WHITE);
        text(c, n < 2 ? "seconds" : String.format(Locale.ROOT, "\u00b1 %.3f s", err),
                cx, cy + r * 0.24f, r * 0.11f, GREY);
        if (n > 0) text(c, tapSource, cx, cy + r * 0.4f, r * 0.085f, GREY);
        String caption = !ready ? "Waiting for a time source"
                : n == 0 ? "+ is fast, \u2212 is slow"
                : (offset < 0 ? "Slow, " : "Fast, ") + n + (n == 1 ? " tap, keep tapping" : " taps");
        text(c, caption, cx, cy + r + h * 0.06f, w * 0.045f, n == 0 ? GREY : AMBER);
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

        header(c, false, "offset from " + (isGnss(used) ? "GNSS" : "used"), perDiv + " ms/div", left, top, right);
        top += size * 1.6f;

        float x0 = left + size * 7, x1 = right - size * NOTE, mid = (x0 + x1) / 2;
        grid(c, x0, top, x1, bottom);
        paint.setColor(GREY);
        c.drawLine(mid, top, mid, bottom, paint);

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

    /** Each satellite's signal strength, a row per constellation. Green ones are in the fix. */
    private void satellites(Canvas c, List<Satellite> all,
            float left, float top, float right, float bottom) {
        float size = getWidth() * 0.03f;
        header(c, true, "signal per satellite", MIN_DBHZ + "\u2013" + MAX_DBHZ + " dB-Hz",
                left, top, right);
        top += size * 1.6f;
        float x0 = left + size * 7, x1 = right - size * NOTE;
        grid(c, x0, top, x1, bottom);

        float row = (bottom - top) / CONSTELLATIONS.length, dot = getWidth() * 0.008f;
        float perDb = (x1 - x0) / (MAX_DBHZ - MIN_DBHZ);
        for (int i = 0; i < CONSTELLATIONS.length; i++) {
            List<Satellite> sats = Satellite.in(all, CONSTELLATIONS[i]);
            float y = top + row * (i + 0.5f), min = x1, max = x0;
            int used = 0;
            for (Satellite s : sats) {
                float x = clamp(x0 + (s.dbHz - MIN_DBHZ) * perDb, x0, x1);
                min = Math.min(min, x);
                max = Math.max(max, x);
                if (s.used) used++;
            }
            int color = sats.isEmpty() ? GREY : used == 0 ? WHITE : TRACE;
            paint.setTextAlign(Paint.Align.LEFT);
            text(c, CONSTELLATION_NAMES[i], left, y + size * 0.35f, size, color);
            paint.setTextAlign(Paint.Align.RIGHT);
            text(c, sats.isEmpty() ? "none" : used + "/" + sats.size() + " used",
                    right, y + size * 0.35f, size, color);
            if (sats.isEmpty()) continue;
            paint.setColor(GREY);
            paint.setStrokeWidth(2);
            c.drawLine(min, y, max, y, paint);
            for (Satellite s : sats) {
                paint.setColor(s.used ? TRACE : WHITE);
                c.drawCircle(clamp(x0 + (s.dbHz - MIN_DBHZ) * perDb, x0, x1), y, dot, paint);
            }
        }
    }

    /** Names both plots, the one shown in green, so it is clear there is another to tap for. */
    private void header(Canvas c, boolean gnss, String title, String scale,
            float left, float top, float right) {
        float size = getWidth() * 0.03f;
        paint.setTextAlign(Paint.Align.LEFT);
        text(c, "NTP", left, top + size, size, gnss ? GREY : TRACE);
        text(c, "GNSS", left + size * 2.6f, top + size, size, gnss ? TRACE : GREY);
        text(c, title, left + size * 7, top + size, size, WHITE);
        paint.setTextAlign(Paint.Align.RIGHT);
        text(c, scale, right, top + size, size, GREY);
    }

    private void grid(Canvas c, float left, float top, float right, float bottom) {
        paint.setColor(GRID);
        paint.setStrokeWidth(2);
        for (int i = 0; i <= 8; i++) {
            float x = left + (right - left) * i / 8;
            c.drawLine(x, top, x, bottom, paint);
        }
        c.drawLine(left, top, right, top, paint);
        c.drawLine(left, bottom, right, bottom, paint);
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
