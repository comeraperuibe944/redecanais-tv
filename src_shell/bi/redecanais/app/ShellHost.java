package bi.redecanais.app;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.MotionEvent;

public interface ShellHost {
    Activity getActivity();
    OtaConfig getOtaConfig();
    int getShellVersion();
    int getLoadedDexVersion();
    void markBootHealthy();
    void requestHotReload();
    boolean superDispatchKeyEvent(KeyEvent event);
    boolean superDispatchTouchEvent(MotionEvent ev);
}
