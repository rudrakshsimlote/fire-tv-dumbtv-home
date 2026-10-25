package tv.dumbtv.home;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Nature photo background. Photos and manifest live in the settings folder under nature/;
 * one per time-of-day slot is chosen, changing on return to the home screen at most every
 * ten minutes. Each photo drifts (Ken Burns) with glints on its water; mist drifts across;
 * the focused app's colour rises from behind the tile row. Two scenes crossfade between photos.
 */
final class Nature extends FrameLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT;
    private static final long MIN_CHANGE_MS = 10 * 60_000L;

    /** One photo and its water region (x0, y0, x1, y1 fractions), or null region. */
    private static final class Entry {
        final String file, slot;
        final float[] water;

        Entry(String file, String slot, float[] water) {
            this.file = file;
            this.slot = slot;
            this.water = water;
        }
    }

    /** A photo with its glints; the whole scene drifts, so glints stay on the water. */
    private final class Scene extends FrameLayout {
        final ImageView photo;
        final Glints glints;
        final List<ValueAnimator> drift = new ArrayList<>();

        Scene(Context c) {
            super(c);
            photo = new ImageView(c);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(photo, new LayoutParams(MATCH, MATCH));
            glints = new Glints(c);
            addView(glints, new LayoutParams(MATCH, MATCH));
            setAlpha(0f);
        }

        void startDrift() {
            stopDrift();
            setScaleX(1f);
            setScaleY(1f);
            setTranslationX(0f);
            setPivotX(getWidth() / 2f);
            setPivotY(getHeight() * 0.4f);
            if (layerOn("nature.drift")) {
                float tx = getWidth() * 0.015f;
                drift.add(loop(ObjectAnimator.ofFloat(this, "scaleX", 1f, 1.08f), 42_000));
                drift.add(loop(ObjectAnimator.ofFloat(this, "scaleY", 1f, 1.08f), 42_000));
                drift.add(loop(ObjectAnimator.ofFloat(this, "translationX", -tx, tx), 57_000));
            }
            if (running && layerOn("nature.glints")) glints.start();
        }

        void stopDrift() {
            for (ValueAnimator a : drift) a.cancel();
            drift.clear();
            glints.stop();
        }

        void pause() {
            for (ValueAnimator a : drift) a.pause();
            glints.stop();
        }

        void resume() {
            for (ValueAnimator a : drift) a.resume();
            if (layerOn("nature.glints")) glints.start();
        }
    }

    /** Each animated layer can be switched off in home.conf (nature.mist / .glints / .drift = off). */
    private boolean layerOn(String key) {
        return !"off".equals(cfg.get(key, "on"));
    }

    // Survive activity re-creation: what is showing and when it last changed.
    private static String shownFile, shownSlot;
    private static long lastChange;

    private final Config cfg;
    private final FrameLayout stage;
    private final Scene[] scenes = new Scene[2];
    private final Mist mist;
    private final GradientDrawable light;
    private final View lightView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Random rnd = new Random();
    private int front = -1;
    private int lightColor = 0;
    private ValueAnimator lightAnim;
    private boolean running;

    Nature(Context c, Config cfg) {
        super(c);
        this.cfg = cfg;
        setBackgroundColor(0xFF07070A);
        stage = new FrameLayout(c);
        for (int i = 0; i < 2; i++) {
            scenes[i] = new Scene(c);
            stage.addView(scenes[i], new LayoutParams(MATCH, MATCH));
        }
        addView(stage, new LayoutParams(MATCH, MATCH));
        mist = new Mist(c);
        addView(mist, new LayoutParams(MATCH, MATCH));

        // Readability: darker behind the header text and behind the tile row. The header shade's
        // strength, centre and reach were chosen by measuring every installed photo: the lightest
        // setting that keeps the date and weather lines above 4.5:1 contrast on all of them.
        int sh = getResources().getDisplayMetrics().heightPixels;
        View header = new View(c);
        GradientDrawable hs = new GradientDrawable();
        hs.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        hs.setColors(new int[] {0xB8000000, 0x00000000});
        hs.setGradientCenter(0.229f, 0.276f);
        hs.setGradientRadius(Ui.dp(c, 800));
        header.setBackground(hs);
        addView(header, new LayoutParams(MATCH, MATCH));
        View veil = new View(c);
        veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x00000000, 0x33000000, 0xB3000000}));
        addView(veil, new LayoutParams(MATCH, (int) (sh * 0.62f), android.view.Gravity.BOTTOM));

        // The focused app's colour, rising from behind the tile row.
        light = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, lightColors(0));
        lightView = new View(c);
        lightView.setBackground(light);
        addView(lightView, new LayoutParams(MATCH, (int) (sh * 0.5f), android.view.Gravity.BOTTOM));
    }

    private static int[] lightColors(int color) {
        int rgb = color & 0x00FFFFFF;
        return new int[] {rgb, 0x26000000 | rgb, 0x66000000 | rgb};
    }

    /** Cross-fades the bottom light to the focused app's colour. */
    void setLight(int color) {
        if (color == lightColor) return;
        if (lightAnim != null) lightAnim.cancel();
        int from = lightColor == 0 ? (color & 0x00FFFFFF) : lightColor;
        lightColor = color;
        lightAnim = ValueAnimator.ofArgb(from, color);
        lightAnim.setDuration(700);
        lightAnim.addUpdateListener(a -> light.setColors(lightColors((int) a.getAnimatedValue())));
        lightAnim.start();
    }

    static String slot() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 5 && h < 11 ? "sunrise" : h >= 11 && h < 17 ? "day" : h >= 17 && h < 21 ? "sunset" : "night";
    }

    void start() {
        if (running) return;
        running = true;
        boolean mistOn = layerOn("nature.mist");
        mist.setVisibility(mistOn ? VISIBLE : GONE);
        if (mistOn) mist.start();
        String slot = slot();
        boolean stale = !slot.equals(shownSlot) || SystemClock.elapsedRealtime() - lastChange >= MIN_CHANGE_MS;
        if (front < 0 || stale) {
            rotate(front < 0 && !stale ? shownFile : null);
        } else {
            scenes[front].resume();
        }
    }

    void stop() {
        running = false;
        mist.stop();
        for (Scene s : scenes) s.pause();
    }

    /** Shows {@code keep} if given (re-created activity), otherwise a new photo for this slot. */
    private void rotate(String keep) {
        List<Entry> all = manifest();
        String slot = slot();
        List<Entry> pool = new ArrayList<>();
        for (Entry e : all) if (e.slot.equals(slot)) pool.add(e);
        if (pool.isEmpty()) pool = all;
        if (pool.isEmpty()) return;
        Entry pick = null;
        // nature.pin in home.conf holds one photo on screen (e.g. nature.pin=day-06.jpg).
        String pin = cfg.get("nature.pin", "").trim();
        if (!pin.isEmpty()) for (Entry e : all) if (e.file.equals(pin)) pick = e;
        if (pick == null && keep != null) for (Entry e : pool) if (e.file.equals(keep)) pick = e;
        if (pick == null) {
            List<Entry> fresh = new ArrayList<>(pool);
            if (fresh.size() > 1) {
                for (int i = fresh.size() - 1; i >= 0; i--) if (fresh.get(i).file.equals(shownFile)) fresh.remove(i);
            }
            pick = fresh.get(rnd.nextInt(fresh.size()));
        }
        Entry e = pick;
        File f = new File(new File(cfg.dir, "nature"), e.file);
        int w = getResources().getDisplayMetrics().widthPixels, h = getResources().getDisplayMetrics().heightPixels;
        io.execute(() -> {
            Bitmap b = decode(f, w, h);
            if (b != null) ui.post(() -> show(e, b));
        });
    }

    private void show(Entry e, Bitmap b) {
        int next = front < 0 ? 0 : 1 - front;
        Scene in = scenes[next];
        in.photo.setImageBitmap(b);
        in.glints.setScene(e.water, glintColor(e.slot));
        in.setAlpha(0f);
        stage.bringChildToFront(in);
        in.startDrift();
        if (!running) in.pause();
        Scene out = front < 0 ? null : scenes[front];
        in.animate().alpha(1f).setDuration(out == null ? 900 : 2500).withLayer().withEndAction(() -> {
            setBackground(null); // a photo now covers everything: no fallback fill under it
            if (out != null) {
                out.stopDrift();
                out.setAlpha(0f);
                out.photo.setImageDrawable(null);
            }
        }).start();
        front = next;
        shownFile = e.file;
        shownSlot = e.slot;
        lastChange = SystemClock.elapsedRealtime();
        mist.setStrength(e.slot);
    }

    private static int glintColor(String slot) {
        switch (slot) {
            case "sunrise":
            case "sunset": return 0xFFFFD9A0; // warm gold
            case "night": return 0xFFB8C8FF;  // faint moonlight silver
            default: return 0xFFFFFFFF;
        }
    }

    private List<Entry> manifest() {
        List<Entry> out = new ArrayList<>();
        File f = new File(new File(cfg.dir, "nature"), "manifest.txt");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] p = line.trim().split("\\s+");
                if (p.length < 3) continue;
                float[] water = null;
                if (p.length >= 6 && !"-".equals(p[2])) {
                    water = new float[] {Float.parseFloat(p[2]), Float.parseFloat(p[3]),
                            Float.parseFloat(p[4]), Float.parseFloat(p[5])};
                }
                out.add(new Entry(p[0], p[1], water));
            }
        } catch (IOException | RuntimeException ignored) {
            // no photos installed yet: the plain dark background shows
        }
        return out;
    }

    private static Bitmap decode(File f, int w, int h) {
        if (!f.isFile()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= w && o.outHeight / (o.inSampleSize * 2) >= h) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private static ValueAnimator loop(ObjectAnimator a, long duration) {
        a.setDuration(duration);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setInterpolator(new AccelerateDecelerateInterpolator());
        a.start();
        return a;
    }

    /** Soft mist drifting slowly across the valley band; one small bitmap, stretched and scrolled. */
    private static final class Mist extends View {
        private final Bitmap fog;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Rect dst = new android.graphics.Rect();
        private boolean running;
        private long started;

        Mist(Context c) {
            super(c);
            fog = makeFog();
            setStrength("day");
        }

        void setStrength(String slot) {
            int a = "sunrise".equals(slot) ? 70 : "night".equals(slot) ? 26 : 44;
            paint.setAlpha(a);
            invalidate();
        }

        private static Bitmap makeFog() {
            int w = 512, h = 128;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            Random r = new Random(11);
            for (int i = 0; i < 22; i++) {
                float cx = r.nextFloat() * w, cy = h * (0.35f + r.nextFloat() * 0.3f), rad = 30 + r.nextFloat() * 60;
                p.setShader(new RadialGradient(cx, cy, rad, 0x80FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                // stretched wide: wisps, not puffs
                c.save();
                c.scale(2.2f, 1f, cx, cy);
                c.drawCircle(cx, cy, rad, p);
                c.restore();
            }
            return b;
        }

        void start() {
            if (running) return;
            running = true;
            started = SystemClock.uptimeMillis();
            invalidate();
        }

        void stop() {
            running = false;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!running) return;
            int w = getWidth(), h = getHeight();
            int bandTop = (int) (h * 0.42f), bandH = (int) (h * 0.34f), span = w * 2;
            float t = (SystemClock.uptimeMillis() - started) / 1000f;
            int off = (int) ((t * w / 140f) % span); // one full pass every ~4.5 minutes
            for (int k = -1; k <= 0; k++) {
                int left = off + k * span;
                dst.set(left, bandTop, left + span, bandTop + bandH);
                canvas.drawBitmap(fog, null, dst, paint);
            }
            postInvalidateOnAnimation();
        }
    }
}
