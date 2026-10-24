package tv.dumbtv.home;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;

/**
 * The screensaver shown by the launcher itself: after the home screen's own idle timeout
 * (Options › Screensaver on home screen) and from Options › Show screensaver. Fire OS does not
 * let apps start the system screensaver ({@link Dream}), so this hosts the same view.
 * Any button closes it; the press is swallowed so it never reaches the tile underneath.
 */
public final class ScreensaverActivity extends Activity {
    private Screensaver view;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        view = new Screensaver(this);
        setContentView(view);
    }

    @Override
    protected void onResume() {
        super.onResume();
        view.start();
    }

    @Override
    protected void onPause() {
        view.stop();
        super.onPause();
    }

    /** Lives in the home screen's task; closing on stop keeps HOME from bringing it back. */
    @Override
    protected void onStop() {
        super.onStop();
        finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        // Close on release, so the matching key-up never lands on the home screen as a click.
        if (e.getAction() == KeyEvent.ACTION_UP) close();
        return true;
    }

    private void close() {
        if (isFinishing()) return;
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
