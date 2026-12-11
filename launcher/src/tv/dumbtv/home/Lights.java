package tv.dumbtv.home;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Holiday string lights swagged across the top of the screen in three dips. Every bulb twinkles
 * on its own speed and phase, and its glow is a few stacked translucent circles (no blur on this
 * Android version), brightening and fading with the bulb.
 */
final class Lights extends View {
    private static final int SWAGS = 3, PER_SWAG = 7;
    private static final int[] COLORS = {0xFFFFE2A8, 0xFFFF5A52, 0xFF56D68E, 0xFFFFC24A, 0xFF62A8FF};
    private final int count = SWAGS * PER_SWAG;
    private final float[] bx = new float[count], by = new float[count];
    private final float[] speed = new float[count], phase = new float[count];
    private final Paint wire = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bulb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint socket = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private final float dp;
    private TimeAnimator anim;
    private float t;

    Lights(Context c) {
        super(c);
        dp = Ui.dp(c, 1);
        wire.setStyle(Paint.Style.STROKE);
        wire.setStrokeWidth(1.6f * dp);
        wire.setColor(0xD914181F);
        socket.setColor(0xFF242A35);
        shine.setColor(0xFFFFFFFF);
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < count; i++) {
            speed[i] = 0.7f + r.nextFloat() * 1.6f;
            phase[i] = r.nextFloat() * 6.283f;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        path.reset();
        // Shallow and high: deeper swags dipped onto the tops of heads in a real family photo.
        float top = 4f * dp, sag = 24f * dp, seg = w / (float) SWAGS;
        for (int s = 0; s < SWAGS; s++) {
            float x0 = s * seg, x1 = x0 + seg, cx = (x0 + x1) / 2f, cy = top + sag * 2f;
            path.moveTo(x0, top);
            path.quadTo(cx, cy, x1, top);
            for (int k = 0; k < PER_SWAG; k++) {
                float u = (k + 0.5f) / PER_SWAG;
                int i = s * PER_SWAG + k;
                // Point on the quadratic curve at u.
                float a = (1 - u) * (1 - u), b = 2 * (1 - u) * u, cc = u * u;
                bx[i] = a * x0 + b * cx + cc * x1;
                by[i] = a * top + b * cy + cc * top;
            }
        }
    }

    void start() {
        if (anim != null) return;
        anim = new TimeAnimator();
        anim.setTimeListener((a, total, dt) -> {
            t = total / 1000f;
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
        c.drawPath(path, wire);
        for (int i = 0; i < count; i++) {
            float b = 0.62f + 0.38f * (float) Math.sin(t * speed[i] + phase[i]);
            int color = COLORS[i % COLORS.length] & 0x00FFFFFF;
            float cx = bx[i], cy = by[i] + 11f * dp;
            for (int g = 4; g >= 1; g--) {
                glow.setColor(color | ((int) (b * (0.05f + 0.035f * (5 - g)) * 255) << 24));
                c.drawCircle(cx, cy, (6f + g * 4.5f) * dp, glow);
            }
            oval.set(cx - 4.6f * dp, cy - 6.8f * dp, cx + 4.6f * dp, cy + 6.8f * dp);
            bulb.setColor(color | ((int) ((0.55f + 0.45f * b) * 255) << 24));
            c.drawOval(oval, bulb);
            shine.setAlpha((int) (b * 150));
            c.drawCircle(cx - 1.6f * dp, cy - 2.6f * dp, 1.5f * dp, shine);
            oval.set(cx - 2.6f * dp, by[i] - 1f * dp, cx + 2.6f * dp, by[i] + 5f * dp);
            c.drawRoundRect(oval, 1.2f * dp, 1.2f * dp, socket);
        }
    }
}
