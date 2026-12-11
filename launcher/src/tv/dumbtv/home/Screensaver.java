package tv.dumbtv.home;

import android.animation.ObjectAnimator;
import android.animation.TimeAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The screensaver: a photo from the settings folder (screensaver.jpg) with a slow Ken Burns
 * drift, a bottom scrim, a caption (screensaver.caption in home.conf) with the time under it,
 * and warm embers rising from the bottom. Everything moves slowly — the photo, and the caption
 * by a few dp — so nothing sits still on the panel for the whole time it is showing.
 */
final class Screensaver extends FrameLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;

    private final Config cfg;
    private final ImageView photo;
    private final LinearLayout caption;
    private final TextView title, clock;
    private final Embers embers;
    private final Diya diya, diyaRight;
    /** The holiday theme's layers (screensaver.theme=holiday); the Diwali ones above stay for
     * screensaver.theme=diwali, so switching back next year is one line in home.conf. */
    private final Snow snow;
    private final Lights lights;
    private final View vignette;
    private boolean holiday;
    /** Plays whatever is in the settings folder's music/ directory; screensaver.music=off mutes it. */
    private final ScreensaverMusic music;
    /** The holiday theme's caption; the Diwali theme keeps the caption/line layout below. */
    private final HolidayTitle holidayTitle;
    private final View scrim;
    private final LinearLayout line;
    /** Drives the caption's float, sway and gold shimmer; one frame callback, stopped with the rest. */
    private TimeAnimator motion;
    private final Matrix shine = new Matrix();
    private LinearGradient shimmer;
    private float textW, band;
    /** Diya width and gap after it, in dp; the clock lines up with the caption text past them. */
    private static final int DIYA_W = 100, DIYA_GAP = 18;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<ValueAnimator> anims = new ArrayList<>();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 20_000);
        }
    };
    private boolean running;

    Screensaver(Context c) {
        super(c);
        cfg = Config.get(c);
        setBackgroundColor(0xFF000000);

        photo = new ImageView(c);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setAlpha(0f);
        addView(photo, new LayoutParams(MATCH, MATCH));

        scrim = new View(c);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x26000000, 0x00000000, 0x00000000, 0x99000000, 0xE6000000}));
        addView(scrim, new LayoutParams(MATCH, MATCH));

        // Darkens the corners so the caption and lights read cleanly over any photo without
        // dimming the faces in the middle.
        vignette = new View(c) {
            private final Paint p = new Paint();

            @Override
            protected void onSizeChanged(int w, int h, int ow, int oh) {
                p.setShader(new RadialGradient(w / 2f, h * 0.42f, Math.max(w, h) * 0.72f,
                        new int[] {0x00000000, 0x00000000, 0x99000000}, new float[] {0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP));
            }

            @Override
            protected void onDraw(Canvas canvas) {
                canvas.drawRect(0, 0, getWidth(), getHeight(), p);
            }
        };
        addView(vignette, new LayoutParams(MATCH, MATCH));

        embers = new Embers(c);
        addView(embers, new LayoutParams(MATCH, MATCH));

        lights = new Lights(c);
        addView(lights, new LayoutParams(MATCH, Ui.dp(c, 140), Gravity.TOP));
        snow = new Snow(c);
        addView(snow, new LayoutParams(MATCH, MATCH));
        music = new ScreensaverMusic(c);
        holidayTitle = new HolidayTitle(c);
        addView(holidayTitle, new LayoutParams(MATCH, Ui.dp(c, 330), Gravity.BOTTOM));

        caption = new LinearLayout(c);
        caption.setOrientation(LinearLayout.VERTICAL);
        title = Ui.text(c, 66, 0xFFFFD58A, Typeface.create("serif", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setShadowLayer(Ui.dp(c, 14), 0, 0, 0xB3FF8A1E);
        diya = new Diya(c);
        diyaRight = new Diya(c);
        clock = Ui.text(c, 20, 0xE6FFFFFF, Ui.MEDIUM);
        clock.setShadowLayer(Ui.dp(c, 6), 0, 0, 0x99000000);

        // Explicit WRAP everywhere: a vertical LinearLayout's default child width is MATCH_PARENT,
        // which squeezed the caption to the width of the clock line under it.
        line = new LinearLayout(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(c, DIYA_W), Ui.dp(c, 88));
        dlp.rightMargin = Ui.dp(c, DIYA_GAP);
        line.addView(diya, dlp);
        line.addView(title, new LinearLayout.LayoutParams(WRAP, WRAP));
        // The right-hand lamp mirrors the left so the pair frames the text symmetrically.
        diyaRight.setScaleX(-1f);
        diyaRight.setPhase(2.3f);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(c, DIYA_W), Ui.dp(c, 88));
        rlp.leftMargin = Ui.dp(c, DIYA_GAP);
        line.addView(diyaRight, rlp);
        caption.addView(line, new LinearLayout.LayoutParams(WRAP, WRAP));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(WRAP, WRAP);
        clp.topMargin = Ui.dp(c, 8);
        caption.addView(clock, clp);
        cfg.refresh();
        setCaption(cfg.screensaverCaption()); // measured with its real text from the first pass
        LayoutParams lp = new LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = Ui.dp(c, 64);
        lp.bottomMargin = Ui.dp(c, 56);
        addView(caption, lp);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        // Zoom toward the faces, which sit in the upper third of the photo.
        photo.setPivotX(w / 2f);
        photo.setPivotY(h * 0.3f);
    }

    void start() {
        if (running) return;
        running = true;
        cfg.refresh(); // shares the launcher's process: pick up edits made since it loaded the file
        holiday = "holiday".equals(cfg.get("screensaver.theme", "diwali"));
        applyTheme();
        setCaption(cfg.screensaverCaption());
        updateClock();
        handler.postDelayed(tick, 20_000);
        loadPhoto();
        if (!"off".equals(cfg.get("screensaver.music", "on"))) {
            int pct = 60;
            try {
                pct = Integer.parseInt(cfg.get("screensaver.music.volume", "60").trim());
            } catch (NumberFormatException ignored) {
            }
            // cfg.dir, not the photo's folder: a photo picked from screensaver/ lives one level down.
            music.start(new File(cfg.dir, "music"),
                    Math.max(0, Math.min(100, pct)) / 100f);
        }
        if (holiday) {
            holidayTitle.setCaption(cfg.screensaverCaption());
            updateClock();
            holidayTitle.start();
            lights.start();
            snow.start();
        } else {
            embers.start();
            diya.start();
            diyaRight.start();
        }
        float dp1 = Ui.dp(getContext(), 1);
        motion = new TimeAnimator();
        motion.setTimeListener((a, total, dt) -> {
            float t = total / 1000f;
            // Float like a lantern on warm air, with a slight hanging-decoration sway.
            line.setTranslationY((float) Math.sin(t * 1.15) * (holiday ? 3f : 6f) * dp1);
            // The lantern sway suits the diyas; inside the holiday glass panel it would look like
            // the text was sliding around loose, so that theme only floats.
            line.setRotation(holiday ? 0f : (float) Math.sin(t * 0.62) * 1.1f);
            // One shimmer sweep across the letters every few seconds, eased in and out.
            float p = t % 5.5f;
            float x = -band * 2;
            if (p < 1.8f) {
                float s = p / 1.8f;
                s = s * s * (3 - 2 * s);
                x = -band + (textW + 2 * band) * s;
            }
            shine.setTranslate(x, 0);
            shimmer.setLocalMatrix(shine);
            title.invalidate();
        });
        motion.start();
        int d = Ui.dp(getContext(), 1);
        anims.add(loop(ObjectAnimator.ofFloat(photo, "scaleX", 1f, 1.08f), 40_000));
        anims.add(loop(ObjectAnimator.ofFloat(photo, "scaleY", 1f, 1.08f), 40_000));
        anims.add(loop(ObjectAnimator.ofFloat(photo, "translationX", -18f * d, 18f * d), 55_000));
        anims.add(loop(ObjectAnimator.ofFloat(caption, "translationX", 0f, 14f * d), 70_000));
        anims.add(loop(ObjectAnimator.ofFloat(caption, "translationY", 0f, -10f * d), 90_000));
    }

    void stop() {
        running = false;
        handler.removeCallbacks(tick);
        music.stop();
        holidayTitle.stop();
        snow.stop();
        lights.stop();
        embers.stop();
        diya.stop();
        diyaRight.stop();
        if (motion != null) {
            motion.cancel();
            motion = null;
        }
        line.setTranslationY(0f);
        line.setRotation(0f);
        for (ValueAnimator a : anims) a.cancel();
        anims.clear();
        photo.animate().cancel();
        photo.setImageDrawable(null);
        photo.setAlpha(0f);
    }

    private void setCaption(String text) {
        title.setText(text);
        title.setVisibility(text.isEmpty() ? GONE : VISIBLE);
        boolean icon = !holiday && !text.isEmpty() && !"none".equals(cfg.get("screensaver.icon", "diya"));
        diya.setVisibility(icon ? VISIBLE : GONE);
        diyaRight.setVisibility(icon ? VISIBLE : GONE);
        // Gold-leaf shimmer: a bright band, sized to the text, slid across the letters by motion.
        textW = title.getPaint().measureText(text);
        band = Math.max(textW * 0.16f, Ui.dp(getContext(), 40));
        shimmer = new LinearGradient(-band, 0, band, 0,
                new int[] {0xFFFFD58A, 0xFFFFF8E0, 0xFFFFD58A}, new float[] {0f, 0.5f, 1f},
                Shader.TileMode.CLAMP);
        shine.setTranslate(-band * 2, 0);
        shimmer.setLocalMatrix(shine);
        title.getPaint().setShader(shimmer);
        title.invalidate();
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) clock.getLayoutParams();
        clp.leftMargin = Ui.dp(getContext(), icon ? DIYA_W + DIYA_GAP + 3 : 4);
        clock.setLayoutParams(clp);
    }

    /**
     * Switches layers between themes. Holiday: snow and string lights instead of embers and diyas,
     * and its own box-free caption (HolidayTitle) instead of the Diwali caption, with the bottom
     * shade eased off so the photo reads right up to the words — the caption brings its own soft
     * shade for legibility. (A frosted glass panel was tried first and looked out of place.)
     */
    private void applyTheme() {
        snow.setVisibility(holiday ? VISIBLE : GONE);
        lights.setVisibility(holiday ? VISIBLE : GONE);
        embers.setVisibility(holiday ? GONE : VISIBLE);
        holidayTitle.setVisibility(holiday ? VISIBLE : GONE);
        caption.setVisibility(holiday ? GONE : VISIBLE);
        scrim.setAlpha(holiday ? 0.55f : 1f);
    }

    private void updateClock() {
        Date now = new Date();
        boolean h24 = DateFormat.is24HourFormat(getContext());
        CharSequence text = DateFormat.format(h24 ? "HH:mm" : "h:mm a", now);
        clock.setText(text);
        holidayTitle.setTime(text.toString());
    }

    private void loadPhoto() {
        File f = cfg.screensaverPhoto();
        if (!f.isFile()) return;
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        new Thread(() -> {
            Bitmap b = decode(f, w, h);
            if (b == null) return;
            handler.post(() -> {
                if (!running) return;
                photo.setImageBitmap(b);
                photo.animate().alpha(1f).setDuration(1500).start();
            });
        }, "screensaver-photo").start();
    }

    private static Bitmap decode(File f, int w, int h) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= w && o.outHeight / (o.inSampleSize * 2) >= h) {
            o.inSampleSize *= 2;
        }
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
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
