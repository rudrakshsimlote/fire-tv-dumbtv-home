package tv.dumbtv.home;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

/**
 * Watches for Amazon's launcher coming back to the foreground and puts dumbtv home back on top.
 *
 * Fire OS 6.7 refuses third-party accessibility services, so Guard cannot run there. This service
 * needs no accessibility: it reads the foreground package from UsageStats (granted with
 * `appops set tv.dumbtv.home GET_USAGE_STATS allow`) and calls moveTaskToFront, which is not an
 * activity launch and therefore escapes the 5 s app-switch delay. The alarm path is only the
 * first-start fallback, before a Home task exists.
 */
public final class Keeper extends Service {
    private static final String AMAZON_PKG = "com.amazon.tv.launcher";
    // Only the home activity, never Settings/search/other KFTV screens.
    private static final String AMAZON_HOME = "com.amazon.tv.launcher.ui.HomeActivity_vNext";
    private static final long POLL_MS = 250;
    private static final long DEBOUNCE_MS = 1500;

    private static volatile boolean paused;
    private HandlerThread thread;
    private Handler worker;
    private UsageStatsManager usage;
    private long lastLaunch;
    private long lastLaunchAttempt;
    private int failStreak;
    private String topClass;
    /** What is in front right now, kept between polls (a poll only sees recent switches). */
    private String frontPkg, frontClass;
    private boolean frontTried;
    private WatchLog watchLog;

    /** Once a minute: one minute of whatever is in front goes into TV Wrapped's diary. */
    private final Runnable logMinute = new Runnable() {
        @Override
        public void run() {
            try {
                if (watchLog == null) watchLog = new WatchLog(Keeper.this);
                watchLog.minute(frontPkg, frontClass);
            } catch (Throwable ignored) {
                // never let the diary take the watchdog down
            }
            worker.postDelayed(this, 60_000);
        }
    };

    /** Lets Amazon's home stay on screen until the user opens another app, like Guard.pause(). */
    static void pause() {
        paused = true;
    }

    static void start(Context c) {
        // Fire OS 6 (Android 7.1) only; 7 and 8 use the accessibility Guard. Android 8.x would
        // also need a notification channel and refuses background startService.
        if (android.os.Build.VERSION.SDK_INT >= 26) return;
        c.startService(new Intent(c, Keeper.class));
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            try {
                check();
            } catch (Throwable ignored) {
                // Never let one bad query kill the watchdog.
            }
            worker.postDelayed(this, POLL_MS);
        }
    };

    @Override
    @SuppressWarnings("deprecation") // the channel-less builder is the only one Android 7.1 has
    public void onCreate() {
        super.onCreate();
        usage = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        startForeground(1, new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle("dumbtv")
                .setContentText("home keeper")
                .build());
        // Keep the binder queries off the UI thread: this process draws the home screen.
        thread = new HandlerThread("keeper");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(poll);
        worker.postDelayed(this::firstStart, 2500);
        worker.postDelayed(logMinute, 60_000);
        // Send to TV listens from here too, so it works while another app is in front.
        Remote.start(this);
    }

    @Override
    public void onDestroy() {
        if (worker != null && watchLog != null) worker.post(watchLog::flush);
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }

    /**
     * Logs to logcat always, and to a file under the app's own external dir only
     * while the {@code debug} marker exists there (touch it to enable, delete it
     * to stop). The file survives reboots, which is the point.
     */
    static void note(String msg) {
        android.util.Log.i("dumbtvtest", msg);
        java.io.File marker = new java.io.File(
                android.os.Environment.getExternalStorageDirectory(),
                "Android/data/tv.dumbtv.home/files/debug");
        if (!marker.exists()) return;
        try {
            java.io.File f = new java.io.File(marker.getParentFile(), "keeper.log");
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, true);
            try {
                out.write((System.currentTimeMillis() + " " + msg + "\n").getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** After a boot or an update there is no Home task yet, and UsageStats saw no new event. */
    private void firstStart() {
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null || !manager.getAppTasks().isEmpty()) return;
        android.util.Log.i("dumbtvtest", "keeper: first start");
        launch(System.currentTimeMillis());
    }

    private void check() {
        long now = System.currentTimeMillis();
        String top = top(now);
        if (top == null) return;
        if (!AMAZON_PKG.equals(top)) {
            if (!"com.android.systemui".equals(top) && !"android".equals(top)) paused = false;
            failStreak = 0; // Amazon's home isn't even showing, so the takeover is holding
            return;
        }
        if (!AMAZON_HOME.equals(topClass)) return;
        if (paused) return;
        if (now - lastLaunch < DEBOUNCE_MS) return;
        // Amazon's home is still the one showing well after our last attempt had time to take —
        // moveToFront isn't sticking. A few of these in a row, not just one (which could just be
        // ordinary multitasking mid-switch), is the real signal something changed underneath us.
        if (lastLaunchAttempt != 0 && now - lastLaunchAttempt > 3000) {
            failStreak++;
            if (failStreak == 3) flagWatchdog();
        }
        lastLaunchAttempt = now;
        launch(now);
    }

    /** A plain marker file in the same folder home.conf lives in: Home checks for it on resume,
     * shows the notice if it's there, and deletes it — so this fires again only after a fresh
     * run of failures, not on every resume while the file happens to still exist. */
    private void flagWatchdog() {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "watchdog.flag");
            f.createNewFile();
        } catch (Throwable ignored) {
        }
    }

    private String top(long now) {
        if (usage == null) return null;
        UsageEvents events = usage.queryEvents(now - 4000, now);
        UsageEvents.Event e = new UsageEvents.Event();
        String top = null;
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                top = e.getPackageName();
                topClass = e.getClassName();
            }
        }
        if (top != null) {
            frontPkg = top;
            frontClass = topClass;
        } else if (frontPkg == null && !frontTried) {
            frontTried = true; // a 6-hour look-back once, not on every quarter-second poll
            frontPkg = initialFront(now);
        }
        return top;
    }

    /** After a restart: the last app that came to the front in the past few hours, if any. */
    private String initialFront(long now) {
        UsageEvents events = usage.queryEvents(now - 6 * 3600_000L, now);
        UsageEvents.Event e = new UsageEvents.Event();
        String last = "";
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                last = e.getPackageName();
                frontClass = e.getClassName();
            }
        }
        return last.isEmpty() ? null : last;
    }

    private void launch(long now) {
        lastLaunch = now;
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            try {
                for (ActivityManager.AppTask task : manager.getAppTasks()) {
                    // An empty task is one being torn down (its activity was just
                    // finished by the task reset on a HOME press); moving it makes
                    // Fire OS relaunch the dead activity, so never touch it.
                    String top = task.getTaskInfo().topActivity == null ? ""
                            : task.getTaskInfo().topActivity.getClassName();
                    String base = task.getTaskInfo().baseActivity == null ? ""
                            : task.getTaskInfo().baseActivity.getClassName();
                    if (top.isEmpty() && base.isEmpty()) continue;
                    task.moveToFront();
                    android.util.Log.i("dumbtvtest", "keeper: moveToFront");
                    return;
                }
            } catch (Throwable t) {
                note("moveToFront threw: " + t);
                // Fall through to the alarm below.
            }
        }
        Intent i = new Intent(this, Home.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT);
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        am.setExact(AlarmManager.RTC, now, pi);
        android.util.Log.i("dumbtvtest", "keeper: alarm set");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
