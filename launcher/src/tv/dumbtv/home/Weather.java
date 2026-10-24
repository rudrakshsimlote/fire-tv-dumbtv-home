package tv.dumbtv.home;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * A single current-conditions reading from Open-Meteo: no API key, no account, no tracking.
 * {@link #fetch} opens the only network connection anywhere in this app; call it off the UI
 * thread. {@link #cached} is safe to call from the UI thread (one small local file).
 */
final class Weather {
    private static final long MAX_AGE_MS = 45 * 60_000L;

    enum Sky { CLEAR, CLOUD, RAIN, SNOW, STORM, FOG }

    final int tempF;
    final Sky sky;

    private Weather(int tempF, Sky sky) {
        this.tempF = tempF;
        this.sky = sky;
    }

    /** WMO weather codes, grouped the way Open-Meteo's own docs group them. */
    private static Sky sky(int code) {
        if (code <= 1) return Sky.CLEAR;
        if (code <= 3) return Sky.CLOUD;
        if (code == 45 || code == 48) return Sky.FOG;
        if (code >= 95) return Sky.STORM;
        if (code >= 71 && code <= 86) return Sky.SNOW;
        if (code >= 51 && code <= 67) return Sky.RAIN;
        return Sky.CLOUD;
    }

    private static File cacheFile(Config cfg) {
        return new File(cfg.dir, "weather.cache");
    }

    /** The cached reading, or null if there isn't one or it's past {@link #MAX_AGE_MS}. */
    static Weather cached(Config cfg) {
        File f = cacheFile(cfg);
        if (!f.isFile() || System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS) return null;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            if (line == null) return null;
            String[] parts = line.split(",");
            return new Weather(Integer.parseInt(parts[0]), Sky.valueOf(parts[1]));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Fetches a fresh reading and caches it. Returns null on any failure; never throws. */
    static Weather fetch(Config cfg) {
        String lat = cfg.weatherLat(), lon = cfg.weatherLon();
        if (lat.isEmpty() || lon.isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://api.open-meteo.com/v1/forecast?latitude=" + lat
                    + "&longitude=" + lon + "&current=temperature_2m,weather_code"
                    + "&temperature_unit=fahrenheit&timezone=auto");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readAll(in);
            }
            JSONObject current = new JSONObject(body).getJSONObject("current");
            int temp = (int) Math.round(current.getDouble("temperature_2m"));
            Sky sky = sky(current.getInt("weather_code"));
            save(cfg, temp, sky);
            return new Weather(temp, sky);
        } catch (IOException | JSONException | RuntimeException e) {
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

    private static void save(Config cfg, int temp, Sky sky) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(cacheFile(cfg)), StandardCharsets.UTF_8)) {
            w.write(temp + "," + sky.name());
        } catch (IOException ignored) {
            // next fetch just tries again
        }
    }
}
