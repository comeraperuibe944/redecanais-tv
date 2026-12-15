package bi.redecanais.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;

public class MainActivity extends Activity implements ShellHost {

    private static final String TAG = "RcShell";

    private OtaManager otaManager;
    private AppDelegate delegate;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        otaManager = new OtaManager(this);
        delegate = otaManager.loadDelegate();
        try {
            delegate.onCreate(this, savedInstanceState);
        } catch (Throwable t) {
            Log.e(TAG, "Delegate onCreate failed, falling back to bundled core", t);
            delegate = otaManager.fallbackToBundledDelegate();
            delegate.onCreate(this, savedInstanceState);
        }

        triggerOtaCheck(true);
    }

    private void triggerOtaCheck(boolean force) {
        if (otaManager == null) return;
        otaManager.checkForUpdatesAsync(force, new OtaManager.UpdateCallback() {
            @Override
            public void onWebUpdated(OtaConfig newConfig) {
                if (!isFinishing() && delegate != null) {
                    delegate.onWebOtaUpdated(newConfig);
                }
            }

            @Override
            public void onDexReady(int newDexVersion) {
                if (!isFinishing() && delegate != null) {
                    delegate.onDexOtaReady(newDexVersion);
                }
            }
        });
    }

    @Override
    public Activity getActivity() {
        return this;
    }

    @Override
    public OtaConfig getOtaConfig() {
        return otaManager.getCurrentConfig();
    }

    @Override
    public int getShellVersion() {
        return OtaManager.SHELL_VERSION;
    }

    @Override
    public int getLoadedDexVersion() {
        return otaManager.getLoadedDexVersion();
    }

    @Override
    public void markBootHealthy() {
        if (otaManager != null) {
            otaManager.markBootHealthy();
        }
    }

    @Override
    public void requestHotReload() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    recreate();
                }
            }
        });
    }

    @Override
    public boolean superDispatchKeyEvent(KeyEvent event) {
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean superDispatchTouchEvent(MotionEvent ev) {
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (delegate != null) delegate.onNewIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (delegate != null) delegate.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (delegate != null) delegate.onResume();
        triggerOtaCheck(false);
    }

    @Override
    protected void onPause() {
        if (delegate != null) delegate.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (delegate != null) delegate.onStop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (delegate != null) delegate.onDestroy();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (delegate != null) delegate.onSaveInstanceState(outState);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (delegate != null) delegate.onConfigurationChanged(newConfig);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (delegate != null) {
            return delegate.dispatchKeyEvent(event);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (delegate != null) {
            return delegate.dispatchTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }
}
