package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Home extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    /** Height, in dp, shared by the weather pill and the Options/Settings pills. */
    private static final int CHIP_H = 44;
    /** Header button icon size, in dp. */
    private static final int ICON = 22;
    /**
     * Header secondary text (date, weather): 88% white, up from 60%, so it stays readable over
     * bright skies in photo backgrounds. Checked against 4.5:1 contrast on the TV.
     */
    static final int SUBTEXT = 0xE0FFFFFF;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService colorIo = Executors.newSingleThreadExecutor();
    private final List<TextView> chips = new ArrayList<>();
    private Config cfg;
    private TvInputManager tv;
    private int applied = -1, appsGeneration;
    private boolean resumed, landed;
    private FrameLayout root;
    private ImageView wall;
    private View shade;
    private View tint;
    private TextView clock, date;
    private WeatherView weather;
    private TextView hint;
    private Notice notice;
    private LinearLayout head;
    /** The tile a launch transition is playing for; null when none is in flight. */
    private View launchedTile;
    /** True from the moment a launch transition starts until the matching return plays. */
    private boolean pendingReturn;
    private Ambient ambient;
    private Nature nature;
    /** Each app's signature colour (from its banner), keyed by item id; see {@link Vivid}. */
    private final java.util.Map<String, Integer> vivid = new java.util.HashMap<>();
    private Row apps, inputs;
    private Tile moving;
    private String wallKey;
    private String backgroundMode;
    private ValueAnimator colorAnimation;
    private int displayedColor, targetColor;
    private boolean tintWallpaper;

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Uri data = i.getData();
            loadApps(data == null ? null : data.getSchemeSpecificPart());
        }
    };

    private final BroadcastReceiver time = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            tick();
        }
    };

    private final TvInputManager.TvInputCallback inputWatch = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputStateChanged(String id, int state) {
            loadInputs();
        }

        @Override
        public void onInputAdded(String id) {
            loadInputs();
        }

        @Override
        public void onInputRemoved(String id) {
            loadInputs();
        }

        @Override
        public void onInputUpdated(String id) {
            loadInputs();
        }
    };

    private final class Row {
        final String kind;
        final TextView title;
        final HorizontalScrollView scroll;
        final LinearLayout strip;
        final Grid grid;
        List<Item> all = new ArrayList<>();

        Row(String kind, String name, LinearLayout parent) {
            this.kind = kind;
            int edge = dp(56), bleed = dp(14);
            title = Ui.text(Home.this, 12, Ui.FAINT, Ui.MEDIUM);
            title.setText(name.toUpperCase(Locale.ROOT));
            title.setLetterSpacing(0.14f);
            title.setPadding(edge, dp(20), edge, dp(2));
            strip = new LinearLayout(Home.this);
            strip.setClipChildren(false);
            strip.setClipToPadding(false);
            strip.setPadding(bleed, dp(12), bleed, dp(8));
            scroll = new HorizontalScrollView(Home.this) {
                /** Keeps the focused tile centered, except near either end of the row. */
                @Override
                protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) {
                    if (getChildCount() == 0) return 0;
                    int range = Math.max(0, getChildAt(0).getWidth() - (getWidth() - getPaddingLeft() - getPaddingRight()));
                    int target = Math.max(0, Math.min(range, r.centerX() - getWidth() / 2));
                    return target - getScrollX();
                }
            };
            scroll.setFocusable(false);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setClipChildren(false);
            scroll.setClipToPadding(false);
            scroll.setPadding(edge - bleed, 0, edge - bleed, 0);
            scroll.addView(strip, new FrameLayout.LayoutParams(WRAP, WRAP));
            grid = new Grid(Home.this);
            grid.setPadding(edge, dp(12), edge, dp(8));
            parent.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
            parent.addView(scroll, new LinearLayout.LayoutParams(MATCH, WRAP));
            parent.addView(grid, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        /** Whichever container currently holds the tiles, following Options › Layout. */
        ViewGroup tiles() {
            return "grid".equals(cfg.get(Config.LAYOUT)) ? grid : strip;
        }

        void setVisible(boolean on) {
            boolean gridMode = "grid".equals(cfg.get(Config.LAYOUT));
            // Row names only help when there are two rows to tell apart.
            boolean named = "on".equals(cfg.get(Config.INPUTS));
            title.setVisibility(on && named ? View.VISIBLE : View.GONE);
            scroll.setVisibility(on && !gridMode ? View.VISIBLE : View.GONE);
            grid.setVisibility(on && gridMode ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Future<List<Item>> catalog = io.submit(() -> Catalog.apps(this));
        cfg = Config.get(this);
        tv = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
        setContentView(build());

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
        Keeper.start(this);
        Remote.start(this);
        FocusSound.init(this);
        if (tv != null) tv.registerCallback(inputWatch, ui);
        firstApps(catalog);
        loadInputs();
    }

    /**
     * Waits for the app list and loads the art of the tiles that fit on screen, so the first
     * frame is complete. After a cold start that frame is what people see first: loading in the
     * background drew the Inputs row alone, focused HDMI 1 for ~0.3 s, then popped the apps and
     * their banners in.
     */
    private void firstApps(Future<List<Item>> catalog) {
        try {
            apps.all = catalog.get();
        } catch (ExecutionException e) {
            loadApps(null);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            loadApps(null);
            return;
        }
        int fit = getResources().getDisplayMetrics().widthPixels / (cardSize(0)[0] + dp(18)) + 1;
        for (Item it : Catalog.visible(cfg, Catalog.APPS, apps.all)) {
            if (fit-- <= 0) break;
            Catalog.art(getPackageManager(), it);
            it.artRequested = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        Guard.arrived(this);
        cfg.refresh();
        cfg.visited();
        if (cfg.version() != applied) apply();
        else background();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(time, f);
        tick();
        // Back from the screensaver (or anything that interrupted a settle): fade the dusk away.
        wake(700);
        armIdle();
        ui.postDelayed(checkDraw, 1500);
        Remote.home = notes;
        ui.postDelayed(publishApps, 3000);
        checkHealth();
        if (pendingReturn) playReturn();
    }

    /**
     * Three quick, local, no-network checks run once each time Home comes to the front: whether
     * Keeper just flagged a stretch of failed takeover attempts, whether the paired remote is
     * running low, and whether storage is getting tight. Each only shows if the notice isn't
     * already busy with something else, and battery/storage each have their own cooldown so a
     * condition that's still true doesn't re-notify every single time you come back to Home.
     */
    private void checkHealth() {
        if (notice == null || notice.isShowing()) return;

        java.io.File watchdog = new java.io.File(getExternalFilesDir(null), "watchdog.flag");
        if (watchdog.exists()) {
            watchdog.delete();
            notice.show(Icon.Kind.GEAR, "A Fire TV update may have changed the home screen \u2014 OK for details",
                    cfg.accent(), 10_000,
                    () -> {
                        new AlertDialog.Builder(this, Ui.DIALOG)
                                .setTitle("Home screen check")
                                .setMessage("dumbtv home tried several times to stay as your home screen but "
                                        + "Amazon's own launcher kept coming back. This can happen after a Fire "
                                        + "OS update. Opening the Home app chooser so you can select dumbtv "
                                        + "home again if needed.")
                                .setPositiveButton("Open", (d, w) ->
                                        startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS)))
                                .setNegativeButton("Later", null)
                                .show();
                    }, () -> {});
            return;
        }

        if (canNotify("notice.battery.last", 6 * 60 * 60 * 1000L)) {
            int pct = remoteBatteryPercent();
            // Reading a paired remote's battery level has no stable public API on this Android
            // version; this calls a method every real remote firmware exposes but that Android
            // only documents from API 33 — a best-effort reflection call, genuinely unverified
            // against this exact remote until seen live.
            if (pct >= 0 && pct <= 20) {
                cfg.set("notice.battery.last", String.valueOf(System.currentTimeMillis()));
                notice.show(Icon.Kind.BATTERY, "Remote battery at " + pct + "% \u2014 OK to dismiss",
                        cfg.accent(), 8000, () -> {}, () -> {});
                return;
            }
        }

        // New Year's week: TV Wrapped is ready. Comes back now and then until someone watches it.
        java.util.Calendar now = java.util.Calendar.getInstance();
        String year = String.valueOf(now.get(java.util.Calendar.YEAR) - 1);
        if (wrappedSeason() && now.get(java.util.Calendar.MONTH) == java.util.Calendar.JANUARY
                && !year.equals(cfg.get("wrapped.seen", ""))
                && canNotify("notice.wrapped.last", 3 * 60 * 60 * 1000L)) {
            cfg.set("notice.wrapped.last", String.valueOf(System.currentTimeMillis()));
            notice.show(Icon.Kind.SPARKLE, "Your " + year + " on the TV is ready — OK to watch",
                    cfg.accent(), 15_000, () -> {
                        cfg.set("wrapped.seen", year);
                        startActivity(new Intent(this, WrappedActivity.class));
                    }, () -> {});
            return;
        }

        if (canNotify("notice.storage.last", 24 * 60 * 60 * 1000L) && storageLow()) {
            cfg.set("notice.storage.last", String.valueOf(System.currentTimeMillis()));
            notice.show(Icon.Kind.STORAGE, "Storage is getting full \u2014 OK to open Fire TV settings",
                    cfg.accent(), 10_000, this::openSettings, () -> {});
        }
    }

    /** Reflection, since there's no stable public API for this on Android 7.1: -1 if nothing
     * bonded answers, or answers with something that isn't a real percentage. */
    private static int remoteBatteryPercent() {
        try {
            android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return -1;
            for (android.bluetooth.BluetoothDevice d : adapter.getBondedDevices()) {
                try {
                    java.lang.reflect.Method m = d.getClass().getMethod("getBatteryLevel");
                    Object v = m.invoke(d);
                    if (v instanceof Integer && (Integer) v >= 0 && (Integer) v <= 100) return (Integer) v;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static boolean storageLow() {
        android.os.StatFs stat = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        long total = stat.getTotalBytes();
        return total > 0 && stat.getAvailableBytes() * 100 / total < 10;
    }

    private boolean canNotify(String key, long cooldownMs) {
        long last = 0;
        try {
            last = Long.parseLong(cfg.get(key, "0"));
        } catch (NumberFormatException ignored) {
        }
        return System.currentTimeMillis() - last > cooldownMs;
    }

    private static final String DRAW_URL = "https://dumbtv-services.rudrakshsimlote.workers.dev/draw";
    private static final long DRAW_POLL_MS = 12_000;

    /**
     * Checks whether a new drawing has shown up on the phone-drawing Worker, roughly every 12
     * seconds while this screen is in front, and surfaces it as a notice if so. The very first
     * check on a fresh install just records whatever is already there as the baseline, so an old
     * drawing already on the Worker doesn't notify the moment this feature first runs.
     */
    private final Runnable checkDraw = () -> {
        if (!resumed) return;
        io.execute(() -> {
            long updated = fetchDrawUpdated(this);
            ui.post(() -> {
                if (!resumed) return;
                if (updated > 0) {
                    String seenStr = cfg.get("notice.draw.seen", "");
                    if (seenStr.isEmpty()) {
                        cfg.set("notice.draw.seen", String.valueOf(updated));
                    } else {
                        long seen = 0;
                        try {
                            seen = Long.parseLong(seenStr);
                        } catch (NumberFormatException ignored) {
                        }
                        if (updated > seen) {
                            cfg.set("notice.draw.seen", String.valueOf(updated));
                            if (notice != null && !notice.isShowing()) {
                                notice.show(Icon.Kind.PENCIL, "Someone sent a drawing \u2014 OK to view",
                                        cfg.accent(), 8000,
                                        () -> startActivity(new Intent(this, DrawingBoardActivity.class)),
                                        () -> {});
                            }
                        }
                    }
                }
                ui.postDelayed(this.checkDraw, DRAW_POLL_MS);
            });
        });
    };

    /** A note sent from the phone page, shown on the notice pill while Home is in front. */
    private final Remote.Notes notes = text -> {
        if (notice != null) notice.show(Icon.Kind.ASK, text, cfg.accent(), 12_000, () -> {}, () -> {});
    };

    /** Keeps the phone page's app list in step with this home screen (only sent when it changed). */
    private final Runnable publishApps = () -> {
        if (resumed && apps != null) Remote.publishApps(this, Catalog.visible(cfg, Catalog.APPS, apps.all));
    };

    private static long fetchDrawUpdated(Context ctx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(DRAW_URL).openConnection();
            Config.signWorker(conn, ctx);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            String body;
            try (InputStream in = conn.getInputStream()) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    for (String line; (line = r.readLine()) != null; ) sb.append(line);
                }
                body = sb.toString();
            }
            return new org.json.JSONObject(body).optLong("updated", 0);
        } catch (IOException | RuntimeException | org.json.JSONException e) {
            return 0;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Home-screen screensaver: after Options › Screensaver on home screen of no remote input
     * while this screen is in front. Inside apps this never runs (the activity is paused) and
     * Fire OS's own, longer screensaver timeout applies instead.
     */
    private final Runnable idle = () -> {
        if (resumed && hasWindowFocus() && moving == null) settle();
    };

    /** How long the home screen takes to settle before the screensaver fades in on top. */
    private static final long SETTLE_MS = 3600;
    /** Dark layer over the whole home screen during the settle, and a copy of the clock above it. */
    private View dusk;
    private TextView ghostClock;
    private boolean settling;
    /** The key whose press woke a settle; its matching release is swallowed too. */
    private int swallowUp = -1;

    private final Runnable enterSaver = () -> {
        if (settling && resumed && hasWindowFocus()) {
            startActivity(new Intent(this, ScreensaverActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
    };

    /**
     * The gentle hand-off to the screensaver: the home screen darkens while the clock grows and
     * glides to the middle, so the screensaver arrives instead of cutting in. The real clock stays
     * where it is under the dark layer; what moves is a copy drawn above it, which keeps the home
     * screen's own layout untouched and makes waking back up a simple fade.
     */
    private void settle() {
        if (settling || clock == null) return;
        settling = true;
        android.util.Log.i("dumbtv", "settle: start");
        if (dusk == null) {
            dusk = new View(this);
            dusk.setBackgroundColor(0xF2000000);
            root.addView(dusk, new FrameLayout.LayoutParams(MATCH, MATCH));
            ghostClock = new TextView(this);
            root.addView(ghostClock, new FrameLayout.LayoutParams(WRAP, WRAP));
        }
        ghostClock.setTypeface(clock.getTypeface());
        ghostClock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, clock.getTextSize());
        ghostClock.setTextColor(clock.getCurrentTextColor());
        ghostClock.setShadowLayer(dp(18), 0, dp(2), 0x99000000);
        ghostClock.setText(clock.getText());
        ghostClock.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2], base = new int[2];
        clock.getLocationInWindow(at);
        root.getLocationInWindow(base);
        float w = ghostClock.getMeasuredWidth(), h = ghostClock.getMeasuredHeight();
        ghostClock.setPivotX(w / 2f);
        ghostClock.setPivotY(h / 2f);
        ghostClock.setX(at[0] - base[0]);
        ghostClock.setY(at[1] - base[1]);
        ghostClock.setScaleX(1f);
        ghostClock.setScaleY(1f);
        dusk.setAlpha(0f);
        ghostClock.setAlpha(0f);
        dusk.setVisibility(View.VISIBLE);
        ghostClock.setVisibility(View.VISIBLE);
        android.view.animation.Interpolator ease = new android.view.animation.AccelerateDecelerateInterpolator();
        dusk.animate().alpha(1f).setDuration(SETTLE_MS - 600).setInterpolator(ease).start();
        // The copy appears over the real clock almost at once, then drifts while the room darkens.
        ghostClock.animate().alpha(1f).setDuration(400).start();
        ghostClock.animate().x((root.getWidth() - w) / 2f).y(root.getHeight() * 0.44f - h / 2f)
                .scaleX(1.55f).scaleY(1.55f).setStartDelay(250).setDuration(SETTLE_MS - 800)
                .setInterpolator(ease).start();
        ui.postDelayed(enterSaver, SETTLE_MS);
    }

    /** Undoes a settle: fades the dark layer and the drifting clock away. Quick when it is a
     * button press mid-settle, slower when coming back from the screensaver. */
    private void wake(long ms) {
        ui.removeCallbacks(enterSaver);
        settling = false;
        if (dusk == null || dusk.getVisibility() != View.VISIBLE) return;
        dusk.animate().cancel();
        ghostClock.animate().cancel();
        dusk.animate().alpha(0f).setStartDelay(0).setDuration(ms)
                .withEndAction(() -> dusk.setVisibility(View.GONE)).start();
        ghostClock.animate().alpha(0f).setStartDelay(0).setDuration(ms * 2 / 3)
                .withEndAction(() -> ghostClock.setVisibility(View.GONE)).start();
    }

    private void armIdle() {
        ui.removeCallbacks(idle);
        int secs = cfg.homeIdleSeconds();
        if (resumed && secs > 0) ui.postDelayed(idle, secs * 1000L);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        armIdle();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) armIdle();
        else ui.removeCallbacks(idle);
    }

    @Override
    public void onEnterAnimationComplete() {
        Guard.shown();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        ui.removeCallbacks(idle);
        ui.removeCallbacks(enterSaver);
        ui.removeCallbacks(checkDraw);
        ui.removeCallbacks(publishApps);
        Remote.home = null;
        stopColorAnimation();
        ambient.stop();
        nature.stop();
        targetColor = 0;
        unregisterReceiver(time);
        if (moving != null) stopMoving();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packages);
        if (tv != null) tv.unregisterCallback(inputWatch);
        io.shutdownNow();
        colorIo.shutdownNow();
        super.onDestroy();
    }

    /**
     * Android 9 keeps a hidden window's GPU context (about 35 MB on this TV) unless memory is
     * critical. Dropping it while an app plays costs one context rebuild on the way back.
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_COMPLETE) return;
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object global = wmg.getMethod("getInstance").invoke(null);
            wmg.getMethod("trimMemory", int.class).invoke(global, TRIM_MEMORY_COMPLETE);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // not reachable on this build: the context simply stays
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (moving != null) stopMoving();
        if (resumed) focusFirst();
    }

    @Override
    public void onBackPressed() {
        focusFirst();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) FocusSound.keyPressed();
        // A press while settling only wakes the screen: it must not also open the focused tile.
        if (settling) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                android.util.Log.i("dumbtv", "settle: woken by key " + e.getKeyCode());
                wake(250);
                armIdle();
                swallowUp = e.getKeyCode();
            }
            return true;
        }
        if (swallowUp == e.getKeyCode() && e.getAction() == KeyEvent.ACTION_UP) {
            swallowUp = -1;
            return true;
        }
        if (moving == null) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    shift(-1);
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    shift(1);
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // In a grid, up and down move the tile a whole line; a strip has no lines.
                    if (moving.getParent() instanceof Grid) {
                        int cols = ((Grid) moving.getParent()).columns();
                        shift(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP ? -cols : cols);
                    }
                    break;
                default:
                    stopMoving();
            }
        }
        return true;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f instanceof Tile) menu((Tile) f);
            else startActivity(new Intent(this, Options.class));
            return true;
        }
        // A showing notice sits between the header and the tiles, reachable from either side,
        // without otherwise touching how chips or tiles already navigate among themselves.
        if (notice != null && notice.isShowing()) {
            View f = getCurrentFocus();
            if (code == KeyEvent.KEYCODE_DPAD_UP && f instanceof Tile) {
                notice.requestFocus();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && chips.contains(f)) {
                notice.requestFocus();
                return true;
            }
            if (f == notice) {
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    View below = nearest(apps.tiles(), notice);
                    if (below != null) {
                        below.requestFocus();
                        return true;
                    }
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    nearestChip(notice).requestFocus();
                    return true;
                }
            }
        }
        return super.onKeyDown(code, e);
    }

    /**
     * The scroll position for a focused rect {@code r}: the earliest of the top, the apps row or
     * the inputs row that still shows the row holding {@code r} whole.
     */
    private int rowTarget(ScrollView page, Rect r) {
        View content = page.getChildAt(0);
        List<int[]> rows = rowBlocks(content);
        int[] at = null;
        for (int[] b : rows) {
            if (r.centerY() >= b[0]) at = b;
        }
        if (at == null) return 0;
        int range = Math.max(0, content.getHeight() - page.getHeight());
        return Math.max(0, Math.min(range, stopFor(at, rows, page.getHeight())));
    }

    /**
     * Title top and strip bottom of each visible row, in {@code content}'s coordinates. In grid
     * mode every line of tiles is its own block (the first one starting at the row title), so
     * a grid taller than the screen still scrolls a whole line at a time.
     */
    private List<int[]> rowBlocks(View content) {
        List<int[]> rows = new ArrayList<>();
        for (Row row : new Row[] {apps, inputs}) {
            if (row.scroll.getVisibility() == View.VISIBLE) {
                rows.add(new int[] {topIn(row.title, content), topIn(row.scroll, content) + row.scroll.getHeight()});
            } else if (row.grid.getVisibility() == View.VISIBLE) {
                int gridTop = topIn(row.grid, content), lastTop = Integer.MIN_VALUE;
                for (int i = 0; i < row.grid.getChildCount(); i++) {
                    View t = row.grid.getChildAt(i);
                    if (t.getTop() == lastTop) continue;
                    int start = lastTop == Integer.MIN_VALUE ? topIn(row.title, content) : gridTop + t.getTop() - dp(12);
                    lastTop = t.getTop();
                    rows.add(new int[] {start, gridTop + t.getBottom() + dp(8)});
                }
            }
        }
        return rows;
    }

    /** The earliest of the top or a row title that shows the whole of {@code at}. */
    private static int stopFor(int[] at, List<int[]> rows, int height) {
        if (height >= at[1]) return 0;
        for (int[] b : rows) {
            if (b[0] <= at[0] && b[0] + height >= at[1]) return b[0];
        }
        return at[0];
    }

    /**
     * When the page is taller than the screen, pads its bottom just enough that every row's stop
     * is reachable. Otherwise the last stop is clamped and the clock above it shows half cut.
     */
    private void fitBottom(ScrollView page) {
        View content = page.getChildAt(0);
        if (content == null || page.getHeight() == 0) return;
        int base = dp(32), height = page.getHeight();
        int natural = content.getHeight() - content.getPaddingBottom() + base;
        int want = base;
        if (natural > height) {
            int last = 0;
            List<int[]> rows = rowBlocks(content);
            for (int[] b : rows) last = Math.max(last, stopFor(b, rows, height));
            want = base + Math.max(0, last + height - natural);
        }
        if (content.getPaddingBottom() != want) {
            content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), want);
        }
    }

    /** {@code v}'s top edge in {@code content}'s coordinates. */
    private static int topIn(View v, View content) {
        int y = 0;
        while (v != null && v != content) {
            y += v.getTop();
            v = (View) v.getParent();
        }
        return y;
    }

    private View build() {
        root = new FrameLayout(this);
        ambient = new Ambient(this);
        root.addView(ambient, new FrameLayout.LayoutParams(MATCH, MATCH));
        nature = new Nature(this, Config.get(this));
        nature.setVisibility(View.GONE);
        root.addView(nature, new FrameLayout.LayoutParams(MATCH, MATCH));
        wall = new ImageView(this);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(wall, new FrameLayout.LayoutParams(MATCH, MATCH));
        shade = new View(this);
        root.addView(shade, new FrameLayout.LayoutParams(MATCH, MATCH));
        tint = new View(this);
        root.addView(tint, new FrameLayout.LayoutParams(MATCH, MATCH));

        ScrollView scroll = new ScrollView(this) {
            /** Scrolls in whole rows: the focused row shows complete, and a row starts at the top edge. */
            @Override
            protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) {
                return rowTarget(this, r) - getScrollY();
            }

            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                fitBottom(this);
            }

            /**
             * Up and down only move the focus; scrolling follows it. Left to ScrollView, a press
             * with nothing focusable that way scrolls half a screen and leaves rows cut.
             */
            @Override
            public boolean executeKeyEvent(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                    case KeyEvent.KEYCODE_PAGE_UP:
                    case KeyEvent.KEYCODE_PAGE_DOWN:
                    case KeyEvent.KEYCODE_SPACE:
                        return false;
                    default:
                        return super.executeKeyEvent(e);
                }
            }
        };
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipChildren(false);
        root.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout column = new LinearLayout(this) {
            @Override
            public View focusSearch(View focused, int direction) {
                if (direction == View.FOCUS_DOWN && chips.contains(focused)) {
                    View below = nearest(apps.tiles(), focused);
                    if (below != null) return below;
                }
                View next = super.focusSearch(focused, direction);
                // Up from a tile into the header picks the pill most directly above it.
                if (direction == View.FOCUS_UP && focused instanceof Tile && chips.contains(next)) {
                    return nearestChip(focused);
                }
                boolean sideways = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT;
                // Left/right never leaves a row: without this, Left on Options (the weather pill
                // is not focusable) and Right on the last tile jumped diagonally between rows.
                if (sideways && focused instanceof Tile && !(next instanceof Tile)) return focused;
                if ((sideways || direction == View.FOCUS_UP) && chips.contains(focused)
                        && !chips.contains(next)) return focused;
                return next;
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        column.setPadding(0, dp(40), 0, dp(52));
        scroll.addView(column, new FrameLayout.LayoutParams(MATCH, WRAP));

        LinearLayout head = this.head = new LinearLayout(this);
        head.setGravity(Gravity.TOP);
        head.setPadding(dp(56), 0, dp(56), dp(24));
        LinearLayout when = new LinearLayout(this);
        when.setOrientation(LinearLayout.VERTICAL);
        // Same typeface as the screensaver's "Happy Diwali!" caption, for a consistent look
        // between the two clocks; that caption itself is untouched.
        clock = Ui.text(this, 64, Ui.TEXT, Typeface.create("serif", Typeface.NORMAL));
        // One line for when it is ("Saturday evening, October 24"), one for what it's like out.
        date = Ui.text(this, 17, SUBTEXT, Ui.MEDIUM);
        date.setPadding(dp(3), dp(12), 0, 0);
        weather = new WeatherView(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        wlp.topMargin = dp(8);
        wlp.leftMargin = dp(2);
        when.addView(clock);
        when.addView(date);
        when.addView(weather, wlp);
        head.addView(when, new LinearLayout.LayoutParams(0, WRAP, 1f));

        // Controls only on the right; information (weather) lives in the text on the left.
        LinearLayout pills = new LinearLayout(this);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        // The focus pop scales a button past its container and into the header's side padding:
        // don't clip it flat at either edge.
        pills.setClipChildren(false);
        head.setClipChildren(false);
        head.setClipToPadding(false);
        pills.addView(chip("Customize", Icon.Kind.SLIDERS, v -> {
            playLaunch(v);
            startActivity(new Intent(this, Options.class));
        }));
        pills.addView(chip("Ask", Icon.Kind.ASK, v -> {
            playLaunch(v);
            startActivity(new Intent(this, AssistantActivity.class));
        }));
        pills.addView(chip("Fire TV settings", Icon.Kind.GEAR, v -> {
            playLaunch(v);
            openSettings();
        }));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(WRAP, WRAP);
        plp.topMargin = dp(10);
        head.addView(pills, plp);
        column.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Flexible space: the header stays at the top and the tiles settle into the lower part of
        // the screen, leaving the background to fill the middle (the scroll view fills the screen).
        column.addView(new View(this), new LinearLayout.LayoutParams(MATCH, 0, 1f));

        apps = new Row(Catalog.APPS, "Apps", column);
        inputs = new Row(Catalog.INPUTS, "Inputs", column);

        // One-time hint: shown after the first app tile ever appears, then never again.
        hint = Ui.text(this, 15, Ui.TEXT, Ui.MEDIUM);
        hint.setBackground(Ui.glass(dp(22), dp(1)));
        hint.setPadding(dp(20), dp(12), dp(20), dp(12));
        hint.setText("Hold OK on an app to move or hide it");
        hint.setAlpha(0f);
        hint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(WRAP, WRAP);
        hlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(28);
        root.addView(hint, hlp);

        // Sits just above the tile row, same floating-overlay technique as the hint above: it
        // never affects tile layout, shown or not. The margin is an estimate for "auto" sizing,
        // one row of tiles; checked against a real screenshot before calling it final.
        notice = new Notice(this);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(WRAP, WRAP);
        nlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        nlp.bottomMargin = dp(160);
        root.addView(notice, nlp);

        // Night mode: a warm, dark wash over the whole home screen (see night()).
        nightLayer = new View(this);
        nightLayer.setBackgroundColor(NIGHT_WASH);
        nightLayer.setAlpha(0f);
        nightLayer.setVisibility(View.GONE);
        root.addView(nightLayer, new FrameLayout.LayoutParams(MATCH, MATCH));
        return root;
    }

    /** Shown once, the first time an app tile is on screen; a persisted flag keeps it from ever
     * returning after that, including across reinstalls that keep the settings folder. */
    private void maybeShowHint() {
        if (hint.getVisibility() == View.VISIBLE || !"".equals(cfg.get("hint.move", ""))
                || apps.tiles().getChildCount() == 0) {
            return;
        }
        cfg.set("hint.move", "1");
        hint.setVisibility(View.VISIBLE);
        hint.animate().alpha(1f).setStartDelay(1200).setDuration(400).withEndAction(() ->
                hint.animate().alpha(0f).setStartDelay(5000).setDuration(500)
                        .withEndAction(() -> hint.setVisibility(View.GONE)).start()
        ).start();
    }

    /**
     * The child of {@code strip} horizontally closest to {@code from}, restricted to its top
     * visual row so a wrapped grid does not match a tile several rows further down.
     */
    private static View nearest(ViewGroup strip, View from) {
        int n = strip.getChildCount();
        if (n == 0) return null;
        int[] at = new int[2];
        from.getLocationOnScreen(at);
        int x = at[0] + from.getWidth() / 2;
        int[] ys = new int[n];
        int topY = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            strip.getChildAt(i).getLocationOnScreen(at);
            ys[i] = at[1];
            topY = Math.min(topY, at[1]);
        }
        View best = null;
        int bestGap = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            if (ys[i] != topY) continue;
            View c = strip.getChildAt(i);
            c.getLocationOnScreen(at);
            int gap = Math.abs(at[0] + c.getWidth() / 2 - x);
            if (gap < bestGap) {
                bestGap = gap;
                best = c;
            }
        }
        return best;
    }

    /** The header pill whose horizontal centre is closest to {@code from}'s. */
    private View nearestChip(View from) {
        int[] at = new int[2];
        from.getLocationOnScreen(at);
        int x = at[0] + from.getWidth() / 2;
        View best = chips.get(0);
        int bestGap = Integer.MAX_VALUE;
        for (TextView c : chips) {
            c.getLocationOnScreen(at);
            int gap = Math.abs(at[0] + c.getWidth() / 2 - x);
            if (gap < bestGap) {
                bestGap = gap;
                best = c;
            }
        }
        return best;
    }

    /**
     * A round icon button that widens into a labelled pill on focus. The label is the content
     * description too, so the button keeps its name for accessibility while collapsed.
     */
    private TextView chip(String label, Icon.Kind kind, View.OnClickListener click) {
        TextView v = Ui.text(this, 15, Ui.TEXT, Ui.MEDIUM);
        Icon icon = new Icon(kind, dp(ICON));
        v.setCompoundDrawablesRelative(icon, null, null, null);
        v.setContentDescription(label);
        v.setGravity(Gravity.CENTER);
        // One line that never scrolls sideways: setSingleLine() keeps a horizontal scroll offset
        // from the narrow collapsed state, which clipped the label once the button widened.
        v.setMaxLines(1);
        v.setHorizontallyScrolling(false);
        v.setMinWidth(dp(CHIP_H));
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(click);
        collapse(v);
        v.setOnFocusChangeListener((view, has) -> {
            view.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(140).start();
            if (has) {
                v.setText(label);
                v.setCompoundDrawablePadding(dp(10));
                v.setPadding(dp(16), 0, dp(22), 0);
                icon.setColor(Ui.ink(cfg.accent()));
                focusBackground(null);
            } else {
                collapse(v);
                icon.setColor(0xF2FFFFFF);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, dp(CHIP_H));
        lp.leftMargin = dp(14);
        v.setLayoutParams(lp);
        chips.add(v);
        return v;
    }

    /** Icon only: padding that makes the button a circle exactly as wide as it is tall. */
    private void collapse(TextView v) {
        v.setText("");
        v.setCompoundDrawablePadding(0);
        int side = (dp(CHIP_H) - dp(ICON)) / 2;
        v.setPadding(side, 0, side, 0);
    }

    private void apply() {
        applied = cfg.version();
        int accent = cfg.accent();
        for (TextView c : chips) Ui.glassStyle(c, accent, dp(CHIP_H) / 2f, dp(1));
        render(apps);
        render(inputs);
        background();
        tick();
        maybeShowHint();
    }

    /** Rebuilds the app list, keeping loaded art for every package except {@code changed}. */
    private void loadApps(String changed) {
        int generation = ++appsGeneration;
        io.execute(() -> {
            List<Item> list = Catalog.apps(this);
            ui.post(() -> {
                if (generation != appsGeneration || isDestroyed()) return;
                for (Item fresh : list) {
                    for (Item old : apps.all) {
                        if (old.id.equals(fresh.id) && !old.id.equals(changed) && old.artRequested) {
                            fresh.banner = old.banner;
                            fresh.icon = old.icon;
                            fresh.artRequested = true;
                            fresh.backgroundColor = old.backgroundColor;
                        }
                    }
                }
                apps.all = list;
                render(apps);
            });
        });
    }

    private void loadInputs() {
        inputs.all = Catalog.inputs(this, tv);
        render(inputs);
    }

    private void render(Row row) {
        if (moving != null && moving.kind.equals(row.kind)) stopMoving();
        View focused = getCurrentFocus();
        String keep = focused instanceof Tile && ((Tile) focused).kind.equals(row.kind)
                ? ((Tile) focused).item.id : null;
        boolean gridMode = "grid".equals(cfg.get(Config.LAYOUT));
        ViewGroup target = gridMode ? row.grid : row.strip;
        row.strip.removeAllViews();
        row.grid.removeAllViews();

        boolean enabled = !Catalog.INPUTS.equals(row.kind) || "on".equals(cfg.get(Config.INPUTS));
        List<Item> shown = enabled ? new ArrayList<>(Catalog.visible(cfg, row.kind, row.all)) : new ArrayList<>();
        if (Catalog.APPS.equals(row.kind)) {
            shown.add(drawingBoardTile());
            if (wrappedSeason()) shown.add(wrappedTile());
        }
        int[] size = cardSize(shown.size());
        int w = size[0], h = Catalog.APPS.equals(row.kind) ? size[1] : Math.round(size[1] * 0.56f);
        String labels = cfg.get(Config.LABELS);
        int accent = cfg.accent();
        int index = 0, restore = -1;
        for (Item it : shown) {
            Tile t = new Tile(this, it, row.kind, Catalog.label(cfg, it), w, h, labels, accent);
            t.setOnClickListener(v -> open((Tile) v));
            t.setOnFocusChangeListener((v, has) -> {
                if (has) {
                    focusBackground(((Tile) v).item);
                    appLight((Tile) v);
                    FocusSound.tick(cfg);
                }
            });
            t.setOnLongClickListener(v -> {
                menu((Tile) v);
                return true;
            });
            if (gridMode) {
                target.addView(t, new ViewGroup.LayoutParams(WRAP, WRAP));
            } else {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
                lp.rightMargin = dp(18);
                target.addView(t, lp);
            }
            if (it.id.equals(keep)) restore = index;
            index++;
            if (Catalog.APPS.equals(row.kind) && !it.artRequested) loadArt(it);
        }
        row.setVisible(!shown.isEmpty());
        if (restore >= 0) {
            target.getChildAt(restore).requestFocus();
        } else if (keep != null && target.getChildCount() > 0) {
            target.getChildAt(0).requestFocus();
        } else if (getCurrentFocus() == null || !landed) {
            focusFirst();
        }
    }

    private void loadArt(Item it) {
        it.artRequested = true;
        io.execute(() -> {
            Catalog.art(getPackageManager(), it);
            ui.post(() -> {
                ViewGroup tiles = apps.tiles();
                for (int i = 0; i < tiles.getChildCount(); i++) tiles.getChildAt(i).invalidate();
                if (focusedItem() == it) {
                    focusBackground(it);
                    if (getCurrentFocus() instanceof Tile) appLight((Tile) getCurrentFocus());
                }
            });
        });
    }

    /**
     * Nature background: the focused app's colour (from its banner) lights the tile row and its
     * tile's ring. Other backgrounds keep the accent colour.
     */
    private void appLight(Tile t) {
        int accent = cfg.accent();
        if (!"nature".equals(cfg.get(Config.BACKGROUND))) {
            t.setGlowColor(accent);
            return;
        }
        Item it = t.item;
        Integer color = vivid.get(it.id);
        if (color == null) {
            android.graphics.drawable.Drawable art = it.banner != null ? it.banner : it.icon;
            if (art == null) {
                t.setGlowColor(accent);
                nature.setLight(accent);
                return; // banner still loading: loadArt calls back once it lands
            }
            color = Vivid.of(art, accent);
            vivid.put(it.id, color);
        }
        t.setGlowColor(color);
        nature.setLight(color);
    }

    private Item focusedItem() {
        View focused = getCurrentFocus();
        return focused instanceof Tile ? ((Tile) focused).item : null;
    }

    private void focusBackground(Item it) {
        String mode = cfg.get(Config.BACKGROUND);
        if (!resumed || !"adaptive".equals(mode) && !"adaptive-tint".equals(mode)) return;
        if ("adaptive-tint".equals(mode) && !tintWallpaper) return;
        if (it != null && it.info != null && it.backgroundColor == 0 && !it.colorRequested
                && (it.banner != null || it.icon != null)) {
            it.colorRequested = true;
            colorIo.execute(() -> {
                int color = FocusColor.from(it.banner != null ? it.banner : it.icon);
                ui.post(() -> {
                    it.backgroundColor = color;
                    if (focusedItem() == it) focusBackground(it);
                });
            });
        }
        int color = it == null || it.backgroundColor == 0 ? FocusColor.FALLBACK : it.backgroundColor;
        if ("adaptive-tint".equals(mode)) color = FocusColor.tint(color);
        if (color == targetColor) return;
        targetColor = color;
        stopColorAnimation();
        if (Settings.Global.getFloat(getContentResolver(), "animator_duration_scale", 1f) == 0f) {
            setAdaptiveColor(color);
            return;
        }
        colorAnimation = ValueAnimator.ofArgb(displayedColor, color);
        colorAnimation.setDuration(250);
        colorAnimation.addUpdateListener(a -> setAdaptiveColor((Integer) a.getAnimatedValue()));
        colorAnimation.start();
    }

    private void setAdaptiveColor(int color) {
        displayedColor = color;
        if ("adaptive-tint".equals(backgroundMode)) tint.setBackgroundColor(color);
        else root.setBackgroundColor(color);
    }

    private void stopColorAnimation() {
        if (colorAnimation != null) {
            colorAnimation.cancel();
            colorAnimation = null;
        }
    }

    private int[] cardSize(int count) {
        switch (cfg.get(Config.TILES)) {
            case "small":
                return new int[] {dp(144), dp(81)};
            case "medium":
                return new int[] {dp(180), dp(101)};
            case "large":
                return new int[] {dp(224), dp(126)};
            default:
                return autoSize(count);
        }
    }

    /**
     * Auto: up to six tiles share one row, sized to fill its width exactly (never larger than
     * "large"); more wrap into balanced rows (7 → 4 + 3, never 6 + 1), so no tile is left alone.
     * Grid layout only: rows layout scrolls sideways, so it keeps the medium size.
     */
    private int[] autoSize(int count) {
        if (!"grid".equals(cfg.get(Config.LAYOUT)) || count <= 0) return new int[] {dp(180), dp(101)};
        int rows = (count + 5) / 6;
        int perRow = (count + rows - 1) / rows;
        int avail = getResources().getDisplayMetrics().widthPixels - 2 * dp(56);
        int w = Math.min(dp(224), (avail - (perRow - 1) * Grid.gap(this)) / perRow - 1);
        return new int[] {w, w * 9 / 16};
    }

    private void focusFirst() {
        apps.scroll.scrollTo(0, 0);
        inputs.scroll.scrollTo(0, 0);
        View first = apps.tiles().getChildAt(0);
        if (first == null) first = inputs.tiles().getChildAt(0);
        landed = apps.tiles().getChildCount() > 0;
        if (first == null) first = chips.get(0);
        first.requestFocus();
    }

    private void tick() {
        String mode = cfg.get(Config.CLOCK);
        boolean h24 = "24h".equals(mode) || "auto".equals(mode) && DateFormat.is24HourFormat(this);
        Date now = new Date();
        if (h24) {
            clock.setText(DateFormat.format("HH:mm", now));
        } else {
            SpannableString half = new SpannableString(" " + DateFormat.format("a", now));
            half.setSpan(new RelativeSizeSpan(0.36f), 0, half.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            clock.setText(DateFormat.format("h:mm", now));
            clock.append(half);
        }
        Locale locale = Locale.getDefault();
        // "Saturday evening, October 24": the time-of-day word replaces a separate greeting line.
        date.setText(DateFormat.format("EEEE", now) + " " + dayPart() + ", "
                + DateFormat.format(DateFormat.getBestDateTimePattern(locale, "MMMMd"), now));
        loadWeather();
        // hourly and time-of-day rotations change while the screen stays open; a no-op otherwise
        background();
        night();
    }

    /** Dark amber at about a third: dims and warms in one layer, like a phone's night shift. */
    private static final int NIGHT_WASH = 0x5C2A1200;
    private View nightLayer;

    /**
     * Fades the night wash in or out when the hour crosses 11 pm / 6 am (checked every minute by
     * tick()). It covers only this launcher's own screens: dimming other apps too would need a
     * system overlay permission this app deliberately doesn't ask for.
     */
    private void night() {
        if (nightLayer == null) return;
        boolean on = cfg.nightNow();
        boolean shown = nightLayer.getVisibility() == View.VISIBLE;
        if (on == shown) return;
        nightLayer.animate().cancel();
        if (on) {
            nightLayer.setVisibility(View.VISIBLE);
            nightLayer.animate().alpha(1f).setDuration(2500).start();
        } else {
            nightLayer.animate().alpha(0f).setDuration(2500)
                    .withEndAction(() -> nightLayer.setVisibility(View.GONE)).start();
        }
    }

    private static String dayPart() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 5) return "night";
        if (h < 12) return "morning";
        if (h < 17) return "afternoon";
        if (h < 21) return "evening";
        return "night";
    }

    /**
     * Shows the cached reading at once if it's still fresh (within {@code Weather}'s own
     * window), otherwise fetches a new one off the UI thread. Called every minute from
     * {@link #tick}, so a stale cache is refreshed without a dedicated timer.
     */
    private void loadWeather() {
        if (!cfg.weatherEnabled()) {
            weather.show(null);
            return;
        }
        Weather cached = Weather.cached(cfg);
        if (cached != null) {
            weather.show(cached);
            return;
        }
        io.execute(() -> {
            Weather fresh = Weather.fetch(cfg);
            if (fresh != null) ui.post(() -> weather.show(fresh));
        });
    }

    private void background() {
        String mode = cfg.get(Config.BACKGROUND);
        boolean image = "image".equals(mode) || "adaptive-tint".equals(mode);
        File file = image ? cfg.wallpaper() : null;
        tintWallpaper = "adaptive-tint".equals(mode) && file != null;
        if (!"nature".equals(mode)) {
            nature.setVisibility(View.GONE);
            nature.stop();
        }
        if ("nature".equals(mode)) {
            stopColorAnimation();
            targetColor = 0;
            backgroundMode = mode;
            tint.setBackgroundColor(Color.TRANSPARENT);
            ambient.setVisibility(View.GONE);
            ambient.stop();
            root.setBackground(null); // the photo covers the screen: skip a full-screen fill per frame
            nature.setVisibility(View.VISIBLE);
            if (resumed) nature.start();
        } else if ("adaptive".equals(mode)) {
            ambient.setVisibility(View.GONE);
            ambient.stop();
            if (!mode.equals(backgroundMode)) {
                stopColorAnimation();
                targetColor = 0;
                root.setBackgroundColor(FocusColor.FALLBACK);
                displayedColor = FocusColor.FALLBACK;
                tint.setBackgroundColor(Color.TRANSPARENT);
            }
            backgroundMode = mode;
            focusBackground(focusedItem());
        } else if ("adaptive-tint".equals(mode)) {
            ambient.setVisibility(View.GONE);
            ambient.stop();
            root.setBackgroundColor(file == null ? cfg.background() : Color.BLACK);
            if (!mode.equals(backgroundMode) || file == null) {
                stopColorAnimation();
                targetColor = 0;
                tint.setBackgroundColor(Color.TRANSPARENT);
                displayedColor = Color.TRANSPARENT;
            }
            backgroundMode = mode;
            if (tintWallpaper) focusBackground(focusedItem());
        } else if ("gradient".equals(mode)) {
            stopColorAnimation();
            targetColor = 0;
            backgroundMode = mode;
            tint.setBackgroundColor(Color.TRANSPARENT);
            ambient.setVisibility(View.VISIBLE);
            if (resumed) ambient.start();
        } else {
            stopColorAnimation();
            targetColor = 0;
            backgroundMode = mode;
            tint.setBackgroundColor(Color.TRANSPARENT);
            root.setBackgroundColor(cfg.background());
            ambient.setVisibility(View.GONE);
            ambient.stop();
        }
        int dim = Integer.parseInt(cfg.get(Config.DIM));
        shade.setBackgroundColor(file == null ? Color.TRANSPARENT : Color.argb(dim * 255 / 100, 0, 0, 0));
        String key = file == null ? null : file.getPath() + ":" + file.lastModified();
        if (key == null ? wallKey == null : key.equals(wallKey)) return;
        wallKey = key;
        if (file == null) {
            wall.setImageDrawable(null);
            return;
        }
        io.execute(() -> {
            Bitmap b = decode(file, getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
            ui.post(() -> {
                if (key.equals(wallKey)) wall.setImageBitmap(b);
            });
        });
    }

    private static Bitmap decode(File f, int w, int h) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= w && o.outHeight / (o.inSampleSize * 2) >= h) {
            o.inSampleSize *= 2;
        }
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /**
     * Fire OS answers the generic settings action with a stub that reopens Amazon's home, which
     * Guard then replaces with ours. The TV settings entry point opens the real settings screen.
     */
    private void openSettings() {
        Intent tvSettings = new Intent(Intent.ACTION_MAIN)
                .addCategory("android.intent.category.LEANBACK_SETTINGS");
        boolean found = tvSettings.resolveActivity(getPackageManager()) != null;
        launch(found ? tvSettings : new Intent(Settings.ACTION_SETTINGS), null);
    }

    /** Our own screen, not a real installed app: constructed fresh each render, cheap, no I/O. */
    private Item drawingBoardTile() {
        Item it = new Item("internal.drawing", "Drawing Board", new Intent(this, DrawingBoardActivity.class));
        it.banner = GlossyIcon.forPackage(it.id);
        return it;
    }

    /** TV Wrapped's own tile, from New Year's Eve to a week into January. */
    private Item wrappedTile() {
        Item it = new Item("internal.wrapped", "TV Wrapped", new Intent(this, WrappedActivity.class));
        it.banner = GlossyIcon.forPackage(it.id);
        return it;
    }

    static boolean wrappedSeason() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int m = c.get(java.util.Calendar.MONTH), d = c.get(java.util.Calendar.DAY_OF_MONTH);
        return (m == java.util.Calendar.DECEMBER && d == 31) || (m == java.util.Calendar.JANUARY && d <= 7);
    }

    private void open(Tile t) {
        playLaunch(t);
        if (t.item.id.startsWith("internal.")) {
            // Our own screen, not an external app: plain startActivity, same task, so BACK
            // returns here directly, the same pattern the built-in input screen already uses.
            startActivity(t.item.intent);
            return;
        }
        if (Catalog.APPS.equals(t.kind)) {
            launch(new Intent(t.item.intent), t.item.id);
            return;
        }
        Intent own = Input.intent(this, cfg, t.item, Catalog.label(cfg, t.item));
        // The built-in screen goes on top of this one in the same task, so BACK returns here and
        // the HOME takeover's singleTask relaunch clears it. NEW_TASK | RESET_TASK_IF_NEEDED on an
        // activity of the task that is already in front only brings that task forward and starts
        // nothing (ActivityStarter.complyActivityFlags), so it is started plainly.
        if (own != null) startActivity(own);
        else launch(new Intent(t.item.intent), null);
    }

    // A full second to actually see and enjoy, not a flicker. startActivity() already fires the
    // instant the animation starts (see open(), below), so this costs nothing in how fast the app
    // itself opens — it only changes how long our own cosmetic motion plays before the app's own
    // screen physically covers it. A slow-starting app shows the whole second; a fast one may
    // cover ours sooner, which just means less of this is visible, not that anything is slower.
    private static final int LAUNCH_MS = 1000;

    /**
     * Every tile gets the same treatment, launch or the built-in input screen alike: it grows
     * slightly while everything else fades to black, timed to finish right as the next screen
     * would appear anyway rather than adding a wait. {@link #onResume} plays this in reverse when
     * {@link #pendingReturn} shows that is what is happening.
     */
    private void playLaunch(View tile) {
        launchedTile = tile;
        pendingReturn = true;
        tile.animate().scaleX(1.5f).scaleY(1.5f).setDuration(LAUNCH_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        fadeOthers(tile, 0f);
    }

    /** The reverse of {@link #playLaunch}; called once from {@link #onResume}. */
    private void playReturn() {
        pendingReturn = false;
        View tile = launchedTile;
        launchedTile = null;
        // The tile list can be rebuilt while an app is in front (a settings change elsewhere
        // triggered apply()); a tile from the old list is no longer part of anything to animate.
        if (tile == null || !tile.isAttachedToWindow()) {
            for (int i = 0; i < head.getChildCount(); i++) {
                View child = head.getChildAt(i);
                child.setAlpha(1f);
                if (child instanceof ViewGroup) setGroupAlpha((ViewGroup) child, null, 1f);
            }
            setGroupAlpha(apps.tiles(), null, 1f);
            setGroupAlpha(inputs.tiles(), null, 1f);
            return;
        }
        tile.animate().scaleX(1f).scaleY(1f).setDuration(LAUNCH_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        fadeOthers(tile, 1f);
    }

    private void fadeOthers(View except, float alpha) {
        // "head" is one view, but the exception can be a chip living inside it (an Options/Ask/
        // Settings launch) as easily as a tile living in a row — fading head as a single block
        // would hide the very chip we're keeping visible, since a parent's alpha covers its
        // children regardless of their own. So head's own two children (the clock/date/weather
        // block, and the chip row) are faded individually, the same way a tile row already is.
        for (int i = 0; i < head.getChildCount(); i++) {
            View child = head.getChildAt(i);
            if (child instanceof ViewGroup && ((ViewGroup) child).indexOfChild(except) >= 0) {
                fadeGroup((ViewGroup) child, except, alpha);
            } else if (child != except) {
                child.animate().alpha(alpha).setDuration(LAUNCH_MS).start();
            }
        }
        fadeGroup(apps.tiles(), except, alpha);
        fadeGroup(inputs.tiles(), except, alpha);
    }

    private void fadeGroup(ViewGroup group, View except, float alpha) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v != except) v.animate().alpha(alpha).setDuration(LAUNCH_MS).start();
        }
    }

    private void setGroupAlpha(ViewGroup group, View except, float alpha) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v != except) v.setAlpha(alpha);
        }
    }

    private void launch(Intent i, String pkg) {
        if (Guard.AMAZON.equals(pkg)) Guard.pause();
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Could not open that", Toast.LENGTH_SHORT).show();
        }
    }

    private void menu(Tile t) {
        boolean app = Catalog.APPS.equals(t.kind);
        String[] actions = app
                ? new String[] {"Move", "Rename", "Hide", "App info"}
                : new String[] {"Move", "Rename", "Hide"};
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(Catalog.label(cfg, t.item))
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0:
                            if (t.getParent() == null) break;
                            moving = t;
                            t.setMoving(true);
                            ViewGroup strip = (ViewGroup) t.getParent();
                            // Neighbors slide into place instead of snapping: a LayoutTransition
                            // animates any child whose position changes as a result of the
                            // upcoming addView/removeViewAt pair in shift(). Only turned on for
                            // the move itself, not left on for the normal rebuild in render().
                            android.animation.LayoutTransition lt = new android.animation.LayoutTransition();
                            lt.enableTransitionType(android.animation.LayoutTransition.CHANGING);
                            lt.setDuration(200);
                            strip.setLayoutTransition(lt);
                            dimSiblings(strip, t, 0.35f);
                            break;
                        case 1:
                            rename(t);
                            break;
                        case 2:
                            Catalog.setShown(cfg, t.kind, t.item, false);
                            render(app ? apps : inputs);
                            Toast.makeText(this, "Hidden. Bring it back from Options.", Toast.LENGTH_SHORT).show();
                            break;
                        default:
                            launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", t.item.id, null)), null);
                    }
                })
                .show();
    }

    private void rename(Tile t) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setText(Catalog.label(cfg, t.item));
        field.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(field);
        String key = "name." + t.item.id;
        AlertDialog d = new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle("Rename")
                .setView(box)
                .setPositiveButton("Save", (dialog, w) -> {
                    String name = field.getText().toString().trim();
                    cfg.set(key, name.equals(t.item.label.toString()) ? null : name);
                    apply();
                })
                .setNeutralButton("Original", (dialog, w) -> {
                    cfg.set(key, null);
                    apply();
                })
                .setNegativeButton("Cancel", null)
                .create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    private void shift(int by) {
        ViewGroup strip = (ViewGroup) moving.getParent();
        int from = strip.indexOfChild(moving), to = from + by;
        if (to < 0 || to >= strip.getChildCount()) return;
        ViewGroup.LayoutParams lp = moving.getLayoutParams();
        strip.removeViewAt(from);
        strip.addView(moving, to, lp);
        moving.requestFocus();
    }

    /** The tile being moved reads clearly as "the one that's active" while everything beside it
     * in the same row quietly dims, for the whole time move-mode is on. */
    private void dimSiblings(ViewGroup strip, View except, float alpha) {
        for (int i = 0; i < strip.getChildCount(); i++) {
            View v = strip.getChildAt(i);
            if (v != except) v.animate().alpha(alpha).setDuration(180).start();
        }
    }

    private void stopMoving() {
        Tile t = moving;
        moving = null;
        t.setMoving(false);
        ViewGroup strip = (ViewGroup) t.getParent();
        if (strip == null) return;
        dimSiblings(strip, null, 1f);
        strip.setLayoutTransition(null); // back to instant layout outside move-mode
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < strip.getChildCount(); i++) ids.add(((Tile) strip.getChildAt(i)).item.id);
        Catalog.saveOrder(cfg, t.kind, ids);
        applied = cfg.version();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
