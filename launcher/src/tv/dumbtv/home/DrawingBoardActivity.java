package tv.dumbtv.home;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Shows whatever was last drawn on the phone page, full-screen, polling the same Worker that
 * page posts to. Stays open until the person leaves it themselves (Back, or Home like any other
 * screen) — it does not time out or close itself on its own.
 */
public final class DrawingBoardActivity extends Activity {
    private static final String BASE = "https://dumbtv-services.rudrakshsimlote.workers.dev";
    private static final long POLL_MS = 800;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();
    private ImageView photo;
    private TextView hint;
    private long lastSeenUpdated = -1;
    private boolean running;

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
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(photo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        hint = Ui.text(this, 15, Ui.MUTED, Ui.MEDIUM);
        hint.setText("Draw on your phone at /phone \u2014 it shows up here");
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.CENTER;
        root.addView(hint, hlp);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        running = true;
        lastSeenUpdated = -1;
        poll();
    }

    @Override
    protected void onPause() {
        running = false;
        ui.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void poll() {
        if (!running) return;
        io.execute(() -> {
            Result r = fetch(this);
            ui.post(() -> {
                if (!running) return;
                if (r != null && r.updated > 0 && r.updated != lastSeenUpdated) {
                    lastSeenUpdated = r.updated;
                    show(r.bitmap);
                }
                ui.postDelayed(this::poll, POLL_MS);
            });
        });
    }

    private void show(Bitmap b) {
        if (b == null) return;
        hint.setVisibility(View.GONE);
        photo.setImageBitmap(b);
    }

    private static final class Result {
        final Bitmap bitmap;
        final long updated;

        Result(Bitmap bitmap, long updated) {
            this.bitmap = bitmap;
            this.updated = updated;
        }
    }

    /** GETs the latest drawing; null on any failure (offline, bad response, nothing drawn yet). */
    private static Result fetch(android.content.Context ctx) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(BASE + "/draw");
            conn = (HttpURLConnection) url.openConnection();
            Config.signWorker(conn, ctx);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readAll(in);
            }
            org.json.JSONObject obj = new org.json.JSONObject(body);
            long updated = obj.optLong("updated", 0);
            String image = obj.isNull("image") ? null : obj.optString("image", null);
            if (image == null || updated == 0) return new Result(null, 0);
            int comma = image.indexOf(',');
            byte[] bytes = Base64.decode(comma >= 0 ? image.substring(comma + 1) : image, Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            return new Result(bmp, updated);
        } catch (IOException | RuntimeException | org.json.JSONException e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
        }
        return sb.toString();
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
