package tv.dumbtv.home;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Random;

/**
 * Snow at three depths for the holiday screensaver: small, faint, slow flakes far back, and
 * larger, brighter, faster ones close up, each swaying on its own rhythm. The depth comes from
 * size, speed and opacity together, not blur — BlurMaskFilter isn't GPU-accelerated on Android
 * 7.1, so the nearest flakes get a faint wider circle behind them instead of a real soft edge.
 */
final class Snow extends View {
    private static final int COUNT = 96;
    private final float[] x = new float[COUNT], y = new float[COUNT], r = new float[COUNT];
    private final float[] speed = new float[COUNT], amp = new float[COUNT], freq = new float[COUNT];
    private final float[] phase = new float[COUNT], alpha = new float[COUNT];
    private final int[] layer = new int[COUNT];
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random(12);
    private final float dp;
    private TimeAnimator anim;
    private float t;
    private boolean seeded;

    Snow(Context c) {
        super(c);
        dp = Ui.dp(c, 1);
        core.setColor(0xFFFFFFFF);
        halo.setColor(0xFFFFFFFF);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        for (int i = 0; i < COUNT; i++) seed(i, w, h, true);
        seeded = true;
    }

    private void seed(int i, int w, int h, boolean anywhere) {
        int l = i % 3;
        layer[i] = l;
        float f = rnd.nextFloat();
        if (l == 0) {
            r[i] = (1.0f + f * 0.9f) * dp;
            speed[i] = (16f + rnd.nextFloat() * 12f) * dp;
            alpha[i] = 0.30f + rnd.nextFloat() * 0.25f;
        } else if (l == 1) {
            r[i] = (2.0f + f * 1.2f) * dp;
            speed[i] = (32f + rnd.nextFloat() * 16f) * dp;
            alpha[i] = 0.55f + rnd.nextFloat() * 0.25f;
        } else {
            r[i] = (3.4f + f * 2.2f) * dp;
            speed[i] = (58f + rnd.nextFloat() * 26f) * dp;
            alpha[i] = 0.70f + rnd.nextFloat() * 0.22f;
        }
        amp[i] = (6f + rnd.nextFloat() * 18f) * dp * (0.6f + l * 0.3f);
        freq[i] = 0.35f + rnd.nextFloat() * 0.7f;
        phase[i] = rnd.nextFloat() * 6.283f;
        x[i] = rnd.nextFloat() * w;
        y[i] = anywhere ? rnd.nextFloat() * h : -r[i] * 3 - rnd.nextFloat() * 60f * dp;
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
                if (y[i] > h + r[i] * 3) seed(i, getWidth(), h, false);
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
            if (layer[i] == 2) {
                // Kept tight and faint: a wider, stronger halo read as a gray ring around each
                // flake against dark clothing on the real TV, not as softness.
                halo.setAlpha((int) (alpha[i] * 22));
                c.drawCircle(px, y[i], r[i] * 1.6f, halo);
            }
            core.setAlpha((int) (alpha[i] * 255));
            c.drawCircle(px, y[i], r[i], core);
        }
    }
}
