package tv.dumbtv.home;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Header button icons drawn in code (no icon font, no bitmaps): sliders and a gear. */
final class Icon extends Drawable {
    enum Kind { SLIDERS, GEAR, ASK, PENCIL, BATTERY, STORAGE, PALETTE, IMAGE, GRID, SPARKLE, INFO }

    private final Kind kind;
    private final int size;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

    Icon(Kind kind, int size) {
        this.kind = kind;
        this.size = size;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(Math.max(2f, size * 0.09f));
        setColor(0xF2FFFFFF);
        setBounds(0, 0, size, size);
    }

    void setColor(int color) {
        line.setColor(color);
        fill.setColor(color);
        invalidateSelf();
    }

    @Override
    public int getIntrinsicWidth() {
        return size;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = b.width(), x = b.left, y = b.top;
        if (kind == Kind.SLIDERS) {
            float[] rows = {0.22f, 0.5f, 0.78f}, knobs = {0.34f, 0.66f, 0.44f};
            for (int i = 0; i < 3; i++) {
                float ry = y + s * rows[i];
                c.drawLine(x + s * 0.1f, ry, x + s * 0.9f, ry, line);
                c.drawCircle(x + s * knobs[i], ry, s * 0.12f, fill);
            }
        } else if (kind == Kind.ASK) {
            android.graphics.RectF bubble = new android.graphics.RectF(x + s * 0.08f, y + s * 0.08f,
                    x + s * 0.92f, y + s * 0.72f);
            c.drawRoundRect(bubble, s * 0.2f, s * 0.2f, line);
            android.graphics.Path tail = new android.graphics.Path();
            tail.moveTo(x + s * 0.3f, y + s * 0.72f);
            tail.lineTo(x + s * 0.24f, y + s * 0.92f);
            tail.lineTo(x + s * 0.46f, y + s * 0.72f);
            tail.close();
            c.drawPath(tail, fill);
            c.drawCircle(x + s * 0.34f, y + s * 0.4f, s * 0.045f, fill);
            c.drawCircle(x + s * 0.5f, y + s * 0.4f, s * 0.045f, fill);
            c.drawCircle(x + s * 0.66f, y + s * 0.4f, s * 0.045f, fill);
        } else if (kind == Kind.PENCIL) {
            android.graphics.Path pencil = new android.graphics.Path();
            pencil.moveTo(x + s * 0.28f, y + s * 0.82f);
            pencil.lineTo(x + s * 0.62f, y + s * 0.18f);
            pencil.lineTo(x + s * 0.78f, y + s * 0.34f);
            pencil.lineTo(x + s * 0.44f, y + s * 0.88f);
            pencil.lineTo(x + s * 0.24f, y + s * 0.92f);
            pencil.close();
            c.drawPath(pencil, fill);
        } else if (kind == Kind.BATTERY) {
            android.graphics.RectF body = new android.graphics.RectF(x + s * 0.08f, y + s * 0.26f,
                    x + s * 0.8f, y + s * 0.74f);
            c.drawRoundRect(body, s * 0.06f, s * 0.06f, line);
            android.graphics.RectF cap = new android.graphics.RectF(x + s * 0.82f, y + s * 0.4f,
                    x + s * 0.92f, y + s * 0.6f);
            c.drawRoundRect(cap, s * 0.02f, s * 0.02f, fill);
            // A low, near-empty fill reads clearly as "the battery is the thing being warned
            // about" without needing a separate percentage drawn into the icon itself.
            android.graphics.RectF level = new android.graphics.RectF(x + s * 0.14f, y + s * 0.32f,
                    x + s * 0.3f, y + s * 0.68f);
            c.drawRect(level, fill);
        } else if (kind == Kind.PALETTE) {
            c.drawCircle(x + s * 0.5f, y + s * 0.5f, s * 0.4f, line);
            c.drawCircle(x + s * 0.36f, y + s * 0.38f, s * 0.07f, fill);
            c.drawCircle(x + s * 0.6f, y + s * 0.32f, s * 0.07f, fill);
            c.drawCircle(x + s * 0.68f, y + s * 0.55f, s * 0.07f, fill);
        } else if (kind == Kind.IMAGE) {
            android.graphics.RectF frame = new android.graphics.RectF(x + s * 0.1f, y + s * 0.18f,
                    x + s * 0.9f, y + s * 0.82f);
            c.drawRoundRect(frame, s * 0.1f, s * 0.1f, line);
            android.graphics.Path hill = new android.graphics.Path();
            hill.moveTo(x + s * 0.18f, y + s * 0.72f);
            hill.lineTo(x + s * 0.42f, y + s * 0.46f);
            hill.lineTo(x + s * 0.58f, y + s * 0.62f);
            hill.lineTo(x + s * 0.68f, y + s * 0.52f);
            hill.lineTo(x + s * 0.82f, y + s * 0.72f);
            c.drawPath(hill, line);
            c.drawCircle(x + s * 0.68f, y + s * 0.34f, s * 0.06f, fill);
        } else if (kind == Kind.GRID) {
            float g = s * 0.3f;
            for (int i = 0; i < 4; i++) {
                float gx = x + s * (i % 2 == 0 ? 0.14f : 0.56f), gy = y + s * (i < 2 ? 0.14f : 0.56f);
                c.drawRoundRect(new android.graphics.RectF(gx, gy, gx + g, gy + g), s * 0.06f, s * 0.06f, line);
            }
        } else if (kind == Kind.SPARKLE) {
            android.graphics.Path st = new android.graphics.Path();
            float cx = x + s * 0.44f, cy = y + s * 0.56f, r = s * 0.36f, k = r * 0.22f;
            st.moveTo(cx, cy - r);
            st.lineTo(cx + k, cy - k);
            st.lineTo(cx + r, cy);
            st.lineTo(cx + k, cy + k);
            st.lineTo(cx, cy + r);
            st.lineTo(cx - k, cy + k);
            st.lineTo(cx - r, cy);
            st.lineTo(cx - k, cy - k);
            st.close();
            c.drawPath(st, fill);
            c.drawCircle(x + s * 0.8f, y + s * 0.2f, s * 0.07f, fill);
        } else if (kind == Kind.INFO) {
            c.drawCircle(x + s * 0.5f, y + s * 0.5f, s * 0.4f, line);
            c.drawCircle(x + s * 0.5f, y + s * 0.32f, s * 0.05f, fill);
            c.drawLine(x + s * 0.5f, y + s * 0.46f, x + s * 0.5f, y + s * 0.7f, line);
        } else if (kind == Kind.STORAGE) {
            for (int i = 0; i < 3; i++) {
                float cy = y + s * (0.3f + i * 0.22f);
                android.graphics.RectF disk = new android.graphics.RectF(x + s * 0.1f, cy,
                        x + s * 0.9f, cy + s * 0.16f);
                c.drawRoundRect(disk, s * 0.08f, s * 0.08f, line);
            }
        } else {
            float cx = x + s / 2, cy = y + s / 2;
            c.drawCircle(cx, cy, s * 0.27f, line);
            c.drawCircle(cx, cy, s * 0.09f, fill);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * 2 * i / 8;
                float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
                c.drawLine(cx + cos * s * 0.34f, cy + sin * s * 0.34f, cx + cos * s * 0.45f, cy + sin * s * 0.45f, line);
            }
        }
    }

    @Override
    public void setAlpha(int alpha) {
        line.setAlpha(alpha);
        fill.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        line.setColorFilter(filter);
        fill.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
