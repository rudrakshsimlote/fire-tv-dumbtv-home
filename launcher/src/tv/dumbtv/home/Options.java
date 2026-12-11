package tv.dumbtv.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Customize: categories down the left, setting cards in the middle, a live preview on the right.
 *
 * Every choice is visible as a chip (accent colors as swatches), so nothing is hidden behind
 * left/right cycling; OK picks a chip and the change is saved at once. Settings that don't apply
 * to the current setup are left out rather than shown grayed out, so focus never lands on a row
 * that does nothing. Up/down move a line at a time through the cards, landing on whichever chip
 * is horizontally closest; left from the start of a line returns to the categories.
 */
public final class Options extends Activity {
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final String[] CATEGORIES = {"Look", "Background", "Home screen", "Screensaver", "System"};
    private static final Icon.Kind[] ICONS = {Icon.Kind.PALETTE, Icon.Kind.IMAGE, Icon.Kind.GRID,
            Icon.Kind.SPARKLE, Icon.Kind.INFO};
    private static final String[] CAPTIONS = {"Happy Holidays", "Merry Christmas", "Happy New Year"};
    private static final String[] SUMMARIES = {
        "Colors, tile size and how the home screen is laid out.",
        "What's behind the clock and tiles.",
        "Which apps and inputs get a tile.",
        "Theme, caption, photo and music for when the TV sits idle.",
        "Amazon's home screen, privacy and where settings live.",
    };

    private interface Setter {
        void set(String value);
    }

    private Config cfg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<LinearLayout> nav = new ArrayList<>();
    private final List<Runnable> refreshers = new ArrayList<>();
    private int current = -1;
    private boolean rebuilding;
    private String structure = "";
    private Lines cards;
    private ScrollView scroll;
    private MiniPreview preview;
    private TextView help;
    /** Width available to a line of chips inside a card, in px; lines wrap before exceeding it. */
    private float chipArea;

    /**
     * Home pressed here: close this screen, so the home screen is what comes back. Without this,
     * Keeper brings the launcher's task back to the front with this screen still on top of it.
     * Only user-initiated leaving calls this (not a note or an app opened from the phone).
     */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        finish();
    }

    /**
     * Android also calls onUserLeaveHint when this screen opens another one of ours (the
     * keyboard, a preview, TV Wrapped), which would close this screen underneath it. Screens
     * opened from here are marked as not the user leaving, so only Home closes this one.
     */
    @Override
    public void startActivityForResult(android.content.Intent intent, int requestCode, android.os.Bundle options) {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        // Our own screen on top (not an app elsewhere): Back from it should come back here.
        String target = intent.getComponent() == null ? "" : intent.getComponent().getPackageName();
        openedOwn = getPackageName().equals(target);
        super.startActivityForResult(intent, requestCode, options);
    }

    private boolean openedOwn;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        cfg = Config.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setPadding(dp(40), dp(40), dp(40), 0);
        // Middle column = screen - side padding - categories - preview column - gaps; the first
        // build gave it under 300dp and chips overflowed and broke mid-word.
        float middle = getResources().getDisplayMetrics().widthPixels - dp(80) - dp(200) - dp(270) - dp(48);
        chipArea = middle - dp(36) - dp(8);
        GradientDrawable bg = new GradientDrawable();
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientCenter(0.2f, 0.1f);
        bg.setGradientRadius(dp(900));
        bg.setColors(new int[] {0xFF171A21, 0xFF07080B});
        root.setBackground(bg);

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, 28, Ui.TEXT, Ui.LIGHT);
        title.setText("Customize");
        title.setPadding(dp(14), 0, 0, dp(26));
        side.addView(title);
        for (int i = 0; i < CATEGORIES.length; i++) side.addView(navItem(i));
        root.addView(side, new LinearLayout.LayoutParams(dp(200), MATCH));

        scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(4), 0, dp(40));
        cards = new Lines(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(cards, new FrameLayout.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, MATCH, 1f);
        slp.leftMargin = dp(24);
        slp.rightMargin = dp(24);
        root.addView(scroll, slp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(0, dp(58), 0, 0);
        TextView pl = Ui.text(this, 12, Ui.FAINT, Ui.MEDIUM);
        pl.setText("PREVIEW");
        pl.setLetterSpacing(0.14f);
        right.addView(pl);
        preview = new MiniPreview(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(270), dp(152));
        plp.topMargin = dp(10);
        right.addView(preview, plp);
        help = Ui.text(this, 14, Ui.MUTED, Ui.MEDIUM);
        help.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(270), WRAP);
        hlp.topMargin = dp(18);
        right.addView(help, hlp);
        root.addView(right, new LinearLayout.LayoutParams(dp(270), MATCH));

        // Up from the first category and down from the last stay put, instead of jumping into
        // whatever card happens to be nearby.
        nav.get(0).setNextFocusUpId(nav.get(0).getId());
        nav.get(nav.size() - 1).setNextFocusDownId(nav.get(nav.size() - 1).getId());
        setContentView(root);
        show(0);
        nav.get(0).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        openedOwn = false;
        cfg.refresh();
        if (current >= 0) rebuild(null);
    }

    /** Options lives in the home screen's task; closing it whenever it leaves the screen makes
     * HOME always land on the home screen, not back here (see the Fire OS 6 Keeper). The one
     * exception is one of our own screens opened from here (TV Wrapped, the screensaver preview,
     * the keyboard): Back from those returns here, and Home is still handled by onUserLeaveHint. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!openedOwn) finish();
    }

    // ---- categories ------------------------------------------------------------------------

    private LinearLayout navItem(int i) {
        LinearLayout item = new LinearLayout(this);
        item.setId(View.generateViewId());
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setFocusable(true);
        item.setPadding(dp(14), dp(12), dp(14), dp(12));
        ImageView icon = new ImageView(this);
        item.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView name = Ui.text(this, 16, Ui.MUTED, Ui.MEDIUM);
        name.setText(CATEGORIES[i]);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        nlp.leftMargin = dp(14);
        item.addView(name, nlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(4);
        item.setLayoutParams(lp);
        item.setOnFocusChangeListener((v, has) -> {
            if (has && !rebuilding && i != current) show(i);
            if (has) help.setText(SUMMARIES[i]);
            styleNav();
        });
        item.setOnKeyListener((v, code, e) -> {
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                View target = cards.first();
                if (target != null) target.requestFocus();
                return true;
            }
            return false;
        });
        nav.add(item);
        return item;
    }

    private void styleNav() {
        for (int i = 0; i < nav.size(); i++) {
            LinearLayout item = nav.get(i);
            boolean focused = item.isFocused(), selected = i == current;
            int fg = focused || selected ? Ui.TEXT : Ui.MUTED;
            int fill = focused ? (cfg.accent() & 0x00FFFFFF) | 0x40000000 : selected ? 0x14FFFFFF : 0x00000000;
            item.setBackground(Ui.round(fill, dp(12)));
            ((TextView) item.getChildAt(1)).setTextColor(fg);
            Icon icon = new Icon(ICONS[i], dp(20));
            icon.setColor(fg);
            ((ImageView) item.getChildAt(0)).setImageDrawable(icon);
        }
    }

    private void show(int i) {
        current = i;
        preview.setMode(i == 3 ? MiniPreview.Mode.SAVER : MiniPreview.Mode.HOME);
        rebuild(null);
        scroll.scrollTo(0, 0);
        styleNav();
    }

    /** What decides which cards exist; when it changes the page is rebuilt, otherwise cards are
     * only restyled, which keeps focus exactly where it was. */
    private String structure() {
        return cfg.get(Config.BACKGROUND) + "|" + cfg.get(Config.INPUTS) + "|"
                + cfg.get("screensaver.music", "on") + "|" + cfg.screensaverCaption();
    }

    private void rebuild(String focusTag) {
        rebuilding = true;
        refreshers.clear();
        cards.removeAllViews();
        cards.lines.clear();
        help.setText("");
        switch (current) {
            case 0: look(); break;
            case 1: background(); break;
            case 2: homeScreen(); break;
            case 3: screensaver(); break;
            default: system(); break;
        }
        structure = structure();
        refresh();
        if (focusTag != null) {
            View v = cards.findViewWithTag(focusTag);
            if (v != null) v.requestFocus();
        }
        rebuilding = false;
    }

    private void refresh() {
        for (Runnable r : refreshers) r.run();
        preview.update();
    }

    private void changed(String focusTag) {
        if (structure().equals(structure)) refresh();
        else rebuild(focusTag);
    }

    // ---- pages -------------------------------------------------------------------------------

    private void look() {
        swatches();
        choice(Config.TILES, new String[] {"Auto", "Small", "Medium", "Large"}, 4,
                "How big the app tiles are. Auto fits all your apps in one row.");
        choice(Config.LAYOUT, new String[] {"Rows", "Grid"}, 2,
                "Rows labels each row; grid packs tiles together without labels.");
        choice(Config.LABELS, new String[] {"On focus", "Always", "Never"}, 3,
                "When app names show under the tiles.");
        choice(Config.CLOCK, new String[] {"System", "24-hour", "12-hour"}, 3,
                "The clock format on the home screen.");
        choice(Config.NIGHT, new String[] {"After 11 pm", "Off"}, 2,
                "Warmer and dimmer from 11 pm to 6 am, like Night Shift on a phone. Home screen only.");
        choice(Config.SOUND, new String[] {"Off", "On"}, 2,
                "A soft tick as you move between tiles on the home screen.");
    }

    private void background() {
        choice(Config.BACKGROUND, new String[] {"Black", "Graphite", "Midnight", "Image",
                "Adaptive", "Adaptive tint", "Gradient", "Nature"}, 4,
                "Nature photos change with the time of day. Image uses wallpapers you add.");
        String bg = cfg.get(Config.BACKGROUND);
        if ("image".equals(bg) || "adaptive-tint".equals(bg)) {
            choice(Config.DIM, new String[] {"0%", "20%", "40%", "60%", "80%"}, 5,
                    "Darkens the wallpaper so the clock and tiles stay readable.");
            choice(Config.ROTATE, new String[] {"Off", "Each visit", "Hourly", "Daily", "Time of day"}, 3,
                    "How often to switch to the next wallpaper in your wallpapers folder.");
            action("Next wallpaper", "Skip to the next wallpaper now.", () -> {
                cfg.nextWallpaper();
                refresh();
            });
        }
        if ("nature".equals(bg)) action("Photo credits", "The photographers behind the nature photos.", this::credits);
    }

    private void homeScreen() {
        choice(Config.INPUTS, new String[] {"Shown", "Hidden"}, 2,
                "A second row for the TV's HDMI inputs.");
        boolean inputs = "on".equals(cfg.get(Config.INPUTS));
        if (inputs) {
            choice(Config.SWITCH, new String[] {"Automatic", "TV app", "dumbtv home"}, 3,
                    "What opens when you pick an input tile.");
        }
        action("Apps on home screen", "Choose which apps get a tile.", () -> pick(Catalog.APPS));
        if (inputs) action("Inputs on home screen", "Choose which inputs get a tile.", () -> pick(Catalog.INPUTS));
        action("Reset order, names and hidden tiles", "Puts the tile order and names back to default.", this::reset);
    }

    private void screensaver() {
        choice(Config.SAVER, new String[] {"Off", "30 sec", "1 min", "2 min", "5 min"}, 5,
                "How long the home screen sits untouched before the screensaver starts.");
        chips("Theme", "Holiday: snow, string lights and a gold caption. Diwali: diyas and embers.",
                "screensaver.theme", new String[] {"holiday", "diwali"}, new String[] {"Holiday", "Diwali"},
                cfg.get("screensaver.theme", "diwali"), 2, v -> cfg.set("screensaver.theme", v));
        captionCard();
        photoCard();
        chips("Music", "Light holiday music while the screensaver runs. Stays quiet if something else is playing.",
                "screensaver.music", new String[] {"on", "off"}, new String[] {"On", "Off"},
                cfg.get("screensaver.music", "on"), 2, v -> cfg.set("screensaver.music", v));
        if (!"off".equals(cfg.get("screensaver.music", "on"))) {
            chips("Music volume", "Relative to the TV's own volume.", "screensaver.music.volume",
                    new String[] {"20", "40", "60", "80", "100"}, new String[] {"20%", "40%", "60%", "80%", "100%"},
                    cfg.get("screensaver.music.volume", "60"), 5, v -> cfg.set("screensaver.music.volume", v));
        }
        action("Show screensaver now", "See it with your current settings.", () ->
                startActivity(new Intent(this, ScreensaverActivity.class)));
    }

    private void system() {
        action("Watch TV Wrapped", "Your year on the TV, in a few cards. Left and right to step, Back to leave.", () ->
                startActivity(new android.content.Intent(this, WrappedActivity.class)));
        action("Open Amazon's home screen", "For anything only Amazon's home screen can do.", () -> {
            Guard.amazon(this);
            finish();
        });
        action("About", "Privacy and where settings are stored.", () ->
                new AlertDialog.Builder(this, Ui.DIALOG).setTitle("About dumbtv home")
                        .setMessage("No tracking, no ads, no accounts. The only network requests are the "
                                + "weather (when a location is set) and the drawing board and assistant "
                                + "when you open them.\n\nSettings file: " + cfg.dir + "/" + Config.FILE)
                        .setPositiveButton("Close", null).show());
    }

    // ---- cards -------------------------------------------------------------------------------

    private LinearLayout card(String title, String desc) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(14), dp(18), dp(16));
        card.setTag(R_DESC, desc);
        TextView t = Ui.text(this, 15, Ui.TEXT, Ui.MEDIUM);
        t.setText(title);
        card.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(12);
        cards.addView(card, lp);
        cardStyle(card, false);
        return card;
    }

    private static final int R_DESC = 0x7f0a0001;

    private void cardStyle(View card, boolean active) {
        GradientDrawable d = Ui.round(active ? 0xFF1C2230 : 0xFF141820, dp(16));
        if (active) d.setStroke(Math.max(1, dp(1)), (cfg.accent() & 0x00FFFFFF) | 0x66000000);
        card.setBackground(d);
    }

    /**
     * Card highlight follows the focus event alone. Asking the card hasFocus() here was wrong:
     * Android tells the old chip it lost focus before its card has let go, so the card above
     * stayed outlined after moving down. Moving between chips in one card is lose-then-gain, so
     * the card still ends up highlighted.
     */
    private void track(View focusable, View card) {
        focusable.setOnFocusChangeListener((v, has) -> {
            cardStyle(card, has);
            if (has) help.setText((String) card.getTag(R_DESC));
            for (Runnable r : refreshers) r.run();
        });
    }

    private void choice(Config.Choice c, String[] names, int perRow, String desc) {
        chips(c.title, desc, c.key, c.values, names, cfg.get(c), perRow, v -> cfg.set(c.key, v));
    }

    private void chips(String title, String desc, String key, String[] values, String[] names,
            String selected, int perRow, Setter setter) {
        LinearLayout card = card(title, desc);
        LinearLayout line = null;
        float used = 0;
        int inLine = 0;
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            TextView chip = Ui.text(this, 14, Ui.TEXT, Ui.MEDIUM);
            chip.setText(names[i]);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setPadding(dp(14), dp(9), dp(14), dp(9));
            // Measured, so a line wraps before it overflows; perRow only caps it for grouping.
            float w = chip.getPaint().measureText(names[i]) + dp(28) + dp(8) + dp(6);
            if (line == null || inLine >= perRow || used + w > chipArea) {
                line = newLine(card);
                used = 0;
                inLine = 0;
            }
            used += w;
            inLine++;
            chip.setTag(key + "=" + value);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
            lp.rightMargin = dp(8);
            line.addView(chip, lp);
            chip.setOnClickListener(v -> {
                setter.set(value);
                changed(key + "=" + value);
            });
            track(chip, card);
            refreshers.add(() -> {
                boolean on = value.equals(currentValue(key, selected));
                boolean f = chip.isFocused();
                GradientDrawable d = Ui.round(on ? cfg.accent() : 0xFF252C38, dp(100));
                if (f) d.setStroke(dp(2), 0xFFFFFFFF);
                chip.setBackground(d);
                chip.setTextColor(on ? 0xFF0A0F1A : 0xFFD7DCE4);
                chip.animate().scaleX(f ? 1.06f : 1f).scaleY(f ? 1.06f : 1f).setDuration(120).start();
            });
        }
    }

    /** Accent color as round swatches of the colors themselves rather than words. */
    private void swatches() {
        LinearLayout card = card(Config.ACCENT.title, "Colors the focus ring, the glow and the selected options.");
        LinearLayout line = newLine(card);
        int[] colors = accentColors();
        for (int i = 0; i < Config.ACCENT.values.length; i++) {
            String value = Config.ACCENT.values[i];
            int color = colors[i];
            View sw = new View(this);
            sw.setFocusable(true);
            sw.setClickable(true);
            sw.setTag("accent=" + value);
            sw.setContentDescription(Config.ACCENT.names[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
            lp.rightMargin = dp(9);
            line.addView(sw, lp);
            sw.setOnClickListener(v -> {
                cfg.set("accent", value);
                styleNav();
                changed("accent=" + value);
            });
            track(sw, card);
            refreshers.add(() -> {
                boolean on = value.equals(cfg.get(Config.ACCENT)), f = sw.isFocused();
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(color);
                if (on) d.setStroke(dp(3), 0xFFFFFFFF);
                else if (f) d.setStroke(dp(2), 0x99FFFFFF);
                sw.setBackground(d);
                sw.animate().scaleX(f ? 1.18f : 1f).scaleY(f ? 1.18f : 1f).setDuration(120).start();
            });
        }
    }

    private int[] accentColors() {
        int[] out = new int[Config.ACCENT.values.length];
        for (int i = 0; i < out.length; i++) out[i] = Config.accentFor(Config.ACCENT.values[i]);
        return out;
    }

    /** Caption quick picks, plus Custom which opens the on-screen keyboard. */
    private void captionCard() {
        String now = cfg.screensaverCaption();
        boolean custom = !Arrays.asList(CAPTIONS).contains(now);
        String[] values = {CAPTIONS[0], CAPTIONS[1], CAPTIONS[2], "custom"};
        String[] names = {CAPTIONS[0], CAPTIONS[1], CAPTIONS[2],
                custom && !now.isEmpty() ? "Custom: " + (now.length() > 14 ? now.substring(0, 13) + "\u2026" : now) : "Custom\u2026"};
        chips("Caption", "The words over the photo. Custom opens the keyboard.", "screensaver.caption",
                values, names, custom ? "custom" : now, 2, v -> {
                    if ("custom".equals(v)) editCaption();
                    else cfg.set("screensaver.caption", v);
                });
    }

    private void editCaption() {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        field.setText(cfg.screensaverCaption());
        field.setSelection(field.getText().length());
        new AlertDialog.Builder(this, Ui.DIALOG).setTitle("Screensaver caption").setView(field)
                .setPositiveButton("Save", (d, w) -> {
                    cfg.set("screensaver.caption", field.getText().toString().trim());
                    rebuild("screensaver.caption=custom");
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Thumbnails of every screensaver photo; OK picks one. */
    private void photoCard() {
        LinearLayout card = card("Photo", "Add photos to the screensaver folder to choose between them here.");
        List<File> photos = cfg.screensaverPhotos();
        if (photos.isEmpty()) {
            TextView none = Ui.text(this, 14, Ui.MUTED, Ui.MEDIUM);
            none.setText("No photos yet");
            none.setPadding(0, dp(8), 0, 0);
            card.addView(none);
            return;
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setPadding(dp(4), dp(10), dp(4), dp(6));
        LinearLayout line = new LinearLayout(this);
        hs.addView(line);
        card.addView(hs);
        cards.lines.add(line);
        for (File f : photos) {
            FrameLayout thumb = new FrameLayout(this);
            thumb.setFocusable(true);
            thumb.setClickable(true);
            // The original screensaver.jpg next to home.conf is the default (empty setting);
            // anything from the screensaver/ folder is saved by its file name.
            String value = cfg.dir.equals(f.getParentFile()) ? "" : f.getName();
            thumb.setTag("screensaver.photo=" + value);
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.addView(img, new FrameLayout.LayoutParams(MATCH, MATCH));
            thumb.setPadding(dp(3), dp(3), dp(3), dp(3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(128), dp(72));
            lp.rightMargin = dp(12);
            line.addView(thumb, lp);
            new Thread(() -> {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 8;
                Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                ui.post(() -> img.setImageBitmap(b));
            }, "thumb").start();
            thumb.setOnClickListener(v -> {
                cfg.set("screensaver.photo", value);
                changed("screensaver.photo=" + value);
            });
            track(thumb, card);
            refreshers.add(() -> {
                boolean on = cfg.screensaverPhoto().equals(f);
                boolean focus = thumb.isFocused();
                GradientDrawable d = Ui.round(on ? cfg.accent() : focus ? 0xFFFFFFFF : 0x00000000, dp(10));
                thumb.setBackground(d);
                thumb.animate().scaleX(focus ? 1.06f : 1f).scaleY(focus ? 1.06f : 1f).setDuration(120).start();
            });
        }
    }

    private void action(String title, String desc, Runnable run) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setTag(R_DESC, desc);
        TextView t = Ui.text(this, 15, Ui.TEXT, Ui.MEDIUM);
        t.setText(title);
        card.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView chevron = Ui.text(this, 18, Ui.MUTED, Ui.MEDIUM);
        chevron.setText("\u203A");
        card.addView(chevron);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(12);
        cards.addView(card, lp);
        cards.lines.add(card);
        card.setOnClickListener(v -> run.run());
        card.setOnFocusChangeListener((v, has) -> {
            GradientDrawable d = Ui.round(has ? 0xFF1C2230 : 0xFF141820, dp(16));
            if (has) d.setStroke(dp(2), cfg.accent());
            card.setBackground(d);
            chevron.setTextColor(has ? Ui.TEXT : Ui.MUTED);
            if (has) help.setText(desc);
        });
        card.setBackground(Ui.round(0xFF141820, dp(16)));
    }

    private LinearLayout newLine(LinearLayout card) {
        LinearLayout line = new LinearLayout(this);
        line.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(10);
        card.addView(line, lp);
        card.setClipChildren(false);
        cards.lines.add(line);
        return line;
    }

    private String currentValue(String key, String fallback) {
        if ("screensaver.caption".equals(key)) {
            String now = cfg.screensaverCaption();
            return Arrays.asList(CAPTIONS).contains(now) ? now : "custom";
        }
        for (Config.Choice c : Config.CHOICES) if (c.key.equals(key)) return cfg.get(c);
        if ("screensaver.theme".equals(key)) return cfg.get(key, "diwali");
        if ("screensaver.music".equals(key)) return cfg.get(key, "on");
        if ("screensaver.music.volume".equals(key)) return cfg.get(key, "60");
        return cfg.get(key, fallback);
    }

    /** The card column, with up/down moving one line of chips at a time. */
    private final class Lines extends LinearLayout {
        final List<View> lines = new ArrayList<>();

        Lines(Context c) {
            super(c);
            setClipChildren(false);
        }

        View first() {
            if (lines.isEmpty()) return null;
            View line = lines.get(0);
            if (line.isFocusable()) return line;
            View sel = null;
            ViewGroup g = (ViewGroup) line;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                Object tag = ch.getTag();
                if (sel == null && ch.isFocusable()) sel = ch;
                if (tag instanceof String && isSelected((String) tag)) return ch;
            }
            return sel;
        }

        private boolean isSelected(String tag) {
            int eq = tag.indexOf('=');
            if (eq < 0) return false;
            String key = tag.substring(0, eq), value = tag.substring(eq + 1);
            return value.equals(currentValue(key, ""));
        }

        @Override
        public View focusSearch(View focused, int dir) {
            int i = lineOf(focused);
            if (i >= 0) {
                if (dir == FOCUS_UP || dir == FOCUS_DOWN) {
                    int j = i + (dir == FOCUS_DOWN ? 1 : -1);
                    if (j < 0 || j >= lines.size()) return focused;
                    return nearest(lines.get(j), focused);
                }
                View line = lines.get(i);
                if (dir == FOCUS_LEFT && (line == focused || firstIn(line) == focused)) {
                    return nav.get(current);
                }
                if (dir == FOCUS_RIGHT && (line == focused || lastIn(line) == focused)) return focused;
            }
            return super.focusSearch(focused, dir);
        }

        private int lineOf(View v) {
            for (View p = v; p != null && p != this; p = p.getParent() instanceof View ? (View) p.getParent() : null) {
                int i = lines.indexOf(p);
                if (i >= 0) return i;
            }
            return -1;
        }

        private View firstIn(View line) {
            if (!(line instanceof ViewGroup) || line.isFocusable()) return line;
            ViewGroup g = (ViewGroup) line;
            for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).isFocusable()) return g.getChildAt(i);
            return line;
        }

        private View lastIn(View line) {
            if (!(line instanceof ViewGroup) || line.isFocusable()) return line;
            ViewGroup g = (ViewGroup) line;
            for (int i = g.getChildCount() - 1; i >= 0; i--) if (g.getChildAt(i).isFocusable()) return g.getChildAt(i);
            return line;
        }

        private View nearest(View line, View from) {
            if (line.isFocusable() || !(line instanceof ViewGroup)) return line;
            int[] at = new int[2];
            from.getLocationOnScreen(at);
            float x = at[0] + from.getWidth() / 2f;
            View best = null;
            float bestGap = Float.MAX_VALUE;
            ViewGroup g = (ViewGroup) line;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (!ch.isFocusable()) continue;
                ch.getLocationOnScreen(at);
                float gap = Math.abs(at[0] + ch.getWidth() / 2f - x);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = ch;
                }
            }
            return best != null ? best : from;
        }
    }

    // ---- dialogs carried over from the old screen --------------------------------------------

    private void credits() {
        File f = new File(new File(cfg.dir, "nature"), "credits.txt");
        StringBuilder text = new StringBuilder();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) text.append(line).append('\n');
        } catch (java.io.IOException e) {
            text.append("No nature photos are installed.");
        }
        new AlertDialog.Builder(this, Ui.DIALOG).setTitle("Photo credits").setMessage(text)
                .setPositiveButton("Close", null).show();
    }

    private void pick(String kind) {
        List<Item> items = Catalog.APPS.equals(kind)
                ? Catalog.apps(this)
                : Catalog.inputs(this, (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE));
        CharSequence[] names = new CharSequence[items.size()];
        boolean[] on = new boolean[items.size()];
        for (int i = 0; i < items.size(); i++) {
            names[i] = Catalog.label(cfg, items.get(i));
            on[i] = Catalog.shown(cfg, kind, items.get(i));
        }
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(Catalog.APPS.equals(kind) ? "Apps on home screen" : "Inputs on home screen")
                .setMultiChoiceItems(names, on, (d, which, checked) ->
                        Catalog.setShown(cfg, kind, items.get(which), checked))
                .setPositiveButton("Done", null)
                .show();
    }

    private void reset() {
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle("Reset the home screen layout?")
                .setMessage("Order, names and hidden tiles go back to default. Colors and sizes stay.")
                .setPositiveButton("Reset", (d, w) -> cfg.removePrefix("name.", "apps.", "inputs."))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
