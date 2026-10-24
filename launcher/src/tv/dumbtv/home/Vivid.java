package tv.dumbtv.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;

/**
 * An app's signature colour, taken from its banner or icon: the dominant hue among pixels that
 * are both saturated and bright, so a brand colour wins over a large white or black background
 * (Netflix red on black, YouTube red on white). Lifted to a light-friendly brightness.
 */
final class Vivid {
    private Vivid() {}

    static int of(Drawable d, int fallback) {
        if (d == null) return fallback;
        int w = 64, h = 36;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Drawable copy = d.getConstantState() != null ? d.getConstantState().newDrawable().mutate() : d;
        copy.setBounds(0, 0, w, h);
        copy.draw(new Canvas(b));
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();

        float[] weight = new float[36], sumS = new float[36], sumV = new float[36];
        float[] hsv = new float[3];
        float total = 0;
        for (int p : px) {
            if (Color.alpha(p) < 128) continue;
            Color.colorToHSV(p, hsv);
            if (hsv[1] < 0.3f || hsv[2] < 0.3f) continue;
            float wt = hsv[1] * hsv[2];
            int bin = Math.min(35, (int) (hsv[0] / 10f));
            weight[bin] += wt;
            sumS[bin] += hsv[1] * wt;
            sumV[bin] += hsv[2] * wt;
            total += wt;
        }
        if (total < px.length * 0.01f) return fallback; // no colourful area worth following
        int best = 0;
        for (int i = 1; i < 36; i++) {
            // a bin plus its neighbours, so a hue split across a bin edge still counts as one
            if (around(weight, i) > around(weight, best)) best = i;
        }
        float s = sumS[best] / weight[best], v = sumV[best] / weight[best];
        return Color.HSVToColor(new float[] {best * 10f + 5f, Math.max(0.55f, s), Math.max(0.9f, v)});
    }

    private static float around(float[] w, int i) {
        return w[i] + 0.5f * (w[(i + 35) % 36] + w[(i + 1) % 36]);
    }
}
