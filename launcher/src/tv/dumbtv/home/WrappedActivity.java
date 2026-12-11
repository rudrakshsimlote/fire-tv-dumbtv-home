package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * TV Wrapped: the year on this TV in a short run of full-screen cards, like a story. Each card
 * stays 7 seconds then moves on by itself; Left and Right step through, OK skips ahead, Back
 * leaves. The screensaver's holiday music plays underneath.
 *
 * Cards: the intro, the total hours, the top app (in that app's own colour), the top five, when
 * in the day the TV gets watched, and the family's own moments over the album photos, ending on a
 * gold "Happy New Year". A card with nothing honest to say (no detail yet, say) is left out.
 */
public final class WrappedActivity extends Activity {
    private static final long CARD_MS = 7000;
    private static final int MATCH = FrameLayout.LayoutParams.MATCH_PARENT, WRAP = FrameLayout.LayoutParams.WRAP_CONTENT;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root, stage;
    private Progress progress;
    private WrappedData data;
    private final List<Runnable> cards = new ArrayList<>();
    private int index = -1;
    private long cardStart;
    private ScreensaverMusic music;
    private Typeface serif;
    private final Runnable advance = () -> show(index + 1);
    private final List<ValueAnimator> anims = new ArrayList<>();

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        finish();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            serif = Typeface.createFromAsset(getAssets(), "fonts/PlayfairDisplay-SemiBoldItalic.ttf");
        } catch (RuntimeException e) {
            serif = Typeface.create("serif", Typeface.ITALIC);
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0A14);
        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(MATCH, MATCH));
        progress = new Progress(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(MATCH, dp(4), Gravity.BOTTOM);
        plp.leftMargin = plp.rightMargin = dp(64);
        plp.bottomMargin = dp(36);
        root.addView(progress, plp);
        setContentView(root);
        // Watched in New Year's week (from the tile, the notice or Customize): the notice can rest.
        java.util.Calendar now = java.util.Calendar.getInstance();
        if (now.get(java.util.Calendar.MONTH) == java.util.Calendar.JANUARY) {
            Config.get(this).set("wrapped.seen", String.valueOf(now.get(java.util.Calendar.YEAR) - 1));
        }

        TextView wait = text(22, 0x99FFFFFF, Ui.MEDIUM);
        wait.setText("Rewinding the year…");
        stage.addView(wait, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        Context app = getApplicationContext();
        new Thread(() -> {
            WrappedData d = WrappedData.load(app);
            ui.post(() -> {
                if (isFinishing()) return;
                data = d;
                plan();
                show(0);
            });
        }, "wrapped").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Config cfg = Config.get(this);
        if (!"off".equals(cfg.get("screensaver.music", "on"))) {
            music = new ScreensaverMusic(this);
            music.start(new File(cfg.dir, "music"), 0.5f);
        }
        if (data != null && index >= 0) ui.postDelayed(advance, CARD_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(advance);
        if (music != null) music.stop();
        music = null;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (data == null) return super.onKeyDown(code, e);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                show(index + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                show(Math.max(0, index - 1));
                return true;
            default:
                return super.onKeyDown(code, e);
        }
    }

    // ---- sequence ---------------------------------------------------------------------------

    private void plan() {
        cards.clear();
        cards.add(this::intro);
        if (data.totalMinutes >= 60) {
            cards.add(this::bigNumber);
            cards.add(this::topApp);
            if (data.apps.size() >= 3) cards.add(this::topFive);
        }
        if (data.peakHour() >= 0 && data.detailMinutes >= 120) cards.add(this::primeTime);
        cards.add(this::family);
        progress.count = cards.size();
    }

    private void show(int i) {
        ui.removeCallbacks(advance);
        // Past the last card: stay on the sign-off. Leaving is Back's job.
        if (i >= cards.size() || i == index) return;
        for (ValueAnimator a : anims) a.cancel();
        anims.clear();
        index = i;
        cardStart = System.currentTimeMillis();
        progress.at(i, cardStart);
        View old = stage.getChildCount() > 0 ? stage.getChildAt(stage.getChildCount() - 1) : null;
        if (old != null) {
            old.animate().alpha(0f).setDuration(350).withEndAction(() -> stage.removeView(old)).start();
        }
        cards.get(i).run();
        // Stay on the last card: it's the sign-off, and leaving it is for Back.
        if (i < cards.size() - 1) ui.postDelayed(advance, CARD_MS);
    }

    private FrameLayout card(int bg) {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(bg);
        f.setAlpha(0f);
        stage.addView(f, new FrameLayout.LayoutParams(MATCH, MATCH));
        f.animate().alpha(1f).setDuration(450).start();
        return f;
    }

    /** Places a view at a fraction of the card from the left/top, then lets it rise into place. */
    private <T extends View> T at(FrameLayout card, T v, float left, float top, long delay) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(WRAP, WRAP);
        lp.leftMargin = Math.round(width() * left);
        lp.topMargin = Math.round(height() * top);
        card.addView(v, lp);
        rise(v, delay);
        return v;
    }

    private void rise(View v, long delay) {
        v.setAlpha(0f);
        v.setTranslationY(dp(26));
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(700)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    private TextView eyebrow(FrameLayout card, String s, long delay) {
        TextView t = text(17, 0xBFFFFFFF, Ui.MEDIUM);
        t.setText(s.toUpperCase(Locale.US));
        t.setLetterSpacing(0.16f);
        return at(card, t, 0.07f, 0.12f, delay);
    }

    // ---- the cards ----------------------------------------------------------------------------

    private void intro() {
        FrameLayout c = card(0xFF120F2A);
        Blobs b = new Blobs(this, new int[] {0xFF3B2A8A, 0xFF8A2A5E, 0xFF1E5A8A});
        c.addView(b, new FrameLayout.LayoutParams(MATCH, MATCH));
        anims.add(b.run());
        TextView range = text(20, 0xCCFFFFFF, Ui.MEDIUM);
        range.setText(data.range());
        range.setLetterSpacing(0.16f);
        at(c, range, 0.07f, 0.30f, 200);
        TextView title = text(84, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
        title.setText("Our " + data.year() + "\non the TV");
        title.setLineSpacing(0, 0.95f);
        at(c, title, 0.07f, 0.38f, 450);
    }

    private void bigNumber() {
        FrameLayout c = card(0xFF0D1B2A);
        Blobs b = new Blobs(this, new int[] {0xFF14365A, 0xFF0F4A4A});
        c.addView(b, new FrameLayout.LayoutParams(MATCH, MATCH));
        anims.add(b.run());
        eyebrow(c, "Together we watched", 100);
        long hrs = Math.round(data.totalMinutes / 60.0);
        TextView n = text(150, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
        n.setText("0");
        at(c, n, 0.065f, 0.22f, 250);
        ValueAnimator a = ValueAnimator.ofFloat(0f, hrs);
        a.setDuration(1800);
        a.setStartDelay(400);
        a.setInterpolator(new DecelerateInterpolator(2.2f));
        a.addUpdateListener(v -> n.setText(String.format(Locale.US, "%,d", Math.round((float) v.getAnimatedValue()))));
        a.start();
        anims.add(a);
        TextView unit = text(30, 0xFFFFFFFF, Ui.MEDIUM);
        unit.setText(hrs == 1 ? "hour" : "hours");
        at(c, unit, 0.07f, 0.55f, 700);
        double perDay = data.totalMinutes / 60.0 / data.days;
        long movies = Math.round(data.totalMinutes / 120.0);
        TextView sub = text(20, 0xBFFFFFFF, Ui.MEDIUM);
        sub.setText(String.format(Locale.US, "about %s a day · or %,d movies back to back",
                perDay >= 1.5 ? Math.round(perDay) + " hours" : Math.round(perDay * 60) + " minutes", movies));
        at(c, sub, 0.07f, 0.66f, 1100);
    }

    private void topApp() {
        WrappedData.App a = data.apps.get(0);
        int bg = deepen(a.color);
        FrameLayout c = card(bg);
        Blobs b = new Blobs(this, new int[] {lighten(bg, 0.18f), 0x66000000});
        c.addView(b, new FrameLayout.LayoutParams(MATCH, MATCH));
        anims.add(b.run());
        eyebrow(c, "Number one", 100);
        int bw = Math.round(width() * 0.30f), bh = Math.round(bw * 9 / 16f);
        ImageView art = new ImageView(this);
        art.setImageDrawable(a.banner);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(Ui.round(0xFFFFFFFF, dp(14)));
        art.setClipToOutline(true);
        art.setElevation(dp(16));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(bw, bh);
        alp.leftMargin = Math.round(width() * 0.07f);
        alp.topMargin = Math.round(height() * 0.27f);
        c.addView(art, alp);
        art.setScaleX(0.6f);
        art.setScaleY(0.6f);
        art.setAlpha(0f);
        art.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(250).setDuration(650)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
        TextView name = text(64, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
        name.setText(a.label);
        at(c, name, 0.42f, 0.28f, 500);
        long pct = Math.round(100.0 * a.minutes / Math.max(1, data.totalMinutes));
        TextView sub = text(24, 0xE6FFFFFF, Ui.MEDIUM);
        sub.setText(Math.round(a.minutes / 60.0) + " hours · " + pct + "% of everything");
        at(c, sub, 0.42f, 0.44f, 750);
    }

    private void topFive() {
        FrameLayout c = card(0xFF111418);
        eyebrow(c, "The top " + Math.min(5, data.apps.size()), 100);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        long max = data.apps.get(0).minutes;
        int barMax = Math.round(width() * 0.46f);
        for (int i = 0; i < Math.min(5, data.apps.size()); i++) {
            WrappedData.App a = data.apps.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView rank = text(26, 0x80FFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
            rank.setText(String.valueOf(i + 1));
            row.addView(rank, new LinearLayout.LayoutParams(dp(44), WRAP));
            TextView name = text(24, 0xFFFFFFFF, Ui.MEDIUM);
            name.setText(a.label);
            name.setSingleLine(true);
            row.addView(name, new LinearLayout.LayoutParams(Math.round(width() * 0.24f), WRAP));
            View bar = new View(this);
            bar.setBackground(Ui.round(brighten(a.color), dp(12)));
            int w = Math.max(dp(24), Math.round(barMax * (float) a.minutes / max));
            row.addView(bar, new LinearLayout.LayoutParams(w, dp(24)));
            TextView h = text(20, 0xCCFFFFFF, Ui.MEDIUM);
            h.setText("  " + Math.round(a.minutes / 60.0) + "h");
            row.addView(h);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.bottomMargin = dp(22);
            list.addView(row, rlp);
            bar.setPivotX(0f);
            bar.setScaleX(0f);
            bar.animate().scaleX(1f).setStartDelay(350 + i * 220L).setDuration(800)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
            rise(row, 250 + i * 220L);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(MATCH, WRAP);
        lp.leftMargin = Math.round(width() * 0.07f);
        lp.topMargin = Math.round(height() * 0.24f);
        c.addView(list, lp);
    }

    private void primeTime() {
        FrameLayout c = card(0xFF1A1030);
        Blobs b = new Blobs(this, new int[] {0xFF3A1E5E, 0xFF5E3A1E});
        c.addView(b, new FrameLayout.LayoutParams(MATCH, MATCH));
        anims.add(b.run());
        eyebrow(c, "Prime time · " + data.detailLabel, 100);
        int peak = data.peakHour();
        TextView head = text(52, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
        head.setText(peak >= 5 && peak < 12 ? "We're morning people"
                : "We're " + WrappedData.hourLabel(peak) + " people");
        at(c, head, 0.07f, 0.20f, 250);
        Histogram h = new Histogram(this, data.hours, peak);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(width() * 0.86f), Math.round(height() * 0.40f));
        lp.leftMargin = Math.round(width() * 0.07f);
        lp.topMargin = Math.round(height() * 0.36f);
        c.addView(h, lp);
        anims.add(h.grow());
        if (!data.bestDay.isEmpty()) {
            TextView best = text(20, 0xCCFFFFFF, Ui.MEDIUM);
            long bh = Math.round(data.bestDayMinutes / 60.0);
            best.setText("Biggest day: " + data.bestDay + " · " + bh + (bh == 1 ? " hour" : " hours"));
            at(c, best, 0.07f, 0.81f, 900);
        }
    }

    private void family() {
        FrameLayout c = card(0xFF0C0C0E);
        Mosaic m = new Mosaic(this, data.album);
        c.addView(m, new FrameLayout.LayoutParams(MATCH, MATCH));
        View shade = new View(this);
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0xE6000000, 0x99000000, 0x66000000}));
        c.addView(shade, new FrameLayout.LayoutParams(MATCH, MATCH));
        eyebrow(c, "And the best part", 100);
        List<String> lines = new ArrayList<>();
        if (data.photos > 0) lines.add(data.photos + (data.photos == 1 ? " family photo" : " family photos"));
        if (data.drawings > 0) lines.add(data.drawings + (data.drawings == 1 ? " drawing sent" : " drawings sent"));
        if (data.notes > 0) lines.add(data.notes + (data.notes == 1 ? " note to the TV" : " notes to the TV"));
        if (lines.isEmpty()) lines.add("Every movie night, together");
        for (int i = 0; i < lines.size(); i++) {
            TextView t = text(40, 0xFFFFFFFF, Typeface.create("sans-serif", Typeface.BOLD));
            t.setText(lines.get(i));
            at(c, t, 0.07f, 0.26f + i * 0.10f, 300 + i * 350L);
        }
        TextView hny = new GoldText(this, serif, "Happy New Year");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        lp.bottomMargin = Math.round(height() * 0.13f);
        c.addView(hny, lp);
        rise(hny, 400 + lines.size() * 350L);
    }

    // ---- helpers ----------------------------------------------------------------------------

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private int width() {
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int height() {
        return getResources().getDisplayMetrics().heightPixels;
    }

    private TextView text(float sp, int color, Typeface face) {
        TextView t = Ui.text(this, sp, color, face);
        t.setShadowLayer(dp(10), 0, dp(2), 0x66000000);
        return t;
    }

    /** A card background from an app colour: rich, and dark enough for white text. */
    private static int deepen(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(hsv[1], 0.55f);
        hsv[2] = Math.min(hsv[2], 0.62f);
        return Color.HSVToColor(hsv);
    }

    private static int brighten(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[2] = Math.max(hsv[2], 0.85f);
        if (hsv[1] < 0.15f) hsv[2] = 0.9f;
        return Color.HSVToColor(hsv);
    }

    private static int lighten(int c, float by) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[2] = Math.min(1f, hsv[2] + by);
        return Color.HSVToColor(hsv);
    }

    /** The thin segmented line along the bottom: one segment per card, the current one filling. */
    private static final class Progress extends View {
        int count;
        private int at;
        private long start;
        private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG), off = new Paint(Paint.ANTI_ALIAS_FLAG);

        Progress(Context c) {
            super(c);
            on.setColor(0xF2FFFFFF);
            off.setColor(0x4DFFFFFF);
        }

        void at(int i, long t) {
            at = i;
            start = t;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (count == 0) return;
            float gap = Ui.dp(getContext(), 8), h = getHeight(), r = h / 2;
            float w = (getWidth() - gap * (count - 1)) / count;
            for (int i = 0; i < count; i++) {
                float x = i * (w + gap);
                c.drawRoundRect(new RectF(x, 0, x + w, h), r, r, off);
                float f = i < at ? 1f : i > at ? 0f
                        : (i == count - 1 ? 1f : Math.min(1f, (System.currentTimeMillis() - start) / (float) CARD_MS));
                if (f > 0) c.drawRoundRect(new RectF(x, 0, x + w * f, h), r, r, on);
            }
            if (at < count - 1) postInvalidateOnAnimation();
        }
    }

    /** Soft coloured light drifting slowly behind a card. */
    private static final class Blobs extends View {
        private final int[] colors;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float t;

        Blobs(Context c, int[] colors) {
            super(c);
            this.colors = colors;
        }

        ValueAnimator run() {
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(CARD_MS + 1000);
            a.addUpdateListener(v -> {
                t = (float) v.getAnimatedValue();
                invalidate();
            });
            a.start();
            return a;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            for (int i = 0; i < colors.length; i++) {
                float ang = (float) (t * 0.9 + i * 2.1);
                float cx = w * (i == 0 ? 0.12f : i == 1 ? 0.88f : 0.55f) + (float) Math.cos(ang) * w * 0.05f;
                float cy = h * (i == 0 ? 0.08f : i == 1 ? 0.95f : 0.45f) + (float) Math.sin(ang) * h * 0.06f;
                float r = Math.max(w, h) * (i == 2 ? 0.30f : 0.45f);
                p.setShader(new RadialGradient(cx, cy, r, new int[] {colors[i], colors[i] & 0x00FFFFFF},
                        null, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, r, p);
            }
        }
    }

    /** 24 bars, one per hour, the peak in gold, growing up from the baseline. */
    private static final class Histogram extends View {
        private final long[] hours;
        private final int peak;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), gold = new Paint(Paint.ANTI_ALIAS_FLAG),
                label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float grow;

        Histogram(Context c, long[] hours, int peak) {
            super(c);
            this.hours = hours;
            this.peak = peak;
            bar.setColor(0x59FFFFFF);
            gold.setColor(0xFFF2C063);
            label.setColor(0x99FFFFFF);
            label.setTextSize(Ui.dp(c, 15));
            label.setTypeface(Ui.MEDIUM);
        }

        ValueAnimator grow() {
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(1200);
            a.setStartDelay(400);
            a.setInterpolator(new DecelerateInterpolator(2f));
            a.addUpdateListener(v -> {
                grow = (float) v.getAnimatedValue();
                invalidate();
            });
            a.start();
            return a;
        }

        @Override
        protected void onDraw(Canvas c) {
            long max = 1;
            for (long v : hours) max = Math.max(max, v);
            float labelH = label.getTextSize() * 1.8f;
            float w = getWidth(), h = getHeight() - labelH;
            float gap = Ui.dp(getContext(), 5), bw = (w - gap * 23) / 24f, r = Math.min(bw / 2, Ui.dp(getContext(), 6));
            for (int i = 0; i < 24; i++) {
                float bh = Math.max(Ui.dp(getContext(), 3), h * hours[i] / max) * grow;
                float x = i * (bw + gap);
                c.drawRoundRect(new RectF(x, h - bh, x + bw, h), r, r, i == peak ? gold : bar);
            }
            int[] marks = {6, 12, 18, 0};
            String[] names = {"6 AM", "noon", "6 PM", "midnight"};
            for (int k = 0; k < marks.length; k++) {
                int i = marks[k] == 0 ? 23 : marks[k];
                float x = i * (bw + gap) + bw / 2 - label.measureText(names[k]) / 2;
                x = Math.max(0, Math.min(w - label.measureText(names[k]), x));
                c.drawText(names[k], x, getHeight() - label.getTextSize() * 0.4f, label);
            }
        }
    }

    /** A grid of album photos behind the last card, slowly drifting. */
    private static final class Mosaic extends View {
        private final List<Bitmap> photos = new ArrayList<>();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final long born = System.currentTimeMillis();

        Mosaic(Context c, List<File> files) {
            super(c);
            int n = Math.min(8, files.size());
            for (int i = 0; i < n; i++) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 4;
                Bitmap b = BitmapFactory.decodeFile(files.get(i).getPath(), o);
                if (b != null) photos.add(b);
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            if (photos.isEmpty()) return;
            int cols = photos.size() >= 6 ? 4 : photos.size() >= 3 ? 3 : photos.size();
            int rows = (int) Math.ceil(photos.size() / (double) cols);
            float drift = (System.currentTimeMillis() - born) / 1000f * Ui.dp(getContext(), 3);
            float gap = Ui.dp(getContext(), 4);
            float cw = (getWidth() + Ui.dp(getContext(), 60) - gap * (cols - 1)) / cols, ch = (getHeight() - gap * (rows - 1)) / rows;
            for (int i = 0; i < photos.size(); i++) {
                Bitmap b = photos.get(i);
                float x = (i % cols) * (cw + gap) - drift, y = (i / cols) * (ch + gap);
                float s = Math.max(cw / b.getWidth(), ch / b.getHeight());
                float sw = cw / s, sh = ch / s;
                android.graphics.Rect src = new android.graphics.Rect(
                        Math.round((b.getWidth() - sw) / 2), Math.round((b.getHeight() - sh) / 3),
                        Math.round((b.getWidth() + sw) / 2), Math.round((b.getHeight() - sh) / 3 + sh));
                c.drawBitmap(b, src, new RectF(x, y, x + cw, y + ch), p);
            }
            postInvalidateOnAnimation();
        }
    }

    /** "Happy New Year" in the screensaver's gold-foil serif, centred. */
    private static final class GoldText extends TextView {
        GoldText(Context c, Typeface face, String s) {
            super(c);
            setText(s);
            setTypeface(face);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 76);
            setGravity(Gravity.CENTER);
            setIncludeFontPadding(false);
            setShadowLayer(Ui.dp(c, 18), 0, Ui.dp(c, 3), 0x99000000);
            setTextColor(0xFFF3D58C);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            getPaint().setShader(new LinearGradient(0, 0, 0, h,
                    new int[] {0xFFFFF3CF, 0xFFF3D58C, 0xFFD3A24B, 0xFFB68232, 0xFFEAC97B},
                    new float[] {0f, 0.3f, 0.55f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        }
    }
}
