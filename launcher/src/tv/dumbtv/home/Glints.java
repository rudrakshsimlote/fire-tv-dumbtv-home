package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Sun glints on water: small sparkles that flash briefly at random moments, the way light catches
 * ripples, placed only inside the photo's water region. One white sparkle bitmap, tinted per scene.
 */
final class Glints extends View {
    private static final int COUNT = 34;

    private final float[] x = new float[COUNT], y = new float[COUNT], size = new float[COUNT];
    private final float[] speed = new float[COUNT], phase = new float[COUNT];
    private final Bitmap sparkle;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private final Random rnd = new Random();
    private float[] region; // x0, y0, x1, y1 as fractions, or null for no water
    private boolean running;
    private long started;

    Glints(Context c) {
        super(c);
        sparkle = makeSparkle();
    }

    /** Water region as fractions of the view, or null; color tints the sparkles. */
    void setScene(float[] waterRegion, int color) {
        region = waterRegion;
        paint.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY));
        float dp = Ui.dp(getContext(), 1);
        for (int i = 0; i < COUNT; i++) {
            x[i] = rnd.nextFloat();
            y[i] = rnd.nextFloat();
            size[i] = (2.5f + rnd.nextFloat() * 4.5f) * dp;
            speed[i] = 0.35f + rnd.nextFloat() * 0.9f;
            phase[i] = rnd.nextFloat() * 6.283f;
        }
        invalidate();
    }

    private static Bitmap makeSparkle() {
        int s = 48;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(s / 2f, s / 2f, s / 2f, new int[] {0xFFFFFFFF, 0x66FFFFFF, 0x00FFFFFF},
                new float[] {0f, 0.25f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(s / 2f, s / 2f, s / 2f, p);
        Paint ray = new Paint(Paint.ANTI_ALIAS_FLAG);
        ray.setColor(0xCCFFFFFF);
        c.drawRect(s * 0.47f, 0, s * 0.53f, s, ray); // four-point star: thin cross through the glow
        c.drawRect(0, s * 0.47f, s, s * 0.53f, ray);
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
        if (!running || region == null) return;
        int w = getWidth(), h = getHeight();
        float t = (SystemClock.uptimeMillis() - started) / 1000f;
        float x0 = region[0] * w, y0 = region[1] * h, rw = (region[2] - region[0]) * w, rh = (region[3] - region[1]) * h;
        for (int i = 0; i < COUNT; i++) {
            // sharp brief flash: only the top of a sine wave, raised to a high power
            float s = (float) Math.sin(t * speed[i] + phase[i]);
            if (s <= 0.6f) continue;
            float a = (float) Math.pow((s - 0.6f) / 0.4f, 3);
            paint.setAlpha((int) (235 * a));
            float cx = x0 + x[i] * rw, cy = y0 + y[i] * rh, sz = size[i] * (0.6f + 0.6f * a);
            r.set(cx - sz, cy - sz, cx + sz, cy + sz);
            canvas.drawBitmap(sparkle, null, r, paint);
        }
        postInvalidateOnAnimation();
    }
}
