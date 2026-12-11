package tv.dumbtv.home;

import android.content.Context;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * A tiny local diary of what was on screen, for TV Wrapped: minutes per app per hour of each day.
 * Fed once a minute by {@link Keeper} with the app it already knows is in front. Nothing is
 * counted while the TV is asleep or the screensaver is up, so idle time doesn't pass for watching.
 * Stays in the app's own folder on the TV; it is never sent anywhere.
 *
 * File format, one line per day, hour and app: {@code 20261211 21 com.netflix.ninja 37}.
 */
final class WatchLog {
    private static final String NAME = "watch.log";
    private static final long FLUSH_MS = 5 * 60_000L;

    private final File file;
    private final PowerManager power;
    /** "yyyyMMdd HH package" to minutes. */
    private final Map<String, Integer> minutes = new TreeMap<>();
    private final SimpleDateFormat key = new SimpleDateFormat("yyyyMMdd HH", Locale.US);
    private long lastFlush;
    private boolean dirty;

    WatchLog(Context c) {
        file = new File(dir(c), NAME);
        power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        read(file, minutes);
    }

    static File dir(Context c) {
        return new File(Config.get(c).dir, "wrapped");
    }

    static File file(Context c) {
        return new File(dir(c), NAME);
    }

    /** One minute of whatever is in front. {@code pkg}/{@code cls} may be null when unknown. */
    void minute(String pkg, String cls) {
        if (pkg == null || power == null || !power.isInteractive()) return;
        if (cls != null && (cls.endsWith(".ScreensaverActivity") || cls.contains("screensaver")
                || cls.contains("Dream"))) {
            return;
        }
        if (pkg.equals("com.amazon.ftv.screensaver")) return;
        String k = key.format(new Date()) + " " + pkg;
        Integer v = minutes.get(k);
        minutes.put(k, v == null ? 1 : v + 1);
        dirty = true;
        long now = System.currentTimeMillis();
        if (now - lastFlush >= FLUSH_MS) flush();
    }

    void flush() {
        lastFlush = System.currentTimeMillis();
        if (!dirty) return;
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
        File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Integer> e : minutes.entrySet()) {
                w.write(e.getKey() + " " + e.getValue() + "\n");
            }
        } catch (Exception e) {
            return;
        }
        if (tmp.renameTo(file)) dirty = false;
    }

    /** Reads a log into "yyyyMMdd HH package" to minutes. Bad lines are skipped. */
    static void read(File f, Map<String, Integer> into) {
        if (!f.isFile()) return;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] p = line.trim().split(" ");
                if (p.length != 4) continue;
                try {
                    into.put(p[0] + " " + p[1] + " " + p[2], Integer.parseInt(p[3]));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        } catch (Exception ignored) {
            // a missing or unreadable log is an empty one
        }
    }
}
