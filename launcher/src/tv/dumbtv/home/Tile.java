package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.media.tv.TvInputManager;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * A card drawn in one pass: banner, or icon plus name, or an input name. Focus brings a soft
 * accent halo (stacked translucent round rects: BlurMaskFilter is not GPU-accelerated on
 * Android 7.1), a glassy top sheen, a ring, a small overshoot pop, and a lift above neighbours.
 */
final class Tile extends View {
    private static final float FOCUS_SCALE = 1.1f;
    private static final int GLOW_STEPS = 8;

    final Item item;
    final String kind;
    private final CharSequence title;
    private final int cardW, cardH, labelH;
    private final boolean labelAlways, labelOnFocus;
    private final float radius, stroke, glowStep, lift;
    private final RectF card = new RectF(), halo = new RectF();
    private final Path clip = new Path();
    private final Path arrow = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint inner = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint under = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private boolean moving;
    private float focus;
    private ValueAnimator focusAnim;
    // Gaining focus: clearly underdamped (damping ratio ~0.29), peaking ~140ms in at roughly 4% past
    // FOCUS_SCALE before settling - the first tuning (ratio ~0.49) overshot under 2% and read as
    // "barely noticeable" on the real TV. Losing focus: critically damped, so the tile you just left
    // never dips below its normal size on the way back.
    private static final float SPRING_STIFFNESS = 600f;
    private static final float DAMPING_IN = 14f;
    private static final float DAMPING_OUT = 49f;
    private final Spring scaleSpring = new Spring(SPRING_STIFFNESS, DAMPING_IN);
    private long lastFrameNanos;
    private boolean springRunning;
    private final Choreographer.FrameCallback springCallback = this::stepSpring;

    Tile(Context c, Item item, String kind, CharSequence title, int cardW, int cardH,
            String labels, int accent) {
        super(c);
        this.item = item;
        this.kind = kind;
        this.title = title;
        this.cardW = cardW;
        this.cardH = cardH;
        boolean app = Catalog.APPS.equals(kind);
        labelH = app ? Ui.dp(c, 30) : 0;
        labelAlways = "always".equals(labels);
        labelOnFocus = "focus".equals(labels);
        radius = Ui.dp(c, 16);
        stroke = Ui.dp(c, 3);
        glowStep = Ui.dp(c, 3.5f);
        lift = Ui.dp(c, 8);
        scaleSpring.snapTo(1f);

        fill.setColor(app ? 0xFF1E2026 : 0xFF17181B);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(stroke);
        ring.setColor(accent);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, Ui.dp(c, 1)));
        edge.setColor(0x2EFFFFFF);
        glow.setColor(accent);
        dot.setColor(0xFF34C759);
        inner.setColor(Ui.TEXT);
        inner.setTypeface(Ui.MEDIUM);
        inner.setTextAlign(Paint.Align.CENTER);
        inner.setTextSize(Ui.dp(c, app ? 14 : 17));
        under.setColor(Ui.TEXT);
        under.setTypeface(Ui.MEDIUM);
        under.setTextAlign(Paint.Align.CENTER);
        under.setTextSize(Ui.dp(c, 14));

        setFocusable(true);
        setClickable(true);
        setLongClickable(true);
        setContentDescription(title);
        setOutlineProvider(null); // lift reorders drawing only; no shadow
    }

    void setMoving(boolean on) {
        moving = on;
        invalidate();
    }

    /** Ring and glow colour: the app's own colour on nature backgrounds, the accent otherwise. */
    void setGlowColor(int color) {
        if (ring.getColor() == color) return;
        ring.setColor(color);
        glow.setColor(color);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(cardW, cardH + labelH);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        card.set(0, 0, cardW, cardH);
        clip.reset();
        clip.addRoundRect(card, radius, radius, Path.Direction.CW);
        sheen.setShader(new LinearGradient(0, 0, 0, cardH * 0.55f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        setPivotX(cardW / 2f);
        setPivotY(cardH / 2f);
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        scaleSpring.setDamping(focused ? DAMPING_IN : DAMPING_OUT);
        scaleSpring.setTarget(focused ? FOCUS_SCALE : 1f);
        if (!springRunning) {
            springRunning = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(springCallback);
        }
        animate().translationZ(focused ? lift : 0f)
                .setInterpolator(focused ? new OvershootInterpolator(1.6f) : new DecelerateInterpolator())
                .setDuration(focused ? 260 : 170).start();
        if (focusAnim != null) focusAnim.cancel();
        focusAnim = ValueAnimator.ofFloat(focus, focused ? 1f : 0f);
        focusAnim.setDuration(focused ? 240 : 160);
        focusAnim.addUpdateListener(a -> {
            focus = (float) a.getAnimatedValue();
            invalidate();
        });
        focusAnim.start();
    }

    /** Drives scaleSpring one Choreographer frame at a time and re-posts itself until the
     * spring settles — real elapsed time each frame, not an assumed fixed step, since a frame
     * can occasionally take longer than 16ms on this hardware. */
    private void stepSpring(long frameTimeNanos) {
        if (!isAttachedToWindow()) {
            springRunning = false;
            return;
        }
        float dt = lastFrameNanos == 0L ? 1f / 60f
                : Math.min(0.05f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = frameTimeNanos;
        boolean stillMoving = scaleSpring.step(dt);
        setScaleX(scaleSpring.value());
        setScaleY(scaleSpring.value());
        if (stillMoving) {
            Choreographer.getInstance().postFrameCallback(springCallback);
        } else {
            springRunning = false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (springRunning) {
            Choreographer.getInstance().removeFrameCallback(springCallback);
            springRunning = false;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Drawable banner = item.banner, icon = item.icon;

        if (focus > 0.01f && !moving) {
            for (int i = GLOW_STEPS; i >= 1; i--) {
                float grow = i * glowStep;
                halo.set(-grow, -grow, cardW + grow, cardH + grow);
                float t = 1f - (i - 1f) / GLOW_STEPS;
                glow.setAlpha((int) (46 * t * t * focus));
                canvas.drawRoundRect(halo, radius + grow, radius + grow, glow);
            }
        }

        canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(card, fill);
        if (banner != null) {
            banner.setBounds(0, 0, cardW, cardH);
            banner.draw(canvas);
        } else if (icon != null) {
            int size = cardH * 46 / 100;
            int left = (cardW - size) / 2, top = cardH * 12 / 100;
            icon.setBounds(left, top, left + size, top + size);
            icon.draw(canvas);
            drawLine(canvas, inner, cardW / 2f, cardH - cardH * 13 / 100f);
        } else if (!Catalog.APPS.equals(kind)) {
            drawLine(canvas, inner, cardW / 2f, cardH / 2f - (inner.ascent() + inner.descent()) / 2);
        }
        if (focus > 0.01f) {
            sheen.setAlpha((int) (255 * focus));
            canvas.drawRect(card, sheen);
        }
        if (moving) canvas.drawColor(0x99000000);
        canvas.restore();

        if (item.state == TvInputManager.INPUT_STATE_CONNECTED) {
            float r = Ui.dp(getContext(), 3.5f);
            canvas.drawCircle(cardW - r * 3, r * 3, r, dot);
        }
        float half = stroke / 2;
        if (focus < 0.99f && !moving) {
            edge.setAlpha((int) (0x2E * (1f - focus)));
            float e = edge.getStrokeWidth() / 2;
            canvas.drawRoundRect(e, e, cardW - e, cardH - e, radius - e, radius - e, edge);
        }
        if (focus > 0.01f || moving) {
            ring.setAlpha(moving ? 255 : (int) (255 * focus));
            ring.setPathEffect(moving ? new DashPathEffect(new float[] {stroke * 3, stroke * 2}, 0) : null);
            canvas.drawRoundRect(half, half, cardW - half, cardH - half, radius - half, radius - half, ring);
        }
        if (moving) drawArrows(canvas);
        float labelAlpha = labelAlways ? 1f : labelOnFocus ? focus : 0f;
        if (labelH > 0 && banner != null && labelAlpha > 0.01f) {
            under.setAlpha((int) (255 * labelAlpha));
            drawLine(canvas, under, cardW / 2f, cardH + labelH - Ui.dp(getContext(), 4));
        }
    }

    private void drawLine(Canvas canvas, TextPaint paint, float x, float baseline) {
        float room = cardW - Ui.dp(getContext(), 16);
        CharSequence s = TextUtils.ellipsize(title, paint, room, TextUtils.TruncateAt.END);
        canvas.drawText(s, 0, s.length(), x, baseline, paint);
    }

    private void drawArrows(Canvas canvas) {
        float h = cardH / 6f, w = h * 0.7f, mid = cardH / 2f, pad = h * 0.8f;
        inner.setStyle(Paint.Style.FILL);
        arrow.reset();
        arrow.moveTo(pad, mid);
        arrow.lineTo(pad + w, mid - h / 2);
        arrow.lineTo(pad + w, mid + h / 2);
        arrow.close();
        arrow.moveTo(cardW - pad, mid);
        arrow.lineTo(cardW - pad - w, mid - h / 2);
        arrow.lineTo(cardW - pad - w, mid + h / 2);
        arrow.close();
        canvas.drawPath(arrow, inner);
    }
}
