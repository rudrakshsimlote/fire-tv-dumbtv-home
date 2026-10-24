package tv.dumbtv.home;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.List;

/**
 * Aurora background: three large soft colour blobs drifting and breathing over a dark base,
 * palette picked by time of day, with a dark veil at the bottom so tiles stay readable.
 *
 * Each blob is a 192 px radial-gradient bitmap that the GPU scales up and moves. Animating
 * translation and scale only updates RenderNode properties, so a frame is a few textured quads
 * and nothing is re-rendered on the CPU: smooth, and cheap on Fire OS 6 hardware. Animators are
 * paused (not reset) in {@link #stop}, which {@link Home#onPause} calls, so nothing runs while
 * an app plays.
 */
final class Ambient extends FrameLayout {
    /** base, blob 1, blob 2, blob 3 */
    private static final int[][] PALETTES = {
        {0xFF060A12, 0xFF2F7BFF, 0xFF14C8B4, 0xFF7B5CFF}, // morning: blue, teal, violet
        {0xFF0A0708, 0xFFFF7A2E, 0xFFE8336F, 0xFF6A45E8}, // afternoon/evening: amber, rose, violet
        {0xFF04050B, 0xFF2B43E0, 0xFF8A2FE0, 0xFF0E93A6}, // night: indigo, purple, teal
    };
    private static final float[] STRENGTH = {0.62f, 0.50f, 0.44f};
    /** size (fraction of width), resting centre x, y (fractions of width, height) */
    private static final float[][] SPOTS = {
        {1.05f, 0.18f, 0.10f},
        {0.95f, 0.85f, 0.30f},
        {0.85f, 0.45f, 0.95f},
    };
    private static final long[][] DURATIONS = { // x, y, breathe
        {9_000, 11_000, 6_500},
        {12_000, 8_500, 8_000},
        {14_000, 10_500, 5_500},
    };

    private final ImageView[] blobs = new ImageView[3];
    private final View veil;
    private final List<ValueAnimator> anims = new ArrayList<>();
    private int palette = -1;
    private boolean running;

    Ambient(Context c) {
        super(c);
        for (int i = 0; i < blobs.length; i++) {
            ImageView v = new ImageView(c);
            v.setScaleType(ImageView.ScaleType.FIT_XY);
            blobs[i] = v;
            addView(v);
        }
        veil = new View(c);
        veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x00000000, 0x14000000, 0x8C000000}));
        addView(veil);
        applyPalette();
    }

    private void applyPalette() {
        int p = Config.period();
        if (p == palette) return;
        palette = p;
        int[] pal = PALETTES[p];
        setBackgroundColor(pal[0]);
        for (int i = 0; i < blobs.length; i++) {
            BitmapDrawable d = new BitmapDrawable(getResources(), blob(pal[i + 1], STRENGTH[i]));
            d.setFilterBitmap(true);
            d.setDither(true);
            blobs[i].setImageDrawable(d);
        }
    }

    /** A soft radial blob; the strength is baked into the bitmap so no view alpha layer is needed. */
    private static Bitmap blob(int color, float strength) {
        int s = 192;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        int rgb = color & 0x00FFFFFF;
        int[] alphas = {255, 150, 60, 16, 0};
        int[] colors = new int[alphas.length];
        for (int i = 0; i < alphas.length; i++) colors[i] = ((int) (alphas[i] * strength) << 24) | rgb;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(s / 2f, s / 2f, s / 2f, colors,
                new float[] {0f, 0.3f, 0.6f, 0.85f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawRect(0, 0, s, s, p);
        return b;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(w, h);
        for (int i = 0; i < blobs.length; i++) {
            int size = (int) (w * SPOTS[i][0]);
            int exact = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            blobs[i].measure(exact, exact);
        }
        veil.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        for (int i = 0; i < blobs.length; i++) {
            int size = blobs[i].getMeasuredWidth();
            int x = (int) (w * SPOTS[i][1]) - size / 2, y = (int) (h * SPOTS[i][2]) - size / 2;
            blobs[i].layout(x, y, x + size, y + size);
        }
        veil.layout(0, 0, w, h);
        if (changed && running) restart();
    }

    void start() {
        applyPalette();
        if (running) return;
        running = true;
        if (anims.isEmpty()) build();
        else for (ValueAnimator a : anims) a.resume();
    }

    void stop() {
        running = false;
        for (ValueAnimator a : anims) a.pause();
    }

    private void restart() {
        for (ValueAnimator a : anims) a.cancel();
        anims.clear();
        build();
    }

    private void build() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return; // onLayout builds them once there is a size
        for (int i = 0; i < blobs.length; i++) {
            ImageView v = blobs[i];
            float ax = w * 0.22f, ay = h * 0.26f;
            anims.add(loop(ObjectAnimator.ofFloat(v, "translationX", -ax, ax), DURATIONS[i][0]));
            anims.add(loop(ObjectAnimator.ofFloat(v, "translationY", ay, -ay), DURATIONS[i][1]));
            ObjectAnimator sx = ObjectAnimator.ofFloat(v, "scaleX", 0.78f, 1.25f);
            ObjectAnimator sy = ObjectAnimator.ofFloat(v, "scaleY", 0.78f, 1.25f);
            anims.add(loop(sx, DURATIONS[i][2]));
            anims.add(loop(sy, DURATIONS[i][2]));
        }
    }

    private static ValueAnimator loop(ObjectAnimator a, long duration) {
        a.setDuration(duration);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setInterpolator(new AccelerateDecelerateInterpolator());
        a.start();
        return a;
    }
}
