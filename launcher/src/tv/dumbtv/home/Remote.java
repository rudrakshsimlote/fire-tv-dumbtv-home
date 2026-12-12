package tv.dumbtv.home;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * "Send to TV" from the family phone page: polls the Worker for the latest command and carries it
 * out, from inside Keeper's always-running service so it works while another app is playing.
 *
 * An "app" command opens that app, but only if it is one of this TV's own home-screen apps (the
 * Worker checks against the list this TV published, and this class checks again against what is
 * actually installed). A "note" command shows on the home screen's notice pill when Home is in
 * front, and as a plain Android toast over anything else, since this app doesn't draw over others.
 * Once "draw over other apps" is granted (adb, once), notes use {@link NoteOverlay} instead: a
 * big banner, or a full-screen takeover with a chime for urgent ones.
 */
final class Remote {
    private static final String BASE = "https://dumbtv-services.rudrakshsimlote.workers.dev";
    private static final long POLL_MS = 4000;
    /** A command older than this, by the Worker's own clock, is stale (the TV was off or asleep). */
    private static final long MAX_AGE_MS = 90_000;

    interface Notes {
        void showNote(String text);
    }

    /** Set by Home while it is in front; notes go to its notice pill instead of a toast. */
    static volatile Notes home;

    private static Handler worker;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static long seen = -1;

    private Remote() {
    }

    static void start(Context c) {
        if (worker != null) return;
        Context app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("remote");
        t.start();
        worker = new Handler(t.getLooper());
        // Find the TV on the network ahead of time, so an urgent note can switch it on at once.
        worker.postDelayed(() -> {
            try {
                SamsungTv.findIfNeeded(app);
            } catch (Throwable ignored) {
                // tried again by the first urgent note
            }
        }, 20_000);
        worker.post(new Runnable() {
            @Override
            public void run() {
                try {
                    poll(app);
                } catch (Throwable ignored) {
                    // offline or a bad response: try again next round
                }
                worker.postDelayed(this, POLL_MS);
            }
        });
    }

    private static void poll(Context c) throws Exception {
        Config cfg = Config.get(c);
        if (cfg.get("worker.key", "").isEmpty()) return;
        JSONObject res = new JSONObject(request(c, "GET", "/send", null));
        long rev = res.optLong("photos", 0);
        if (rev != photosRev) {
            try {
                syncPhotos(c);
                photosRev = rev;
            } catch (Exception e) {
                android.util.Log.w("dumbtv", "photos: sync failed, retrying next round", e);
            }
        }
        if (res.isNull("cmd")) return;
        JSONObject cmd = res.getJSONObject("cmd");
        long id = cmd.getLong("id"), now = res.getLong("now");
        if (seen < 0) {
            try {
                seen = Long.parseLong(cfg.get("send.seen", "0"));
            } catch (NumberFormatException e) {
                seen = 0;
            }
        }
        if (id <= seen) return;
        seen = id;
        // Config is written from the main thread only, like everywhere else in the app.
        ui.post(() -> cfg.set("send.seen", String.valueOf(id)));
        if (now - id > MAX_AGE_MS) return;
        String type = cmd.optString("type");
        if ("app".equals(type)) ui.post(() -> open(c, cmd.optString("pkg")));
        else if ("note".equals(type)) ui.post(() -> note(c, cmd.optString("text"), cmd.optBoolean("urgent")));
    }

    private static void open(Context c, String pkg) {
        for (Item it : Catalog.apps(c)) {
            if (it.id.equals(pkg) && it.intent != null) {
                Intent i = new Intent(it.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    c.startActivity(i);
                    android.util.Log.i("dumbtv", "remote: opened " + pkg);
                } catch (RuntimeException e) {
                    android.util.Log.w("dumbtv", "remote: could not open " + pkg, e);
                }
                return;
            }
        }
        android.util.Log.w("dumbtv", "remote: refused " + pkg + " (not a home-screen app)");
    }

    private static void note(Context c, String text, boolean urgent) {
        if (text.isEmpty()) return;
        // The big banner / takeover, over anything, when the TV allows drawing over apps.
        if (NoteOverlay.allowed(c)) {
            android.util.Log.i("dumbtv", "remote: note (overlay" + (urgent ? ", urgent" : "") + ")");
            NoteOverlay.show(c, text, urgent);
            return;
        }
        android.util.Log.i("dumbtv", "remote: note (" + (home != null ? "home" : "toast") + ")");
        Notes h = home;
        if (h != null) h.showNote(text);
        else overlay(c, text);
    }

    /**
     * Over another app, a toast is the only thing this app may show (no draw-over-apps
     * permission). The stock one is tiny from the couch and landed on top of YouTube's own text
     * in testing, so this one wears the home screen's notice look instead: bigger, nearly solid,
     * centered low on the screen.
     */
    @SuppressWarnings("deprecation") // custom toast views still work on Android 7.1
    private static void overlay(Context c, String text) {
        android.widget.LinearLayout pill = new android.widget.LinearLayout(c);
        pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
        pill.setPadding(Ui.dp(c, 26), Ui.dp(c, 16), Ui.dp(c, 30), Ui.dp(c, 16));
        android.graphics.drawable.GradientDrawable bg = Ui.round(0xF0141820, Ui.dp(c, 30));
        bg.setStroke(Ui.dp(c, 2), Config.get(c).accent());
        pill.setBackground(bg);
        android.widget.ImageView icon = new android.widget.ImageView(c);
        Icon drawn = new Icon(Icon.Kind.ASK, Ui.dp(c, 26));
        drawn.setColor(0xFFFFFFFF);
        icon.setImageDrawable(drawn);
        android.widget.LinearLayout.LayoutParams ilp =
                new android.widget.LinearLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26));
        ilp.rightMargin = Ui.dp(c, 14);
        pill.addView(icon, ilp);
        android.widget.TextView label = Ui.text(c, 22, 0xFFFFFFFF, Ui.MEDIUM);
        label.setText(text);
        pill.addView(label);
        Toast t = new Toast(c);
        t.setView(pill);
        t.setDuration(Toast.LENGTH_LONG);
        t.setGravity(android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL, 0, Ui.dp(c, 90));
        t.show();
    }

    /** Publishes this TV's home-screen apps so the phone page can list them. Only when changed. */
    static void publishApps(Context c, List<Item> apps) {
        if (worker == null) return;
        Config cfg = Config.get(c);
        JSONArray list = new JSONArray();
        try {
            for (Item it : apps) {
                if (it.id.startsWith("internal.") || it.intent == null) continue;
                list.put(new JSONObject().put("pkg", it.id).put("label", Catalog.label(cfg, it).toString()));
            }
        } catch (org.json.JSONException e) {
            return;
        }
        String body = "{\"apps\":" + list + "}";
        String sig = String.valueOf(body.hashCode());
        if (sig.equals(cfg.get("send.apps", ""))) return;
        Context app = c.getApplicationContext();
        worker.post(() -> {
            try {
                request(app, "POST", "/apps", body);
                ui.post(() -> cfg.set("send.apps", sig));
            } catch (Throwable ignored) {
                // retried the next time the home screen opens
            }
        });
    }

    /** The album revision last synced; -1 so the first poll after start always syncs. */
    private static long photosRev = -1;

    /**
     * Mirrors the family album (added from the phone page) into the settings folder's frame/
     * directory, which the screensaver rotates through. Only new photos are downloaded, removed
     * ones are deleted, and each file's date is set to when it was added so the screensaver can
     * show new ones first. Runs on this class's own thread, so a slow download never touches the UI.
     */
    private static void syncPhotos(Context c) throws Exception {
        File dir = frameDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("no frame dir");
        JSONArray list = new JSONObject(request(c, "GET", "/photos", null)).getJSONArray("photos");
        java.util.Set<String> keep = new java.util.HashSet<>();
        int added = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.getJSONObject(i);
            String id = p.getString("id");
            if (!id.matches("[a-z0-9]{6,20}")) continue;
            String name = id + ".jpg";
            keep.add(name);
            File f = new File(dir, name);
            if (f.isFile()) continue;
            File tmp = new File(dir, name + ".part");
            try (OutputStream out = new java.io.FileOutputStream(tmp)) {
                download(c, "/photos/" + id, out);
            }
            if (!tmp.renameTo(f)) throw new java.io.IOException("rename " + name);
            f.setLastModified(p.optLong("added", System.currentTimeMillis()));
            added++;
        }
        int removed = 0;
        File[] have = dir.listFiles();
        if (have != null) {
            for (File f : have) {
                if (!keep.contains(f.getName()) && f.delete()) removed++;
            }
        }
        android.util.Log.i("dumbtv", "photos: synced " + keep.size() + " (+" + added + " -" + removed + ")");
    }

    static File frameDir(Context c) {
        return new File(Config.get(c).dir, "frame");
    }

    private static void download(Context c, String path, OutputStream out) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        try {
            Config.signWorker(conn, c);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(20000);
            if (conn.getResponseCode() != 200) throw new java.io.IOException("HTTP " + conn.getResponseCode());
            byte[] buf = new byte[16384];
            try (InputStream in = conn.getInputStream()) {
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
        } finally {
            conn.disconnect();
        }
    }

    /** A signed GET to the Worker, for other screens (TV Wrapped's family counts). Blocking. */
    static String get(Context c, String path) throws Exception {
        return request(c, "GET", path, null);
    }

    private static String request(Context c, String method, String path, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        try {
            Config.signWorker(conn, c);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod(method);
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            if (conn.getResponseCode() != 200) throw new java.io.IOException("HTTP " + conn.getResponseCode());
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream();
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) sb.append(line);
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
