package bi.redecanais.app;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;

public interface AppDelegate {
    void onCreate(ShellHost host, Bundle savedInstanceState);
    void onNewIntent(Intent intent);
    void onStart();
    void onResume();
    void onPause();
    void onStop();
    void onDestroy();
    void onSaveInstanceState(Bundle outState);
    void onConfigurationChanged(Configuration newConfig);
    boolean dispatchKeyEvent(KeyEvent event);
    boolean dispatchTouchEvent(MotionEvent ev);
    boolean isPlaybackActive();
    void onWebOtaUpdated(OtaConfig newConfig);
    void onDexOtaReady(int newDexVersion);
}
