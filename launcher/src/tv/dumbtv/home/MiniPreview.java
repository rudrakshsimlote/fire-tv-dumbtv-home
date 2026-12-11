package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.io.File;
import java.util.Arrays;

/**
 * Customize's live preview: a drawn miniature of the home screen, or of the screensaver, that
 * redraws as settings change. Drawn rather than a real second home screen, which would cost far
 * more memory than this 1.5 GB stick can spare; it only needs to show what a setting does.
 */
final class MiniPreview extends View {
    enum Mode { HOME, SAVER }

    private final Config cfg;
    private final float dp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final Typeface festive;
    private Mode mode = Mode.HOME;
    private Bitmap photo;
    private String loaded = "";

    MiniPreview(Context c) {
        super(c);
        cfg = Config.get(c);
        dp = Ui.dp(c, 1);
        Typeface f;
        try {
            f = Typeface.createFromAsset(c.getAssets(), "fonts/PlayfairDisplay-SemiBoldItalic.ttf");
        } catch (RuntimeException e) {
            f = Typeface.create("serif", Typeface.BOLD_ITALIC);
        }
        festive = f;
    }

    void setMode(Mode m) {
        mode = m;
        update();
    }

    /** Call after any setting changes; reloads the background photo only if it changed. */
    void update() {
        File want = source();
        String key = want == null ? "" : want.getPath();
        if (!key.equals(loaded)) {
            loaded = key;
            photo = null;
            if (want != null) {
                new Thread(() -> {
                    Bitmap b = decode(want);
                    ui.post(() -> {
                        if (key.equals(loaded)) {
                            photo = b;
                            invalidate();
                        }
                    });
                }, "preview-photo").start();
            }
        }
        invalidate();
    }

    private File source() {
        if (mode == Mode.SAVER) {
            File f = cfg.screensaverPhoto();
            return f.isFile() ? f : null;
        }
        String bg = cfg.get(Config.BACKGROUND);
        if ("image".equals(bg) || "adaptive-tint".equals(bg)) return cfg.wallpaper();
        if ("nature".equals(bg)) {
            File[] all = new File(cfg.dir, "nature").listFiles((d, n) -> n.endsWith(".jpg"));
            if (all != null && all.length > 0) {
                Arrays.sort(all);
                return all[Config.period() * all.length / 3 % all.length];
            }
        }
        return null;
    }

    private static Bitmap decode(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= 640) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        clip.reset();
        clip.addRoundRect(new RectF(0, 0, w, h), 12 * dp, 12 * dp, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.save();
        c.clipPath(clip);
        drawBackground(c, w, h);
        if (mode == Mode.HOME) drawHome(c, w, h);
        else drawSaver(c, w, h);
        c.restore();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        p.setColor(0x33FFFFFF);
        r.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
        c.drawRoundRect(r, 12 * dp, 12 * dp, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawBackground(Canvas c, int w, int h) {
        p.setShader(null);
        String bg = cfg.get(Config.BACKGROUND);
        if (photo != null) {
            float s = Math.max(w / (float) photo.getWidth(), h / (float) photo.getHeight());
            float bw = photo.getWidth() * s, bh = photo.getHeight() * s;
            r.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2);
            c.drawBitmap(photo, null, r, p);
            if (mode == Mode.HOME && !"nature".equals(bg)) {
                int dim = Integer.parseInt(cfg.get(Config.DIM));
                c.drawColor((dim * 255 / 100) << 24);
            }
        } else if (mode == Mode.HOME && "gradient".equals(bg)) {
            p.setShader(new RadialGradient(w * 0.3f, h * 0.2f, w, 0xFF2A2350, 0xFF07070A, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        } else {
            c.drawColor(mode == Mode.SAVER ? 0xFF15110E : cfg.background());
        }
        if (mode == Mode.HOME && photo != null) {
            p.setShader(new LinearGradient(0, h * 0.5f, 0, h, 0x00000000, 0x99000000, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }
    }

    private void drawHome(Canvas c, int w, int h) {
        int accent = cfg.accent();
        text.setTypeface(Typeface.SERIF);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(h * 0.12f);
        String clock = "24h".equals(cfg.get(Config.CLOCK)) ? "20:42" : "8:42";
        c.drawText(clock, w * 0.06f, h * 0.2f, text);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(h * 0.045f);
        text.setColor(0xCCFFFFFF);
        c.drawText("Friday evening", w * 0.06f, h * 0.28f, text);

        String size = cfg.get(Config.TILES);
        int n = 6;
        float gap = w * 0.02f, left = w * 0.06f;
        float tw = "small".equals(size) ? w * 0.11f : "medium".equals(size) ? w * 0.135f
                : "large".equals(size) ? w * 0.17f : (w - 2 * left - gap * (n - 1)) / n;
        float th = tw * 9 / 16, top = h * 0.66f;
        boolean inputs = "on".equals(cfg.get(Config.INPUTS));
        if (inputs) top = h * 0.55f;
        if ("rows".equals(cfg.get(Config.LAYOUT))) {
            text.setTextSize(h * 0.035f);
            text.setColor(0x99FFFFFF);
            c.drawText("APPS", left, top - h * 0.03f, text);
        }
        String labels = cfg.get(Config.LABELS);
        for (int i = 0; i < n; i++) {
            float x = left + i * (tw + gap);
            if (x + tw > w - left * 0.5f) break;
            boolean focus = i == 0;
            float grow = focus ? tw * 0.06f : 0;
            r.set(x - grow, top - grow, x + tw + grow, top + th + grow);
            if (focus) {
                p.setColor((accent & 0x00FFFFFF) | 0x55000000);
                RectF halo = new RectF(r.left - 4 * dp, r.top - 4 * dp, r.right + 4 * dp, r.bottom + 4 * dp);
                c.drawRoundRect(halo, 8 * dp, 8 * dp, p);
            }
            p.setColor(i % 3 == 0 ? 0xFF2B3240 : 0xFFE9EAEE);
            c.drawRoundRect(r, 5 * dp, 5 * dp, p);
            if (focus) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.6f * dp);
                p.setColor(accent);
                c.drawRoundRect(r, 5 * dp, 5 * dp, p);
                p.setStyle(Paint.Style.FILL);
            }
            if ("always".equals(labels) || ("focus".equals(labels) && focus)) {
                text.setTextSize(h * 0.035f);
                text.setColor(0xDDFFFFFF);
                c.drawText("App", x, top + th + grow + h * 0.06f, text);
            }
        }
        if (inputs) {
            float iy = top + th + h * 0.1f, iw = tw * 0.8f;
            for (int i = 0; i < 3; i++) {
                r.set(left + i * (iw + gap), iy, left + i * (iw + gap) + iw, iy + iw * 9 / 16);
                p.setColor(0xFF20252F);
                c.drawRoundRect(r, 4 * dp, 4 * dp, p);
            }
        }
    }

    private void drawSaver(Canvas c, int w, int h) {
        boolean holiday = "holiday".equals(cfg.get("screensaver.theme", "diwali"));
        p.setShader(new RadialGradient(w / 2f, h * 0.42f, Math.max(w, h) * 0.72f,
                new int[] {0x00000000, 0x00000000, 0x99000000}, new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        String caption = cfg.screensaverCaption();
        if (holiday) {
            int[] colors = {0xFFFFE2A8, 0xFFFF5A52, 0xFF56D68E, 0xFFFFC24A, 0xFF62A8FF};
            for (int i = 0; i < 14; i++) {
                float x = w * (i + 0.5f) / 14, y = h * 0.06f + (float) Math.sin(i * 0.9) * h * 0.02f;
                p.setColor((colors[i % 5] & 0x00FFFFFF) | 0x55000000);
                c.drawCircle(x, y, 4 * dp, p);
                p.setColor(colors[i % 5]);
                c.drawCircle(x, y, 1.8f * dp, p);
            }
            p.setColor(0xCCFFFFFF);
            for (int i = 0; i < 22; i++) c.drawCircle((i * 37 % 100) / 100f * w, (i * 53 % 100) / 100f * h, (1 + i % 3 * 0.6f) * dp, p);
            if (!caption.isEmpty()) {
                text.setTypeface(festive);
                text.setTextSize(h * 0.13f);
                float tw = text.measureText(caption);
                if (tw > w * 0.86f) {
                    text.setTextSize(h * 0.13f * w * 0.86f / tw);
                    tw = text.measureText(caption);
                }
                float base = h * 0.84f;
                text.setShader(new LinearGradient(0, base - h * 0.1f, 0, base,
                        0xFFFFF3CF, 0xFFC7943F, Shader.TileMode.CLAMP));
                text.setShadowLayer(4 * dp, 0, 1 * dp, 0x99000000);
                c.drawText(caption, (w - tw) / 2, base, text);
                text.setShader(null);
                text.clearShadowLayer();
            }
        } else if (!caption.isEmpty()) {
            text.setTypeface(Typeface.create("serif", Typeface.NORMAL));
            text.setTextSize(h * 0.11f);
            text.setColor(0xFFFFD58A);
            text.setShadowLayer(5 * dp, 0, 0, 0xB3FF8A1E);
            c.drawText(caption, w * 0.08f, h * 0.84f, text);
            text.clearShadowLayer();
        }
        if (!cfg.screensaverPhoto().isFile()) {
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(h * 0.05f);
            text.setColor(0x99FFFFFF);
            c.drawText("No photo yet", w * 0.06f, h * 0.12f, text);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        photo = null;
    }

}
