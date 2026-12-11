package tv.dumbtv.home;

import android.content.Context;
import android.media.SoundPool;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The optional soft tick when focus moves between tiles. The sound is synthesized once into a
 * tiny WAV in the cache folder (a short, quickly decaying tone with a little brightness on top),
 * so no audio file ships with the app. Played quietly on the music stream: Fire OS often keeps
 * the system-sounds stream muted, which would make a toggle that seems to do nothing.
 */
final class FocusSound {
    static final int RATE = 44100;
    private static final float VOLUME = 0.22f;
    private static SoundPool pool;
    private static int id;
    private static boolean ready;
    private static long lastKey;

    private FocusSound() {
    }

    static void init(Context c) {
        if (pool != null) return;
        // USAGE_GAME plays on the music stream, so the tick follows the TV's normal volume.
        pool = new SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
                new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_GAME)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()).build();
        pool.setOnLoadCompleteListener((p, sample, status) -> ready = status == 0);
        File f = new File(c.getCacheDir(), "tick.wav");
        try {
            if (!f.isFile()) write(f);
            id = pool.load(f.getPath(), 1);
        } catch (IOException e) {
            pool.release();
            pool = null;
        }
    }

    /** Called on every remote key press, so a tick only follows focus the person moved. */
    static void keyPressed() {
        lastKey = SystemClock.uptimeMillis();
    }

    static void tick(Config cfg) {
        if (pool == null || !ready || !"on".equals(cfg.get(Config.SOUND))) return;
        if (SystemClock.uptimeMillis() - lastKey > 400) return;
        int stream = pool.play(id, VOLUME, VOLUME, 1, 0, 1f);
        android.util.Log.i("dumbtv", "focus tick: stream " + stream);
    }

    /** 40 ms: a 1.9 kHz tone plus a quieter octave above, both dying away within a few ms. */
    private static void write(File f) throws IOException {
        int n = RATE * 40 / 1000;
        byte[] pcm = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = i / (double) RATE;
            double env = Math.exp(-t / 0.0065) * Math.min(1.0, i / 40.0);
            double s = (Math.sin(2 * Math.PI * 1900 * t) + 0.35 * Math.sin(2 * Math.PI * 3800 * t)) * env * 0.55;
            short v = (short) Math.round(Math.max(-1, Math.min(1, s)) * 32767);
            pcm[i * 2] = (byte) v;
            pcm[i * 2 + 1] = (byte) (v >> 8);
        }
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(header(pcm.length));
            out.write(pcm);
        }
    }

    /** A 16-bit mono PCM WAV header; also used for {@link NoteOverlay}'s chime. */
    static byte[] header(int dataLen) {
        byte[] h = new byte[44];
        put(h, 0, "RIFF");
        le(h, 4, 36 + dataLen, 4);
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        le(h, 16, 16, 4);
        le(h, 20, 1, 2);      // PCM
        le(h, 22, 1, 2);      // mono
        le(h, 24, RATE, 4);
        le(h, 28, RATE * 2, 4);
        le(h, 32, 2, 2);
        le(h, 34, 16, 2);
        put(h, 36, "data");
        le(h, 40, dataLen, 4);
        return h;
    }

    private static void put(byte[] b, int at, String s) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) s.charAt(i);
    }

    private static void le(byte[] b, int at, int v, int len) {
        for (int i = 0; i < len; i++) b[at + i] = (byte) (v >> (8 * i));
    }
}
