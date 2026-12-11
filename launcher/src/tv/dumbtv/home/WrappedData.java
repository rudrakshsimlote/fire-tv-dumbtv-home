package tv.dumbtv.home;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The numbers behind TV Wrapped, worked out on the TV from what it already keeps.
 *
 * Hours per app come from Android's own usage history, which Fire OS keeps in monthly buckets
 * for months: that covers the whole stretch since this launcher took over. When in the day the
 * TV gets watched, and the biggest single day, need finer detail than that, so they come from
 * {@link WatchLog} (kept from Dec 11, 2026 on) plus the last week of detailed events Android
 * keeps, and are labelled with the month they cover rather than passed off as the whole year.
 *
 * Only real, launchable apps count. Home screens, settings and screensavers are left out, since
 * Fire OS counts a home screen left on as "in use" for hours.
 */
final class WrappedData {
    static final class App {
        final String pkg;
        final String label;
        long minutes;
        Drawable banner;
        int color;

        App(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
        }
    }

    /** When the count starts: the week this launcher took over the TV. */
    static final long SINCE = at(2026, Calendar.OCTOBER, 25);

    long since = SINCE, until;
    final List<App> apps = new ArrayList<>();
    long totalMinutes;
    int days;
    /** Minutes watched in each hour of the day, over the detailed days only. */
    final long[] hours = new long[24];
    long detailMinutes;
    String detailLabel = "";
    String bestDay = "";
    long bestDayMinutes;
    int drawings = -1, notes = -1, photos = -1;
    final List<File> album = new ArrayList<>();

    private static long at(int y, int m, int d) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(y, m, d, 0, 0, 0);
        return c.getTimeInMillis();
    }

    /** Wrapped names for a few apps whose own names mean little on a card. */
    static String label(String pkg, String fallback) {
        if ("com.mvas.stb.emu.pro".equals(pkg)) return "IPTV";
        if ("com.creative.fastscreen.tv".equals(pkg)) return "Cast from phones";
        return fallback;
    }

    /** Slow (binder queries, banner loading, one network call): call off the UI thread. */
    static WrappedData load(Context c) {
        WrappedData w = new WrappedData();
        Config cfg = Config.get(c);
        w.until = Math.min(System.currentTimeMillis(), at(2027, Calendar.JANUARY, 1));
        w.days = (int) Math.max(1, Math.round((w.until - w.since) / 86_400_000.0));

        // Which apps count: everything launchable on the home row, minus home screens and settings.
        Map<String, App> counted = new HashMap<>();
        PackageManager pm = c.getPackageManager();
        for (Item it : Catalog.apps(c)) {
            String p = it.id;
            if (p.equals(c.getPackageName()) || p.startsWith("internal.") || p.contains("settings")
                    || p.equals("com.amazon.tv.launcher") || p.contains("screensaver")) {
                continue;
            }
            App a = new App(p, label(p, Catalog.label(cfg, it).toString()));
            counted.put(p, a);
            Catalog.art(pm, it);
            a.banner = it.banner != null ? it.banner : it.icon;
            a.color = Vivid.of(a.banner, cfg.accent());
        }

        UsageStatsManager usage = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usage != null) {
            for (UsageStats s : usage.queryUsageStats(UsageStatsManager.INTERVAL_MONTHLY, w.since, w.until)) {
                // A bucket that ended before the start date belongs to the old launcher's days.
                if (s.getLastTimeStamp() < w.since) continue;
                App a = counted.get(s.getPackageName());
                if (a != null) a.minutes += s.getTotalTimeInForeground() / 60_000;
            }
        }
        for (App a : counted.values()) {
            // Never more than 20 hours a day for one app: anything past that is bookkeeping.
            a.minutes = Math.min(a.minutes, w.days * 20L * 60);
            if (a.minutes >= 30) w.apps.add(a);
        }
        Collections.sort(w.apps, (x, y) -> Long.compare(y.minutes, x.minutes));
        for (App a : w.apps) w.totalMinutes += a.minutes;
        for (App a : w.apps) {
            android.util.Log.i("dumbtv", "wrapped: " + a.pkg + " = " + a.minutes / 60 + " h");
        }

        w.detail(c, usage, counted.keySet());
        w.family(c);
        File base = cfg.screensaverPhoto();
        if (base.isFile()) w.album.add(base);
        File[] fr = Remote.frameDir(c).listFiles((d, n) -> n.endsWith(".jpg"));
        if (fr != null) Collections.addAll(w.album, fr);
        return w;
    }

    /**
     * Hour-of-day and biggest-day numbers: the watch log where it has the day, otherwise the
     * last week's detailed events (switch to an app, switch away), each stretch capped at three
     * hours so a TV that went to sleep on an app doesn't count the night.
     */
    private void detail(Context c, UsageStatsManager usage, Set<String> counted) {
        SimpleDateFormat dayKey = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Map<String, Long> perDay = new TreeMap<>();
        Map<String, long[]> perDayHours = new TreeMap<>();

        Map<String, Integer> log = new HashMap<>();
        WatchLog.read(WatchLog.file(c), log);
        Set<String> logDays = new HashSet<>();
        for (Map.Entry<String, Integer> e : log.entrySet()) {
            String[] p = e.getKey().split(" ");
            if (!counted.contains(p[2])) continue;
            logDays.add(p[0]);
            add(perDay, perDayHours, p[0], Integer.parseInt(p[1]), e.getValue());
        }

        if (usage != null) {
            long now = System.currentTimeMillis();
            UsageEvents ev = usage.queryEvents(Math.max(since, now - 8 * 86_400_000L), now);
            UsageEvents.Event e = new UsageEvents.Event();
            String cur = null;
            long start = 0;
            Calendar cal = Calendar.getInstance();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int type = e.getEventType();
                if (type != UsageEvents.Event.MOVE_TO_FOREGROUND && type != UsageEvents.Event.MOVE_TO_BACKGROUND) {
                    continue;
                }
                if (cur != null && (type == UsageEvents.Event.MOVE_TO_FOREGROUND || cur.equals(e.getPackageName()))) {
                    long end = Math.min(e.getTimeStamp(), start + 3 * 3600_000L);
                    // Spread the stretch over the hours it covers, minute by minute.
                    for (long t = start; t < end; t += 60_000) {
                        cal.setTimeInMillis(t);
                        String d = dayKey.format(cal.getTime());
                        if (!logDays.contains(d)) add(perDay, perDayHours, d, cal.get(Calendar.HOUR_OF_DAY), 1);
                    }
                    cur = null;
                }
                if (type == UsageEvents.Event.MOVE_TO_FOREGROUND && counted.contains(e.getPackageName())) {
                    cur = e.getPackageName();
                    start = e.getTimeStamp();
                }
            }
        }

        String first = null, last = null;
        for (Map.Entry<String, Long> d : perDay.entrySet()) {
            if (d.getValue() < 5) continue;
            if (first == null) first = d.getKey();
            last = d.getKey();
            long[] h = perDayHours.get(d.getKey());
            for (int i = 0; i < 24; i++) hours[i] += h[i];
            detailMinutes += d.getValue();
            if (d.getValue() > bestDayMinutes) {
                bestDayMinutes = d.getValue();
                bestDay = d.getKey();
            }
        }
        if (first != null) {
            try {
                SimpleDateFormat in = new SimpleDateFormat("yyyyMMdd", Locale.US);
                Date a = in.parse(first), b = in.parse(last);
                SimpleDateFormat month = new SimpleDateFormat("MMMM", Locale.US);
                String ma = month.format(a), mb = month.format(b);
                detailLabel = ma.equals(mb) ? ma : ma + " and " + mb;
                bestDay = new SimpleDateFormat("EEEE, MMM d", Locale.US).format(in.parse(bestDay));
            } catch (Exception ignored) {
                detailLabel = "";
            }
        }
        android.util.Log.i("dumbtv", "wrapped: detail " + detailLabel + " " + detailMinutes / 60
                + " h over " + perDay.size() + " days, best " + bestDay);
    }

    private static void add(Map<String, Long> perDay, Map<String, long[]> perDayHours, String day, int hour, long min) {
        Long v = perDay.get(day);
        perDay.put(day, (v == null ? 0 : v) + min);
        long[] h = perDayHours.get(day);
        if (h == null) perDayHours.put(day, h = new long[24]);
        h[hour] += min;
    }

    private void family(Context c) {
        try {
            JSONObject s = new JSONObject(Remote.get(c, "/stats"));
            drawings = s.optInt("drawings", 0);
            notes = s.optInt("notes", 0);
            photos = s.optInt("photos", 0);
        } catch (Exception ignored) {
            // offline: the family card just leaves the counts out
        }
    }

    /** The hour most watched, as "9 PM"; -1 with no detail. */
    int peakHour() {
        int best = -1;
        for (int i = 0; i < 24; i++) if (hours[i] > 0 && (best < 0 || hours[i] > hours[best])) best = i;
        return best;
    }

    static String hourLabel(int h) {
        if (h == 0) return "midnight";
        if (h == 12) return "noon";
        return (h % 12) + (h < 12 ? " AM" : " PM");
    }

    String range() {
        SimpleDateFormat f = new SimpleDateFormat("MMM d", Locale.US);
        return (f.format(new Date(since)) + " – " + f.format(new Date(until - 1))).toUpperCase(Locale.US);
    }

    int year() {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(since);
        return c.get(Calendar.YEAR);
    }
}
