package tv.dumbtv.home;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.View;

import java.util.Random;

/**
 * Falling snowflakes for the holiday screensaver: real six-armed crystals, not dots. Three flake
 * designs are drawn once into small bitmaps and reused for every flake, since drawing each arm and
 * branch every frame would be too much for the stick. Each flake spins slowly and tilts as it
 * tumbles (its width breathes, like a flat crystal turning in the air) while it sways down.
 *
 * Three depths, as before: small, faint, slow flakes far back; bigger, brighter, faster ones up
 * close. Depth comes from size, speed and opacity together — BlurMaskFilter isn't GPU-accelerated
 * on Android 7.1, so the softness is baked into the bitmaps as a faint wide stroke under each arm.
 */
final class Snow extends View {
    private static final int COUNT = 72;
    private static final int SPRITE = 96;
    private static Bitmap[] sprites;

    private final float[] x = new float[COUNT], y = new float[COUNT], size = new float[COUNT];
    private final float[] speed = new float[COUNT], amp = new float[COUNT], freq = new float[COUNT];
    private final float[] phase = new float[COUNT], alpha = new float[COUNT];
    private final float[] angle = new float[COUNT], spin = new float[COUNT], tumble = new float[COUNT];
    private final int[] layer = new int[COUNT], design = new int[COUNT];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix m = new Matrix();
    private final Random rnd = new Random(12);
    private final float dp;
    private TimeAnimator anim;
    private float t;
    private boolean seeded;

    Snow(Context c) {
        super(c);
        dp = Ui.dp(c, 1);
        if (sprites == null) sprites = new Bitmap[] {crystal(0), crystal(1), crystal(2)};
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        for (int i = 0; i < COUNT; i++) seed(i, w, h, true);
        seeded = true;
    }

    private void seed(int i, int w, int h, boolean anywhere) {
        int l = i % 3;
        layer[i] = l;
        design[i] = rnd.nextInt(3);
        float f = rnd.nextFloat();
        if (l == 0) {
            size[i] = (7f + f * 4f) * dp;
            speed[i] = (16f + rnd.nextFloat() * 12f) * dp;
            alpha[i] = 0.35f + rnd.nextFloat() * 0.25f;
        } else if (l == 1) {
            size[i] = (13f + f * 6f) * dp;
            speed[i] = (30f + rnd.nextFloat() * 16f) * dp;
            alpha[i] = 0.60f + rnd.nextFloat() * 0.22f;
        } else {
            size[i] = (22f + f * 12f) * dp;
            speed[i] = (52f + rnd.nextFloat() * 24f) * dp;
            alpha[i] = 0.78f + rnd.nextFloat() * 0.2f;
        }
        amp[i] = (6f + rnd.nextFloat() * 18f) * dp * (0.6f + l * 0.3f);
        freq[i] = 0.35f + rnd.nextFloat() * 0.7f;
        phase[i] = rnd.nextFloat() * 6.283f;
        angle[i] = rnd.nextFloat() * 60f;
        spin[i] = (8f + rnd.nextFloat() * 30f) * (rnd.nextBoolean() ? 1 : -1);
        tumble[i] = 0.4f + rnd.nextFloat() * 0.9f;
        x[i] = rnd.nextFloat() * w;
        y[i] = anywhere ? rnd.nextFloat() * h : -size[i] - rnd.nextFloat() * 60f * dp;
    }

    void start() {
        if (anim != null) return;
        anim = new TimeAnimator();
        anim.setTimeListener((a, total, dt) -> {
            float s = Math.min(dt, 50) / 1000f;
            t += s;
            int h = getHeight();
            for (int i = 0; i < COUNT; i++) {
                y[i] += speed[i] * s;
                angle[i] += spin[i] * s;
                if (y[i] > h + size[i]) seed(i, getWidth(), h, false);
            }
            invalidate();
        });
        anim.start();
    }

    void stop() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!seeded) return;
        for (int i = 0; i < COUNT; i++) {
            float px = x[i] + (float) Math.sin(t * freq[i] + phase[i]) * amp[i];
            float s = size[i] / SPRITE;
            // The tilt: a flat crystal turning edge-on narrows, then opens again.
            float tilt = 0.55f + 0.45f * Math.abs((float) Math.cos(t * tumble[i] + phase[i]));
            m.reset();
            m.postTranslate(-SPRITE / 2f, -SPRITE / 2f);
            m.postRotate(angle[i]);
            m.postScale(s * tilt, s);
            m.postTranslate(px, y[i]);
            paint.setAlpha((int) (alpha[i] * 255));
            c.drawBitmap(sprites[design[i]], m, paint);
        }
    }

    /** One six-armed snow crystal, drawn once: a soft wide stroke under a crisp one. */
    private static Bitmap crystal(int kind) {
        Bitmap b = Bitmap.createBitmap(SPRITE, SPRITE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float cx = SPRITE / 2f, arm = SPRITE * 0.44f;
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setColor(0x38FFFFFF);
        glow.setStrokeWidth(SPRITE * 0.085f);
        Paint line = new Paint(glow);
        line.setColor(0xFFFFFFFF);
        line.setStrokeWidth(SPRITE * 0.034f);
        for (Paint p : new Paint[] {glow, line}) {
            for (int k = 0; k < 6; k++) {
                c.save();
                c.rotate(k * 60f, cx, cx);
                c.drawLine(cx, cx, cx, cx - arm, p);
                if (kind == 0) {
                    // Fern-like: two pairs of side branches on each arm.
                    branch(c, p, cx, cx - arm * 0.45f, arm * 0.24f);
                    branch(c, p, cx, cx - arm * 0.72f, arm * 0.16f);
                } else if (kind == 1) {
                    // Plate-like: one long pair of branches and a small diamond at the tip.
                    branch(c, p, cx, cx - arm * 0.55f, arm * 0.30f);
                    c.drawLine(cx, cx - arm, cx - arm * 0.08f, cx - arm * 0.88f, p);
                    c.drawLine(cx, cx - arm, cx + arm * 0.08f, cx - arm * 0.88f, p);
                } else {
                    // Starry: three short pairs, getting smaller toward the tip.
                    branch(c, p, cx, cx - arm * 0.35f, arm * 0.14f);
                    branch(c, p, cx, cx - arm * 0.58f, arm * 0.18f);
                    branch(c, p, cx, cx - arm * 0.80f, arm * 0.10f);
                }
                c.restore();
            }
        }
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cx, SPRITE * 0.045f, dot);
        return b;
    }

    /** A pair of side branches angled up and out from the arm at (x, y). */
    private static void branch(Canvas c, Paint p, float x, float y, float len) {
        float dx = len * 0.866f, dy = len * 0.5f;
        c.drawLine(x, y, x - dx, y - dy, p);
        c.drawLine(x, y, x + dx, y - dy, p);
    }
}
