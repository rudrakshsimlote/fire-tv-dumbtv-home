package tv.dumbtv.home;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The launcher's one general-purpose notification: a glass pill, same material as the header
 * buttons, sitting just above the tile row. Shows an icon and a short message, fades in, holds
 * for a stretch of time (shown by a thin line along its own bottom edge), then fades out on its
 * own — or OK runs whatever it was offering, right away. Never steals focus: {@link Home} wires
 * it into the normal Up/Down chain between the header and the tiles only while one is showing.
 */
final class Notice extends LinearLayout {
    private final ImageView icon;
    private final TextView label;
    private final int corner;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable onAct, onGone;
    private ObjectAnimator timerAnim;

    Notice(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        corner = Ui.dp(c, 22);
        setBackground(Ui.glass(corner, Ui.dp(c, 1)));
        setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 22), Ui.dp(c, 12));
        setFocusable(true);
        setClickable(true);
        setClipChildren(false);
        setClipToPadding(false);
        setWillNotDraw(false);

        icon = new ImageView(c);
        LayoutParams ilp = new LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20));
        ilp.rightMargin = Ui.dp(c, 12);
        addView(icon, ilp);

        label = Ui.text(c, 15, Ui.TEXT, Ui.MEDIUM);
        addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        setOnClickListener(v -> act());
        setOnFocusChangeListener((v, has) -> {
            setBackground(has ? Ui.glass(corner, Ui.dp(c, 2)) : Ui.glass(corner, Ui.dp(c, 1)));
            if (has) {
                ((android.graphics.drawable.GradientDrawable) getBackground())
                        .setStroke(Ui.dp(c, 2), focusedAccent);
            }
            animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f).setDuration(140).start();
        });
        setVisibility(GONE);
    }

    private int focusedAccent = Ui.TEXT;

    /** The timer line is drawn directly rather than as a child view, to stay inside the pill's
     * own rounded corners without a second clipped container. Inset by the corner radius so its
     * own square ends never poke past the pill's curve at full or near-zero width. */
    private float progress = 1f;

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        super.onDraw(canvas);
        if (progress <= 0.02f) return;
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(timerColor);
        float h = Ui.dp(getContext(), 2);
        float usable = getWidth() - corner * 2f;
        canvas.drawRect(corner, getHeight() - h, corner + usable * progress, getHeight(), p);
    }

    private int timerColor = 0x8CFFFFFF;

    /**
     * Shows the pill with this icon and message. {@code accent} tints the countdown line and the
     * icon. {@code durationMs} is how long before it fades itself out; {@code onAct} runs if the
     * person presses OK on it first (also dismisses it); {@code onGone} always runs once it's
     * done being shown, acted on or not, so {@link Home} knows to drop it from the focus chain.
     */
    void show(Icon.Kind kind, CharSequence text, int accent, long durationMs, Runnable onAct, Runnable onGone) {
        ui.removeCallbacksAndMessages(null);
        if (timerAnim != null) timerAnim.cancel();
        this.onAct = onAct;
        this.onGone = onGone;
        Icon drawn = new Icon(kind, Ui.dp(getContext(), 20));
        drawn.setColor(0xF2FFFFFF);
        icon.setImageDrawable(drawn);
        label.setText(text);
        timerColor = (accent & 0x00FFFFFF) | 0x8C000000;
        focusedAccent = accent;
        progress = 1f;
        invalidate();

        setAlpha(0f);
        setVisibility(VISIBLE);
        animate().alpha(1f).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();

        timerAnim = ObjectAnimator.ofFloat(this, "timerProgress", 1f, 0f);
        timerAnim.setDuration(durationMs);
        timerAnim.start();
        ui.postDelayed(this::dismiss, durationMs);
    }

    /** Named for ObjectAnimator; not called directly elsewhere. */
    @SuppressWarnings("unused")
    void setTimerProgress(float v) {
        progress = v;
        invalidate();
    }

    private void act() {
        ui.removeCallbacksAndMessages(null);
        Runnable r = onAct;
        hide();
        if (r != null) r.run();
    }

    private void dismiss() {
        hide();
    }

    private void hide() {
        if (getVisibility() != VISIBLE) return;
        if (timerAnim != null) timerAnim.cancel();
        animate().alpha(0f).setDuration(180).withEndAction(() -> {
            setVisibility(GONE);
            Runnable g = onGone;
            onGone = null;
            if (g != null) g.run();
        }).start();
    }

    boolean isShowing() {
        return getVisibility() == VISIBLE;
    }
}
