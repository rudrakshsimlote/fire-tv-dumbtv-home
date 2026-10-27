package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

/**
 * Weather as a line of header text, "46° and cloudy in Kendall Park", with a small icon drawn in
 * one pass like {@link Tile}: no bitmaps, no icon font. Information, so never focusable and never
 * styled like a control. The place name is weather.place in home.conf (looking it up from the
 * coordinates would mean another network request).
 */
final class WeatherView extends View {
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path moon = new Path(), cut = new Path();
    private final RectF tmp = new RectF();
    private final int iconSize, gap;
    private Weather.Sky sky;
    private String text = "";

    WeatherView(Context c) {
        super(c);
        iconSize = Ui.dp(c, 22);
        gap = Ui.dp(c, 10);
        label.setColor(Home.SUBTEXT);
        label.setTypeface(Ui.MEDIUM);
        label.setTextSize(Ui.dp(c, 17));
        setVisibility(GONE);
    }

    void show(Weather w) {
        if (w == null) {
            setVisibility(GONE);
            return;
        }
        sky = w.sky;
        String place = Config.get(getContext()).get("weather.place", "").trim();
        text = w.tempF + "\u00b0 and " + word(w.sky) + (place.isEmpty() ? "" : " in " + place);
        // The abrupt pop the instant the network call returns reads like a glitch; fading in
        // once, the first time real data arrives, is the only moment this needs it — a later
        // refresh just updates the same visible line, which doesn't need re-announcing.
        boolean firstReveal = getVisibility() != VISIBLE;
        setVisibility(VISIBLE);
        requestLayout();
        invalidate();
        if (firstReveal) {
            setAlpha(0f);
            animate().alpha(1f).setDuration(260).start();
        }
    }

    private static String word(Weather.Sky s) {
        switch (s) {
            case CLEAR: return "clear";
            case RAIN: return "rainy";
            case SNOW: return "snowy";
            case STORM: return "stormy";
            case FOG: return "foggy";
            default: return "cloudy";
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        Paint.FontMetricsInt fm = label.getFontMetricsInt();
        int h = Math.max(iconSize, fm.descent - fm.ascent);
        setMeasuredDimension(iconSize + gap + (int) Math.ceil(label.measureText(text)), h);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (sky == null) return;
        float cy = getHeight() / 2f, r = iconSize * 0.28f;
        drawIcon(c, iconSize / 2f, cy, r);
        c.drawText(text, iconSize + gap, cy - (label.ascent() + label.descent()) / 2, label);
    }

    private void drawIcon(Canvas c, float cx, float cy, float r) {
        float u = Ui.dp(getContext(), 1);
        switch (sky) {
            case CLEAR:
                if (Config.period() == 2) {
                    icon.setColor(0xFFE9E4FF);
                    moon.reset();
                    cut.reset();
                    moon.addCircle(cx, cy, r * 1.3f, Path.Direction.CW);
                    cut.addCircle(cx + r * 0.7f, cy - r * 0.5f, r * 1.1f, Path.Direction.CW);
                    moon.op(cut, Path.Op.DIFFERENCE);
                    c.drawPath(moon, icon);
                } else {
                    icon.setColor(0xFFFFC24B);
                    c.drawCircle(cx, cy, r, icon);
                    icon.setStrokeWidth(1.6f * u);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * 2 * i / 8;
                        c.drawLine(cx + (float) Math.cos(a) * r * 1.5f, cy + (float) Math.sin(a) * r * 1.5f,
                                cx + (float) Math.cos(a) * r * 2f, cy + (float) Math.sin(a) * r * 2f, icon);
                    }
                }
                break;
            case RAIN:
            case STORM:
                cloud(c, cx, cy - r * 0.35f, r, 0xFFC5CAD3);
                icon.setColor(sky == Weather.Sky.STORM ? 0xFFFFD34D : 0xFF6FB1FF);
                icon.setStrokeWidth(1.8f * u);
                for (int i = -1; i <= 1; i++) {
                    float x = cx + i * r * 0.8f;
                    c.drawLine(x, cy + r * 0.6f, x - 1.6f * u, cy + r * 1.4f, icon);
                }
                break;
            case SNOW:
                cloud(c, cx, cy - r * 0.35f, r, 0xFFC5CAD3);
                icon.setColor(0xFFFFFFFF);
                for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * r * 0.8f, cy + r * 1.1f, 1.5f * u, icon);
                break;
            default:
                cloud(c, cx, cy, r, 0xFFE2E5EB);
        }
    }

    private void cloud(Canvas c, float cx, float cy, float r, int color) {
        icon.setColor(color);
        c.drawCircle(cx - r * 0.55f, cy + r * 0.2f, r * 0.6f, icon);
        c.drawCircle(cx + r * 0.25f, cy - r * 0.1f, r * 0.8f, icon);
        c.drawCircle(cx + r * 0.95f, cy + r * 0.25f, r * 0.55f, icon);
        tmp.set(cx - r * 0.55f, cy + r * 0.2f, cx + r * 0.95f, cy + r * 0.8f);
        c.drawRect(tmp, icon);
    }
}
