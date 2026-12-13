package bi.redecanais.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hardware-accelerated native Android TV video player overlay (SurfaceView + MediaPlayer)
 * used automatically as a compatibility layer whenever WebView/Chromium fails to decode a video
 * (e.g. HEVC/H.265, AC-3/E-AC-3/DTS, multi-audio MP4s, or hardware decoder quirks).
 */
public class NativeVideoOverlay extends FrameLayout implements
        SurfaceHolder.Callback,
        MediaPlayer.OnPreparedListener,
        MediaPlayer.OnErrorListener,
        MediaPlayer.OnCompletionListener,
        MediaPlayer.OnVideoSizeChangedListener,
        MediaPlayer.OnInfoListener {

    private static final String TAG = "NativeVideoOverlay";
    private static final long SEEK_STEP_MS = 10000L;
    private static final long HUD_AUTOHIDE_MS = 3200L;

    public interface Listener {
        void onCompatPlayerClosed();
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private Listener listener;

    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private boolean surfaceReady = false;

    private ProgressBar loadingSpinner;
    private LinearLayout topBar;
    private TextView titleView;
    private TextView badgeView;
    private TextView centerToast;
    private LinearLayout bottomBar;
    private View trackBg;
    private View trackFill;
    private TextView timeView;
    private TextView hintView;

    private MediaPlayer mediaPlayer;
    private boolean isPrepared = false;
    private boolean isActive = false;

    private String primaryUrl;
    private String fallbackUrl;
    private boolean triedFallback = false;
    private Map<String, String> requestHeaders = new HashMap<String, String>();

    private final List<Integer> audioTrackIndices = new ArrayList<Integer>();
    private final List<String> audioTrackLabels = new ArrayList<String>();
    private int currentAudioListPos = 0;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (!isActive) return;
            updateProgressUi();
            handler.postDelayed(this, 400);
        }
    };

    private final Runnable hideHudRunnable = new Runnable() {
        @Override
        public void run() {
            if (isPrepared && mediaPlayer != null) {
                try {
                    if (mediaPlayer.isPlaying()) {
                        setHudVisible(false);
                    }
                } catch (Exception ignored) {}
            }
        }
    };

    private final Runnable hideCenterToastRunnable = new Runnable() {
        @Override
        public void run() {
            centerToast.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
                @Override
                public void run() {
                    centerToast.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    public NativeVideoOverlay(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        setVisibility(View.GONE);
        setClickable(true);
        setFocusable(true);
        buildUi(context);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isActive() {
        return isActive;
    }

    private void buildUi(Context ctx) {
        surfaceView = new SurfaceView(ctx);
        FrameLayout.LayoutParams svParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        svParams.gravity = Gravity.CENTER;
        addView(surfaceView, svParams);
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);

        // Loading spinner
        loadingSpinner = new ProgressBar(ctx);
        loadingSpinner.setIndeterminate(true);
        FrameLayout.LayoutParams spParams = new FrameLayout.LayoutParams(
                Math.round(56 * density), Math.round(56 * density));
        spParams.gravity = Gravity.CENTER;
        addView(loadingSpinner, spParams);

        // Top bar (title + compatibility mode badge)
        topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(220, 0, 0, 0), Color.TRANSPARENT});
        topBar.setBackground(topGrad);
        int hPad = Math.round(32 * density);
        int vPad = Math.round(20 * density);
        topBar.setPadding(hPad, vPad, hPad, vPad);

        titleView = new TextView(ctx);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        titleView.setSingleLine(true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(titleView, titleParams);

        badgeView = new TextView(ctx);
        badgeView.setText("Player TV Compatibilidade");
        badgeView.setTextColor(Color.WHITE);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.parseColor("#1E90FF"));
        badgeBg.setCornerRadius(14 * density);
        badgeView.setBackground(badgeBg);
        badgeView.setPadding(Math.round(12 * density), Math.round(5 * density),
                Math.round(12 * density), Math.round(5 * density));
        topBar.addView(badgeView);

        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.gravity = Gravity.TOP;
        addView(topBar, topParams);

        // Center toast pill (Play/Pause, +10s, -10s, Audio)
        centerToast = new TextView(ctx);
        centerToast.setTextColor(Color.WHITE);
        centerToast.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        centerToast.setGravity(Gravity.CENTER);
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setColor(Color.argb(210, 12, 14, 18));
        toastBg.setCornerRadius(32 * density);
        toastBg.setStroke(Math.round(2 * density), Color.parseColor("#1E90FF"));
        centerToast.setBackground(toastBg);
        centerToast.setPadding(Math.round(28 * density), Math.round(14 * density),
                Math.round(28 * density), Math.round(14 * density));
        centerToast.setVisibility(View.GONE);
        FrameLayout.LayoutParams ctParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctParams.gravity = Gravity.CENTER;
        addView(centerToast, ctParams);

        // Bottom control bar
        bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable botGrad = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Color.argb(230, 0, 0, 0), Color.TRANSPARENT});
        bottomBar.setBackground(botGrad);
        bottomBar.setPadding(hPad, vPad, hPad, Math.round(24 * density));

        FrameLayout trackContainer = new FrameLayout(ctx);
        trackBg = new View(ctx);
        GradientDrawable trackBgDr = new GradientDrawable();
        trackBgDr.setColor(Color.argb(90, 255, 255, 255));
        trackBgDr.setCornerRadius(4 * density);
        trackBg.setBackground(trackBgDr);
        trackContainer.addView(trackBg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(7 * density)));

        trackFill = new View(ctx);
        GradientDrawable fillDr = new GradientDrawable();
        fillDr.setColor(Color.parseColor("#1E90FF"));
        fillDr.setCornerRadius(4 * density);
        trackFill.setBackground(fillDr);
        trackContainer.addView(trackFill, new FrameLayout.LayoutParams(0, Math.round(7 * density)));

        LinearLayout.LayoutParams tcParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(10 * density));
        tcParams.bottomMargin = Math.round(10 * density);
        bottomBar.addView(trackContainer, tcParams);

        LinearLayout metaRow = new LinearLayout(ctx);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);

        timeView = new TextView(ctx);
        timeView.setText("00:00 / 00:00");
        timeView.setTextColor(Color.WHITE);
        timeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        metaRow.addView(timeView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hintView = new TextView(ctx);
        hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  Voltar Sair");
        hintView.setTextColor(Color.argb(210, 255, 255, 255));
        hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        metaRow.addView(hintView);

        bottomBar.addView(metaRow);

        FrameLayout.LayoutParams botParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botParams.gravity = Gravity.BOTTOM;
        addView(bottomBar, botParams);
    }

    public void startPlayback(String primaryUrl, String fallbackUrl, String title, Map<String, String> headers) {
        releasePlayer();
        this.primaryUrl = primaryUrl;
        this.fallbackUrl = fallbackUrl;
        this.triedFallback = false;
        this.requestHeaders = (headers != null) ? new HashMap<String, String>(headers) : new HashMap<String, String>();
        this.isActive = true;
        this.isPrepared = false;
        this.audioTrackIndices.clear();
        this.audioTrackLabels.clear();
        this.currentAudioListPos = 0;

        String cleanTitle = (title != null && !title.isEmpty()) ? title.replace(" - RedeCanais", "").trim() : "Reproduzindo...";
        titleView.setText(cleanTitle);
        timeView.setText("Carregando...");
        loadingSpinner.setVisibility(View.VISIBLE);
        setVisibility(View.VISIBLE);
        setHudVisible(true);
        showCenterToast("Modo Compatibilidade TV", false);

        if (surfaceReady) {
            openStream(this.primaryUrl);
        }
    }

    public void stopAndClose() {
        if (!isActive) return;
        isActive = false;
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideHudRunnable);
        handler.removeCallbacks(hideCenterToastRunnable);
        releasePlayer();
        setVisibility(View.GONE);
        if (listener != null) {
            listener.onCompatPlayerClosed();
        }
    }

    private void openStream(String url) {
        if (url == null || url.isEmpty()) {
            showCenterToast("Erro ao carregar vídeo", false);
            return;
        }
        releasePlayer();
        isPrepared = false;
        loadingSpinner.setVisibility(View.VISIBLE);
        Log.i(TAG, "Opening native MediaPlayer stream: " + url);

        try {
            mediaPlayer = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build());
            } else {
                mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            mediaPlayer.setScreenOnWhilePlaying(true);
            mediaPlayer.setDisplay(surfaceHolder);
            mediaPlayer.setOnPreparedListener(this);
            mediaPlayer.setOnErrorListener(this);
            mediaPlayer.setOnCompletionListener(this);
            mediaPlayer.setOnVideoSizeChangedListener(this);
            mediaPlayer.setOnInfoListener(this);
            mediaPlayer.setDataSource(getContext(), Uri.parse(url), requestHeaders);
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "Failed to init MediaPlayer", e);
            tryFallbackOrShowError();
        }
    }

    private void releasePlayer() {
        isPrepared = false;
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.reset(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    private void tryFallbackOrShowError() {
        if (!triedFallback && fallbackUrl != null && !fallbackUrl.isEmpty() && !fallbackUrl.equals(primaryUrl)) {
            triedFallback = true;
            Log.i(TAG, "Retrying with fallback URL");
            openStream(fallbackUrl);
        } else {
            loadingSpinner.setVisibility(View.GONE);
            showCenterToast("Formato não suportado nesta TV", true);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (isActive && mediaPlayer == null && primaryUrl != null) {
            openStream(triedFallback && fallbackUrl != null ? fallbackUrl : primaryUrl);
        } else if (mediaPlayer != null) {
            try { mediaPlayer.setDisplay(holder); } catch (Exception ignored) {}
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        adjustSurfaceAspectRatio();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        if (mediaPlayer != null) {
            try { mediaPlayer.setDisplay(null); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onPrepared(MediaPlayer mp) {
        if (!isActive) return;
        isPrepared = true;
        loadingSpinner.setVisibility(View.GONE);
        adjustSurfaceAspectRatio();
        discoverAndSelectPortugueseAudio(mp);
        mp.start();
        updateProgressUi();
        handler.removeCallbacks(progressTick);
        handler.post(progressTick);
        scheduleHudAutoHide();
    }

    private void discoverAndSelectPortugueseAudio(MediaPlayer mp) {
        audioTrackIndices.clear();
        audioTrackLabels.clear();
        currentAudioListPos = 0;
        try {
            MediaPlayer.TrackInfo[] tracks = mp.getTrackInfo();
            if (tracks == null) return;
            int ptListIdx = -1;
            for (int i = 0; i < tracks.length; i++) {
                if (tracks[i].getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) {
                    String lang = tracks[i].getLanguage();
                    if (lang == null || lang.isEmpty() || "und".equalsIgnoreCase(lang)) {
                        lang = "Faixa " + (audioTrackIndices.size() + 1);
                    } else if ("por".equalsIgnoreCase(lang) || "pt".equalsIgnoreCase(lang) || "pt-br".equalsIgnoreCase(lang)) {
                        lang = "Português";
                        if (ptListIdx == -1) ptListIdx = audioTrackIndices.size();
                    } else if ("eng".equalsIgnoreCase(lang) || "en".equalsIgnoreCase(lang)) {
                        lang = "Inglês";
                    }
                    audioTrackIndices.add(i);
                    audioTrackLabels.add(lang);
                }
            }
            if (ptListIdx >= 0 && audioTrackIndices.size() > 1) {
                currentAudioListPos = ptListIdx;
                mp.selectTrack(audioTrackIndices.get(ptListIdx));
            }
            updateHintsText();
        } catch (Exception e) {
            Log.w(TAG, "Audio track enumeration failed", e);
        }
    }

    private void updateHintsText() {
        if (audioTrackIndices.size() > 1) {
            hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  ▲ Áudio (" + audioTrackLabels.get(currentAudioListPos) + ")  •  Voltar Sair");
        } else {
            hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  Voltar Sair");
        }
    }

    private void cycleAudioTrack() {
        if (!isPrepared || mediaPlayer == null || audioTrackIndices.size() <= 1) {
            setHudVisible(true);
            scheduleHudAutoHide();
            return;
        }
        try {
            currentAudioListPos = (currentAudioListPos + 1) % audioTrackIndices.size();
            mediaPlayer.selectTrack(audioTrackIndices.get(currentAudioListPos));
            updateHintsText();
            showCenterToast("Áudio: " + audioTrackLabels.get(currentAudioListPos), false);
            setHudVisible(true);
            scheduleHudAutoHide();
        } catch (Exception e) {
            Log.w(TAG, "Failed to switch audio track", e);
        }
    }

    @Override
    public void onVideoSizeChanged(MediaPlayer mp, int width, int height) {
        adjustSurfaceAspectRatio();
    }

    private void adjustSurfaceAspectRatio() {
        if (mediaPlayer == null || !isPrepared) return;
        int vw = mediaPlayer.getVideoWidth();
        int vh = mediaPlayer.getVideoHeight();
        int pw = getWidth();
        int ph = getHeight();
        if (vw <= 0 || vh <= 0 || pw <= 0 || ph <= 0) return;

        float videoRatio = (float) vw / (float) vh;
        float screenRatio = (float) pw / (float) ph;
        int targetW = pw;
        int targetH = ph;
        if (videoRatio > screenRatio) {
            targetH = Math.round(pw / videoRatio);
        } else {
            targetW = Math.round(ph * videoRatio);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW;
            lp.height = targetH;
            lp.gravity = Gravity.CENTER;
            surfaceView.setLayoutParams(lp);
        }
    }

    @Override
    public boolean onInfo(MediaPlayer mp, int what, int extra) {
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
            loadingSpinner.setVisibility(View.VISIBLE);
        } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
            loadingSpinner.setVisibility(View.GONE);
        }
        return false;
    }

    @Override
    public boolean onError(MediaPlayer mp, int what, int extra) {
        Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
        tryFallbackOrShowError();
        return true;
    }

    @Override
    public void onCompletion(MediaPlayer mp) {
        setHudVisible(true);
        showCenterToast("Fim do vídeo", true);
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!isActive) return false;
        int keyCode = event.getKeyCode();
        int action = event.getAction();

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP) {
                stopAndClose();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                togglePlayPause();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (action == KeyEvent.ACTION_DOWN) {
                seekBy(-SEEK_STEP_MS);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (action == KeyEvent.ACTION_DOWN) {
                seekBy(SEEK_STEP_MS);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_MENU) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cycleAudioTrack();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_INFO) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                boolean show = bottomBar.getVisibility() != View.VISIBLE;
                setHudVisible(show);
                if (show) scheduleHudAutoHide();
            }
            return true;
        }

        return false;
    }

    private void togglePlayPause() {
        if (!isPrepared || mediaPlayer == null) return;
        try {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                setHudVisible(true);
                handler.removeCallbacks(hideHudRunnable);
                showCenterToast("❚❚  Pausado", true);
            } else {
                mediaPlayer.start();
                showCenterToast("▶  Continuando", false);
                setHudVisible(true);
                scheduleHudAutoHide();
            }
            updateProgressUi();
        } catch (Exception ignored) {}
    }

    private void seekBy(long deltaMs) {
        if (!isPrepared || mediaPlayer == null) return;
        try {
            int dur = mediaPlayer.getDuration();
            int cur = mediaPlayer.getCurrentPosition();
            int target = (int) Math.max(0, Math.min(dur > 0 ? dur - 500 : Integer.MAX_VALUE, cur + deltaMs));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mediaPlayer.seekTo(target, MediaPlayer.SEEK_CLOSEST_SYNC);
            } else {
                mediaPlayer.seekTo(target);
            }
            showCenterToast(deltaMs < 0 ? "↺  -10s" : "+10s  ↻", false);
            setHudVisible(true);
            updateProgressUi();
            scheduleHudAutoHide();
        } catch (Exception ignored) {}
    }

    private void setHudVisible(boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
    }

    private void scheduleHudAutoHide() {
        handler.removeCallbacks(hideHudRunnable);
        handler.postDelayed(hideHudRunnable, HUD_AUTOHIDE_MS);
    }

    private void showCenterToast(String msg, boolean keepVisible) {
        handler.removeCallbacks(hideCenterToastRunnable);
        centerToast.animate().cancel();
        centerToast.setText(msg);
        centerToast.setAlpha(1f);
        centerToast.setVisibility(View.VISIBLE);
        if (!keepVisible) {
            handler.postDelayed(hideCenterToastRunnable, 1100);
        }
    }

    private void updateProgressUi() {
        if (!isPrepared || mediaPlayer == null) return;
        try {
            int pos = mediaPlayer.getCurrentPosition();
            int dur = mediaPlayer.getDuration();
            timeView.setText(formatMs(pos) + " / " + formatMs(dur));
            int bgW = trackBg.getWidth();
            if (bgW > 0 && dur > 0) {
                int fillW = Math.max(0, Math.min(bgW, Math.round((pos / (float) dur) * bgW)));
                ViewGroup.LayoutParams lp = trackFill.getLayoutParams();
                if (lp.width != fillW) {
                    lp.width = fillW;
                    trackFill.setLayoutParams(lp);
                }
            }
        } catch (Exception ignored) {}
    }

    private static String formatMs(int ms) {
        if (ms <= 0) return "00:00";
        int totalSec = ms / 1000;
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        if (h > 0) {
            return String.format("%d:%02d:%02d", h, m, s);
        }
        return String.format("%02d:%02d", m, s);
    }
}
