package tv.dumbtv.home;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import java.util.HashMap;
import java.util.Map;

/**
 * Hand-designed banners for apps whose own art is a plain placeholder, each baked once into a
 * static bitmap. Android 7.1 does not hardware-accelerate {@link BlurMaskFilter} during a View's
 * normal per-frame drawing (the reason {@link Tile}'s own focus glow uses stacked translucent
 * shapes instead) — but that limit is about live, repeated drawing. Rendering once into an
 * offscreen {@code Bitmap}-backed {@link Canvas} is plain software rasterization on any API
 * level, so the soft glow here is real and costs nothing per frame; the result is cached for the
 * life of the process and handed out like any other banner.
 */
final class GlossyIcon {
    private GlossyIcon() {}

    private static final Map<String, Drawable> cache = new HashMap<>();

    /** The override for {@code id}, or null if it has none (the normal banner/icon still shows). */
    static Drawable forPackage(String id) {
        if ("com.mvas.stb.emu.pro".equals(id)) {
            return cached(id, GlossyIcon::stbemuPro);
        }
        if ("internal.drawing".equals(id)) {
            return cached(id, GlossyIcon::drawingBoard);
        }
        if ("internal.wrapped".equals(id)) {
            return cached(id, GlossyIcon::wrapped);
        }
        return null;
    }

    private static Drawable cached(String id, java.util.function.Supplier<Bitmap> render) {
        Drawable d = cache.get(id);
        if (d == null) {
            d = new BitmapDrawable(null, render.get());
            cache.put(id, d);
        }
        return d;
    }

    /** TV Wrapped's seasonal tile: the year in gold foil over violet and plum light. */
    private static Bitmap wrapped() {
        int w = 720, h = 405;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF120F2A);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(w * 0.15f, h * 0.1f, w * 0.7f,
                new int[] {0xB33B2A8A, 0x00120F2A}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);
        glow.setShader(new RadialGradient(w * 0.9f, h * 0.95f, w * 0.6f,
                new int[] {0x998A2A5E, 0x00120F2A}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);

        java.util.Calendar cal = java.util.Calendar.getInstance();
        int year = cal.get(java.util.Calendar.MONTH) == java.util.Calendar.JANUARY
                ? cal.get(java.util.Calendar.YEAR) - 1 : cal.get(java.util.Calendar.YEAR);
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        big.setTextSize(h * 0.42f);
        big.setTextAlign(Paint.Align.CENTER);
        big.setShader(new LinearGradient(0, h * 0.2f, 0, h * 0.62f,
                new int[] {0xFFFFF3CF, 0xFFF3D58C, 0xFFD3A24B, 0xFFEAC97B}, null, Shader.TileMode.CLAMP));
        c.drawText(String.valueOf(year), w / 2f, h * 0.60f, big);
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        small.setTextSize(h * 0.10f);
        small.setLetterSpacing(0.35f);
        small.setTextAlign(Paint.Align.CENTER);
        small.setColor(0xE6FFFFFF);
        c.drawText("WRAPPED", w / 2f + h * 0.017f, h * 0.80f, small);
        return bmp;
    }

    /** A pencil mark on a warm pink-to-violet glow, for the Drawing Board tile: same glass
     * treatment as StbEmu Pro's icon, a different palette so the two don't read as a pair. */
    private static Bitmap drawingBoard() {
        int w = 720, h = 405;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF120A14);

        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(w * 0.25f, h * 0.22f, w * 0.85f,
                new int[] {0x8C7A1E6A, 0x00120A14}, new float[] {0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);

        float scale = h / 202f;
        c.translate((w - 360 * scale) / 2f, 0);
        c.scale(scale, scale);

        LinearGradient grad = new LinearGradient(120, 60, 240, 170, 0xFFF2A6E8, 0xFF8A4FE0, Shader.TileMode.CLAMP);
        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setShader(grad);

        Path pencil = new Path();
        pencil.moveTo(130, 148);
        pencil.lineTo(205, 73);
        pencil.lineTo(225, 93);
        pencil.lineTo(150, 168);
        pencil.close();

        Paint halo = new Paint(stroke);
        halo.setStrokeWidth(15);
        halo.setMaskFilter(new BlurMaskFilter(10, BlurMaskFilter.Blur.NORMAL));
        halo.setAlpha(140);
        c.drawPath(pencil, halo);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setShader(grad);
        c.drawPath(pencil, fill);
        stroke.setStrokeWidth(4);
        c.drawPath(pencil, stroke);

        // the drawn line trailing from the pencil's tip
        Path trail = new Path();
        trail.moveTo(130, 148);
        trail.quadTo(96, 160, 95, 140);
        trail.quadTo(94, 118, 128, 122);
        Paint trailPaint = new Paint(stroke);
        trailPaint.setStrokeWidth(4);
        trailPaint.setAlpha(210);
        c.drawPath(trail, trailPaint);

        return bmp;
    }

    /**
     * StbEmu Pro's own banner is a plain TV-silhouette-and-star placeholder; this replaces it.
     * Teal-to-blue to match the launcher's own accent family and its cool-toned nature
     * backgrounds: a soft corner glow, a glass TV outline with antenna and stand, and a play
     * mark with its own glass highlight facet.
     */
    private static Bitmap stbemuPro() {
        int w = 720, h = 405; // 16:9, authored at 360x202 and scaled up for a crisp bake
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF070B10);

        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(w * 0.25f, h * 0.22f, w * 0.85f,
                new int[] {0x8C1E7A6A, 0x00070B10}, new float[] {0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);

        float scale = h / 202f;
        c.translate((w - 360 * scale) / 2f, 0);
        c.scale(scale, scale);

        LinearGradient strokeGrad = new LinearGradient(118, 56, 242, 173, 0xFF5CF2D6, 0xFF2F6FE0, Shader.TileMode.CLAMP);
        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setShader(strokeGrad);

        // A blurred duplicate of the TV outline, drawn first, is the soft glow behind it.
        Paint halo = new Paint(stroke);
        halo.setStrokeWidth(16);
        halo.setMaskFilter(new BlurMaskFilter(11, BlurMaskFilter.Blur.NORMAL));
        halo.setAlpha(150);
        drawTv(c, halo);

        stroke.setStrokeWidth(6);
        drawTv(c, stroke);

        Paint antenna = new Paint(stroke);
        antenna.setStrokeWidth(5);
        c.drawLine(158, 56, 180, 78, antenna);
        c.drawLine(202, 56, 180, 78, antenna);

        Paint stand = new Paint(Paint.ANTI_ALIAS_FLAG);
        stand.setShader(strokeGrad);
        c.drawRoundRect(new RectF(150, 166, 210, 173), 3.5f, 3.5f, stand);

        Paint face = new Paint(Paint.ANTI_ALIAS_FLAG);
        face.setShader(new LinearGradient(162, 97, 198, 139, 0xFF6FF5DE, 0xFF2F6FE0, Shader.TileMode.CLAMP));
        Path play = new Path();
        play.moveTo(162, 97);
        play.lineTo(162, 139);
        play.lineTo(198, 118);
        play.close();
        c.drawPath(play, face);

        Paint shineP = new Paint(Paint.ANTI_ALIAS_FLAG);
        shineP.setColor(0x59FFFFFF);
        Path shine = new Path();
        shine.moveTo(162, 97);
        shine.lineTo(162, 118);
        shine.lineTo(180, 107);
        shine.close();
        c.drawPath(shine, shineP);

        return bmp;
    }

    private static void drawTv(Canvas c, Paint p) {
        c.drawRoundRect(new RectF(118, 76, 242, 160), 18, 18, p);
    }
}
