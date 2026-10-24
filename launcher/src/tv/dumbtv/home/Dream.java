package tv.dumbtv.home;

import android.service.dreams.DreamService;

/**
 * The system screensaver. Fire OS starts it after its own idle timeout (Settings › Display &
 * Sounds › Screensaver), never during video playback (players hold the screen awake), and its
 * sleep timer still turns the screen off later. Any button dismisses it without passing the
 * press on. Selected with: settings put secure screensaver_components tv.dumbtv.home/.Dream
 */
public final class Dream extends DreamService {
    private Screensaver view;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        view = new Screensaver(this);
        setContentView(view);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        view.start();
    }

    @Override
    public void onDreamingStopped() {
        view.stop();
        super.onDreamingStopped();
    }
}
