package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Warm embers, like diya light, rising from the bottom of the screen. Each is one small
 * pre-rendered glow bitmap drawn at its own size and alpha, so a frame is a few dozen textured
 * quads. They fade out by the lower third so they never drift across faces in the photo.
 */
final class Embers extends View {
    private static final int COUNT = 28;

    private final float[] x0 = new float[COUNT], speed = new float[COUNT], phase = new float[COUNT];
    private final float[] size = new float[COUNT], sway = new float[COUNT];
    private final Bitmap glow;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private boolean running;
    private long started;

    Embers(Context c) {
        super(c);
        Random rnd = new Random(7);
        for (int i = 0; i < COUNT; i++) {
            x0[i] = rnd.nextFloat();
            speed[i] = 0.035f + rnd.nextFloat() * 0.05f; // fraction of the rise per second
            phase[i] = rnd.nextFloat();
            size[i] = Ui.dp(c, 3) + rnd.nextFloat() * Ui.dp(c, 9);
            sway[i] = Ui.dp(c, 6) + rnd.nextFloat() * Ui.dp(c, 16);
        }
        glow = makeGlow();
    }

    private static Bitmap makeGlow() {
        int s = 64;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(s / 2f, s / 2f, s / 2f,
                new int[] {0xFFFFF1C2, 0xCCFFB347, 0x40FF7A1A, 0x00FF7A1A},
                new float[] {0f, 0.22f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawRect(0, 0, s, s, p);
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
        float t = (SystemClock.uptimeMillis() - started) / 1000f;
        for (int i = 0; i < COUNT; i++) {
            float p = (phase[i] + t * speed[i] * 0.25f) % 1f;
            float y = h * 1.05f - p * h * 1.15f;
            float x = x0[i] * w + (float) Math.sin(t * 0.6f + phase[i] * 6.283f) * sway[i];
            float fade = p < 0.12f ? p / 0.12f : p > 0.45f ? Math.max(0f, (0.65f - p) / 0.2f) : 1f;
            if (fade <= 0f) continue;
            float twinkle = 0.7f + 0.3f * (float) Math.sin(t * 3f + i);
            paint.setAlpha((int) (255 * fade * twinkle * 0.9f));
            float s = size[i];
            r.set(x - s, y - s, x + s, y + s);
            canvas.drawBitmap(glow, null, r, paint);
        }
        postInvalidateOnAnimation();
    }
}
