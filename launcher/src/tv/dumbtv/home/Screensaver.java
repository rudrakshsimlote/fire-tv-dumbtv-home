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
 * The screensaver: the family album (photos sent from the phone page, plus the one from the
 * settings folder), a new one crossfading in every 45 seconds, each with a slow Ken Burns
 * drift, a bottom scrim, a caption (screensaver.caption in home.conf) with the time under it,
 * and warm embers rising from the bottom. Everything moves slowly — the photo, and the caption
 * by a few dp — so nothing sits still on the panel for the whole time it is showing.
 */
final class Screensaver extends FrameLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;

    private final Config cfg;
    /** Two photo layers, so one can crossfade over the other; {@link #front} is the one showing. */
    private final ImageView[] slots = new ImageView[2];
    private int front;
    /** The family album rotation: the settings-folder photo plus everything in frame/. */
    private final List<File> playlist = new ArrayList<>();
    private int next;
    private File current;
    /** Each layer's own drift animations, so the outgoing photo keeps moving during a crossfade. */
    private final List<List<ValueAnimator>> slotAnims = java.util.Arrays.asList(new ArrayList<>(), new ArrayList<>());
    /** Photos already shown once as "new"; after that they join the shuffle like the rest. */
    private static final java.util.Set<String> seenNew = new java.util.HashSet<>();
    private static final long ROTATE_MS = 45_000, FADE_MS = 2000, NEW_FOR_MS = 3L * 24 * 60 * 60 * 1000;
    private final Runnable rotate = new Runnable() {
        @Override
        public void run() {
            showNext();
            handler.postDelayed(this, ROTATE_MS);
        }
    };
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

        for (int i = 0; i < 2; i++) {
            slots[i] = new ImageView(c);
            slots[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
            slots[i].setAlpha(0f);
            addView(slots[i], new LayoutParams(MATCH, MATCH));
        }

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
        for (ImageView v : slots) {
            v.setPivotX(w / 2f);
            v.setPivotY(h * 0.3f);
        }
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
        playlist.clear();
        next = 0;
        current = null;
        front = 0; // so the first photo comes in on the top layer and fades up from black
        showNext();
        // Always ticking, even with one photo: one sent from a phone mid-screensaver joins in.
        handler.postDelayed(rotate, ROTATE_MS);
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
        anims.add(loop(ObjectAnimator.ofFloat(caption, "translationX", 0f, 14f * d), 70_000));
        anims.add(loop(ObjectAnimator.ofFloat(caption, "translationY", 0f, -10f * d), 90_000));
    }

    void stop() {
        running = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(rotate);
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
        for (List<ValueAnimator> list : slotAnims) {
            for (ValueAnimator a : list) a.cancel();
            list.clear();
        }
        for (ImageView v : slots) {
            v.animate().cancel();
            v.setImageDrawable(null);
            v.setAlpha(0f);
        }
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

    /**
     * The order photos come up in: family photos added in the last few days that haven't been
     * shown yet, newest first, so a photo someone just sent appears soon; then everything else,
     * the settings-folder photo included, shuffled.
     */
    private void buildPlaylist() {
        playlist.clear();
        List<File> fresh = new ArrayList<>(), rest = new ArrayList<>();
        File base = cfg.screensaverPhoto();
        if (base.isFile()) rest.add(base);
        File[] album = Remote.frameDir(getContext()).listFiles((dir, name) -> name.endsWith(".jpg"));
        long cutoff = System.currentTimeMillis() - NEW_FOR_MS;
        if (album != null) {
            for (File f : album) {
                if (f.lastModified() > cutoff && !seenNew.contains(f.getName())) fresh.add(f);
                else rest.add(f);
            }
        }
        java.util.Collections.sort(fresh, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        java.util.Collections.shuffle(rest);
        // Don't open a new round with the photo that just finished the last one.
        if (rest.size() > 1 && current != null && rest.get(0).equals(current)) {
            java.util.Collections.swap(rest, 0, rest.size() - 1);
        }
        playlist.addAll(fresh);
        playlist.addAll(rest);
        next = 0;
    }

    /** Crossfades to the next photo in the playlist, which gets its own slow drift. */
    private void showNext() {
        if (next >= playlist.size()) buildPlaylist();
        if (playlist.isEmpty()) return;
        File f = playlist.get(next++);
        // Only one photo, already up: leave it drifting rather than fading it into itself.
        if (f.equals(current) && playlist.size() == 1) return;
        if (f.getParentFile() != null && f.getParentFile().equals(Remote.frameDir(getContext()))) {
            seenNew.add(f.getName());
        }
        current = f;
        boolean single = playlist.size() == 1;
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        new Thread(() -> {
            Bitmap raw = decode(f, w, h);
            if (raw == null) return;
            Bitmap b = frame(raw, w, h);
            handler.post(() -> {
                if (!running) return;
                int inIdx = 1 - front;
                ImageView out = slots[front], in = slots[inIdx];
                front = inIdx;
                for (ValueAnimator a : slotAnims.get(inIdx)) a.cancel();
                slotAnims.get(inIdx).clear();
                in.animate().cancel();
                out.animate().cancel();
                in.setImageBitmap(b);
                drift(in, inIdx, single);
                // A crossfade without reordering layers: slots[1] sits above slots[0]. Coming in
                // on top, it fades in; coming in underneath, it is shown at once and the photo
                // above fades away to reveal it. The outgoing photo keeps drifting meanwhile.
                Runnable clearOut = () -> {
                    out.setAlpha(0f);
                    out.setImageDrawable(null);
                    for (ValueAnimator a : slotAnims.get(1 - inIdx)) a.cancel();
                    slotAnims.get(1 - inIdx).clear();
                };
                long fade = out.getDrawable() == null ? 1500 : FADE_MS;
                if (inIdx == 1) {
                    in.setAlpha(0f);
                    in.animate().alpha(1f).setDuration(fade).withEndAction(clearOut).start();
                } else {
                    in.setAlpha(1f);
                    out.animate().alpha(0f).setDuration(fade).withEndAction(clearOut).start();
                }
            });
        }, "screensaver-photo").start();
    }

    /** A slow zoom and pan: one pass per photo, or back and forth forever when there's only one. */
    private void drift(ImageView v, int slot, boolean forever) {
        List<ValueAnimator> photoAnims = slotAnims.get(slot);
        float d = Ui.dp(getContext(), 1);
        float dir = Math.random() < 0.5 ? -1f : 1f;
        // Never below this zoom: the sideways pan would otherwise uncover a strip at the edge.
        int w = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        float min = 1f + (2 * 18f * d + 4f) / w;
        v.setScaleX(min);
        v.setScaleY(min);
        v.setTranslationX(-18f * d * dir);
        if (forever) {
            photoAnims.add(loop(ObjectAnimator.ofFloat(v, "scaleX", min, min + 0.07f), 40_000));
            photoAnims.add(loop(ObjectAnimator.ofFloat(v, "scaleY", min, min + 0.07f), 40_000));
            photoAnims.add(loop(ObjectAnimator.ofFloat(v, "translationX", -18f * d, 18f * d), 55_000));
            return;
        }
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", min, min + 0.06f),
                android.animation.PropertyValuesHolder.ofFloat("scaleY", min, min + 0.06f),
                android.animation.PropertyValuesHolder.ofFloat("translationX", -18f * d * dir, 18f * d * dir));
        a.setDuration(ROTATE_MS + FADE_MS * 2);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.start();
        photoAnims.add(a);
    }

    /**
     * Lays a photo out for the TV, once, off the UI thread. Photos from phones are often tall,
     * and a plain centre crop cuts through the middle, which on a tall family photo means the
     * tops of everyone's heads. So the crop leans toward the upper third, where faces are. A very
     * tall photo (a phone held upright) would lose too much that way, so it is shown whole over a
     * soft, dimmed, blurred copy of itself filling the sides.
     */
    private static Bitmap frame(Bitmap src, int w, int h) {
        int bw = src.getWidth(), bh = src.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        float cover = Math.max(w / (float) bw, h / (float) bh);
        if (bh / (float) bw > 1.6f) {
            // Blurred backdrop: shrink hard and stretch back up (a cheap, smooth blur), then dim.
            Bitmap tiny = Bitmap.createScaledBitmap(src, Math.max(1, bw / 28), Math.max(1, bh / 28), true);
            float sw = bw * cover, sh = bh * cover;
            c.drawBitmap(tiny, null, new android.graphics.RectF((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2), p);
            tiny.recycle();
            c.drawColor(0x8C000000);
            float fit = h / (float) bh, fw = bw * fit;
            c.drawBitmap(src, null, new android.graphics.RectF((w - fw) / 2, 0, (w + fw) / 2, h), p);
        } else {
            float sw = bw * cover, sh = bh * cover;
            // Tall photos lean toward the upper third (faces); wide, group-style photos lean to the very top
            // so heads at the top edge are never clipped.
            float lean = bh / (float) bw >= 1.2f ? 0.28f : 0.0f;
            float left = (w - sw) / 2, top = (h - sh) * lean;
            c.drawBitmap(src, null, new android.graphics.RectF(left, top, left + sw, top + sh), p);
        }
        src.recycle();
        return out;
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
