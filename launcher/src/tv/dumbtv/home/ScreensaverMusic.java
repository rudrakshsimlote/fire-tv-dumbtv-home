package tv.dumbtv.home;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Background music for the screensaver: shuffles the tracks in the settings folder's music/
 * directory, one after another, never the same track twice in a row.
 *
 * Levels: the tracks come from different recordings and can be 15 dB apart, so music/levels.txt
 * holds a per-track correction in dB toward one common level (measured offline on the PC).
 * Negative corrections turn the player down; positive ones go through LoudnessEnhancer, since a
 * MediaPlayer's own volume can only attenuate.
 *
 * Manners: stays silent if anything else is already playing (Spotify, say), gives way the moment
 * another app takes audio focus, fades in slowly instead of starting at full level, and stops at
 * once when the screensaver is dismissed.
 */
final class ScreensaverMusic implements AudioManager.OnAudioFocusChangeListener {
    private static final long STEP_MS = 50;
    private final AudioManager audio;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<File> queue = new ArrayList<>();
    private final Map<String, Float> levels = new HashMap<>();
    private File[] tracks;
    private MediaPlayer player;
    private LoudnessEnhancer boost;
    private File last;
    private float base, trackVolume, fade;
    private long fadeMs;
    private boolean running, first;
    private int failures;

    private final Runnable fader = new Runnable() {
        @Override
        public void run() {
            if (!running || player == null) return;
            fade = Math.min(1f, fade + STEP_MS / (float) fadeMs);
            apply();
            if (fade < 1f) ui.postDelayed(this, STEP_MS);
        }
    };

    ScreensaverMusic(Context c) {
        audio = (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }

    /** volume: 0..1, applied on top of each track's level correction and the TV's own volume. */
    void start(File dir, float volume) {
        if (running || audio == null) return;
        if (audio.isMusicActive()) return;
        tracks = dir.listFiles((d, n) -> n.endsWith(".mp3") || n.endsWith(".ogg") || n.endsWith(".m4a"));
        if (tracks == null || tracks.length == 0) return;
        if (audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
        base = volume;
        running = true;
        first = true;
        failures = 0;
        queue.clear();
        loadLevels(new File(dir, "levels.txt"));
        playNext();
    }

    void stop() {
        if (!running) return;
        running = false;
        ui.removeCallbacksAndMessages(null);
        release();
        audio.abandonAudioFocus(this);
    }

    @Override
    public void onAudioFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            stop();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (player != null) player.setVolume(0.2f * level(), 0.2f * level());
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            apply();
        }
    }

    private void playNext() {
        if (!running) return;
        release();
        if (failures > tracks.length) {
            stop(); // every track failed to play; don't loop forever
            return;
        }
        if (queue.isEmpty()) refill();
        File f = queue.remove(0);
        last = f;
        Float corr = levels.get(f.getName());
        float db = corr == null ? 0f : corr;
        trackVolume = db < 0 ? (float) Math.pow(10, db / 20.0) : 1f;
        fade = 0f;
        fadeMs = first ? 5000 : 1200;
        first = false;
        try {
            MediaPlayer p = new MediaPlayer();
            player = p;
            p.setAudioStreamType(AudioManager.STREAM_MUSIC);
            p.setDataSource(f.getPath());
            p.setVolume(0f, 0f);
            p.setOnPreparedListener(mp -> {
                if (!running || mp != player) return;
                if (db > 0) {
                    try {
                        boost = new LoudnessEnhancer(mp.getAudioSessionId());
                        boost.setTargetGain(Math.round(db * 100)); // millibels
                        boost.setEnabled(true);
                    } catch (RuntimeException e) {
                        boost = null; // unsupported: plays a little quieter, nothing worse
                    }
                }
                mp.start();
                failures = 0;
                ui.post(fader);
            });
            p.setOnCompletionListener(mp -> playNext());
            p.setOnErrorListener((mp, what, extra) -> {
                failures++;
                ui.post(this::playNext);
                return true;
            });
            p.prepareAsync();
        } catch (Exception e) {
            failures++;
            ui.postDelayed(this::playNext, 500);
        }
    }

    private void refill() {
        List<File> all = new ArrayList<>(Arrays.asList(tracks));
        Collections.shuffle(all);
        if (all.size() > 1 && all.get(0).equals(last)) Collections.swap(all, 0, all.size() - 1);
        queue.addAll(all);
    }

    private float level() {
        return trackVolume * base;
    }

    private void apply() {
        if (player == null) return;
        float v = level() * fade;
        try {
            player.setVolume(v, v);
        } catch (IllegalStateException ignored) {
        }
    }

    private void release() {
        ui.removeCallbacks(fader);
        if (boost != null) {
            boost.release();
            boost = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void loadLevels(File f) {
        levels.clear();
        if (!f.isFile()) return;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 2) {
                    try {
                        levels.put(parts[0], Float.parseFloat(parts[1]));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }
}
