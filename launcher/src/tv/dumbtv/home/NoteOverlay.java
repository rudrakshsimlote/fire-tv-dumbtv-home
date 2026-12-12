package tv.dumbtv.home;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Notes from the family phone page, drawn over whatever is on screen (the home screen or a show).
 *
 * Normal: a big banner that springs down from the top, holds for 15 seconds with a draining
 * accent line, then slides away. It never takes the remote: the window can't be focused, so
 * every button keeps going to the show.
 *
 * Urgent: a full-screen takeover with a soft chime. The show dims behind it (with snow when the
 * holiday theme is on) and the message fills the middle. This one does take the remote, so any
 * button closes it; it closes itself after a minute if nobody is there.
 *
 * Both wear the home screen's own look: the chosen accent colour, the dark near-solid material
 * of its notices, and the same spring motion as the tiles. Needs "draw over other apps", which
 * Fire OS has no screen for; it is granted once with adb (see the README). Without it,
 * {@link #allowed} is false and {@link Remote} falls back to the old pill and toast.
 */
final class NoteOverlay {
    private static final long BANNER_MS = 15_000;
    private static final long URGENT_MS = 60_000;
    private static final int MATERIAL = 0xF2141820;

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static View shown;
    private static boolean shownUrgent;
    private static String shownText;
    private static Banner banner;

    private NoteOverlay() {
    }

    static boolean allowed(Context c) {
        return Settings.canDrawOverlays(c);
    }

    /** A normal note that arrived with the TV off, waiting for someone to turn it on. */
    private static String pending;
    private static long pendingAt;
    private static final long PENDING_FOR_MS = 30 * 60_000L;
    private static boolean screenWatch;
    /** The TV takes a few seconds to come on after a wake; the chime waits for it. */
    private static final long WAKE_SETTLE_MS = 5000;
    /** Longer when the TV itself was switched on too: it needs time to start up. */
    private static final long TV_START_MS = 9000;

    static void show(Context c, String text, boolean urgent) {
        Context app = c.getApplicationContext();
        android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
        boolean off = pm != null && !pm.isInteractive();
        if (off && !urgent) {
            // Normal notes never wake the TV: this one waits, and shows when someone turns it on.
            pending = text;
            pendingAt = System.currentTimeMillis();
            watchScreen(app);
            android.util.Log.i("dumbtv", "note overlay: TV is off, holding the note");
            return;
        }
        if (urgent) {
            // The TV may be off even with the stick awake (turned off with its own remote), and the
            // stick can't switch it on over HDMI from an app; a Samsung TV can be switched on over
            // the network instead. Its power-on key does nothing to a TV that's already on.
            SamsungTv.powerOn(app);
            if (off) wake(pm);
        }
        chimeDelay = !urgent ? 0 : off ? TV_START_MS : 2500;
        showNow(app, text, urgent);
    }

    private static long chimeDelay;

    /**
     * Turns the stick's screen on. Waking the stick is what makes Fire OS send the TV the HDMI-CEC
     * "turn on and switch to me" message, the same as pressing a button on the remote.
     */
    @SuppressWarnings("deprecation") // FULL_WAKE_LOCK + ACQUIRE_CAUSES_WAKEUP is how 7.1 does it
    private static void wake(android.os.PowerManager pm) {
        android.os.PowerManager.WakeLock lock = pm.newWakeLock(
                android.os.PowerManager.FULL_WAKE_LOCK | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
                        | android.os.PowerManager.ON_AFTER_RELEASE, "dumbtv:urgent-note");
        lock.acquire(10_000);
        android.util.Log.i("dumbtv", "note overlay: woke the TV for an urgent note");
    }

    /** Shows a held note when the TV comes back on, if it is still recent enough to matter. */
    private static void watchScreen(Context app) {
        if (screenWatch) return;
        screenWatch = true;
        app.registerReceiver(new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, android.content.Intent i) {
                String text = pending;
                pending = null;
                if (text == null || System.currentTimeMillis() - pendingAt > PENDING_FOR_MS) return;
                android.util.Log.i("dumbtv", "note overlay: TV on, showing the held note");
                // A moment for the TV to come up, so the banner isn't half over before it's seen.
                ui.postDelayed(() -> showNow(c.getApplicationContext(), text, false), WAKE_SETTLE_MS);
            }
        }, new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON));
    }

    private static void showNow(Context app, String text, boolean urgent) {
        // The same note again while it's up: restart its timer and nudge it, don't stack a copy.
        if (shown != null && !urgent && !shownUrgent && banner != null) {
            if (!text.equals(shownText)) banner.setText(text);
            shownText = text;
            banner.restart();
            return;
        }
        if (shown != null && shownUrgent && !urgent) {
            // An urgent note is still up: it already has everyone's attention; let it finish.
            return;
        }
        remove(true);
        if (urgent) urgent(app, text);
        else banner(app, text);
    }

    // ---------------------------------------------------------------- normal: banner

    private static void banner(Context c, String text) {
        Config cfg = Config.get(c);
        Banner b = new Banner(c, text, cfg.accent());
        WindowManager.LayoutParams lp = params(false);
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        lp.gravity = Gravity.TOP;
        if (!add(c, b, lp)) return;
        banner = b;
        shown = b;
        shownUrgent = false;
        shownText = text;
        b.restart();
    }

    /** The banner's whole window: the card centred near the top, sliding on a spring. */
    private static final class Banner extends FrameLayout {
        private final LinearLayout card;
        private final TextView label;
        private final int accent;
        private final Spring slide = new Spring(170, 17);
        private final Spring pop = new Spring(420, 13);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private TimeAnimator frames;
        private long shownAt;
        private boolean leaving;
        private final Runnable leave = this::leave;

        Banner(Context c, String text, int accent) {
            super(c);
            this.accent = accent;
            setClipChildren(false);
            setPadding(0, Ui.dp(c, 30), 0, Ui.dp(c, 18));

            card = new LinearLayout(c) {
                @Override
                protected void dispatchDraw(Canvas canvas) {
                    super.dispatchDraw(canvas);
                    drawTimer(canvas, this);
                }
            };
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 34), Ui.dp(c, 20));
            GradientDrawable bg = Ui.round(MATERIAL, Ui.dp(c, 26));
            bg.setStroke(Ui.dp(c, 2), accent);
            card.setBackground(bg);
            card.setElevation(Ui.dp(c, 12));
            card.setAlpha(0f);

            card.addView(disc(c, accent, 56, true), new LinearLayout.LayoutParams(Ui.dp(c, 56), Ui.dp(c, 56)));

            LinearLayout words = new LinearLayout(c);
            words.setOrientation(LinearLayout.VERTICAL);
            label = Ui.text(c, 34, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
            label.setMaxLines(2);
            label.setLineSpacing(0, 1.05f);
            // WRAP explicitly: a vertical LinearLayout's default is MATCH_PARENT, which squeezes the
            // message to the width of the "From the phone" line under it.
            words.addView(label, new LinearLayout.LayoutParams(-2, -2));
            TextView from = Ui.text(c, 14, Ui.MUTED, Ui.MEDIUM);
            from.setText("From the phone");
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            flp.topMargin = Ui.dp(c, 6);
            words.addView(from, flp);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
            wlp.leftMargin = Ui.dp(c, 18);
            card.addView(words, wlp);

            LayoutParams clp = new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL);
            addView(card, clp);
            setText(text);
            line.setColor(accent);
        }

        void setText(String text) {
            label.setText(text);
            int max = (int) (getResources().getDisplayMetrics().widthPixels * 0.62f);
            label.setMaxWidth(max);
            // Long notes step down a size rather than wrapping into a third line.
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, text.length() > 34 ? 28 : 34);
        }

        /** (Re)starts the 15 seconds; slides in the first time, bounces on a repeat. */
        void restart() {
            ui.removeCallbacks(leave);
            ui.postDelayed(leave, BANNER_MS);
            shownAt = System.currentTimeMillis();
            leaving = false;
            slide.setDamping(17);
            slide.setTarget(0f);
            if (frames == null) {
                slide.snapTo(1f);   // 1 = fully above the screen, 0 = in place
                slide.setTarget(0f);
                pop.snapTo(1f);
                frames = new TimeAnimator();
                frames.setTimeListener((a, total, dt) -> frame(Math.min(dt, 40) / 1000f));
                frames.start();
            } else {
                pop.kick(2.2f);
                card.invalidate();
            }
        }

        private void frame(float s) {
            slide.step(s);
            pop.step(s);
            float h = card.getHeight() + getPaddingTop() + Ui.dp(getContext(), 30);
            card.setTranslationY(-h * slide.value());
            card.setScaleX(pop.value());
            card.setScaleY(pop.value());
            card.setAlpha(Math.max(0f, Math.min(1f, 1f - slide.value() * 0.9f)));
            card.invalidate();
            if (leaving && slide.value() > 0.98f) {
                frames.cancel();
                frames = null;
                drop(this);
            }
        }

        private void leave() {
            leaving = true;
            slide.setDamping(26);
            slide.setTarget(1.05f);
        }

        private void drawTimer(Canvas canvas, View v) {
            float left = 1f - (System.currentTimeMillis() - shownAt) / (float) BANNER_MS;
            if (left <= 0.01f) return;
            float r = Ui.dp(getContext(), 26), h = Ui.dp(getContext(), 3);
            float usable = v.getWidth() - r * 2f;
            canvas.drawRoundRect(r, v.getHeight() - h - Ui.dp(getContext(), 5),
                    r + usable * left, v.getHeight() - Ui.dp(getContext(), 5), h, h, line);
        }

        void stop() {
            ui.removeCallbacks(leave);
            if (frames != null) frames.cancel();
            frames = null;
        }
    }

    // ---------------------------------------------------------------- urgent: takeover

    private static void urgent(Context c, String text) {
        Config cfg = Config.get(c);
        int accent = cfg.accent();
        boolean holiday = "holiday".equals(cfg.get("screensaver.theme", "diwali"));

        FrameLayout root = new FrameLayout(c) {
            private int down = -1;

            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                // Any button closes it. The press is used up here so it can't also pause or skip
                // the show underneath.
                if (e.getAction() == KeyEvent.ACTION_DOWN) down = e.getKeyCode();
                else if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == down) remove(false);
                return true;
            }
        };
        root.setBackgroundColor(0xD9070A10);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);

        Snow snow = null;
        if (holiday) {
            snow = new Snow(c);
            snow.setAlpha(0.75f);
            root.addView(snow, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        col.addView(disc(c, accent, 96, false), new LinearLayout.LayoutParams(Ui.dp(c, 96), Ui.dp(c, 96)));

        TextView label = Ui.text(c, text.length() > 34 ? 48 : 60, 0xFFFFFFFF,
                Typeface.create("sans-serif", Typeface.BOLD));
        label.setText(text);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(3);
        label.setLineSpacing(0, 1.05f);
        label.setMaxWidth((int) (c.getResources().getDisplayMetrics().widthPixels * 0.78f));
        label.setShadowLayer(Ui.dp(c, 18), 0, Ui.dp(c, 2), 0x99000000);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-2, -2);
        llp.topMargin = Ui.dp(c, 30);
        col.addView(label, llp);

        TextView hint = Ui.text(c, 17, Ui.MUTED, Ui.MEDIUM);
        hint.setText("From the phone  ·  press any button to close");
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.topMargin = Ui.dp(c, 26);
        col.addView(hint, hlp);

        root.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        WindowManager.LayoutParams lp = params(true);
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        // Stays on screen for as long as it's up, even on a TV that was just woken for it.
        lp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (!add(c, root, lp)) return;
        shown = root;
        shownUrgent = true;
        shownText = text;
        banner = null;
        root.requestFocus();

        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(260).start();
        col.setScaleX(0.86f);
        col.setScaleY(0.86f);
        Spring pop = new Spring(260, 14);
        pop.snapTo(0.86f);
        pop.setTarget(1f);
        TimeAnimator frames = new TimeAnimator();
        frames.setTimeListener((a, total, dt) -> {
            boolean more = pop.step(Math.min(dt, 40) / 1000f);
            col.setScaleX(pop.value());
            col.setScaleY(pop.value());
            if (!more) a.cancel();
        });
        frames.start();
        if (snow != null) snow.start();
        final Snow s = snow;
        root.setTag(s);

        Context chimeCtx = c;
        ui.postDelayed(() -> chime(chimeCtx), chimeDelay);
        ui.postDelayed(autoClose, URGENT_MS + chimeDelay);
    }

    private static final Runnable autoClose = () -> remove(false);

    // ---------------------------------------------------------------- shared

    /** The accent circle with the note icon: filled for the banner, a ring for the takeover. */
    private static View disc(Context c, int accent, int sizeDp, boolean filled) {
        ImageView v = new ImageView(c);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        if (filled) {
            d.setColor(accent);
        } else {
            d.setColor((accent & 0x00FFFFFF) | 0x26000000);
            d.setStroke(Ui.dp(c, 3), accent);
        }
        v.setBackground(d);
        int icon = Ui.dp(c, sizeDp * 0.46f);
        Icon drawn = new Icon(Icon.Kind.ASK, icon);
        drawn.setColor(filled ? Ui.ink(accent) : 0xFFFFFFFF);
        v.setImageDrawable(drawn);
        v.setScaleType(ImageView.ScaleType.CENTER);
        return v;
    }

    @SuppressWarnings("deprecation") // TYPE_SYSTEM_ALERT is the overlay type on Android 7.1
    private static WindowManager.LayoutParams params(boolean takesRemote) {
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (!takesRemote) {
            flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        return new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT, flags, PixelFormat.TRANSLUCENT);
    }

    private static boolean add(Context c, View v, WindowManager.LayoutParams lp) {
        try {
            wm(c).addView(v, lp);
            android.util.Log.i("dumbtv", "note overlay: shown");
            return true;
        } catch (RuntimeException e) {
            android.util.Log.w("dumbtv", "note overlay: could not show", e);
            return false;
        }
    }

    private static WindowManager wm(Context c) {
        return (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    /** Takes down whatever note is showing. {@code now}: no fade, as when a new one replaces it. */
    private static void remove(boolean now) {
        ui.removeCallbacks(autoClose);
        View v = shown;
        if (v == null) return;
        if (v instanceof Banner) {
            if (now) {
                ((Banner) v).stop();
                drop(v);
            } else {
                ((Banner) v).leave();
            }
            return;
        }
        shown = null;
        shownText = null;
        if (now) {
            finishUrgent(v);
        } else {
            v.animate().alpha(0f).setDuration(220).withEndAction(() -> finishUrgent(v)).start();
        }
    }

    private static void finishUrgent(View v) {
        if (v.getTag() instanceof Snow) ((Snow) v.getTag()).stop();
        detach(v);
    }

    private static void drop(View v) {
        if (shown == v) {
            shown = null;
            shownText = null;
            banner = null;
        }
        detach(v);
    }

    private static void detach(View v) {
        try {
            if (v.isAttachedToWindow()) wm(v.getContext()).removeView(v);
        } catch (RuntimeException ignored) {
            // already gone
        }
    }

    // ---------------------------------------------------------------- chime

    /** A soft two-note bell (E6 then B5), synthesized once into the cache like the focus tick. */
    private static void chime(Context c) {
        File f = new File(c.getCacheDir(), "chime.wav");
        try {
            if (!f.isFile()) writeChime(f);
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mp.setDataSource(f.getPath());
            mp.setVolume(0.7f, 0.7f);
            mp.setOnCompletionListener(MediaPlayer::release);
            mp.prepare();
            mp.start();
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("dumbtv", "note overlay: no chime", e);
        }
    }

    private static void writeChime(File f) throws IOException {
        int rate = FocusSound.RATE;
        int n = rate * 1300 / 1000;
        byte[] pcm = new byte[n * 2];
        double[][] notes = {{1318.5, 0.0}, {987.8, 0.20}};
        for (int i = 0; i < n; i++) {
            double t = i / (double) rate, s = 0;
            for (double[] note : notes) {
                double u = t - note[1];
                if (u < 0) continue;
                double env = Math.exp(-u / 0.32) * Math.min(1.0, u / 0.004);
                s += (Math.sin(2 * Math.PI * note[0] * u)
                        + 0.28 * Math.sin(2 * Math.PI * note[0] * 2 * u)
                        + 0.10 * Math.sin(2 * Math.PI * note[0] * 3.01 * u)) * env;
            }
            s *= 0.42;
            short v = (short) Math.round(Math.max(-1, Math.min(1, s)) * 32767);
            pcm[i * 2] = (byte) v;
            pcm[i * 2 + 1] = (byte) (v >> 8);
        }
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(FocusSound.header(pcm.length));
            out.write(pcm);
        }
    }
}
