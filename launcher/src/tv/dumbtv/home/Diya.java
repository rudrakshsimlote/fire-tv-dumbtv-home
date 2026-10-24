package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * A diya drawn in code: maroon clay bowl with a gold rim and dot pattern, an oil surface, a
 * flickering teardrop flame with a bright core, a pulsing glow, and three twinkling sparkles.
 * All shaders are built once per size; a frame only moves paths and alphas.
 */
final class Diya extends View {
    /** x, y, size (fractions of height for size), twinkle phase */
    private static final float[][] STARS = {
        {0.10f, 0.30f, 0.075f, 0f},
        {0.88f, 0.20f, 0.095f, 1.7f},
        {0.80f, 0.46f, 0.055f, 3.1f},
    };

    private final Paint bowl = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint oil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flame = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path flamePath = new Path(), corePath = new Path(), star = new Path();
    private final RectF oval = new RectF();
    private boolean running;
    private long started;
    private float haloR, phase;

    Diya(Context c) {
        super(c);
        rim.setStyle(Paint.Style.STROKE);
        rim.setColor(0xFFFFD58A);
        gold.setColor(0xFFFFD58A);
        core.setColor(0xF2FFF8E1);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        bowl.setShader(new LinearGradient(0, h * 0.62f, 0, h, 0xFFA3334A, 0xFF4A0F1F, Shader.TileMode.CLAMP));
        oil.setShader(new LinearGradient(0, h * 0.57f, 0, h * 0.71f, 0xFFFFC65C, 0xFFE0791C, Shader.TileMode.CLAMP));
        flame.setShader(new LinearGradient(0, h * 0.02f, 0, h * 0.62f,
                new int[] {0xFFFF7A1A, 0xFFFFB52E, 0xFFFFE694}, new float[] {0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
        // The halo must fade to nothing inside the view: a radius past the edges got clipped
        // into a visible square.
        haloR = Math.min(w * 0.5f, h * 0.44f);
        halo.setShader(new RadialGradient(w * 0.5f, h * 0.44f, haloR,
                new int[] {0x8CFFAE45, 0x33FF8A1E, 0x00FF8A1E}, new float[] {0f, 0.5f, 1f},
                Shader.TileMode.CLAMP));
        rim.setStrokeWidth(Math.max(1.5f, h * 0.02f));
    }

    void start() {
        if (running) return;
        running = true;
        started = SystemClock.uptimeMillis();
        invalidate();
    }

    /** Offsets this lamp's flicker, in seconds, so two diyas side by side don't move in step. */
    void setPhase(float seconds) {
        phase = seconds;
    }

    void stop() {
        running = false;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = phase + (running ? (SystemClock.uptimeMillis() - started) / 1000f : 0f);
        float cx = w * 0.5f, rimY = h * 0.64f;

        halo.setAlpha((int) (255 * (0.82f + 0.18f * (float) Math.sin(t * 4.3f))));
        c.drawCircle(cx, h * 0.44f, haloR, halo);

        for (float[] s : STARS) {
            float tw = 0.5f + 0.5f * (float) Math.sin(t * 2.2f + s[3]);
            gold.setAlpha((int) (255 * (0.35f + 0.65f * tw)));
            drawStar(c, s[0] * w, s[1] * h, s[2] * h * (0.8f + 0.25f * tw));
        }
        gold.setAlpha(255);

        float sway = (float) (Math.sin(t * 2.3) * 0.035 + Math.sin(t * 5.7) * 0.012) * w;
        float stretch = 1f + 0.06f * (float) Math.sin(t * 3.9f) + 0.03f * (float) Math.sin(t * 9.1f);
        float base = h * 0.62f, tipY = base - h * 0.54f * stretch;
        teardrop(flamePath, cx, base, cx + sway, tipY, w * 0.13f);
        c.drawPath(flamePath, flame);
        teardrop(corePath, cx, base - h * 0.02f, cx + sway * 0.6f, base - (base - tipY) * 0.45f, w * 0.055f);
        c.drawPath(corePath, core);

        oval.set(w * 0.04f, h * 0.30f, w * 0.96f, h * 0.98f);
        c.drawArc(oval, 0, 180, true, bowl);
        oval.set(w * 0.04f, h * 0.575f, w * 0.96f, h * 0.705f);
        c.drawOval(oval, oil);
        c.drawOval(oval, rim);

        float rx = w * 0.46f * 0.84f, ry = h * 0.34f * 0.52f, dot = Math.max(1.2f, h * 0.02f);
        for (int k = 0; k <= 10; k++) {
            double a = Math.toRadians(22 + k * 13.6);
            c.drawCircle(cx + (float) Math.cos(a) * rx, rimY + (float) Math.sin(a) * ry, dot, gold);
        }
        c.drawCircle(cx, h * 0.845f, h * 0.06f, rim);
        c.drawCircle(cx, h * 0.845f, h * 0.024f, gold);

        if (running) postInvalidateOnAnimation();
    }

    /** A flame shape: rounded base at (cx, baseY), tapering to a point at (tipX, tipY). */
    private static void teardrop(Path p, float cx, float baseY, float tipX, float tipY, float half) {
        float span = baseY - tipY;
        p.reset();
        p.moveTo(tipX, tipY);
        p.cubicTo(tipX + half * 0.35f, tipY + span * 0.3f, cx + half * 1.15f, baseY - span * 0.25f, cx, baseY);
        p.cubicTo(cx - half * 1.15f, baseY - span * 0.25f, tipX - half * 0.35f, tipY + span * 0.3f, tipX, tipY);
        p.close();
    }

    /** A four-pointed sparkle with concave sides. */
    private void drawStar(Canvas c, float x, float y, float s) {
        star.reset();
        star.moveTo(x, y - s);
        star.quadTo(x, y, x + s, y);
        star.quadTo(x, y, x, y + s);
        star.quadTo(x, y, x - s, y);
        star.quadTo(x, y, x, y - s);
        star.close();
        c.drawPath(star, gold);
    }
}
