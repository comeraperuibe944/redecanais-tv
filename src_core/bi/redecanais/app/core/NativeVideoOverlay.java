package bi.redecanais.app.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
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
 * used as the primary compatibility player with live aspect ratio, crop & auto-synced subtitle controls.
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
    private static final long HUD_AUTOHIDE_MS = 3500L;
    private static final long MENU_HUD_AUTOHIDE_MS = 6500L;
    private static final int SUB_SYNC_STEP_MS = 500;
    private static final String SUB_PREFS_NAME = "rc_sub_prefs";
    private static final String KEY_SUB_ENABLED = "sub_enabled";

    public enum AspectMode {
        ORIGINAL("Original", "Proporção real do vídeo"),
        FILL_CROP("Preencher (Corte)", "Preenche a tela recortando bordas"),
        ZOOM_CROP("Zoom (Sem Tarjas)", "Recorta tarjas pretas do vídeo"),
        RATIO_16_9("16:9", "Forçar proporção 16:9"),
        RATIO_21_9("21:9 (Cinema)", "Corrige vídeo esticado na vertical"),
        RATIO_4_3("4:3", "Corrige vídeo esticado na horizontal"),
        STRETCH("Esticar", "Preenche toda a tela");

        public final String label;
        public final String description;

        AspectMode(String label, String description) {
            this.label = label;
            this.description = description;
        }

        public AspectMode next() {
            AspectMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public interface Listener {
        void onCompatPlayerClosed();
        void onVideoReadyToShow();
        void onPlaybackProgress(long positionMs, long durationMs);
        void onPlaybackCompleted();
        void onPlayNextEpisode();
        void onCompatFatalError();
    }

    private static class VideoSurfaceContainer extends FrameLayout {
        private int targetW = 0;
        private int targetH = 0;

        VideoSurfaceContainer(Context context) {
            super(context);
            setClipChildren(true);
            setClipToPadding(true);
        }

        void setTargetSize(int w, int h) {
            if (targetW != w || targetH != h) {
                targetW = w;
                targetH = h;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int pw = MeasureSpec.getSize(widthMeasureSpec);
            int ph = MeasureSpec.getSize(heightMeasureSpec);
            setMeasuredDimension(pw, ph);
            int cw = (targetW > 0) ? targetW : pw;
            int ch = (targetH > 0) ? targetH : ph;
            int childWSpec = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY);
            int childHSpec = MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(childWSpec, childHSpec);
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int pw = right - left;
            int ph = bottom - top;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                int l = (pw - cw) / 2;
                int t = (ph - ch) / 2;
                child.layout(l, t, l + cw, t + ch);
            }
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private Listener listener;

    private VideoSurfaceContainer videoContainer;
    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private boolean surfaceReady = false;

    private TextView subtitleView;
    private ProgressBar loadingSpinner;
    private LinearLayout topBar;
    private TextView titleView;
    private TextView aspectBadgeView;
    private TextView centerToast;
    private LinearLayout bottomBar;
    private View trackBg;
    private View trackFill;
    private TextView timeView;
    private TextView aspectBtn;
    private TextView audioBtn;
    private TextView subBtn;
    private TextView subMinusBtn;
    private TextView subPlusBtn;
    private TextView hintView;
    private LinearLayout nextEpCard;
    private TextView nextEpCountdownView;
    private TextView nextEpTitleView;
    private TextView nextEpPlayBtn;
    private TextView nextEpCancelBtn;

    private MediaPlayer mediaPlayer;
    private boolean isPrepared = false;
    private boolean isActive = false;
    private boolean notifiedVideoReady = false;
    private int pendingResumePositionMs = 0;
    private long lastReportedProgressAtMs = 0L;

    private int videoWidth = 0;
    private int videoHeight = 0;
    private AspectMode currentAspectMode = AspectMode.ORIGINAL;

    private boolean controlsMenuFocused = false;
    private int focusedControlIndex = 0;

    private String nextEpisodeTitle = null;
    private boolean nextEpPopupVisible = false;
    private boolean nextEpDismissedForCurrentVideo = false;
    private boolean nextEpTriggeredForCurrentVideo = false;
    private int nextEpCountdownSec = 5;
    private int nextEpFocusedBtn = 0;

    // Netflix-style Auto-Skip Intro (series ep >= 2 only)
    private LinearLayout skipIntroCard;
    private TextView skipIntroCountdownView;
    private View skipIntroBarFill;
    private TextView skipIntroCancelBtn;
    private TextView skipIntroNowBtn;
    private SubtitleManager.IntroSegment introSegment = null;
    private int introRequestSeq = 0;
    private boolean introPopupVisible = false;
    private boolean introHandledForVideo = false;
    private boolean introCancelledForVideo = false;
    private int introCountdownSec = 5;
    private int introFocusedBtn = 0; // 0 = Cancelar (default), 1 = Pular agora
    private final Runnable introCountdownTick = new Runnable() {
        @Override
        public void run() {
            if (!isActive || !introPopupVisible || introHandledForVideo || introCancelledForVideo) return;
            if (mediaPlayer == null || !isPrepared) {
                hideSkipIntroPopup();
                return;
            }
            try {
                if (!mediaPlayer.isPlaying()) {
                    hideSkipIntroPopup();
                    return;
                }
            } catch (Exception ignored) {
                hideSkipIntroPopup();
                return;
            }
            introCountdownSec--;
            if (introCountdownSec <= 0) {
                if (introSegment != null) {
                    try {
                        if (mediaPlayer.getCurrentPosition() < introSegment.endMs - 1500) {
                            executeSkipIntroNow();
                            return;
                        }
                    } catch (Exception ignored) {}
                }
                introHandledForVideo = true;
                hideSkipIntroPopup();
                return;
            }
            updateSkipIntroCountdownUi();
            handler.postDelayed(this, 1000L);
        }
    };

    private String primaryUrl;
    private String fallbackUrl;
    private String currentStreamUrl;
    private boolean triedFallback = false;
    private Map<String, String> requestHeaders = new HashMap<String, String>();

    private static final int MAX_STREAM_RECONNECTS = 4;
    private static final long STALL_RECONNECT_MS = 12000L;
    private static final long PREPARE_TIMEOUT_MS = 18000L;
    private boolean isBuffering = false;
    private boolean userPaused = false;
    private boolean suppressResumeToastOnce = false;
    private boolean awaitingManualReconnect = false;
    private int lastKnownPlayPosMs = 0;
    private int lastWatchdogPosMs = -1;
    private long lastPosAdvanceAtMs = 0L;
    private long bufferingStartedAtMs = 0L;
    private long lastReconnectAtMs = 0L;
    private int streamReconnectAttempts = 0;
    private final Runnable prepareTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isActive || isPrepared) return;
            Log.w(TAG, "MediaPlayer prepareAsync timed out after " + PREPARE_TIMEOUT_MS + "ms; reconnecting");
            attemptStreamReconnect("Conexão demorou — reconectando...");
        }
    };

    private final List<Integer> audioTrackIndices = new ArrayList<Integer>();
    private final List<String> audioTrackLabels = new ArrayList<String>();
    private int currentAudioListPos = 0;

    private SubtitleManager subtitleManager;
    private boolean subtitlesAllowedForCurrentVideo = false;
    private boolean subtitlesEnabled = true;
    private boolean subtitlesSearching = false;
    private int subtitleRequestSeq = 0;
    private final List<SubtitleManager.SubtitleCandidate> subtitleCandidates = new ArrayList<SubtitleManager.SubtitleCandidate>();
    private int activeSubtitleIdx = -1;
    private SubtitleManager.SubtitleTrack activeSubtitleTrack = null;
    private int subtitleOffsetMs = 0;
    private int lastCueIdx = -1;
    private int displayedCueIdx = -2;
    private String subPageUrl = "";
    private String subTitle = "";
    private String subMediaId = "";
    private String subMediaType = "";
    private String subYear = "";
    private int subtitleRetryCount = 0;
    private int lastVideoDurationMs = 0;
    private final Runnable subtitleRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isActive || !isPrepared || !subtitlesAllowedForCurrentVideo) return;
            if (subtitlesSearching || activeSubtitleTrack != null) return;
            startAutoSubtitleLookup(lastVideoDurationMs);
        }
    };

    private final Runnable nextEpCountdownTick = new Runnable() {
        @Override
        public void run() {
            if (!isActive || !nextEpPopupVisible || nextEpTriggeredForCurrentVideo) return;
            nextEpCountdownSec--;
            if (nextEpCountdownSec <= 0) {
                triggerNextEpisodeNow();
                return;
            }
            if (nextEpCountdownView != null) {
                nextEpCountdownView.setText("Indo para o próximo episódio em " + nextEpCountdownSec + "...");
            }
            handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (!isActive) return;
            boolean subActive = subtitlesEnabled && activeSubtitleTrack != null && isPrepared && mediaPlayer != null;
            if (subActive) {
                try {
                    updateSubtitleForPosition(mediaPlayer.getCurrentPosition());
                } catch (Exception ignored) {}
            }
            updateProgressUi();
            maybeReportProgress(false);
            checkAutoNextEpisode();
            checkPlaybackStall();
            handler.postDelayed(this, subActive ? 150L : 400L);
        }
    };

    private final Runnable hideHudRunnable = new Runnable() {
        @Override
        public void run() {
            if (isPrepared && mediaPlayer != null) {
                try {
                    if (mediaPlayer.isPlaying()) {
                        controlsMenuFocused = false;
                        updateOptionButtonsUi();
                        setHudVisible(false);
                    }
                } catch (Exception ignored) {}
            }
        }
    };

    private final Runnable hideCenterToastRunnable = new Runnable() {
        @Override
        public void run() {
            centerToast.animate().alpha(0f).setDuration(220).withEndAction(new Runnable() {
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
        try {
            SharedPreferences sp = context.getSharedPreferences(SUB_PREFS_NAME, Context.MODE_PRIVATE);
            this.subtitlesEnabled = sp.getBoolean(KEY_SUB_ENABLED, true);
        } catch (Exception ignored) {
            this.subtitlesEnabled = true;
        }
        setBackgroundColor(Color.BLACK);
        setClipChildren(true);
        setClipToPadding(true);
        setVisibility(View.GONE);
        setClickable(true);
        setFocusable(true);
        buildUi(context);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setSubtitleManager(SubtitleManager manager) {
        this.subtitleManager = manager;
    }

    public boolean isActive() {
        return isActive;
    }

    private void buildUi(Context ctx) {
        videoContainer = new VideoSurfaceContainer(ctx);
        videoContainer.setBackgroundColor(Color.BLACK);
        videoContainer.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!isActive) return;
                boolean show = bottomBar.getVisibility() != View.VISIBLE;
                controlsMenuFocused = false;
                updateOptionButtonsUi();
                setHudVisible(show);
                if (show) scheduleHudAutoHide(HUD_AUTOHIDE_MS);
            }
        });
        addView(videoContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        surfaceView = new SurfaceView(ctx);
        videoContainer.addView(surfaceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);

        subtitleView = new TextView(ctx);
        subtitleView.setTextColor(Color.WHITE);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
        subtitleView.setTypeface(Typeface.DEFAULT_BOLD);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setMaxLines(3);
        subtitleView.setShadowLayer(4f * density, 0f, 1.5f * density, Color.BLACK);
        subtitleView.setBackgroundColor(Color.argb(185, 0, 0, 0));
        subtitleView.setPadding(Math.round(18 * density), Math.round(7 * density),
                Math.round(18 * density), Math.round(7 * density));
        subtitleView.setVisibility(View.GONE);
        FrameLayout.LayoutParams subLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subLp.bottomMargin = Math.round(38 * density);
        subLp.leftMargin = Math.round(48 * density);
        subLp.rightMargin = Math.round(48 * density);
        addView(subtitleView, subLp);

        loadingSpinner = new ProgressBar(ctx);
        loadingSpinner.setIndeterminate(true);
        FrameLayout.LayoutParams spParams = new FrameLayout.LayoutParams(
                Math.round(56 * density), Math.round(56 * density));
        spParams.gravity = Gravity.CENTER;
        addView(loadingSpinner, spParams);

        topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(225, 0, 0, 0), Color.TRANSPARENT});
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
        titleParams.rightMargin = Math.round(14 * density);
        topBar.addView(titleView, titleParams);

        aspectBadgeView = new TextView(ctx);
        aspectBadgeView.setTextColor(Color.WHITE);
        aspectBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        GradientDrawable aspectBadgeBg = new GradientDrawable();
        aspectBadgeBg.setColor(Color.argb(185, 28, 32, 42));
        aspectBadgeBg.setCornerRadius(14 * density);
        aspectBadgeView.setBackground(aspectBadgeBg);
        aspectBadgeView.setPadding(Math.round(12 * density), Math.round(5 * density),
                Math.round(12 * density), Math.round(5 * density));
        aspectBadgeView.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleAspectMode(false);
            }
        });
        LinearLayout.LayoutParams abParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topBar.addView(aspectBadgeView, abParams);

        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.gravity = Gravity.TOP;
        addView(topBar, topParams);

        centerToast = new TextView(ctx);
        centerToast.setTextColor(Color.WHITE);
        centerToast.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        centerToast.setGravity(Gravity.CENTER);
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setColor(Color.argb(225, 14, 16, 22));
        toastBg.setCornerRadius(28 * density);
        centerToast.setBackground(toastBg);
        centerToast.setPadding(Math.round(28 * density), Math.round(14 * density),
                Math.round(28 * density), Math.round(14 * density));
        centerToast.setVisibility(View.GONE);
        FrameLayout.LayoutParams ctParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctParams.gravity = Gravity.CENTER;
        addView(centerToast, ctParams);

        bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable botGrad = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Color.argb(235, 0, 0, 0), Color.TRANSPARENT});
        bottomBar.setBackground(botGrad);
        bottomBar.setPadding(hPad, vPad, hPad, Math.round(22 * density));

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
        tcParams.bottomMargin = Math.round(12 * density);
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

        aspectBtn = new TextView(ctx);
        aspectBtn.setTextColor(Color.WHITE);
        aspectBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        aspectBtn.setPadding(Math.round(14 * density), Math.round(7 * density),
                Math.round(14 * density), Math.round(7 * density));
        aspectBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleAspectMode(false);
            }
        });
        metaRow.addView(aspectBtn);

        audioBtn = new TextView(ctx);
        audioBtn.setTextColor(Color.WHITE);
        audioBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        audioBtn.setPadding(Math.round(14 * density), Math.round(7 * density),
                Math.round(14 * density), Math.round(7 * density));
        audioBtn.setVisibility(View.GONE);
        audioBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleAudioTrack(false);
            }
        });
        LinearLayout.LayoutParams audioBtnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        audioBtnParams.leftMargin = Math.round(10 * density);
        metaRow.addView(audioBtn, audioBtnParams);

        subBtn = new TextView(ctx);
        subBtn.setTextColor(Color.WHITE);
        subBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subBtn.setPadding(Math.round(14 * density), Math.round(7 * density),
                Math.round(14 * density), Math.round(7 * density));
        subBtn.setVisibility(View.GONE);
        subBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleSubtitleTrack(false);
            }
        });
        LinearLayout.LayoutParams subBtnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subBtnParams.leftMargin = Math.round(10 * density);
        metaRow.addView(subBtn, subBtnParams);

        subMinusBtn = new TextView(ctx);
        subMinusBtn.setTextColor(Color.WHITE);
        subMinusBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subMinusBtn.setPadding(Math.round(12 * density), Math.round(7 * density),
                Math.round(12 * density), Math.round(7 * density));
        subMinusBtn.setVisibility(View.GONE);
        subMinusBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                adjustSubtitleOffset(-SUB_SYNC_STEP_MS, false);
            }
        });
        LinearLayout.LayoutParams subMinusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subMinusParams.leftMargin = Math.round(8 * density);
        metaRow.addView(subMinusBtn, subMinusParams);

        subPlusBtn = new TextView(ctx);
        subPlusBtn.setTextColor(Color.WHITE);
        subPlusBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subPlusBtn.setPadding(Math.round(12 * density), Math.round(7 * density),
                Math.round(12 * density), Math.round(7 * density));
        subPlusBtn.setVisibility(View.GONE);
        subPlusBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                adjustSubtitleOffset(SUB_SYNC_STEP_MS, false);
            }
        });
        LinearLayout.LayoutParams subPlusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subPlusParams.leftMargin = Math.round(8 * density);
        metaRow.addView(subPlusBtn, subPlusParams);

        LinearLayout.LayoutParams mrParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrParams.bottomMargin = Math.round(8 * density);
        bottomBar.addView(metaRow, mrParams);

        hintView = new TextView(ctx);
        hintView.setTextColor(Color.argb(200, 255, 255, 255));
        hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hintView.setGravity(Gravity.END);
        bottomBar.addView(hintView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams botParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botParams.gravity = Gravity.BOTTOM;
        addView(bottomBar, botParams);

        nextEpCard = new LinearLayout(ctx);
        nextEpCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable nextBg = new GradientDrawable();
        nextBg.setColor(Color.argb(236, 18, 16, 36));
        nextBg.setCornerRadius(12 * density);
        nextBg.setStroke(Math.max(1, Math.round(1.5f * density)), Color.parseColor("#7B5BF5"));
        nextEpCard.setBackground(nextBg);
        nextEpCard.setPadding(Math.round(18 * density), Math.round(14 * density),
                Math.round(18 * density), Math.round(14 * density));
        nextEpCard.setVisibility(View.GONE);

        nextEpCountdownView = new TextView(ctx);
        nextEpCountdownView.setTextColor(Color.parseColor("#B39DFF"));
        nextEpCountdownView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        nextEpCountdownView.setTypeface(Typeface.DEFAULT_BOLD);
        nextEpCard.addView(nextEpCountdownView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        nextEpTitleView = new TextView(ctx);
        nextEpTitleView.setTextColor(Color.WHITE);
        nextEpTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        nextEpTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        nextEpTitleView.setMaxLines(2);
        nextEpTitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nextTitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextTitleLp.topMargin = Math.round(4 * density);
        nextEpCard.addView(nextEpTitleView, nextTitleLp);

        LinearLayout nextBtnRow = new LinearLayout(ctx);
        nextBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        nextBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nextBtnRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextBtnRowLp.topMargin = Math.round(12 * density);

        nextEpPlayBtn = new TextView(ctx);
        nextEpPlayBtn.setText("Pular agora");
        nextEpPlayBtn.setTextColor(Color.WHITE);
        nextEpPlayBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nextEpPlayBtn.setTypeface(Typeface.DEFAULT_BOLD);
        nextEpPlayBtn.setPadding(Math.round(14 * density), Math.round(8 * density),
                Math.round(14 * density), Math.round(8 * density));
        nextEpPlayBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerNextEpisodeNow();
            }
        });
        nextBtnRow.addView(nextEpPlayBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        nextEpCancelBtn = new TextView(ctx);
        nextEpCancelBtn.setText("Cancelar");
        nextEpCancelBtn.setTextColor(Color.WHITE);
        nextEpCancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nextEpCancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        nextEpCancelBtn.setPadding(Math.round(14 * density), Math.round(8 * density),
                Math.round(14 * density), Math.round(8 * density));
        nextEpCancelBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissNextEpPopup();
            }
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.leftMargin = Math.round(10 * density);
        nextBtnRow.addView(nextEpCancelBtn, cancelLp);

        nextEpCard.addView(nextBtnRow, nextBtnRowLp);

        FrameLayout.LayoutParams nextCardLp = new FrameLayout.LayoutParams(
                Math.round(360 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
        nextCardLp.gravity = Gravity.BOTTOM | Gravity.END;
        nextCardLp.rightMargin = Math.round(32 * density);
        nextCardLp.bottomMargin = Math.round(42 * density);
        addView(nextEpCard, nextCardLp);

        // Netflix-style Auto-Skip Intro popup (bottom-right)
        skipIntroCard = new LinearLayout(ctx);
        skipIntroCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable introBg = new GradientDrawable();
        introBg.setCornerRadius(10 * density);
        introBg.setColor(Color.argb(238, 14, 12, 33));
        introBg.setStroke(Math.max(1, Math.round(1.5f * density)), Color.argb(90, 255, 255, 255));
        skipIntroCard.setBackground(introBg);
        skipIntroCard.setPadding(Math.round(16 * density), Math.round(13 * density),
                Math.round(16 * density), Math.round(13 * density));
        skipIntroCard.setVisibility(View.GONE);

        TextView introKicker = new TextView(ctx);
        introKicker.setText("ABERTURA");
        introKicker.setTextColor(Color.parseColor("#B4A2FF"));
        introKicker.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        introKicker.setTypeface(Typeface.DEFAULT_BOLD);
        skipIntroCard.addView(introKicker, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        skipIntroCountdownView = new TextView(ctx);
        skipIntroCountdownView.setText("Pulando intro em 5s...");
        skipIntroCountdownView.setTextColor(Color.WHITE);
        skipIntroCountdownView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        skipIntroCountdownView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        icLp.topMargin = Math.round(3 * density);
        skipIntroCard.addView(skipIntroCountdownView, icLp);

        FrameLayout introBarBg = new FrameLayout(ctx);
        GradientDrawable barTrack = new GradientDrawable();
        barTrack.setCornerRadius(3 * density);
        barTrack.setColor(Color.argb(55, 255, 255, 255));
        introBarBg.setBackground(barTrack);
        LinearLayout.LayoutParams barBgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(5 * density));
        barBgLp.topMargin = Math.round(9 * density);

        skipIntroBarFill = new View(ctx);
        GradientDrawable barFill = new GradientDrawable();
        barFill.setCornerRadius(3 * density);
        barFill.setColor(Color.parseColor("#7B5BF5"));
        skipIntroBarFill.setBackground(barFill);
        introBarBg.addView(skipIntroBarFill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        skipIntroCard.addView(introBarBg, barBgLp);

        LinearLayout introBtnRow = new LinearLayout(ctx);
        introBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams introBtnRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        introBtnRowLp.topMargin = Math.round(11 * density);

        skipIntroCancelBtn = new TextView(ctx);
        skipIntroCancelBtn.setText("Cancelar");
        skipIntroCancelBtn.setTextColor(Color.WHITE);
        skipIntroCancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        skipIntroCancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        skipIntroCancelBtn.setGravity(Gravity.CENTER);
        skipIntroCancelBtn.setPadding(Math.round(12 * density), Math.round(8 * density),
                Math.round(12 * density), Math.round(8 * density));
        skipIntroCancelBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelSkipIntroPopup();
            }
        });
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        introBtnRow.addView(skipIntroCancelBtn, scLp);

        skipIntroNowBtn = new TextView(ctx);
        skipIntroNowBtn.setText("Pular agora");
        skipIntroNowBtn.setTextColor(Color.WHITE);
        skipIntroNowBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        skipIntroNowBtn.setTypeface(Typeface.DEFAULT_BOLD);
        skipIntroNowBtn.setGravity(Gravity.CENTER);
        skipIntroNowBtn.setPadding(Math.round(12 * density), Math.round(8 * density),
                Math.round(12 * density), Math.round(8 * density));
        skipIntroNowBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                executeSkipIntroNow();
            }
        });
        LinearLayout.LayoutParams snLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        snLp.leftMargin = Math.round(10 * density);
        introBtnRow.addView(skipIntroNowBtn, snLp);

        skipIntroCard.addView(introBtnRow, introBtnRowLp);

        FrameLayout.LayoutParams introCardLp = new FrameLayout.LayoutParams(
                Math.round(330 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
        introCardLp.gravity = Gravity.BOTTOM | Gravity.END;
        introCardLp.rightMargin = Math.round(32 * density);
        introCardLp.bottomMargin = Math.round(42 * density);
        addView(skipIntroCard, introCardLp);

        updateOptionButtonsUi();
        updateNextEpButtonsUi();
        updateSkipIntroButtonsUi();
        updateHintsText();
    }

    public void setNextEpisodeInfo(String nextTitle) {
        this.nextEpisodeTitle = (nextTitle != null && !nextTitle.trim().isEmpty()) ? nextTitle.trim() : null;
        this.nextEpDismissedForCurrentVideo = false;
        this.nextEpTriggeredForCurrentVideo = false;
        hideNextEpPopup();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            applyAspectModeLayout();
        }
    }

    public void beginLoading(String title) {
        releasePlayer();
        clearSubtitleState();
        resetWatchdogState();
        hideNextEpPopup();
        this.nextEpDismissedForCurrentVideo = false;
        this.nextEpTriggeredForCurrentVideo = false;
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideHudRunnable);
        handler.removeCallbacks(hideCenterToastRunnable);
        this.primaryUrl = null;
        this.fallbackUrl = null;
        this.triedFallback = false;
        this.isActive = true;
        this.isPrepared = false;
        this.notifiedVideoReady = false;
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.currentAspectMode = AspectMode.ORIGINAL;
        this.controlsMenuFocused = false;
        this.focusedControlIndex = 0;
        this.audioTrackIndices.clear();
        this.audioTrackLabels.clear();
        this.currentAudioListPos = 0;
        this.subtitlesAllowedForCurrentVideo = false;

        String cleanTitle = cleanTitle(title);
        titleView.setText(cleanTitle);
        timeView.setText("Carregando...");
        loadingSpinner.setVisibility(View.VISIBLE);
        updateOptionButtonsUi();
        updateHintsText();
        setVisibility(View.VISIBLE);
        setHudVisible(true);
    }

    public void startPlayback(String primaryUrl, String fallbackUrl, String title, Map<String, String> headers) {
        startPlayback(primaryUrl, fallbackUrl, title, headers, 0);
    }

    public void startPlayback(String primaryUrl, String fallbackUrl, String title, Map<String, String> headers, int resumePositionMs) {
        startPlayback(primaryUrl, fallbackUrl, title, headers, resumePositionMs, "", title, "", "", "", false);
    }

    public void startPlayback(String primaryUrl, String fallbackUrl, String title, Map<String, String> headers,
                              int resumePositionMs, String pageUrl, String subTitleHint,
                              String mediaId, String mediaType, String yearHint, boolean allowSubtitles) {
        releasePlayer();
        clearSubtitleState();
        resetWatchdogState();
        hideNextEpPopup();
        this.nextEpDismissedForCurrentVideo = false;
        this.nextEpTriggeredForCurrentVideo = false;
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideHudRunnable);
        this.primaryUrl = primaryUrl;
        this.fallbackUrl = fallbackUrl;
        this.triedFallback = false;
        this.requestHeaders = (headers != null) ? new HashMap<String, String>(headers) : new HashMap<String, String>();
        this.isActive = true;
        this.isPrepared = false;
        this.notifiedVideoReady = false;
        this.pendingResumePositionMs = Math.max(0, resumePositionMs);
        this.lastReportedProgressAtMs = 0L;
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.currentAspectMode = AspectMode.ORIGINAL;
        this.controlsMenuFocused = false;
        this.focusedControlIndex = 0;
        this.audioTrackIndices.clear();
        this.audioTrackLabels.clear();
        this.currentAudioListPos = 0;

        this.subPageUrl = (pageUrl != null) ? pageUrl : "";
        this.subTitle = (subTitleHint != null && !subTitleHint.trim().isEmpty()) ? subTitleHint.trim() : (title != null ? title : "");
        this.subMediaId = (mediaId != null) ? mediaId.trim() : "";
        this.subMediaType = (mediaType != null) ? mediaType.trim() : "";
        this.subYear = (yearHint != null) ? yearHint.trim() : "";
        this.subtitlesAllowedForCurrentVideo = allowSubtitles;
        this.subtitleOffsetMs = allowSubtitles ? loadSubOffsetForCurrentVideo() : 0;
        resetSkipIntroState();

        titleView.setText(cleanTitle(title));
        timeView.setText("Carregando...");
        loadingSpinner.setVisibility(View.VISIBLE);
        updateOptionButtonsUi();
        updateHintsText();
        setVisibility(View.VISIBLE);
        setHudVisible(true);

        if (surfaceReady) {
            openStream(this.primaryUrl);
        }
    }

    public void cancelWithoutClosingPage() {
        if (!isActive) return;
        maybeReportProgress(true);
        isActive = false;
        notifiedVideoReady = false;
        pendingResumePositionMs = 0;
        controlsMenuFocused = false;
        hideNextEpPopup();
        resetSkipIntroState();
        nextEpisodeTitle = null;
        nextEpDismissedForCurrentVideo = false;
        nextEpTriggeredForCurrentVideo = false;
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideHudRunnable);
        handler.removeCallbacks(hideCenterToastRunnable);
        clearSubtitleState();
        resetWatchdogState();
        releasePlayer();
        setVisibility(View.GONE);
    }

    public void stopAndClose() {
        if (!isActive) return;
        maybeReportProgress(true);
        isActive = false;
        notifiedVideoReady = false;
        pendingResumePositionMs = 0;
        controlsMenuFocused = false;
        hideNextEpPopup();
        resetSkipIntroState();
        nextEpisodeTitle = null;
        nextEpDismissedForCurrentVideo = false;
        nextEpTriggeredForCurrentVideo = false;
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideHudRunnable);
        handler.removeCallbacks(hideCenterToastRunnable);
        clearSubtitleState();
        resetWatchdogState();
        releasePlayer();
        if (listener != null) {
            listener.onCompatPlayerClosed();
        }
        setVisibility(View.GONE);
    }

    private String cleanTitle(String title) {
        if (title == null || title.trim().isEmpty()) return "Reproduzindo...";
        return title.replace(" - RedeCanais", "").replace(" | RedeCanais", "").trim();
    }

    private void resetWatchdogState() {
        handler.removeCallbacks(prepareTimeoutRunnable);
        isBuffering = false;
        userPaused = false;
        suppressResumeToastOnce = false;
        awaitingManualReconnect = false;
        lastKnownPlayPosMs = 0;
        lastWatchdogPosMs = -1;
        lastPosAdvanceAtMs = 0L;
        bufferingStartedAtMs = 0L;
        lastReconnectAtMs = 0L;
        streamReconnectAttempts = 0;
    }

    private void openStream(String url) {
        if (url == null || url.isEmpty()) {
            showCenterToast("Erro ao carregar vídeo", false);
            return;
        }
        releasePlayer();
        currentStreamUrl = url;
        isPrepared = false;
        isBuffering = true;
        awaitingManualReconnect = false;
        bufferingStartedAtMs = System.currentTimeMillis();
        videoWidth = 0;
        videoHeight = 0;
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
            handler.removeCallbacks(prepareTimeoutRunnable);
            handler.postDelayed(prepareTimeoutRunnable, PREPARE_TIMEOUT_MS);
        } catch (Exception e) {
            Log.e(TAG, "Failed to init MediaPlayer", e);
            tryFallbackOrShowError();
        }
    }

    private void releasePlayer() {
        handler.removeCallbacks(prepareTimeoutRunnable);
        isPrepared = false;
        isBuffering = false;
        if (mediaPlayer != null) {
            MediaPlayer mp = mediaPlayer;
            mediaPlayer = null;
            try { mp.setDisplay(null); } catch (Exception ignored) {}
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.reset(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    private void tryFallbackOrShowError() {
        if (!triedFallback && fallbackUrl != null && !fallbackUrl.isEmpty() && !fallbackUrl.equals(primaryUrl)) {
            triedFallback = true;
            Log.i(TAG, "Retrying with fallback URL");
            openStream(fallbackUrl);
        } else if (!isPrepared && lastKnownPlayPosMs <= 2000 && listener != null) {
            Log.w(TAG, "Native playback failed before start; falling back to WebView player");
            cancelWithoutClosingPage();
            listener.onCompatFatalError();
        } else {
            loadingSpinner.setVisibility(View.GONE);
            awaitingManualReconnect = true;
            showCenterToast("Erro no vídeo — pressione OK para reconectar", true);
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
        applyAspectModeLayout();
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
        handler.removeCallbacks(prepareTimeoutRunnable);
        isPrepared = true;
        isBuffering = false;
        userPaused = false;
        awaitingManualReconnect = false;
        bufferingStartedAtMs = 0L;
        lastWatchdogPosMs = -1;
        lastPosAdvanceAtMs = System.currentTimeMillis();
        loadingSpinner.setVisibility(View.GONE);
        try {
            int w = mp.getVideoWidth();
            int h = mp.getVideoHeight();
            if (w > 0 && h > 0) {
                videoWidth = w;
                videoHeight = h;
            }
        } catch (Exception ignored) {}
        applyAspectModeLayout();
        post(new Runnable() {
            @Override
            public void run() {
                applyAspectModeLayout();
            }
        });
        discoverAndSelectPortugueseAudio(mp);
        int seekTarget = pendingResumePositionMs;
        pendingResumePositionMs = 0;
        boolean suppressToast = suppressResumeToastOnce;
        suppressResumeToastOnce = false;
        int dur = 0;
        try { dur = mp.getDuration(); } catch (Exception ignored) {}
        boolean didResumeSeek = false;
        if (seekTarget > 0 && (dur <= 0 || seekTarget < dur - 5000)) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mp.seekTo(seekTarget, MediaPlayer.SEEK_CLOSEST_SYNC);
                } else {
                    mp.seekTo(seekTarget);
                }
                didResumeSeek = true;
                lastKnownPlayPosMs = seekTarget;
                if (!suppressToast) {
                    showCenterToast("▶ Retomando em " + formatMs(seekTarget), false);
                }
            } catch (Exception ignored) {}
        }
        mp.start();
        updateProgressUi();
        handler.removeCallbacks(progressTick);
        handler.post(progressTick);
        scheduleHudAutoHide(HUD_AUTOHIDE_MS);
        lastVideoDurationMs = dur;
        handler.removeCallbacks(subtitleRetryRunnable);
        if (didResumeSeek) {
            handler.postDelayed(subtitleRetryRunnable, 1800L);
        } else {
            startAutoSubtitleLookup(dur);
        }
        startAutoIntroLookup();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                notifyVideoReadyOnce();
            }
        }, 250L);
    }

    private void startAutoSubtitleLookup(int videoDurationMs) {
        if (!subtitlesAllowedForCurrentVideo || subtitleManager == null) return;
        if (subtitlesSearching || activeSubtitleTrack != null) return;
        handler.removeCallbacks(subtitleRetryRunnable);
        subtitlesSearching = true;
        updateOptionButtonsUi();
        final String streamUrl = (triedFallback && fallbackUrl != null) ? fallbackUrl : primaryUrl;
        final int reqSeq = subtitleManager.searchAndSelectAsync(
                streamUrl,
                requestHeaders,
                subPageUrl,
                subTitle,
                subMediaId,
                subMediaType,
                subYear,
                videoDurationMs,
                new SubtitleManager.SearchCallback() {
                    @Override
                    public void onSubtitlesReady(final int requestSeq, final SubtitleManager.SearchResult result) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!isActive || requestSeq != subtitleRequestSeq) return;
                                subtitlesSearching = false;
                                subtitleCandidates.clear();
                                if (result != null && result.candidates != null) {
                                    subtitleCandidates.addAll(result.candidates);
                                }
                                if (result != null && result.selectedTrack != null && result.selectedIndex >= 0) {
                                    subtitleRetryCount = 0;
                                    activeSubtitleIdx = result.selectedIndex;
                                    activeSubtitleTrack = result.selectedTrack;
                                    lastCueIdx = -1;
                                    displayedCueIdx = -2;
                                    if (subtitlesEnabled && isPrepared && mediaPlayer != null) {
                                        try {
                                            updateSubtitleForPosition(mediaPlayer.getCurrentPosition());
                                        } catch (Exception ignored) {}
                                        String lbl = (activeSubtitleIdx < subtitleCandidates.size())
                                                ? subtitleCandidates.get(activeSubtitleIdx).label : "PT-BR";
                                        showCenterToast("Legenda: " + lbl, false);
                                    }
                                } else {
                                    activeSubtitleIdx = -1;
                                    activeSubtitleTrack = null;
                                    if (subtitleCandidates.isEmpty() && subtitleRetryCount < 3) {
                                        subtitleRetryCount++;
                                        long delayMs = subtitleRetryCount * 4000L;
                                        handler.removeCallbacks(subtitleRetryRunnable);
                                        handler.postDelayed(subtitleRetryRunnable, delayMs);
                                    }
                                }
                                updateOptionButtonsUi();
                                updateHintsText();
                            }
                        });
                    }
                });
        this.subtitleRequestSeq = reqSeq;
    }

    private void clearSubtitleState() {
        handler.removeCallbacks(subtitleRetryRunnable);
        subtitleRetryCount = 0;
        if (subtitleManager != null) {
            subtitleRequestSeq = subtitleManager.cancelAll();
        } else {
            subtitleRequestSeq++;
        }
        subtitlesSearching = false;
        subtitleCandidates.clear();
        activeSubtitleIdx = -1;
        activeSubtitleTrack = null;
        lastCueIdx = -1;
        displayedCueIdx = -2;
        if (subtitleView != null) {
            subtitleView.setText("");
            subtitleView.setVisibility(View.GONE);
        }
    }

    private void notifyVideoReadyOnce() {
        if (!notifiedVideoReady && isActive && listener != null) {
            notifiedVideoReady = true;
            listener.onVideoReadyToShow();
        }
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
            updateOptionButtonsUi();
            updateHintsText();
        } catch (Exception e) {
            Log.w(TAG, "Audio track enumeration failed", e);
        }
    }

    private List<TextView> getVisibleControlButtons() {
        List<TextView> list = new ArrayList<TextView>();
        if (aspectBtn != null) list.add(aspectBtn);
        if (audioBtn != null && audioBtn.getVisibility() == View.VISIBLE) list.add(audioBtn);
        if (subBtn != null && subBtn.getVisibility() == View.VISIBLE) list.add(subBtn);
        if (subMinusBtn != null && subMinusBtn.getVisibility() == View.VISIBLE) list.add(subMinusBtn);
        if (subPlusBtn != null && subPlusBtn.getVisibility() == View.VISIBLE) list.add(subPlusBtn);
        return list;
    }

    private void moveControlMenuFocus(int delta) {
        List<TextView> btns = getVisibleControlButtons();
        if (btns.size() <= 1) return;
        focusedControlIndex = ((focusedControlIndex + delta) % btns.size() + btns.size()) % btns.size();
        updateOptionButtonsUi();
    }

    private void activateFocusedControlButton() {
        List<TextView> btns = getVisibleControlButtons();
        if (btns.isEmpty()) {
            cycleAspectMode(true);
            return;
        }
        int idx = Math.max(0, Math.min(btns.size() - 1, focusedControlIndex));
        TextView target = btns.get(idx);
        if (target == audioBtn) {
            cycleAudioTrack(true);
        } else if (target == subBtn) {
            cycleSubtitleTrack(true);
        } else if (target == subMinusBtn) {
            adjustSubtitleOffset(-SUB_SYNC_STEP_MS, true);
        } else if (target == subPlusBtn) {
            adjustSubtitleOffset(SUB_SYNC_STEP_MS, true);
        } else {
            cycleAspectMode(true);
        }
    }

    private void updateOptionButtonsUi() {
        if (aspectBadgeView != null) {
            aspectBadgeView.setText("Tela: " + currentAspectMode.label);
        }
        if (aspectBtn != null) {
            aspectBtn.setText("Tela: " + currentAspectMode.label);
        }
        if (audioBtn != null) {
            if (audioTrackIndices.size() > 1) {
                audioBtn.setVisibility(View.VISIBLE);
                audioBtn.setText("Áudio: " + audioTrackLabels.get(currentAudioListPos));
            } else {
                audioBtn.setVisibility(View.GONE);
            }
        }
        if (subBtn != null) {
            if (!subtitlesAllowedForCurrentVideo) {
                subBtn.setVisibility(View.GONE);
            } else {
                subBtn.setVisibility(View.VISIBLE);
                if (subtitlesSearching) {
                    subBtn.setText("Legenda: Buscando...");
                } else if (subtitleCandidates.isEmpty()) {
                    subBtn.setText("Legenda: Indisp.");
                } else if (!subtitlesEnabled || activeSubtitleIdx < 0) {
                    subBtn.setText("Legenda: Off");
                } else {
                    String lbl = (activeSubtitleIdx < subtitleCandidates.size())
                            ? subtitleCandidates.get(activeSubtitleIdx).label : "PT-BR";
                    subBtn.setText("Legenda: " + lbl);
                }
            }
        }
        boolean showSync = subtitlesAllowedForCurrentVideo && subtitlesEnabled && activeSubtitleTrack != null;
        if (subMinusBtn != null) {
            subMinusBtn.setVisibility(showSync ? View.VISIBLE : View.GONE);
            subMinusBtn.setText("Sinc -0.5s");
        }
        if (subPlusBtn != null) {
            subPlusBtn.setVisibility(showSync ? View.VISIBLE : View.GONE);
            if (subtitleOffsetMs == 0) {
                subPlusBtn.setText("Sinc +0.5s");
            } else {
                subPlusBtn.setText(String.format(java.util.Locale.US, "Sinc %+.1fs", subtitleOffsetMs / 1000f));
            }
        }

        List<TextView> visibleBtns = getVisibleControlButtons();
        if (focusedControlIndex >= visibleBtns.size()) {
            focusedControlIndex = Math.max(0, visibleBtns.size() - 1);
        }
        for (int i = 0; i < visibleBtns.size(); i++) {
            stylePillButton(visibleBtns.get(i), controlsMenuFocused && focusedControlIndex == i);
        }
    }

    private void stylePillButton(TextView btn, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16 * density);
        if (focused) {
            bg.setColor(Color.parseColor("#1E90FF"));
            btn.setScaleX(1.06f);
            btn.setScaleY(1.06f);
        } else {
            bg.setColor(Color.argb(185, 32, 36, 46));
            btn.setScaleX(1.0f);
            btn.setScaleY(1.0f);
        }
        btn.setBackground(bg);
    }

    private void updateHintsText() {
        if (controlsMenuFocused) {
            hintView.setText("◀ ▶ Escolher opção  •  OK Alterar  •  ▼ ou Voltar Fechar barra");
            return;
        }
        if (subtitlesAllowedForCurrentVideo) {
            hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  ▲ Tela  •  ▼ Legendas / Opções  •  Voltar Sair");
        } else if (audioTrackIndices.size() > 1) {
            hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  ▲ Tela / Corte  •  ▼ Opções / Áudio  •  Voltar Sair");
        } else {
            hintView.setText("◀ -10s  •  OK Pausar  •  +10s ▶  •  ▲ Tela / Corte  •  ▼ Barra  •  Voltar Sair");
        }
    }

    private void cycleAspectMode(boolean keepMenuFocused) {
        currentAspectMode = currentAspectMode.next();
        applyAspectModeLayout();
        if (!keepMenuFocused) {
            controlsMenuFocused = false;
        }
        updateOptionButtonsUi();
        updateHintsText();
        showCenterToast("Tela: " + currentAspectMode.label + "\n" + currentAspectMode.description, false);
        setHudVisible(true);
        scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
    }

    private void cycleAudioTrack(boolean keepMenuFocused) {
        if (!isPrepared || mediaPlayer == null || audioTrackIndices.size() <= 1) {
            setHudVisible(true);
            scheduleHudAutoHide(HUD_AUTOHIDE_MS);
            return;
        }
        try {
            currentAudioListPos = (currentAudioListPos + 1) % audioTrackIndices.size();
            mediaPlayer.selectTrack(audioTrackIndices.get(currentAudioListPos));
            if (!keepMenuFocused) {
                controlsMenuFocused = false;
            }
            updateOptionButtonsUi();
            updateHintsText();
            showCenterToast("Áudio: " + audioTrackLabels.get(currentAudioListPos), false);
            setHudVisible(true);
            scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
        } catch (Exception e) {
            Log.w(TAG, "Failed to switch audio track", e);
        }
    }

    private void cycleSubtitleTrack(boolean keepMenuFocused) {
        if (!subtitlesAllowedForCurrentVideo) return;
        if (!keepMenuFocused) {
            controlsMenuFocused = false;
        }
        if (subtitlesSearching) {
            showCenterToast("Buscando legendas...", false);
            setHudVisible(true);
            scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
            return;
        }
        if (subtitleCandidates.isEmpty()) {
            subtitleRetryCount = 0;
            startAutoSubtitleLookup(lastVideoDurationMs);
            showCenterToast("Buscando legendas...", false);
            setHudVisible(true);
            scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
            return;
        }

        int nextIdx;
        if (!subtitlesEnabled || activeSubtitleIdx < 0) {
            nextIdx = 0;
        } else if (activeSubtitleIdx + 1 < subtitleCandidates.size()) {
            nextIdx = activeSubtitleIdx + 1;
        } else {
            nextIdx = -1; // Turn off
        }

        if (nextIdx < 0) {
            subtitlesEnabled = false;
            saveSubEnabledPref(false);
            displayedCueIdx = -2;
            if (subtitleView != null) {
                subtitleView.setText("");
                subtitleView.setVisibility(View.GONE);
            }
            updateOptionButtonsUi();
            updateHintsText();
            showCenterToast("Legendas: Desativadas", false);
            setHudVisible(true);
            scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
            return;
        }

        subtitlesEnabled = true;
        saveSubEnabledPref(true);
        final int targetIdx = nextIdx;
        final SubtitleManager.SubtitleCandidate cand = subtitleCandidates.get(targetIdx);
        if (targetIdx == activeSubtitleIdx && activeSubtitleTrack != null) {
            displayedCueIdx = -2;
            if (isPrepared && mediaPlayer != null) {
                try { updateSubtitleForPosition(mediaPlayer.getCurrentPosition()); } catch (Exception ignored) {}
            }
            updateOptionButtonsUi();
            updateHintsText();
            showCenterToast("Legenda: " + cand.label, false);
            setHudVisible(true);
            scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
            return;
        }

        activeSubtitleIdx = targetIdx;
        activeSubtitleTrack = null;
        lastCueIdx = -1;
        displayedCueIdx = -2;
        if (subtitleView != null) {
            subtitleView.setText("");
            subtitleView.setVisibility(View.GONE);
        }
        updateOptionButtonsUi();
        updateHintsText();
        showCenterToast("Carregando legenda: " + cand.label + "...", false);
        setHudVisible(true);
        scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);

        if (subtitleManager != null) {
            final int reqSeq = subtitleRequestSeq;
            subtitleManager.loadCandidateAsync(reqSeq, targetIdx, cand, new SubtitleManager.LoadCallback() {
                @Override
                public void onTrackLoaded(final int requestSeq, final int candidateIndex, final SubtitleManager.SubtitleTrack track) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isActive || requestSeq != subtitleRequestSeq || candidateIndex != activeSubtitleIdx) return;
                            if (track != null && track.count > 0) {
                                activeSubtitleTrack = track;
                                lastCueIdx = -1;
                                displayedCueIdx = -2;
                                if (subtitlesEnabled && isPrepared && mediaPlayer != null) {
                                    try { updateSubtitleForPosition(mediaPlayer.getCurrentPosition()); } catch (Exception ignored) {}
                                }
                                showCenterToast("Legenda: " + cand.label, false);
                            } else {
                                showCenterToast("Falha ao carregar " + cand.label, false);
                            }
                            updateOptionButtonsUi();
                        }
                    });
                }
            });
        }
    }

    private void adjustSubtitleOffset(int deltaMs, boolean keepMenuFocused) {
        if (!subtitlesAllowedForCurrentVideo || !subtitlesEnabled || activeSubtitleTrack == null) return;
        subtitleOffsetMs = Math.max(-30000, Math.min(30000, subtitleOffsetMs + deltaMs));
        saveSubOffsetForCurrentVideo(subtitleOffsetMs);
        lastCueIdx = -1;
        displayedCueIdx = -2;
        if (isPrepared && mediaPlayer != null) {
            try { updateSubtitleForPosition(mediaPlayer.getCurrentPosition()); } catch (Exception ignored) {}
        }
        updateOptionButtonsUi();
        showCenterToast(String.format(java.util.Locale.US, "Sinc. Legenda: %+.1fs", subtitleOffsetMs / 1000f), false);
        setHudVisible(true);
        scheduleHudAutoHide(keepMenuFocused ? MENU_HUD_AUTOHIDE_MS : HUD_AUTOHIDE_MS);
    }

    private void saveSubEnabledPref(boolean enabled) {
        try {
            SharedPreferences sp = getContext().getSharedPreferences(SUB_PREFS_NAME, Context.MODE_PRIVATE);
            sp.edit().putBoolean(KEY_SUB_ENABLED, enabled).apply();
        } catch (Exception ignored) {}
    }

    private String currentVideoOffsetKey() {
        String keySrc = (subPageUrl != null && !subPageUrl.isEmpty()) ? subPageUrl : subTitle;
        if (keySrc == null || keySrc.isEmpty()) return null;
        return "off_" + Integer.toHexString(keySrc.hashCode());
    }

    private int loadSubOffsetForCurrentVideo() {
        try {
            String k = currentVideoOffsetKey();
            if (k == null) return 0;
            SharedPreferences sp = getContext().getSharedPreferences(SUB_PREFS_NAME, Context.MODE_PRIVATE);
            return sp.getInt(k, 0);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void saveSubOffsetForCurrentVideo(int offsetMs) {
        try {
            String k = currentVideoOffsetKey();
            if (k == null) return;
            SharedPreferences sp = getContext().getSharedPreferences(SUB_PREFS_NAME, Context.MODE_PRIVATE);
            sp.edit().putInt(k, offsetMs).apply();
        } catch (Exception ignored) {}
    }

    @Override
    public void onVideoSizeChanged(MediaPlayer mp, int width, int height) {
        if (width > 0 && height > 0) {
            videoWidth = width;
            videoHeight = height;
        }
        applyAspectModeLayout();
    }

    private void applyAspectModeLayout() {
        int pw = getWidth();
        int ph = getHeight();
        if (pw <= 0 || ph <= 0) return;

        int vw = videoWidth;
        int vh = videoHeight;
        if ((vw <= 0 || vh <= 0) && mediaPlayer != null && isPrepared) {
            try {
                vw = mediaPlayer.getVideoWidth();
                vh = mediaPlayer.getVideoHeight();
            } catch (Exception ignored) {}
        }

        float screenRatio = (float) pw / (float) ph;
        float videoRatio = (vw > 0 && vh > 0) ? ((float) vw / (float) vh) : screenRatio;

        int targetW = pw;
        int targetH = ph;

        switch (currentAspectMode) {
            case ORIGINAL:
                if (videoRatio > screenRatio) {
                    targetW = pw;
                    targetH = Math.max(1, Math.round(pw / videoRatio));
                } else {
                    targetW = Math.max(1, Math.round(ph * videoRatio));
                    targetH = ph;
                }
                break;

            case FILL_CROP:
                if (videoRatio > screenRatio) {
                    targetH = ph;
                    targetW = Math.max(pw, Math.round(ph * videoRatio));
                } else {
                    targetW = pw;
                    targetH = Math.max(ph, Math.round(pw / videoRatio));
                }
                break;

            case ZOOM_CROP: {
                int fitW, fitH;
                if (videoRatio > screenRatio) {
                    fitW = pw;
                    fitH = Math.max(1, Math.round(pw / videoRatio));
                } else {
                    fitW = Math.max(1, Math.round(ph * videoRatio));
                    fitH = ph;
                }
                int fillW, fillH;
                if (videoRatio > screenRatio) {
                    fillH = ph;
                    fillW = Math.max(pw, Math.round(ph * videoRatio));
                } else {
                    fillW = pw;
                    fillH = Math.max(ph, Math.round(pw / videoRatio));
                }
                float fillScale = (fitW > 0) ? ((float) fillW / (float) fitW) : 1f;
                if (fillScale >= 1.22f) {
                    targetW = Math.round(fillW * 1.15f);
                    targetH = Math.round(fillH * 1.15f);
                } else {
                    targetW = Math.round(fitW * 1.33f);
                    targetH = Math.round(fitH * 1.33f);
                }
                break;
            }

            case RATIO_16_9: {
                float r = 16f / 9f;
                if (r > screenRatio) {
                    targetW = pw;
                    targetH = Math.max(1, Math.round(pw / r));
                } else {
                    targetW = Math.max(1, Math.round(ph * r));
                    targetH = ph;
                }
                break;
            }

            case RATIO_21_9: {
                float r = 2.35f;
                if (r > screenRatio) {
                    targetW = pw;
                    targetH = Math.max(1, Math.round(pw / r));
                } else {
                    targetW = Math.max(1, Math.round(ph * r));
                    targetH = ph;
                }
                break;
            }

            case RATIO_4_3: {
                float r = 4f / 3f;
                if (r > screenRatio) {
                    targetW = pw;
                    targetH = Math.max(1, Math.round(pw / r));
                } else {
                    targetW = Math.max(1, Math.round(ph * r));
                    targetH = ph;
                }
                break;
            }

            case STRETCH:
                targetW = pw;
                targetH = ph;
                break;
        }

        int maxW = Math.max(pw * 2, 3840);
        int maxH = Math.max(ph * 2, 2160);
        if (targetW > maxW || targetH > maxH) {
            float down = Math.min((float) maxW / targetW, (float) maxH / targetH);
            targetW = Math.max(1, Math.round(targetW * down));
            targetH = Math.max(1, Math.round(targetH * down));
        }

        if (mediaPlayer != null && isPrepared) {
            try {
                mediaPlayer.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            } catch (Exception ignored) {}
        }

        videoContainer.setTargetSize(targetW, targetH);
    }

    @Override
    public boolean onInfo(MediaPlayer mp, int what, int extra) {
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
            isBuffering = true;
            if (bufferingStartedAtMs == 0L) {
                bufferingStartedAtMs = System.currentTimeMillis();
            }
            loadingSpinner.setVisibility(View.VISIBLE);
        } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
            isBuffering = false;
            bufferingStartedAtMs = 0L;
            lastPosAdvanceAtMs = System.currentTimeMillis();
            loadingSpinner.setVisibility(View.GONE);
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                notifyVideoReadyOnce();
            }
        }
        return false;
    }

    @Override
    public boolean onError(MediaPlayer mp, int what, int extra) {
        Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra + " pos=" + lastKnownPlayPosMs);
        if (lastKnownPlayPosMs > 2000 && streamReconnectAttempts < MAX_STREAM_RECONNECTS) {
            attemptStreamReconnect("Reconectando vídeo...");
        } else {
            tryFallbackOrShowError();
        }
        return true;
    }

    private void checkPlaybackStall() {
        if (!isActive || !isPrepared || mediaPlayer == null || userPaused || awaitingManualReconnect) {
            return;
        }
        long now = System.currentTimeMillis();
        try {
            int pos = mediaPlayer.getCurrentPosition();
            if (pos > 0) {
                lastKnownPlayPosMs = pos;
            }
            if (pos != lastWatchdogPosMs) {
                lastWatchdogPosMs = pos;
                lastPosAdvanceAtMs = now;
                if (isBuffering) {
                    isBuffering = false;
                    bufferingStartedAtMs = 0L;
                }
                if (loadingSpinner.getVisibility() == View.VISIBLE) {
                    loadingSpinner.setVisibility(View.GONE);
                }
                if (streamReconnectAttempts > 0 && lastReconnectAtMs > 0L && (now - lastReconnectAtMs) > 8000L) {
                    streamReconnectAttempts = 0;
                }
                return;
            }
            // Playback position is frozen
            boolean stalledOnBuffer = isBuffering && bufferingStartedAtMs > 0L
                    && (now - bufferingStartedAtMs) >= STALL_RECONNECT_MS;
            boolean stalledSilent = lastPosAdvanceAtMs > 0L
                    && (now - lastPosAdvanceAtMs) >= STALL_RECONNECT_MS
                    && mediaPlayer.isPlaying();
            if (stalledOnBuffer || stalledSilent) {
                Log.w(TAG, "Playback stalled at " + pos + "ms (buffering=" + isBuffering + "); reconnecting");
                attemptStreamReconnect("Conexão travou — reconectando...");
            }
        } catch (Exception ignored) {}
    }

    private void attemptStreamReconnect(String toastMsg) {
        if (!isActive) return;
        handler.removeCallbacks(prepareTimeoutRunnable);
        if (streamReconnectAttempts >= MAX_STREAM_RECONNECTS) {
            releasePlayer();
            loadingSpinner.setVisibility(View.GONE);
            awaitingManualReconnect = true;
            showCenterToast("Conexão instável — pressione OK para reconectar", true);
            return;
        }
        streamReconnectAttempts++;
        lastReconnectAtMs = System.currentTimeMillis();
        int resumePos = Math.max(0, lastKnownPlayPosMs - 1500);
        pendingResumePositionMs = resumePos;
        suppressResumeToastOnce = true;

        String targetUrl = (currentStreamUrl != null && !currentStreamUrl.isEmpty()) ? currentStreamUrl : primaryUrl;
        boolean hasDistinctFallback = fallbackUrl != null && !fallbackUrl.isEmpty() && !fallbackUrl.equals(primaryUrl);
        if (hasDistinctFallback && (streamReconnectAttempts % 2 == 0)) {
            targetUrl = targetUrl.equals(primaryUrl) ? fallbackUrl : primaryUrl;
        }

        if (toastMsg != null && !toastMsg.isEmpty()) {
            showCenterToast(toastMsg, false);
        }
        openStream(targetUrl);
    }

    @Override
    public void onCompletion(MediaPlayer mp) {
        controlsMenuFocused = false;
        updateOptionButtonsUi();
        if (listener != null) {
            listener.onPlaybackCompleted();
        }
        if (nextEpisodeTitle != null && !nextEpDismissedForCurrentVideo && !nextEpTriggeredForCurrentVideo) {
            triggerNextEpisodeNow();
        } else {
            setHudVisible(true);
            showCenterToast("Fim do vídeo", true);
        }
    }

    private void updateNextEpButtonsUi() {
        if (nextEpPlayBtn == null || nextEpCancelBtn == null) return;
        styleNextEpButton(nextEpPlayBtn, nextEpFocusedBtn == 0);
        styleNextEpButton(nextEpCancelBtn, nextEpFocusedBtn == 1);
    }

    private void styleNextEpButton(TextView btn, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(8 * density);
        if (focused) {
            bg.setColor(Color.parseColor("#7B5BF5"));
            btn.setScaleX(1.05f);
            btn.setScaleY(1.05f);
        } else {
            bg.setColor(Color.argb(185, 42, 40, 68));
            btn.setScaleX(1.0f);
            btn.setScaleY(1.0f);
        }
        btn.setBackground(bg);
    }

    private void showNextEpPopup() {
        if (nextEpCard == null || nextEpisodeTitle == null || nextEpTriggeredForCurrentVideo) return;
        handler.removeCallbacks(nextEpCountdownTick);
        nextEpPopupVisible = true;
        nextEpFocusedBtn = 0;
        if (nextEpCountdownView != null) {
            nextEpCountdownView.setText("PRÓXIMO EPISÓDIO");
        }
        if (nextEpTitleView != null) {
            nextEpTitleView.setText(nextEpisodeTitle);
        }
        updateNextEpButtonsUi();
        updateNextEpVerticalPosition(bottomBar != null && bottomBar.getVisibility() == View.VISIBLE);
        nextEpCard.setVisibility(View.VISIBLE);
    }

    private void hideNextEpPopup() {
        handler.removeCallbacks(nextEpCountdownTick);
        nextEpPopupVisible = false;
        if (nextEpCard != null) {
            nextEpCard.setVisibility(View.GONE);
        }
    }

    private void dismissNextEpPopup() {
        nextEpDismissedForCurrentVideo = true;
        hideNextEpPopup();
    }

    private void triggerNextEpisodeNow() {
        if (nextEpTriggeredForCurrentVideo) return;
        nextEpTriggeredForCurrentVideo = true;
        hideNextEpPopup();
        if (listener != null) {
            listener.onPlayNextEpisode();
        }
    }

    private void checkAutoNextEpisode() {
        if (!isPrepared || mediaPlayer == null || nextEpisodeTitle == null || nextEpTriggeredForCurrentVideo) {
            return;
        }
        try {
            int dur = mediaPlayer.getDuration();
            int pos = mediaPlayer.getCurrentPosition();
            if (dur < 60000 || pos <= 0) return;
            int creditsThresholdMs;
            if (dur >= 35 * 60 * 1000) {
                creditsThresholdMs = 45000;
            } else if (dur >= 15 * 60 * 1000) {
                creditsThresholdMs = 35000;
            } else {
                creditsThresholdMs = Math.max(15000, dur / 10);
            }
            int remaining = dur - pos;
            if (remaining > creditsThresholdMs + 10000) {
                if (nextEpPopupVisible) {
                    hideNextEpPopup();
                }
                nextEpDismissedForCurrentVideo = false;
                return;
            }
            if (nextEpDismissedForCurrentVideo || nextEpPopupVisible) return;
            if (remaining <= creditsThresholdMs && remaining > 0 && mediaPlayer.isPlaying()) {
                showNextEpPopup();
            }
        } catch (Exception ignored) {}
    }

    private void updateNextEpVerticalPosition(boolean hudVisible) {
        if (nextEpCard != null) {
            ViewGroup.LayoutParams rawLp = nextEpCard.getLayoutParams();
            if (rawLp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rawLp;
                int targetMargin = Math.round((hudVisible ? 136 : 42) * density);
                if (lp.bottomMargin != targetMargin) {
                    lp.bottomMargin = targetMargin;
                    nextEpCard.setLayoutParams(lp);
                }
            }
        }
        if (skipIntroCard != null) {
            ViewGroup.LayoutParams rawLp2 = skipIntroCard.getLayoutParams();
            if (rawLp2 instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp2 = (FrameLayout.LayoutParams) rawLp2;
                int targetMargin2 = Math.round((hudVisible ? 136 : 42) * density);
                if (lp2.bottomMargin != targetMargin2) {
                    lp2.bottomMargin = targetMargin2;
                    skipIntroCard.setLayoutParams(lp2);
                }
            }
        }
    }

    private void resetSkipIntroState() {
        handler.removeCallbacks(introCountdownTick);
        if (subtitleManager != null) {
            subtitleManager.cancelIntro();
        }
        introRequestSeq = 0;
        introSegment = null;
        introPopupVisible = false;
        introHandledForVideo = false;
        introCancelledForVideo = false;
        introCountdownSec = 5;
        introFocusedBtn = 0;
        if (skipIntroCard != null) {
            skipIntroCard.setVisibility(View.GONE);
        }
    }

    private void startAutoIntroLookup() {
        if (!subtitlesAllowedForCurrentVideo || subtitleManager == null || introSegment != null || introRequestSeq != 0) {
            return;
        }
        introRequestSeq = subtitleManager.lookupIntroAsync(
                subPageUrl,
                subTitle,
                subMediaId,
                subMediaType,
                subYear,
                new SubtitleManager.IntroCallback() {
                    @Override
                    public void onIntroReady(final int requestSeq, final SubtitleManager.IntroSegment segment) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!isActive || requestSeq != introRequestSeq) return;
                                introSegment = segment;
                            }
                        });
                    }
                });
    }

    private void updateSkipIntroButtonsUi() {
        if (skipIntroCancelBtn == null || skipIntroNowBtn == null) return;
        styleNextEpButton(skipIntroCancelBtn, introFocusedBtn == 0);
        styleNextEpButton(skipIntroNowBtn, introFocusedBtn == 1);
    }

    private void updateSkipIntroCountdownUi() {
        if (skipIntroCountdownView != null) {
            skipIntroCountdownView.setText("Pulando intro em " + introCountdownSec + "s...");
        }
        if (skipIntroBarFill != null) {
            View parent = (View) skipIntroBarFill.getParent();
            int fullW = (parent != null && parent.getWidth() > 0) ? parent.getWidth() : Math.round(298 * density);
            ViewGroup.LayoutParams lp = skipIntroBarFill.getLayoutParams();
            if (lp != null) {
                lp.width = Math.max(0, Math.round(fullW * (introCountdownSec / 5f)));
                skipIntroBarFill.setLayoutParams(lp);
            }
        }
    }

    private void showSkipIntroPopup() {
        if (skipIntroCard == null || introSegment == null || introHandledForVideo || introCancelledForVideo) return;
        handler.removeCallbacks(introCountdownTick);
        introPopupVisible = true;
        introFocusedBtn = 0;
        introCountdownSec = 5;
        updateSkipIntroButtonsUi();
        updateSkipIntroCountdownUi();
        updateNextEpVerticalPosition(bottomBar != null && bottomBar.getVisibility() == View.VISIBLE);
        skipIntroCard.setVisibility(View.VISIBLE);
        handler.postDelayed(introCountdownTick, 1000L);
    }

    private void hideSkipIntroPopup() {
        handler.removeCallbacks(introCountdownTick);
        introPopupVisible = false;
        if (skipIntroCard != null) {
            skipIntroCard.setVisibility(View.GONE);
        }
    }

    private void cancelSkipIntroPopup() {
        introCancelledForVideo = true;
        hideSkipIntroPopup();
        showCenterToast("Abertura mantida", false);
    }

    private void executeSkipIntroNow() {
        SubtitleManager.IntroSegment seg = introSegment;
        introHandledForVideo = true;
        hideSkipIntroPopup();
        if (seg != null && mediaPlayer != null && isPrepared) {
            try {
                int dur = mediaPlayer.getDuration();
                int dest = (dur > 0) ? Math.min(dur - 2000, seg.endMs) : seg.endMs;
                if (dest > mediaPlayer.getCurrentPosition()) {
                    mediaPlayer.seekTo(dest);
                    lastKnownPlayPosMs = dest;
                    updateProgressUi();
                }
                showCenterToast("Intro pulada", false);
            } catch (Exception ignored) {}
        }
    }

    private void checkAutoSkipIntro() {
        if (!isPrepared || mediaPlayer == null || introSegment == null || introHandledForVideo || introCancelledForVideo) {
            return;
        }
        try {
            int dur = mediaPlayer.getDuration();
            int pos = mediaPlayer.getCurrentPosition();
            if (dur > 0 && introSegment.endMs >= dur - 15000) return;
            boolean playing = mediaPlayer.isPlaying();
            if (introPopupVisible) {
                if (!playing || pos >= introSegment.endMs - 1000 || pos < introSegment.startMs - 2000) {
                    hideSkipIntroPopup();
                }
                return;
            }
            if (playing && !nextEpPopupVisible && pos >= introSegment.startMs - 500 && pos < introSegment.endMs - 4000) {
                showSkipIntroPopup();
            }
        } catch (Exception ignored) {}
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!isActive) return false;
        int keyCode = event.getKeyCode();
        int action = event.getAction();

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP) {
                if (introPopupVisible) {
                    cancelSkipIntroPopup();
                } else if (nextEpPopupVisible) {
                    dismissNextEpPopup();
                } else if (controlsMenuFocused) {
                    controlsMenuFocused = false;
                    updateOptionButtonsUi();
                    updateHintsText();
                    setHudVisible(false);
                } else {
                    stopAndClose();
                }
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                togglePlayPause();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (introPopupVisible) {
                    if (introFocusedBtn == 0) {
                        cancelSkipIntroPopup();
                    } else {
                        executeSkipIntroNow();
                    }
                } else if (nextEpPopupVisible) {
                    if (nextEpFocusedBtn == 0) {
                        triggerNextEpisodeNow();
                    } else {
                        dismissNextEpPopup();
                    }
                } else if (controlsMenuFocused) {
                    activateFocusedControlButton();
                } else {
                    togglePlayPause();
                }
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (action == KeyEvent.ACTION_DOWN) {
                seekBy(-SEEK_STEP_MS);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (action == KeyEvent.ACTION_DOWN) {
                seekBy(SEEK_STEP_MS);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (introPopupVisible) {
                    introFocusedBtn = 0;
                    updateSkipIntroButtonsUi();
                } else if (nextEpPopupVisible) {
                    nextEpFocusedBtn = 0;
                    updateNextEpButtonsUi();
                } else if (controlsMenuFocused) {
                    moveControlMenuFocus(-1);
                    scheduleHudAutoHide(MENU_HUD_AUTOHIDE_MS);
                } else {
                    seekBy(-SEEK_STEP_MS);
                }
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (introPopupVisible) {
                    introFocusedBtn = 1;
                    updateSkipIntroButtonsUi();
                } else if (nextEpPopupVisible) {
                    nextEpFocusedBtn = 1;
                    updateNextEpButtonsUi();
                } else if (controlsMenuFocused) {
                    moveControlMenuFocus(1);
                    scheduleHudAutoHide(MENU_HUD_AUTOHIDE_MS);
                } else {
                    seekBy(SEEK_STEP_MS);
                }
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_TV_ZOOM_MODE
                || keyCode == KeyEvent.KEYCODE_ZOOM_IN
                || keyCode == KeyEvent.KEYCODE_INFO
                || keyCode == KeyEvent.KEYCODE_PROG_YELLOW
                || keyCode == KeyEvent.KEYCODE_PROG_BLUE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cycleAspectMode(false);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK
                || keyCode == KeyEvent.KEYCODE_PROG_GREEN) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cycleAudioTrack(false);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_CAPTIONS
                || keyCode == KeyEvent.KEYCODE_PROG_RED) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cycleSubtitleTrack(false);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (bottomBar.getVisibility() != View.VISIBLE) {
                    controlsMenuFocused = false;
                    updateOptionButtonsUi();
                    updateHintsText();
                    setHudVisible(true);
                    scheduleHudAutoHide(HUD_AUTOHIDE_MS);
                } else if (!controlsMenuFocused) {
                    controlsMenuFocused = true;
                    List<TextView> btns = getVisibleControlButtons();
                    int subIdx = btns.indexOf(subBtn);
                    int audIdx = btns.indexOf(audioBtn);
                    focusedControlIndex = (subIdx >= 0) ? subIdx : ((audIdx >= 0) ? audIdx : 0);
                    updateOptionButtonsUi();
                    updateHintsText();
                    scheduleHudAutoHide(MENU_HUD_AUTOHIDE_MS);
                } else {
                    controlsMenuFocused = false;
                    updateOptionButtonsUi();
                    updateHintsText();
                    setHudVisible(false);
                }
            }
            return true;
        }

        return false;
    }

    private void togglePlayPause() {
        if (awaitingManualReconnect) {
            streamReconnectAttempts = 0;
            attemptStreamReconnect("Reconectando vídeo...");
            return;
        }
        if (!isPrepared || mediaPlayer == null) return;
        try {
            if (mediaPlayer.isPlaying()) {
                userPaused = true;
                mediaPlayer.pause();
                maybeReportProgress(true);
                setHudVisible(true);
                handler.removeCallbacks(hideHudRunnable);
                showCenterToast("❚❚  Pausado", true);
            } else {
                userPaused = false;
                lastPosAdvanceAtMs = System.currentTimeMillis();
                if (isBuffering) {
                    bufferingStartedAtMs = System.currentTimeMillis();
                }
                mediaPlayer.start();
                showCenterToast("▶  Continuando", false);
                setHudVisible(true);
                scheduleHudAutoHide(HUD_AUTOHIDE_MS);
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
            lastKnownPlayPosMs = target;
            lastWatchdogPosMs = -1;
            lastPosAdvanceAtMs = System.currentTimeMillis();
            if (isBuffering) {
                bufferingStartedAtMs = System.currentTimeMillis();
            }
            lastCueIdx = -1;
            updateSubtitleForPosition(target);
            showCenterToast(deltaMs < 0 ? "↺  -10s" : "+10s  ↻", false);
            setHudVisible(true);
            updateProgressUi();
            scheduleHudAutoHide(HUD_AUTOHIDE_MS);
        } catch (Exception ignored) {}
    }

    private void setHudVisible(boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        updateSubtitleVerticalPosition(visible);
        updateNextEpVerticalPosition(visible);
        if (visible) {
            updateProgressUi();
        }
    }

    private void updateSubtitleVerticalPosition(boolean hudVisible) {
        if (subtitleView == null) return;
        ViewGroup.LayoutParams rawLp = subtitleView.getLayoutParams();
        if (rawLp instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rawLp;
            int targetMargin = Math.round((hudVisible ? 124 : 38) * density);
            if (lp.bottomMargin != targetMargin) {
                lp.bottomMargin = targetMargin;
                subtitleView.setLayoutParams(lp);
            }
        }
    }

    private void scheduleHudAutoHide(long delayMs) {
        handler.removeCallbacks(hideHudRunnable);
        handler.postDelayed(hideHudRunnable, delayMs);
    }

    private void showCenterToast(String msg, boolean keepVisible) {
        handler.removeCallbacks(hideCenterToastRunnable);
        centerToast.animate().cancel();
        centerToast.setText(msg);
        centerToast.setAlpha(1f);
        centerToast.setVisibility(View.VISIBLE);
        if (!keepVisible) {
            handler.postDelayed(hideCenterToastRunnable, 1600);
        }
    }

    private void maybeReportProgress(boolean force) {
        if (!isPrepared || mediaPlayer == null || listener == null) return;
        long now = System.currentTimeMillis();
        if (!force && (now - lastReportedProgressAtMs) < 15000L) return;
        try {
            int pos = mediaPlayer.getCurrentPosition();
            int dur = mediaPlayer.getDuration();
            if (pos > 0) {
                lastReportedProgressAtMs = now;
                listener.onPlaybackProgress(pos, dur);
            }
        } catch (Exception ignored) {}
    }

    private void updateSubtitleForPosition(int posMs) {
        if (subtitleView == null) return;
        if (!subtitlesEnabled || activeSubtitleTrack == null) {
            if (displayedCueIdx != -2) {
                displayedCueIdx = -2;
                subtitleView.setText("");
                subtitleView.setVisibility(View.GONE);
            }
            return;
        }
        int effectiveMs = posMs - subtitleOffsetMs;
        int cueIdx = activeSubtitleTrack.findCueIndex(effectiveMs, lastCueIdx);
        if (cueIdx >= 0) {
            lastCueIdx = cueIdx;
        }
        if (cueIdx == displayedCueIdx) {
            return;
        }
        displayedCueIdx = cueIdx;
        if (cueIdx >= 0 && cueIdx < activeSubtitleTrack.count) {
            subtitleView.setText(activeSubtitleTrack.texts[cueIdx]);
            if (subtitleView.getVisibility() != View.VISIBLE) {
                subtitleView.setVisibility(View.VISIBLE);
            }
        } else {
            subtitleView.setText("");
            if (subtitleView.getVisibility() != View.GONE) {
                subtitleView.setVisibility(View.GONE);
            }
        }
    }

    private void updateProgressUi() {
        if (!isPrepared || mediaPlayer == null) return;
        if (bottomBar == null || bottomBar.getVisibility() != View.VISIBLE) return;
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
