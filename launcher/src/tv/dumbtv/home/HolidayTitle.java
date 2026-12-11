package tv.dumbtv.home;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.View;

import java.util.Random;

/**
 * The holiday screensaver's caption, drawn in one view with no box behind it: a big gold-foil
 * italic, bottom center, readable over any photo thanks to a soft elliptical shade that fades to
 * nothing well before its edge, plus a drop shadow on the letters.
 *
 * It arrives by being "penned" left to right with a small spark at the nib. After that a shine
 * sweeps across it every few seconds and starbursts pop exactly where the shine is passing over the
 * letters. Snow settles on the flat tops of the letters, starting as a dusting and thickening over
 * the first few minutes. An ornament hangs off the end of the last word, swinging on real spring
 * physics: it settles slowly on its own, gets a small push whenever the minute changes, and the
 * occasional breeze.
 */
final class HolidayTitle extends View {
    private static final float REVEAL_S = 2.4f, SHINE_PERIOD_S = 6f, SHINE_SWEEP_S = 2f;
    private static final float SNOW_FULL_S = 240f;
    private static final int GLINTS = 10;

    private final float dp;
    private final TextPaint fill = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint shine = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint clock = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bauble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gleam = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path starPath = new Path(), snowPath = new Path();
    private final Matrix shineMatrix = new Matrix();
    private final Random rnd = new Random();
    private final Spring swing = new Spring(7f, 0.35f);

    private String text = "Happy Holidays", time = "";
    private float textW, textLeft, baseline, capH, band;
    private float shadeX, shadeY, shadeRx, shadeRy;
    private float[] topY, noise; // letter-top offset from the baseline per 2px column; NaN = no letter
    private LinearGradient shineShader;
    private TimeAnimator anim;
    private float t, lastSnowBuild = -10f, nextBreeze;
    private boolean kicked;
    private final float[] gx = new float[GLINTS], gy = new float[GLINTS], age = new float[GLINTS],
            size = new float[GLINTS];
    private float lastSpawn;

    HolidayTitle(Context c) {
        super(c);
        dp = Ui.dp(c, 1);
        Typeface face;
        try {
            face = Typeface.createFromAsset(c.getAssets(), "fonts/PlayfairDisplay-SemiBoldItalic.ttf");
        } catch (RuntimeException e) {
            face = Typeface.create("serif", Typeface.BOLD_ITALIC);
        }
        fill.setTypeface(face);
        shine.setTypeface(face);
        fill.setShadowLayer(14 * dp, 0, 4 * dp, 0x99000000);
        // Same italic and gold foil as the caption, so the time reads as part of the same lockup.
        clock.setTypeface(face);
        clock.setTextSize(30 * dp);
        clock.setTextAlign(Paint.Align.CENTER);
        clock.setShadowLayer(8 * dp, 0, 1 * dp, 0xB3000000);
        snow.setColor(0xFFF6F9FF);
        star.setColor(0xFFFFF8E4);
        gold.setColor(0xFFE2C27E);
        bauble.setColor(0xFFC42A3F);
        gleam.setColor(0xFFFFFFFF);
        starPath.moveTo(0, -1);
        starPath.lineTo(0.17f, -0.17f);
        starPath.lineTo(1, 0);
        starPath.lineTo(0.17f, 0.17f);
        starPath.lineTo(0, 1);
        starPath.lineTo(-0.17f, 0.17f);
        starPath.lineTo(-1, 0);
        starPath.lineTo(-0.17f, -0.17f);
        starPath.close();
    }

    void setCaption(String caption) {
        text = caption == null || caption.trim().isEmpty() ? "Happy Holidays" : caption.trim();
        if (getWidth() > 0) layoutText(getWidth(), getHeight());
    }

    void setTime(String now) {
        if (!now.equals(time) && !time.isEmpty() && anim != null) swing.kick(rnd.nextBoolean() ? 0.4f : -0.4f);
        time = now;
        invalidate();
    }

    void start() {
        if (anim != null) return;
        t = 0f;
        kicked = false;
        lastSnowBuild = -10f;
        nextBreeze = 30f;
        snowPath.reset();
        swing.snapTo(0f);
        for (int i = 0; i < GLINTS; i++) age[i] = -1f;
        anim = new TimeAnimator();
        anim.setTimeListener((a, total, dtMs) -> step(Math.min(dtMs, 50) / 1000f));
        anim.start();
    }

    void stop() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        layoutText(w, h);
    }

    private void layoutText(int w, int h) {
        float size = 92 * dp;
        fill.setTextSize(size);
        textW = fill.measureText(text);
        if (textW > w * 0.86f) {
            size *= w * 0.86f / textW;
            fill.setTextSize(size);
            textW = fill.measureText(text);
        }
        shine.setTextSize(size);
        Paint.FontMetrics fm = fill.getFontMetrics();
        capH = -fm.ascent * 0.72f;
        textLeft = (w - textW) / 2f;
        baseline = h - 74 * dp;
        float top = baseline + fm.ascent;
        fill.setShader(new LinearGradient(0, top, 0, baseline + fm.descent,
                new int[] {0xFFFFF3CF, 0xFFF3D58C, 0xFFD3A24B, 0xFFB68232, 0xFFEAC97B},
                new float[] {0f, 0.32f, 0.62f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        band = Math.max(textW * 0.13f, 56 * dp);
        shineShader = new LinearGradient(-band, 0, band, 0,
                new int[] {0x00FFFFFF, 0xD9FFF9E8, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        shine.setShader(shineShader);
        clock.setShader(new LinearGradient(0, baseline + 28 * dp, 0, baseline + 58 * dp,
                new int[] {0xFFFFF3CF, 0xFFF0CF82, 0xFFC7943F}, new float[] {0f, 0.5f, 1f},
                Shader.TileMode.CLAMP));
        // An ellipse that fades fully to nothing inside this view: the first version was a circle
        // wider than the view was tall, so the view's top edge sliced through it and left a faint
        // straight-edged "box" over the photo.
        shadeX = w / 2f;
        shadeY = baseline - capH * 0.2f;
        shadeRx = textW * 0.72f;
        shadeRy = Math.min(170 * dp, shadeY - 16 * dp);
        shade.setShader(new RadialGradient(0, 0, shadeRx,
                new int[] {0x8C000000, 0x66000000, 0x2B000000, 0x00000000},
                new float[] {0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        buildProfile(fm);
        lastSnowBuild = -10f;
    }

    /** Renders the caption small, once, and records where the top of the ink is in each column, so
     * snow and glints know where the letters actually are. */
    private void buildProfile(Paint.FontMetrics fm) {
        int bw = (int) Math.ceil(textW / 2f) + 4, bh = (int) Math.ceil((fm.descent - fm.ascent) / 2f) + 4;
        Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8);
        Canvas c = new Canvas(b);
        c.scale(0.5f, 0.5f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(fill.getTypeface());
        p.setTextSize(fill.getTextSize());
        c.drawText(text, 0, -fm.ascent, p);
        topY = new float[bw];
        noise = new float[bw];
        float n = rnd.nextFloat();
        for (int x = 0; x < bw; x++) {
            topY[x] = Float.NaN;
            for (int y = 0; y < bh; y++) {
                if ((b.getPixel(x, y) >>> 24) > 120) {
                    topY[x] = y * 2f + fm.ascent;
                    break;
                }
            }
            n += (rnd.nextFloat() - 0.5f) * 0.35f;
            n = Math.max(0f, Math.min(1f, n));
            noise[x] = 0.55f + 0.45f * n;
        }
        b.recycle();
    }

    private void step(float dt) {
        // TimeAnimator.start() runs its first frame synchronously, which can be before this view
        // has been laid out (no size, so no shaders yet). That crashed the screensaver, and with it
        // the whole launcher, on the first real run; nothing advances until layout has happened.
        if (shineShader == null || topY == null) return;
        t += dt;
        float reveal = Math.min(1f, t / REVEAL_S);
        if (reveal >= 1f && !kicked) {
            kicked = true;
            swing.kick(0.7f);
        }
        if (t > nextBreeze) {
            swing.kick((rnd.nextFloat() - 0.5f) * 0.4f);
            nextBreeze = t + 25f + rnd.nextFloat() * 20f;
        }
        swing.step(dt);
        // Shine: one sweep every SHINE_PERIOD_S once the text is fully written.
        float sx = -1e5f;
        if (reveal >= 1f) {
            float p = (t - REVEAL_S) % SHINE_PERIOD_S;
            if (p < SHINE_SWEEP_S) {
                float s = p / SHINE_SWEEP_S;
                s = s * s * (3 - 2 * s);
                sx = textLeft - band + (textW + 2 * band) * s;
                spawnGlints(sx);
            }
        }
        shineMatrix.setTranslate(sx, 0);
        shineShader.setLocalMatrix(shineMatrix);
        for (int i = 0; i < GLINTS; i++) if (age[i] >= 0f) age[i] = age[i] + dt > 0.75f ? -1f : age[i] + dt;
        if (reveal >= 1f && t - lastSnowBuild > 1.5f) buildSnow();
        invalidate();
    }

    private void spawnGlints(float sx) {
        if (topY == null || t - lastSpawn < 0.14f || sx < textLeft || sx > textLeft + textW) return;
        int col = (int) ((sx - textLeft) / 2f);
        if (col < 0 || col >= topY.length || Float.isNaN(topY[col])) return;
        for (int i = 0; i < GLINTS; i++) {
            if (age[i] < 0f) {
                age[i] = 0f;
                gx[i] = sx + (rnd.nextFloat() - 0.5f) * band * 0.5f;
                gy[i] = baseline + topY[col] * rnd.nextFloat() * 0.85f;
                size[i] = (8 + rnd.nextFloat() * 8) * dp;
                lastSpawn = t;
                return;
            }
        }
    }

    /** Snow on the flat tops of the letters, deepening over the first few minutes. Rebuilt every
     * second and a half rather than every frame, since it grows far too slowly to need more. */
    private void buildSnow() {
        lastSnowBuild = t;
        snowPath.reset();
        if (topY == null) return;
        float grow = Math.min(1f, (t - REVEAL_S) / SNOW_FULL_S);
        float depth = (0.8f + 4.6f * (float) Math.pow(grow, 0.7)) * dp;
        int run = -1;
        for (int x = 1; x < topY.length; x++) {
            boolean flat = x + 1 < topY.length && !Float.isNaN(topY[x]) && !Float.isNaN(topY[x - 1])
                    && !Float.isNaN(topY[x + 1]) && Math.abs(topY[x + 1] - topY[x - 1]) < 4.5f;
            if (flat && run < 0) run = x;
            if ((!flat || x == topY.length - 1) && run >= 0) {
                int end = flat ? x : x - 1;
                if (end - run >= 2) {
                    snowPath.moveTo(textLeft + run * 2f, baseline + topY[run] + 1);
                    for (int i = run; i <= end; i++) {
                        float edge = Math.min(1f, Math.min(i - run, end - i) / 3f);
                        snowPath.lineTo(textLeft + i * 2f, baseline + topY[i] - depth * noise[i] * edge);
                    }
                    for (int i = end; i >= run; i--) snowPath.lineTo(textLeft + i * 2f, baseline + topY[i] + 1);
                    snowPath.close();
                }
                run = -1;
            }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (topY == null) return;
        float reveal = Math.min(1f, t / REVEAL_S);
        float eased = 1f - (1f - reveal) * (1f - reveal);
        c.save();
        c.translate(shadeX, shadeY);
        c.scale(1f, shadeRy / shadeRx);
        c.drawCircle(0, 0, shadeRx, shade);
        c.restore();

        c.save();
        float edge = textLeft - 30 * dp + (textW + 70 * dp) * eased;
        c.clipRect(0, 0, edge, getHeight());
        c.drawText(text, textLeft, baseline, fill);
        c.drawText(text, textLeft, baseline, shine);
        c.drawPath(snowPath, snow);
        c.restore();

        if (reveal < 1f) {
            // The nib: a spark riding the edge of the reveal.
            float ny = baseline - capH * (0.45f + 0.25f * (float) Math.sin(t * 9));
            drawStar(c, edge, ny, 11 * dp, t * 200, 1f);
        }
        for (int i = 0; i < GLINTS; i++) {
            if (age[i] < 0f) continue;
            float k = (float) Math.sin(Math.PI * age[i] / 0.75f);
            drawStar(c, gx[i], gy[i], size[i] * k, age[i] * 60, k);
        }
        if (reveal >= 1f) drawOrnament(c, Math.min(1f, (t - REVEAL_S) / 0.8f));

        clock.setAlpha((int) (255 * eased));
        c.drawText(time, getWidth() / 2f, baseline + 54 * dp, clock);
    }

    private void drawStar(Canvas c, float x, float y, float r, float deg, float alpha) {
        if (r <= 0.5f) return;
        star.setAlpha((int) (255 * alpha));
        c.save();
        c.translate(x, y);
        c.rotate(deg);
        c.scale(r, r);
        c.drawPath(starPath, star);
        c.restore();
    }

    private void drawOrnament(Canvas c, float alpha) {
        // Far enough past the last letter that the bauble (14dp radius) swings clear of it — 6dp
        // overlapped the "s" on the real TV.
        float ax = textLeft + textW + 22 * dp, ay = baseline - capH * 0.95f;
        int a = (int) (255 * alpha);
        gold.setAlpha(a);
        bauble.setAlpha(a);
        c.save();
        c.rotate((float) Math.toDegrees(swing.value()), ax, ay);
        c.drawCircle(ax, ay, 2.2f * dp, gold);
        gold.setStrokeWidth(1.3f * dp);
        c.drawLine(ax, ay, ax, ay + 30 * dp, gold);
        c.drawRoundRect(ax - 5 * dp, ay + 29 * dp, ax + 5 * dp, ay + 36 * dp, 1.5f * dp, 1.5f * dp, gold);
        float by = ay + 36 * dp + 13 * dp;
        c.drawCircle(ax, by, 14 * dp, bauble);
        gleam.setAlpha((int) (140 * alpha));
        c.drawCircle(ax - 5 * dp, by - 5 * dp, 3.6f * dp, gleam);
        c.restore();
    }
}
