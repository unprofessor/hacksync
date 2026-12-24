package com.example.hacksync;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int GREY = 0xFFBDC1C6, AMBER = 0xFFFFB300;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TapMeter meter = new TapMeter();
    private volatile TimeEstimate ntp, gnss, best;
    private NtpSource ntpSource;
    private GnssSource gnssSource;
    private PipPlayer player;
    private boolean sound, checking;
    private ClockView clock;
    private TextView status, result;
    private Button soundButton, setTab, checkTab;
    private LinearLayout setPage, checkPage;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            showStatus();
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        useHighestRefreshRate();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout tabs = new LinearLayout(this);
        setTab = tab(tabs, "Set", false);
        checkTab = tab(tabs, "Check", true);
        root.addView(tabs);

        setPage = page(root);
        clock = new ClockView(this, () -> best);
        setPage.addView(clock, new LinearLayout.LayoutParams(-1, 0, 1f));
        status = label(setPage, 13);
        soundButton = new Button(this);
        soundButton.setOnClickListener(v -> { sound = !sound; updateSound(); });
        setPage.addView(soundButton);

        checkPage = page(root);
        result = label(checkPage, 16);

        Button tap = new Button(this);
        tap.setText("Tap as second hand hits 12");
        // Touch-down with the event's own timestamp, not the later click callback.
        tap.setOnTouchListener((v, event) -> {
            TimeEstimate e = best;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && e != null) {
                long elapsed = event.getEventTime() * 1_000_000L
                        + SystemClock.elapsedRealtimeNanos() - System.nanoTime();
                meter.tap(e.utcAt(elapsed));
                tap.setText("Tap at any 5-second marker");
                showResult();
            }
            return false;
        });
        // Fills the page so it can be hit without looking away from the watch.
        checkPage.addView(tap, new LinearLayout.LayoutParams(-1, 0, 1f));
        Button reset = new Button(this);
        reset.setText("Reset taps");
        reset.setOnClickListener(v -> {
            meter.reset();
            tap.setText("Tap as second hand hits 12");
            showResult();
        });
        checkPage.addView(reset);
        setContentView(root);
        showResult();

        if (!hasLocation()) {
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        ntpSource = new NtpSource(e -> handler.post(() -> { 
            ntp = TimeEstimate.better(ntp, e, SystemClock.elapsedRealtimeNanos());
            choose();
        }));
        ntpSource.start();
        if (hasLocation()) {
            gnssSource = new GnssSource(getSystemService(LocationManager.class), e -> {
                gnss = TimeEstimate.better(gnss, e, SystemClock.elapsedRealtimeNanos());
                choose();
            });
            gnssSource.start();
        }
        selectTab(checking);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        clock.stop();
        ntpSource.stop();
        if (gnssSource != null) { gnssSource.stop(); gnssSource = null; }
        if (player != null) { player.stop(); player = null; }
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void choose() {
        best = TimeEstimate.choose(ntp, gnss, SystemClock.elapsedRealtimeNanos());
        showResult();
    }

    /** The Check tab shows and plays nothing that keeps time, since that biases taps. */
    private void selectTab(boolean checking) {
        this.checking = checking;
        setPage.setVisibility(checking ? View.GONE : View.VISIBLE);
        checkPage.setVisibility(checking ? View.VISIBLE : View.GONE);
        setTab.setTextColor(checking ? GREY : AMBER);
        checkTab.setTextColor(checking ? AMBER : GREY);
        setTab.setSelected(!checking);
        checkTab.setSelected(checking);
        if (checking) clock.stop(); else clock.start();
        updateSound();
    }

    private void updateSound() {
        if (player != null) { player.stop(); player = null; }
        if (sound && !checking) { player = new PipPlayer(() -> best); player.start(); }
        soundButton.setText(sound ? "Sound: on" : "Sound: off");
    }

    private void showStatus() {
        long now = SystemClock.elapsedRealtimeNanos();
        TimeEstimate b = best;
        StringBuilder s = new StringBuilder();
        s.append(b == null ? "No source yet" : "Using " + b.source);
        s.append("\nNTP ").append(describe(ntp, now)).append("   GNSS ").append(describe(gnss, now));
        TimeEstimate n = ntp, g = gnss;
        if (n != null && g != null) {
            s.append(String.format(Locale.ROOT, "\nGNSS \u2212 NTP: %+.1f ms",
                    (g.utcAt(now) - n.utcAt(now)) / 1e6));
        }
        if (b != null) {
            double phone = System.currentTimeMillis()
                    - b.utcAt(SystemClock.elapsedRealtimeNanos()) / 1e6;
            s.append(String.format(Locale.ROOT, "\nPhone clock: %+.0f ms", phone));
        }
        status.setText(s);
    }

    private static String describe(TimeEstimate e, long now) {
        return e == null ? "\u2014" : String.format(Locale.ROOT, "\u00b1%.1f ms", e.errAt(now) / 1e6);
    }

    private void showResult() {
        if (best == null) {
            result.setText("Waiting for a time source");
        } else if (meter.count() == 0) {
            result.setText("Check a watch: tap below");
        } else if (meter.count() == 1) {
            result.setText(String.format(Locale.ROOT, "Watch %+.2f s, keep tapping", meter.offset()));
        } else {
            result.setText(String.format(Locale.ROOT, "Watch %+.3f s \u00b1 %.3f (%d taps)",
                    meter.offset(), meter.standardError(), meter.count()));
        }
    }

    private boolean hasLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void useHighestRefreshRate() {
        float max = 0;
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes()) {
            max = Math.max(max, m.getRefreshRate());
        }
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.preferredRefreshRate = max;
        getWindow().setAttributes(p);
    }

    private Button tab(LinearLayout tabs, String name, boolean checking) {
        Button b = new Button(this);
        b.setText(name);
        b.setOnClickListener(v -> selectTab(checking));
        tabs.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        return b;
    }

    private LinearLayout page(LinearLayout root) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        root.addView(p, new LinearLayout.LayoutParams(-1, 0, 1f));
        return p;
    }

    private TextView label(LinearLayout root, int sp) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(GREY);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(4), dp(8), dp(4));
        root.addView(t);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
