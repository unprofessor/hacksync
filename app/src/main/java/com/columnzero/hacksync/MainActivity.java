package com.columnzero.hacksync;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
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
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int GREY = 0xFFBDC1C6, AMBER = 0xFFFFB300, SURFACE = 0xFF263037;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TapMeter meter = new TapMeter();
    private volatile TimeEstimate ntp, gnss, best;
    // The replies behind ntp.
    private TimeEstimate[] servers = new TimeEstimate[NtpSource.NAMES.length];
    private List<Satellite> sky = new ArrayList<>();
    private NtpSource ntpSource;
    private GnssSource gnssSource;
    private PipPlayer player;
    private boolean sound, checking;
    private ClockView clock;
    private TextView status;
    private ImageButton soundButton;
    private Button setTab, checkTab;
    private LinearLayout checkKeys;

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

        clock = new ClockView(this, () -> best, () -> servers, () -> sky, meter);
        soundButton = new ImageButton(this);
        soundButton.setOnClickListener(v -> { sound = !sound; updateSound(); });

        // Both tabs share this layout, so the dial does not move between them.
        LinearLayout readout = new LinearLayout(this);
        readout.setOrientation(LinearLayout.VERTICAL);
        readout.addView(clock, new LinearLayout.LayoutParams(-1, 0, 1f));
        status = label(readout, 13);
        status.setLines(4);

        // The dial ends above 58% of the height; the Check keys take the rest.
        checkKeys = new LinearLayout(this);
        checkKeys.setOrientation(LinearLayout.VERTICAL);
        checkKeys.addView(new Space(this), new LinearLayout.LayoutParams(-1, 0, 58f));
        LinearLayout keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.VERTICAL);
        checkKeys.addView(keys, new LinearLayout.LayoutParams(-1, 0, 42f));

        FrameLayout page = new FrameLayout(this);
        page.addView(readout);
        page.addView(soundButton, new FrameLayout.LayoutParams(dp(56), dp(56),
                Gravity.TOP | Gravity.RIGHT));
        page.addView(checkKeys);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1f));

        Button tap = button();
        tap.setText("Tap as second hand hits 12");
        // Touch-down with the event's own timestamp, not the later click callback.
        tap.setOnTouchListener((v, event) -> {
            TimeEstimate e = best;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && e != null) {
                long elapsed = event.getEventTime() * 1_000_000L
                        + SystemClock.elapsedRealtimeNanos() - System.nanoTime();
                meter.tap(e.utcAt(elapsed));
                tap.setText("Tap at any 5-second marker");
                clock.tapped(e, elapsed);
            }
            return false;
        });
        keys.addView(tap, new LinearLayout.LayoutParams(-1, 0, 1f));
        Button reset = button();
        reset.setText("Reset taps");
        reset.setOnClickListener(v -> {
            meter.reset();
            tap.setText("Tap as second hand hits 12");
            clock.invalidate();
        });
        keys.addView(reset);
        setContentView(root);

        if (!hasLocation()) {
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        ntpSource = new NtpSource((e, replies) -> handler.post(() -> {
            ntp = TimeEstimate.better(ntp, e, SystemClock.elapsedRealtimeNanos());
            if (ntp == e) servers = replies;
            choose();
        }));
        ntpSource.start();
        if (hasLocation()) {
            gnssSource = new GnssSource(getSystemService(LocationManager.class), e -> {
                gnss = TimeEstimate.better(gnss, e, SystemClock.elapsedRealtimeNanos());
                choose();
            }, satellites -> sky = satellites);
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
        clock.invalidate();
    }

    /** The Check tab shows and plays nothing that keeps time, since that biases taps. */
    private void selectTab(boolean checking) {
        this.checking = checking;
        clock.setChecking(checking);
        status.setVisibility(checking ? View.INVISIBLE : View.VISIBLE);
        soundButton.setVisibility(checking ? View.GONE : View.VISIBLE);
        checkKeys.setVisibility(checking ? View.VISIBLE : View.GONE);
        style(setTab, !checking);
        style(checkTab, checking);
        setTab.setSelected(!checking);
        checkTab.setSelected(checking);
        if (checking) clock.stop(); else clock.start();
        updateSound();
    }

    private void updateSound() {
        if (player != null) { player.stop(); player = null; }
        if (sound && !checking) { player = new PipPlayer(() -> best); player.start(); }
        soundButton.setImageResource(sound ? R.drawable.ic_sound_on : R.drawable.ic_sound_off);
        soundButton.setImageTintList(ColorStateList.valueOf(sound ? Color.BLACK : Color.WHITE));
        soundButton.setBackground(background(sound));
        soundButton.setContentDescription(sound ? "Sound on" : "Sound off");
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
        Button b = button();
        b.setText(name);
        b.setOnClickListener(v -> selectTab(checking));
        tabs.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        return b;
    }

    private Button button() {
        Button b = new Button(this);
        b.setTypeface(Typeface.MONOSPACE);
        b.setAllCaps(false);
        style(b, false);
        return b;
    }

    private void style(Button b, boolean active) {
        b.setTextColor(active ? Color.BLACK : Color.WHITE);
        b.setBackground(background(active));
    }

    /** A filled key, amber when active, so controls stand apart from the plots and text. */
    private RippleDrawable background(boolean active) {
        GradientDrawable key = new GradientDrawable();
        key.setColor(active ? AMBER : SURFACE);
        key.setStroke(dp(1), active ? AMBER : GREY);
        key.setCornerRadius(dp(4));
        return new RippleDrawable(ColorStateList.valueOf(0x60FFFFFF),
                new InsetDrawable(key, dp(4)), null);
    }

    private TextView label(LinearLayout root, int sp) {
        TextView t = new TextView(this);
        t.setTypeface(Typeface.MONOSPACE);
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
