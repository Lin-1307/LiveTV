package com.livetv.app;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.DisplayCutout;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.video.VideoFrameMetadataListener;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fullscreen on-demand player for the 影视 tab.
 * Short ← / → previous / next episode · long-press ← / → rewinds / fast-forwards while held and resumes
 * playback on release · ↑ or ↓ opens the episode picker · OK toggles play / pause (retries on error)
 * · MENU opens the quality picker · MEDIA_PLAY_PAUSE pauses · BACK exits. The control bars auto-hide while
 * playing and never need OK to toggle. Direct m3u8/mp4 links play as-is, H5 player pages are resolved,
 * and the same automatic software-decoder fallback used for live TV applies when hardware decoding stalls.
 */
@UnstableApi
public class VodPlayerActivity extends Activity {

    public static final String EXTRA_TITLE = "vod_title";
    public static final String EXTRA_FROM = "vod_from";
    public static final String EXTRA_EP_NAMES = "vod_ep_names";
    public static final String EXTRA_EP_URLS = "vod_ep_urls";
    public static final String EXTRA_EP_INDEX = "vod_ep_index";
    public static final String EXTRA_VOD_ID = "vod_id";
    public static final String EXTRA_SOURCE_KEY = "vod_source_key";
    public static final String EXTRA_SOURCE_NAME = "vod_source_name";
    public static final String EXTRA_PIC = "vod_pic";

    private static final String TAG = "LiveTV";
    /** 手机按住屏幕不动的加速倍速，松开后恢复用户设置的倍速。 */
    private static final float TURBO_SPEED = 3.0f;
    private static final int ST_IDLE = 0;
    private static final int ST_LOADING = 1;
    private static final int ST_PLAYING = 2;
    private static final int ST_PAUSED = 3;
    private static final int ST_ERROR = 4;
    private static final int ST_ENDED = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();

    private PlaybackPrefs prefs;
    private String title = "";
    private String fromName = "";
    private String vodId = "";
    private String sourceKey = "";
    private String sourceName = "";
    private String picUrl = "";
    private final ArrayList<String> epNames = new ArrayList<>();
    private final ArrayList<String> epUrls = new ArrayList<>();
    private int epIndex = 0;

    private ExoPlayer player;
    private SpeedMeter speedMeter;
    private PlayerView playerView;
    private boolean softwareForced = false;
    private boolean firstFrameSeen = false;
    private boolean pausedByUser = false;
    /** 用户手动选择的清晰度高度；0 = 默认策略（多档时固定最高档）。 */
    private int qualityPick = 0;
    private boolean qualityPinned = false;
    private boolean ended = false;
    /** 锁屏 / 切后台期间保留播放器与缓冲：暂停输出、暂停看门狗，解锁后直接续播。 */
    private boolean suspended = false;
    private boolean resumePlayOnUnlock = false;
    private int state = ST_IDLE;
    private String resolvedUrl = null;
    private int attemptToken = 0;
    private long loadStartTime = 0;
    private long resumePos = 0;

    // ---- views
    private LinearLayout topBar, bottomBar;
    private TextView topTitle, topStatus, topClock, topProgressText, fullscreenBtn, pauseBtn;
    private ProgressBar progressBar;
    private TextView timeCur, timeDur, bottomEp, bottomHints, qualityBtn, speedBtn;
    private LinearLayout loadingBox;
    private ProgressBar loadingSpinner;
    private TextView loadingText;
    private String loadingBaseText = "正在加载…";
    private LinearLayout errorBox;
    private TextView errorTitle, errorDetail, errorHint;
    private FrameLayout episodePanel;
    private LinearLayout panelCard;
    private TextView panelTitle, panelCount;
    private RecyclerView panelGrid;
    private GridLayoutManager panelLm;
    private EpisodePanelAdapter panelAdapter;

    private boolean infoVisible = true;
    private boolean epPanelVisible = false;
    private boolean compact = false;
    private static final String STATE_EP_INDEX = "lv_epIndex";
    private static final String STATE_RESUME_POS = "lv_resumePos";
    private static final String STATE_ENDED = "lv_ended";
    /** 竖屏点「全屏」横过来后先隐藏控制条；退出全屏旋转回竖屏后恢复自由旋转。 */
    private static boolean hideBarsAfterRotate = false;
    private static boolean releaseOrientationAfterRotate = false;
    private boolean seeking = false;
    /** 电视遥控器长按 ← / → 快退 / 快进状态（见 beginScrub / finishScrub）。 */
    private boolean seekPending = false;
    private int pendingDir = 0;
    private boolean scrubbing = false;
    private int scrubDir = 0;
    private long scrubTargetMs = 0;
    private long scrubStartPosMs = 0;
    private long scrubStartWall = 0;
    private int panelSpan = 7;
    private GestureDetector gestures;
    private PhoneGestureHelper phoneGestures;
    private PlayerPalette pal;
    /** 按住屏幕不动触发 3.0x 加速期间为 true（playbackSpeed 始终保留用户设置）。 */
    private boolean turboActive = false;
    /** 当前播放倍速（持久化在 PlaybackPrefs，默认 1.0x）。 */
    private float playbackSpeed = 1.0f;
    /** 暂停时继续缓冲的诊断日志游标。 */
    private long pausedBufLast = -1L;
    private long pausedLogAt = 0L;
    /** 播放中连续这么久（毫秒）收不到新的视频帧 → 判定解码器假死 / 画面卡住（常见于下载视频长按快进后松开）。 */
    private static final long VIDEO_STALL_MS = 4500L;
    /** 最近一次视频帧渲染时刻（uptimeMillis）：每渲染一帧都会刷新（含拖动 / 快进后的新画面）。 */
    private volatile long lastVideoFrameUptime = 0L;
    /** 上次因画面卡住自动恢复的时刻 / 已连续恢复次数（0 次：硬件解码卡住 → 切软解重播；1 次：软解仍卡 → 原位重载一次；之后提示错误）。 */
    private long lastStallRecoverAt = 0L;
    private int stallRecoveries = 0;

    /** 视频帧心跳：播放进度在走（音频时钟）但画面停止刷新时，用它发现并自动恢复。 */
    private final VideoFrameMetadataListener videoFrameListener = new VideoFrameMetadataListener() {
        @Override
        public void onVideoFrameAboutToBeRendered(long presentationTimeUs, long releaseTimeNs,
                                                  androidx.media3.common.Format format, @Nullable MediaFormat mediaFormat) {
            lastVideoFrameUptime = SystemClock.uptimeMillis();
        }
    };
    /** 电视遥控器底栏「倍速 / 清晰度」获得焦点时打开选择框（OK 交给按钮自身处理）。 */

    // ---- notch / punch-hole / gesture-bar safe area (video stays full-bleed behind system UI)
    private View rootView;
    private int topBaseL, topBaseT, topBaseR, topBaseB;
    private int bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB;
    private int panelBaseL, panelBaseR, panelBaseB;
    private int safeL, safeT, safeR, safeB;

    // ================================================================ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppTheme.apply(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        // 刘海 / 挖孔屏：画面可以铺进挖孔区域，控制条 / 选集面板再按安全区缩进（见 applySafeInsets）
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams cutLp = getWindow().getAttributes();
            cutLp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(cutLp);
        }
        prefs = new PlaybackPrefs(this);
        playbackSpeed = prefs.getSpeed();
        ArrayList<String> names = getIntent() == null ? null : getIntent().getStringArrayListExtra(EXTRA_EP_NAMES);
        ArrayList<String> urls = getIntent() == null ? null : getIntent().getStringArrayListExtra(EXTRA_EP_URLS);
        if (names != null) epNames.addAll(names);
        if (urls != null) epUrls.addAll(urls);
        title = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_TITLE));
        fromName = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_FROM));
        vodId = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_VOD_ID));
        sourceKey = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_SOURCE_KEY));
        sourceName = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_SOURCE_NAME));
        picUrl = getIntent() == null ? "" : safe(getIntent().getStringExtra(EXTRA_PIC));
        epIndex = getIntent() == null ? 0 : getIntent().getIntExtra(EXTRA_EP_INDEX, 0);
        if (savedInstanceState != null) {
            int si = savedInstanceState.getInt(STATE_EP_INDEX, epIndex);
            if (si >= 0 && si < epUrls.size()) epIndex = si;
            long sp = savedInstanceState.getLong(STATE_RESUME_POS, 0L);
            if (sp > 0) resumePos = sp;
            ended = savedInstanceState.getBoolean(STATE_ENDED, false);
        }
        if (epIndex < 0 || epIndex >= epUrls.size()) epIndex = 0;
        while (epNames.size() < epUrls.size()) epNames.add("第" + (epNames.size() + 1) + "集");
        compact = Ui.isCompact(this);
        pal = PlayerPalette.resolve(this);
        setContentView(buildUi());
        if (rootView != null) rootView.requestApplyInsets();
        updateStaticInfo();
        if (epUrls.isEmpty()) {
            showError("没有可播放的剧集", "该影片没有返回可用播放地址", "按 返回 退出");
        } else {
            showLoading("正在准备播放…");
        }
        updateClock();
        if (releaseOrientationAfterRotate) {
            releaseOrientationAfterRotate = false;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        if (hideBarsAfterRotate) {
            hideBarsAfterRotate = false;
            if (compact && isLandscape() && state != ST_ERROR && state != ST_ENDED) {
                setBarsVisible(false);
                cancelHide();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pal != null && PlayerPalette.resolve(this) != pal) {
            recreate();
            return;
        }
        handler.removeCallbacks(clockRunnable);
        handler.post(clockRunnable);
        if (epUrls.isEmpty()) return;
        if (player == null) {
            createPlayer(softwareForced);
            startEpisode(epIndex, false);
            return;
        }
        // 锁屏 / 切后台回来：播放器与缓冲都还在，直接续播，不再重新解析地址 / 重新加载
        suspended = false;
        if (state == ST_ENDED) return;
        if (state == ST_ERROR) {
            if (resumePlayOnUnlock) {
                // 后台期间出错：自动按原进度重试当前集
                startEpisode(epIndex, false);
                showInfo(true);
            }
            return;
        }
        if (!resumePlayOnUnlock || pausedByUser) return;
        try {
            player.setPlayWhenReady(true);
        } catch (Throwable ignored) {}
        if (state == ST_LOADING || !firstFrameSeen) {
            // 后台期间仍在缓冲 / 尚未出画面：重新计时看门狗，不重启加载
            loadStartTime = System.currentTimeMillis();
            handler.removeCallbacks(watchdog);
            scheduleWatchdog(attemptToken);
        }
        Log.w(TAG, "vod resumed from suspend: state=" + state + " exo=" + player.getPlaybackState()
                + " pos=" + player.getCurrentPosition() + " buf=" + player.getBufferedPosition());
    }

    @Override
    protected void onPause() {
        abortScrub();
        handler.removeCallbacksAndMessages(null);
        if (phoneGestures != null) phoneGestures.dismiss();
        if (epPanelVisible) {
            epPanelVisible = false;
            if (episodePanel != null) episodePanel.setVisibility(View.GONE);
        }
        if (player != null) {
            try {
                if (!ended && state != ST_ERROR) {
                    long p = player.getCurrentPosition();
                    if (p > 1000) resumePos = p;
                }
            } catch (Throwable ignored) {}
            // 只停住输出并保留播放器 / 已缓冲数据（锁屏、切后台、返回桌面都不再释放）
            try {
                resumePlayOnUnlock = !pausedByUser && state != ST_ERROR && state != ST_ENDED
                        && player.getPlayWhenReady();
                suspended = true;
                player.setPlayWhenReady(false);
                handler.removeCallbacks(watchdog);
            } catch (Throwable t) {
                Log.w(TAG, "vod suspend failed", t);
            }
        }
        saveHistory();
        super.onPause();
    }

    /** Persists the current episode + the full episode list for the 继续观看 row. */
    private void saveHistory() {
        if (epUrls.isEmpty() || title == null || title.isEmpty()) return;
        try {
            VodRepository.HistoryEntry e = new VodRepository.HistoryEntry();
            e.vodId = safe(vodId);
            e.name = title;
            e.pic = safe(picUrl);
            e.sourceKey = safe(sourceKey);
            e.sourceName = safe(sourceName);
            e.fromName = safe(fromName);
            e.epIndex = Math.max(0, Math.min(epIndex, epUrls.size() - 1));
            e.epName = e.epIndex < epNames.size() ? safe(epNames.get(e.epIndex)) : "";
            e.epNames = new ArrayList<>(epNames);
            e.epUrls = new ArrayList<>(epUrls);
            e.time = System.currentTimeMillis();
            VodRepository.get(this).recordHistory(e);
            Log.w(TAG, "vod history saved " + title + " ep=" + (e.epIndex + 1) + "/" + epUrls.size()
                    + " src=" + e.sourceKey + " vodId=" + e.vodId);
        } catch (Throwable t) {
            Log.w(TAG, "vod history save failed", t);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // 旋转重建（不锁定方向）时恢复当前集与播放进度
        outState.putInt(STATE_EP_INDEX, epIndex);
        outState.putLong(STATE_RESUME_POS, ended ? 0L : resumePos);
        outState.putBoolean(STATE_ENDED, ended);
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        super.onDestroy();
    }

    /**
     * 竖屏 ↔ 横屏 / 全屏切换：清单声明了 configChanges，Activity 不再重建，播放器与缓冲保持不动，
     * 这里只就地刷新依赖方向的控件（全屏按钮文案、选集面板高度与列数、安全区）。
     */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pal != null && PlayerPalette.resolve(this) != pal) {
            // 跟随系统切换深 / 浅色：重建播放器界面整体换肤，保留当前集与播放进度
            recreate();
            return;
        }
        boolean land = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (fullscreenBtn != null) fullscreenBtn.setText(land ? "退出全屏" : "全屏");
        if (panelCard != null && panelCard.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelCard.getLayoutParams();
            int cardH = compact ? (land ? Ui.dp(this, 220) : Ui.dp(this, 380)) : Ui.dp(this, 470);
            if (lp.height != cardH) {
                lp.height = cardH;
                panelCard.setLayoutParams(lp);
            }
        }
        int newSpan = compact ? (land ? 6 : 4) : 7;
        if (newSpan != panelSpan) {
            panelSpan = newSpan;
            if (panelLm != null) panelLm.setSpanCount(panelSpan);
            if (panelGrid != null) {
                panelGrid.post(new Runnable() {
                    @Override
                    public void run() {
                        if (panelAdapter != null) panelAdapter.notifyDataSetChanged();
                    }
                });
            }
        }
        if (rootView != null) rootView.requestApplyInsets();
        if (hideBarsAfterRotate) {
            // 竖屏点「全屏」切到横屏：隐藏控制条，画面直接铺满（与旧重建流程行为一致）
            hideBarsAfterRotate = false;
            if (compact && land && state != ST_ERROR && state != ST_ENDED) {
                setBarsVisible(false);
                cancelHide();
            }
        }
        if (releaseOrientationAfterRotate) {
            // 横屏点「退出全屏」回到竖屏后恢复自由旋转
            releaseOrientationAfterRotate = false;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ================================================================ UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(pal.backdrop);
        root.setClickable(true);
        // 刘海 / 挖孔 / 手势条：视频与渐变背景铺满整屏，控制条与选集面板按安全区缩进
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int l, t, r, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = i.left; t = i.top; r = i.right; b = i.bottom;
                } else {
                    l = insets.getSystemWindowInsetLeft();
                    t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight();
                    b = insets.getSystemWindowInsetBottom();
                    if (Build.VERSION.SDK_INT >= 28) {
                        DisplayCutout dc = insets.getDisplayCutout();
                        if (dc != null) {
                            l = Math.max(l, dc.getSafeInsetLeft());
                            t = Math.max(t, dc.getSafeInsetTop());
                            r = Math.max(r, dc.getSafeInsetRight());
                            b = Math.max(b, dc.getSafeInsetBottom());
                        }
                    }
                }
                applySafeInsets(l, t, r, b);
                return insets;
            }
        });

        // touch: tap toggles the bars (retries on error), double tap pauses, swipe left / right switches episode
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (!epPanelVisible) onOkPressed();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (!epPanelVisible) {
                    togglePause();
                    showInfo(true);
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (epPanelVisible || e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Ui.dp(VodPlayerActivity.this, 60) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    stepEpisode(dx < 0 ? 1 : -1);
                    return true;
                }
                return false;
            }
        });
        // 手机横屏全屏手势：左半屏上下=亮度、右半屏上下=音量、水平=快进/快退（电视端 / 竖屏由 helper 自动停用）
        phoneGestures = new PhoneGestureHelper(this, root, true, new PhoneGestureHelper.Callbacks() {
            @Override
            public boolean gesturesEnabled() {
                return player != null && !epPanelVisible && state != ST_ERROR && state != ST_ENDED;
            }

            @Override
            public boolean allowSeek() {
                return player != null && state != ST_ERROR && state != ST_ENDED;
            }

            @Override
            public long currentPositionMs() {
                try {
                    return player == null ? 0L : player.getCurrentPosition();
                } catch (Throwable t) {
                    return 0L;
                }
            }

            @Override
            public long durationMs() {
                try {
                    return player == null ? 0L : player.getDuration();
                } catch (Throwable t) {
                    return 0L;
                }
            }

            @Override
            public void onSeekCommit(long targetMs, int deltaMs) {
                applyPhoneSeek(targetMs, deltaMs);
            }

            @Override
            public boolean canTurbo() {
                return player != null && !pausedByUser && !scrubbing
                        && state != ST_ERROR && state != ST_ENDED && state != ST_PAUSED;
            }

            @Override
            public boolean enterTurbo() {
                if (!canTurbo()) return false;
                turboActive = true;
                try {
                    player.setPlaybackSpeed(TURBO_SPEED);
                } catch (Throwable t) {
                    turboActive = false;
                    Log.w(TAG, "vod hold 3x enter failed", t);
                    return false;
                }
                updateSpeedLabel();
                Log.w(TAG, "vod hold 3x enter base=" + speedLabel(playbackSpeed));
                return true;
            }

            @Override
            public void exitTurbo() {
                if (!turboActive) return;
                turboActive = false;
                if (player != null) {
                    try {
                        player.setPlaybackSpeed(playbackSpeed);
                    } catch (Throwable t) {
                        Log.w(TAG, "vod hold 3x restore failed", t);
                    }
                }
                updateSpeedLabel();
                Log.w(TAG, "vod hold 3x exit restore=" + speedLabel(playbackSpeed));
            }
        });
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (phoneGestures != null && phoneGestures.onTouchEvent(event)) return true;
                gestures.onTouchEvent(event);
                return true;
            }
        });

        playerView = new PlayerView(this);
        playerView.setFocusable(false);
        playerView.setClickable(false);
        playerView.setUseController(false);
        playerView.setShutterBackgroundColor(pal.backdrop);
        playerView.setResizeMode(prefs.resizeMode());
        root.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- top bar
        int side = Ui.dp(this, compact ? 14 : 34);
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBaseL = side; topBaseT = Ui.dp(this, compact ? 10 : 16); topBaseR = side; topBaseB = Ui.dp(this, compact ? 10 : 18);
        topBar.setPadding(topBaseL, topBaseT, topBaseR, topBaseB);
        topBar.setBackground(pal.topBarBg());
        root.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        if (compact) {
            TextView vodBack = pal.touchButton(this, "‹ 返回");
            LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vblp.rightMargin = Ui.dp(this, 10);
            vodBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (epPanelVisible) hideEpisodesPanel();
                    else finish();
                }
            });
            topBar.addView(vodBack, vblp);
        }

        LinearLayout topCol = new LinearLayout(this);
        topCol.setOrientation(LinearLayout.VERTICAL);
        topBar.addView(topCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topTitle = Ui.tv(this, "", compact ? 15f : 19f, pal.text, 600);
        topTitle.setSingleLine(true);
        topTitle.setEllipsize(TextUtils.TruncateAt.END);
        topCol.addView(topTitle);
        topStatus = Ui.tv(this, "", compact ? 11f : 12.5f, pal.soft, 400);
        topStatus.setSingleLine(true);
        topStatus.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tslp.topMargin = Ui.dp(this, 5);
        topCol.addView(topStatus, tslp);

        topProgressText = Ui.tv(this, "", 13f, pal.soft, 500);
        LinearLayout.LayoutParams tplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tplp.rightMargin = Ui.dp(this, 18);
        topBar.addView(topProgressText, tplp);

        if (compact) {
            // 手机：右上角改为 全屏 / 退出全屏 按钮（不显示时间）
            topClock = Ui.tv(this, "00:00", 15f, pal.text, 500);
            topClock.setVisibility(View.GONE);
            fullscreenBtn = pal.touchButton(this, isLandscape() ? "退出全屏" : "全屏");
            fullscreenBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleFullscreen(); }
            });
            topBar.addView(fullscreenBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            topClock = Ui.tv(this, "00:00", 15f, pal.text, 500);
            topBar.addView(topClock);
        }

        // ---- bottom bar
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBaseL = side; bottomBaseR = side;
        bottomBaseT = Ui.dp(this, compact ? 10 : 18); bottomBaseB = Ui.dp(this, compact ? 10 : 18);
        bottomBar.setPadding(bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB);
        bottomBar.setBackground(pal.bottomBarBg());
        root.addView(bottomBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        LinearLayout progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        if (compact) progressRow.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        bottomBar.addView(progressRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        SeekBar seek = new SeekBar(this);
        progressBar = seek;
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        progressBar.setSecondaryProgress(0);
        seek.setProgressTintList(ColorStateList.valueOf(pal.accent));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(pal.progressBg));
        // 缓冲进度与播放进度共用同一条进度条：已缓冲部分用半透明主题蓝显示在已播放进度之后
        seek.setSecondaryProgressTintList(ColorStateList.valueOf(pal.progressBuffer));
        seek.setThumbTintList(ColorStateList.valueOf(pal.accent));
        progressBar.setFocusable(false);
        // 左右留出滑块半径：否则进度为 0（或满）时圆形滑块会被 SeekBar 自身裁掉一半
        int thumbPad = Ui.dp(this, 12);
        progressBar.setPadding(thumbPad, 0, thumbPad, 0);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(0, Ui.dp(this, compact ? 28 : 24), 1f);
        progressRow.addView(progressBar, pblp);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser || player == null) return;
                long dur = 0;
                try {
                    dur = player.getDuration();
                } catch (Throwable ignored) {}
                if (dur <= 0) return;
                long target = dur * progress / 1000L;
                timeCur.setText(fmt(target));
                timeDur.setText(fmt(dur));
                topProgressText.setText(fmt(target) + " / " + fmt(dur));
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                seeking = true;
                cancelHide();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                if (player != null) {
                    long dur = 0;
                    try {
                        dur = player.getDuration();
                    } catch (Throwable ignored) {}
                    if (dur > 0) {
                        try {
                            player.seekTo(dur * sb.getProgress() / 1000L);
                        } catch (Throwable ignored) {}
                    }
                }
                showInfo(true);
            }
        });

        timeCur = Ui.tv(this, "00:00", 12.5f, pal.soft, 500);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tclp.leftMargin = Ui.dp(this, 14);
        progressRow.addView(timeCur, tclp);

        timeDur = Ui.tv(this, "00:00", 12.5f, pal.muted, 400);
        LinearLayout.LayoutParams tdlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdlp.leftMargin = Ui.dp(this, 8);
        progressRow.addView(timeDur, tdlp);

        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams irlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irlp.topMargin = Ui.dp(this, 12);
        bottomBar.addView(infoRow, irlp);

        bottomEp = Ui.tv(this, "", 15f, pal.text, 500);
        infoRow.addView(bottomEp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 倍速：显示当前档位，点击 / 电视长按菜单键打开选择框；播放中切换立即生效，默认 1.0x
        speedBtn = new TextView(this);
        speedBtn.setText("倍速 " + speedLabel(playbackSpeed));
        speedBtn.setTextColor(pal.pillText);
        speedBtn.setTypeface(Ui.font(this, 600));
        Ui.textSize(speedBtn, 13.5f);
        speedBtn.setIncludeFontPadding(false);
        speedBtn.setSingleLine(true);
        speedBtn.setGravity(Gravity.CENTER);
        speedBtn.setBackground(pal.pillBg(this));
        speedBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        speedBtn.setFocusable(false);
        speedBtn.setClickable(true);
        speedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSpeedDialog(); }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = Ui.dp(this, 8);
        infoRow.addView(speedBtn, slp);

        // 清晰度：显示当前实际清晰度（如「清晰度 1080P」），点击 / 菜单键打开选择框（多档时默认最高档）
        qualityBtn = new TextView(this);
        qualityBtn.setText("清晰度 自动");
        qualityBtn.setTextColor(pal.pillText);
        qualityBtn.setTypeface(Ui.font(this, 600));
        Ui.textSize(qualityBtn, 13.5f);
        qualityBtn.setIncludeFontPadding(false);
        qualityBtn.setSingleLine(true);
        qualityBtn.setGravity(Gravity.CENTER);
        qualityBtn.setBackground(pal.pillBg(this));
        qualityBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        qualityBtn.setFocusable(false);
        qualityBtn.setClickable(true);
        qualityBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQualityDialog(); }
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlp.rightMargin = Ui.dp(this, compact ? 0 : 12);
        infoRow.addView(qualityBtn, qlp);

        bottomHints = Ui.tv(this, "← → 上/下一集  ·  长按 ← → 快退/快进  ·  ↓ 倍速/清晰度  ·  ↑ / 菜单键 选集  ·  OK 播放/暂停  ·  返回 退出", 12.5f, pal.muted, 400);
        if (compact) bottomHints.setVisibility(View.GONE);
        infoRow.addView(bottomHints);

        if (compact) {
            LinearLayout touchRow = new LinearLayout(this);
            touchRow.setOrientation(LinearLayout.HORIZONTAL);
            touchRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trlp.topMargin = Ui.dp(this, 10);
            bottomBar.addView(touchRow, trlp);

            TextView prevEp = pal.touchButton(this, "‹ 上一集");
            prevEp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepEpisode(-1); }
            });
            touchRow.addView(prevEp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            pauseBtn = pal.touchButton(this, "暂停");
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            plp.leftMargin = Ui.dp(this, 8);
            pauseBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { togglePause(); }
            });
            touchRow.addView(pauseBtn, plp);

            TextView nextEp = pal.touchButton(this, "下一集 ›");
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = Ui.dp(this, 8);
            nextEp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepEpisode(1); }
            });
            touchRow.addView(nextEp, nlp);

            TextView epBtn = pal.touchButton(this, "选集");
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            elp.leftMargin = Ui.dp(this, 8);
            epBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showEpisodesPanel(); }
            });
            touchRow.addView(epBtn, elp);
        }

        // ---- loading / paused overlay
        loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.VERTICAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setBackgroundColor(pal.loadingOverlay);
        // 不拦截触摸，并放到 topBar / bottomBar 下层：暂停或缓冲遮挡层不会挡住「继续播放」「选集」等按钮
        loadingBox.setClickable(false);
        root.addView(loadingBox, 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loadingSpinner = new ProgressBar(this);
        loadingSpinner.setIndeterminate(true);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(pal.accent));
        loadingBox.addView(loadingSpinner, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));

        loadingText = Ui.tv(this, "正在加载…", 14.5f, pal.overlayTitle, 500);
        loadingText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltlp.topMargin = Ui.dp(this, 14);
        loadingBox.addView(loadingText, ltlp);

        // ---- error / ended overlay
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        errorBox.setPadding(Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40), Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40));
        errorBox.setBackgroundColor(pal.errorOverlay);
        errorBox.setVisibility(View.GONE);
        root.addView(errorBox, 2, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorTitle = Ui.tv(this, "无法播放该集", 24f, pal.overlayTitle, 700);
        errorTitle.setGravity(Gravity.CENTER);
        errorBox.addView(errorTitle);

        errorDetail = Ui.multiTv(this, "", 14f, pal.overlayDetail, 400);
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setMaxWidth(Ui.dp(this, compact ? 300 : 780));
        errorDetail.setLineSpacing(Ui.dp(this, 4), 1f);
        LinearLayout.LayoutParams edlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        edlp.topMargin = Ui.dp(this, 12);
        errorBox.addView(errorDetail, edlp);

        errorHint = Ui.tv(this, "按 OK 重试 · ← → 切换选集 · ↓ 打开选集 · 返回 退出", 13.5f, pal.overlayHint, 500);
        errorHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ehlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ehlp.topMargin = Ui.dp(this, 18);
        errorBox.addView(errorHint, ehlp);

        // ---- episode picker panel (top-most)
        episodePanel = new FrameLayout(this);
        episodePanel.setBackgroundColor(pal.panelScrim);
        episodePanel.setClickable(true);
        episodePanel.setVisibility(View.GONE);
        episodePanel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideEpisodesPanel();
            }
        });
        root.addView(episodePanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout card = new LinearLayout(this);
        panelCard = card;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(pal.panelCard, compact ? 16 : 22, pal.panelStroke, 1.2f, this));
        card.setPadding(Ui.dp(this, compact ? 12 : 24), Ui.dp(this, compact ? 12 : 18),
                Ui.dp(this, compact ? 12 : 24), Ui.dp(this, compact ? 10 : 16));
        boolean land = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int cardH = compact ? (land ? Ui.dp(this, 220) : Ui.dp(this, 380)) : Ui.dp(this, 470);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, cardH, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        panelBaseL = Ui.dp(this, compact ? 10 : 36);
        panelBaseR = Ui.dp(this, compact ? 10 : 36);
        panelBaseB = Ui.dp(this, compact ? 10 : 22);
        clp.leftMargin = panelBaseL;
        clp.rightMargin = panelBaseR;
        clp.bottomMargin = panelBaseB;
        episodePanel.addView(card, clp);

        LinearLayout pHead = new LinearLayout(this);
        pHead.setOrientation(LinearLayout.HORIZONTAL);
        pHead.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(pHead, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        panelTitle = Ui.tv(this, "选集", 19f, pal.text, 700);
        pHead.addView(panelTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        panelCount = Ui.tv(this, "", 12.5f, pal.panelCountText, 500);
        panelCount.setBackground(Ui.round(pal.panelCountBg, 16, this));
        panelCount.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        pHead.addView(panelCount);

        panelSpan = compact ? (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 6 : 4) : 7;
        panelGrid = new RecyclerView(this);
        panelLm = new GridLayoutManager(this, panelSpan);
        panelGrid.setLayoutManager(panelLm);
        panelGrid.setItemAnimator(null);
        panelGrid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        panelGrid.setClipToPadding(false);
        panelGrid.setPadding(0, Ui.dp(this, 12), 0, 0);
        panelAdapter = new EpisodePanelAdapter();
        panelGrid.setAdapter(panelAdapter);
        LinearLayout.LayoutParams pglp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pglp.topMargin = Ui.dp(this, 2);
        card.addView(panelGrid, pglp);

        makeNonFocusable(topBar);
        makeNonFocusable(bottomBar);
        if (!compact) {
            // 电视端：↓ 把焦点移到底栏「倍速 / 清晰度」按钮，聚焦时高亮描边、OK 打开选择框。
            // 仅做样式，不提前打开焦点路径：否则进入播放时窗口会把焦点自动落到「倍速」上。
            pal.styleTvBarButton(speedBtn);
            pal.styleTvBarButton(qualityBtn);
        }
        return root;
    }

    /** 电视端底栏按钮（倍速 / 清晰度）是否持有焦点。 */
    private boolean isBarFocused() {
        return !compact && ((speedBtn != null && speedBtn.hasFocus()) || (qualityBtn != null && qualityBtn.hasFocus()));
    }

    /**
     * makeNonFocusable 会把 topBar / bottomBar 设为 FOCUS_BLOCK_DESCENDANTS；沿祖先链恢复
     * AFTER_DESCENDANTS，让遥控器焦点能落到「倍速 / 清晰度」按钮上。
     */
    private void allowFocusPath(View target) {
        if (target == null) return;
        android.view.ViewParent p = target.getParent();
        while (p instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) p;
            g.setFocusable(false);
            g.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            p = g.getParent();
        }
    }

    private void focusBarButton(TextView b) {
        if (b != null) b.requestFocus();
    }

    /** 电视端 ↓：展开控制条并把焦点移到「倍速」按钮（再按 → 到清晰度）。 */
    private void focusTvBar() {
        if (speedBtn == null) return;
        showInfo(false);
        cancelHide();
        // 只有按下 ↓ 时才打开底栏焦点路径，进入播放时不预先落焦点
        allowFocusPath(speedBtn);
        speedBtn.requestFocus();
    }

    private void clearTvFocus() {
        // 先屏蔽底栏焦点可达性且不再恢复：clearFocus() 后焦点不会自动重新分配给「倍速」，
        // 退出底栏 / 关闭选集面板后要保持无焦点状态，下次需再按 ↓ 才进入底栏。
        if (bottomBar != null) {
            bottomBar.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
        View f = getCurrentFocus();
        if (f != null) f.clearFocus();
    }

    /** Offsets the control bars / episode sheet by the system-bar + cutout safe insets. */
    private void applySafeInsets(int l, int t, int r, int b) {
        safeL = Math.max(0, l);
        safeT = Math.max(0, t);
        safeR = Math.max(0, r);
        safeB = Math.max(0, b);
        if (topBar != null) {
            topBar.setPadding(topBaseL + safeL, topBaseT + safeT, topBaseR + safeR, topBaseB);
        }
        if (bottomBar != null) {
            bottomBar.setPadding(bottomBaseL + safeL, bottomBaseT, bottomBaseR + safeR, bottomBaseB + safeB);
        }
        if (panelCard != null && panelCard.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelCard.getLayoutParams();
            lp.leftMargin = panelBaseL + safeL;
            lp.rightMargin = panelBaseR + safeR;
            lp.bottomMargin = panelBaseB + safeB;
            panelCard.setLayoutParams(lp);
        }
    }

    private void makeNonFocusable(View v) {
        v.setFocusable(false);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            g.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            for (int i = 0; i < g.getChildCount(); i++) makeNonFocusable(g.getChildAt(i));
        }
    }

    // ================================================================ info / overlays

    private String epName(int i) {
        if (i < 0 || i >= epNames.size()) return "";
        return epNames.get(i);
    }

    private void updateStaticInfo() {
        // 左上角：视频名称后面紧跟当前播放的集数（如「庆余年 · 第 3 集」）
        String name = title.isEmpty() ? "影视点播" : title;
        boolean hasEp = epIndex >= 0 && epIndex < epUrls.size();
        topTitle.setText(hasEp ? name + " · 第 " + (epIndex + 1) + " 集" : name);
        if (hasEp) {
            bottomEp.setText("第 " + (epIndex + 1) + "/" + epUrls.size() + " 集  ·  " + epName(epIndex));
        } else {
            bottomEp.setText("");
        }
        updateTopStatus();
        if (panelAdapter != null) panelAdapter.notifyDataSetChanged();
    }

    private void updateTopStatus() {
        if (epIndex < 0 || epIndex >= epUrls.size()) {
            topStatus.setText("没有可播放的剧集");
            return;
        }
        String url = epUrls.get(epIndex);
        String kind = isLocalUrl(url) ? "本地播放" : (VodItem.isDirectUrl(url) ? "直连播放" : "网页解析");
        topStatus.setText((title.isEmpty() ? "" : title + "  ·  ") + "第 " + (epIndex + 1) + "/" + epUrls.size() + " 集"
                + (fromName.isEmpty() ? "" : "  ·  " + fromName) + "  ·  " + kind);
        if (panelCount != null) panelCount.setText("第 " + (epIndex + 1) + " / " + epUrls.size() + " 集");
        if (panelTitle != null) panelTitle.setText("选集 · " + (title.isEmpty() ? "影视点播" : title));
    }

    private void showLoading(String text) {
        errorBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);
        loadingBaseText = text == null || text.isEmpty() ? "正在加载…" : text;
        renderLoadingText();
    }

    /** Loading / buffering text with live download speed, refreshed from the 500ms clock tick. */
    private void renderLoadingText() {
        if (loadingText == null) return;
        String base = loadingBaseText == null || loadingBaseText.isEmpty() ? "正在加载…" : loadingBaseText;
        if (state == ST_LOADING && !pausedByUser && speedMeter != null) {
            loadingText.setText(base + "\n缓冲速度 " + speedMeter.speedText());
        } else {
            loadingText.setText(base);
        }
    }

    private void showPaused() {
        errorBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        loadingText.setText(compact ? "已暂停  ·  点击「继续播放」或双击屏幕继续" : "已暂停  ·  按 OK 继续播放");
        updatePauseButton();
    }

    private void hideLoading() {
        loadingBox.setVisibility(View.GONE);
        updatePauseButton();
    }

    /** 竖屏/横屏切换：竖屏点「全屏」锁定横屏并隐藏控制条，横屏点「退出全屏」回竖屏后恢复自由旋转。 */
    private boolean isLandscape() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private void toggleFullscreen() {
        if (!compact) return;
        cancelHide();
        if (isLandscape()) {
            hideBarsAfterRotate = false;
            releaseOrientationAfterRotate = true;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            releaseOrientationAfterRotate = false;
            hideBarsAfterRotate = true;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    private void updatePauseButton() {
        if (pauseBtn == null) return;
        boolean paused = pausedByUser || state == ST_PAUSED;
        pauseBtn.setText(paused ? "继续播放" : "暂停");
    }

    private void showError(String t, String detail, String hint) {
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        abortScrub();
        state = ST_ERROR;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(hideRunnable);
        loadingBox.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorTitle.setText(t);
        errorDetail.setText(detail == null ? "" : detail);
        errorHint.setText(compact ? "点按屏幕重试 · 左右滑动切换选集 · 底部「选集」按钮" : hint);
        updatePauseButton();
        setBarsVisible(true);
        cancelHide();
    }

    private void showEndedUi() {
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        abortScrub();
        state = ST_ENDED;
        ended = true;
        handler.removeCallbacks(watchdog);
        loadingBox.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorTitle.setText("播放完毕");
        errorDetail.setText(epUrls.size() > 1 ? "已经是最后一集（共 " + epUrls.size() + " 集）" : "本片已播放完毕");
        errorHint.setText(compact ? "点按屏幕重播本集 · 左右滑动切换选集 · 底部「选集」按钮" : "按 OK 重播本集 · ← → 切换选集 · 菜单键 选集 · 返回 退出");
        updatePauseButton();
        setBarsVisible(true);
        cancelHide();
    }

    private void setBarsVisible(boolean visible) {
        infoVisible = visible;
        topBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        bottomBar.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void showInfo(boolean autoHide) {
        setBarsVisible(true);
        cancelHide();
        if (autoHide) handler.postDelayed(hideRunnable, 4500L);
    }

    private void cancelHide() {
        handler.removeCallbacks(hideRunnable);
    }

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            if (state == ST_PLAYING && !epPanelVisible && !scrubbing && !isBarFocused()) setBarsVisible(false);
        }
    };

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateClock();
            updateProgressUi();
            refreshQuality();
            guardVideoStall();
            if (state == ST_LOADING && loadingBox.getVisibility() == View.VISIBLE) renderLoadingText();
            if (state == ST_PAUSED && player != null) {
                // 暂停时加载器不停：继续把缓冲拉到 maxBuffer（退出播放 onPause 释放播放器后立即停止）
                long now = SystemClock.uptimeMillis();
                if (now - pausedLogAt >= 2000L) {
                    pausedLogAt = now;
                    try {
                        long bp = player.getBufferedPosition();
                        long pos = player.getCurrentPosition();
                        if (bp != pausedBufLast) {
                            pausedBufLast = bp;
                            Log.w(TAG, "vod paused-buffer pos=" + pos + " buffered=" + bp + " dur=" + player.getDuration());
                        }
                    } catch (Throwable ignored) {}
                }
            }
            handler.postDelayed(this, 500L);
        }
    };

    private void updateClock() {
        topClock.setText(Ui.clock(System.currentTimeMillis()));
    }

    private void updateProgressUi() {
        if (player == null || seeking) return;
        if (scrubbing) {
            renderScrubUi();
            return;
        }
        long pos = 0;
        long dur = 0;
        try {
            pos = Math.max(0, player.getCurrentPosition());
            dur = player.getDuration();
        } catch (Throwable ignored) {}
        if (dur > 0) {
            int prog = (int) Math.max(0, Math.min(1000, pos * 1000L / dur));
            progressBar.setProgress(prog);
            long buf = pos;
            try {
                buf = Math.max(pos, player.getBufferedPosition());
            } catch (Throwable ignored) {}
            if (buf > dur) buf = dur;
            int sec = (int) Math.max(prog, Math.min(1000, buf * 1000L / dur));
            progressBar.setSecondaryProgress(sec);
            timeCur.setText(fmt(pos));
            timeDur.setText(fmt(dur));
            topProgressText.setText(fmt(pos) + " / " + fmt(dur));
        } else {
            progressBar.setProgress(0);
            progressBar.setSecondaryProgress(0);
            timeCur.setText("00:00");
            timeDur.setText("--:--");
            topProgressText.setText("");
        }
    }

    private static String fmt(long ms) {
        if (ms < 0) return "--:--";
        long total = ms / 1000L;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%02d:%02d", m, s);
    }

    private void toast(String msg) {
        Ui.toast(getApplicationContext(), msg);
    }

    // ================================================================ player plumbing

    private void createPlayer(boolean forceSoftware) {
        releasePlayer();
        softwareForced = prefs.isSoftwareDecoder() || forceSoftware;
        speedMeter = new SpeedMeter(this);
        player = PlayerFactory.create(this, prefs, forceSoftware, speedMeter);
        player.setVideoFrameMetadataListener(videoFrameListener);
        lastVideoFrameUptime = SystemClock.uptimeMillis();
        playerView.setResizeMode(prefs.resizeMode());
        player.addListener(playerListener);
        player.addAnalyticsListener(analyticsListener);
        playerView.setPlayer(player);
        try {
            player.setPlaybackSpeed(turboActive ? TURBO_SPEED : playbackSpeed);
        } catch (Throwable ignored) {}
        Log.w(TAG, "vod player created software=" + softwareForced + " speed=" + speedLabel(turboActive ? TURBO_SPEED : playbackSpeed));
    }

    private void releasePlayer() {
        handler.removeCallbacks(watchdog);
        if (player != null) {
            try {
                player.removeListener(playerListener);
                player.removeAnalyticsListener(analyticsListener);
                playerView.setPlayer(null);
                player.release();
            } catch (Throwable t) {
                Log.w(TAG, "vod player release error", t);
            }
            player = null;
        }
        speedMeter = null;
    }

    /** 已下载到本机的离线文件（file:// / content:// / 绝对路径），无需联网也无需解析。 */
    static boolean isLocalUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        String lower = u.toLowerCase(Locale.ROOT);
        return lower.startsWith("file://") || lower.startsWith("content://") || lower.startsWith("/");
    }

    private MediaSource buildSource(String url) {
        if (isLocalUrl(url)) {
            Uri uri = Uri.parse(url);
            String scheme = uri.getScheme();
            if (scheme == null || "file".equalsIgnoreCase(scheme)) {
                // 统一走 Uri.fromFile：路径里含空格 / 中文时也能被 FileDataSource 正确打开
                String path = scheme == null ? url : uri.getPath();
                if (path != null && !path.isEmpty()) {
                    File localFile = new File(path);
                    List<VodDownloadManager.Part> parts = VodDownloadManager.partsOf(path);
                    if (parts.size() > 1) {
                        // 下载时按 #EXT-X-DISCONTINUITY 拆分的多个时间段：合并为一条连续时间轴（时长 = 各段之和），
                        // 跨度拖动 / 播放到时间段边界都能正确衔接，不会因时间戳跳变出错
                        DefaultDataSource.Factory ds = new DefaultDataSource.Factory(this);
                        ConcatenatingMediaSource2.Builder b = new ConcatenatingMediaSource2.Builder()
                                .setMediaSourceFactory(new ProgressiveMediaSource.Factory(ds))
                                .setMediaItem(MediaItem.fromUri(Uri.fromFile(localFile)));
                        long total = 0;
                        for (VodDownloadManager.Part p : parts) {
                            b.add(MediaItem.fromUri(Uri.fromFile(p.file)), p.durationMs);
                            total += p.durationMs;
                        }
                        Log.w(TAG, "vod local parts=" + parts.size() + " totalMs=" + total + " file=" + localFile.getName());
                        return b.build();
                    }
                    uri = Uri.fromFile(localFile);
                }
            }
            return new ProgressiveMediaSource.Factory(new DefaultDataSource.Factory(this))
                    .createMediaSource(MediaItem.fromUri(uri));
        }
        DefaultHttpDataSource.Factory http = PlayerFactory.httpFactory();
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8")) {
            // chunkless preparation：只用主播放列表里的 CODECS / RESOLUTION 信息就能起播，无需等首个 TS 分片，降低换集 / 起播等待
            return new HlsMediaSource.Factory(http).setAllowChunklessPreparation(true)
                    .createMediaSource(MediaItem.fromUri(url));
        }
        return new ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(url));
    }

    // ================================================================ playback control

    /** Starts the given episode. resetPos=true starts from 0, false resumes at saved resumePos. */
    private void startEpisode(int idx, boolean resetPos) {
        if (epUrls.isEmpty() || player == null) return;
        if (idx < 0 || idx >= epUrls.size()) return;
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        abortScrub();
        epIndex = idx;
        if (resetPos) resumePos = 0;
        saveHistory();
        ended = false;
        pausedByUser = false;
        updatePauseButton();
        resetQuality();
        if (progressBar != null) progressBar.setSecondaryProgress(0);
        firstFrameSeen = false;
        stallRecoveries = 0;
        lastStallRecoverAt = 0L;
        resolvedUrl = null;
        errorBox.setVisibility(View.GONE);
        updateStaticInfo();
        updateProgressUi();
        final String raw = epUrls.get(epIndex);
        if (isLocalUrl(raw) || VodItem.isDirectUrl(raw)) {
            playResolved(raw);
            return;
        }
        // H5 player page: resolve the real stream URL in the background.
        final int token = ++attemptToken;
        handler.removeCallbacks(watchdog);
        state = ST_LOADING;
        showLoading("正在解析播放地址 · 第 " + (epIndex + 1) + " 集…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                final String direct = VodResolver.resolve(raw);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != attemptToken || isFinishing() || isDestroyed() || player == null) return;
                        if (direct == null) {
                            showError("无法解析播放地址", "该线路为网页播放页，未能提取到直连视频地址。\n可点击 返回 换一条线路或选集。",
                                    "按 OK 重试解析 · ← → 切换选集 · ↓ 打开选集 · 返回 退出");
                        } else {
                            playResolved(direct);
                        }
                    }
                });
            }
        });
    }

    private void playResolved(final String url) {
        if (player == null || url == null || url.isEmpty()) return;
        resolvedUrl = url;
        handler.removeCallbacks(watchdog);
        final int token = ++attemptToken;
        firstFrameSeen = false;
        pausedByUser = false;
        ended = false;
        state = ST_LOADING;
        updatePauseButton();
        VideoQuality.clear(player);
        resetQuality();
        errorBox.setVisibility(View.GONE);
        showLoading((resumePos > 0 ? "继续播放 · " : "正在加载 · ") + epName(epIndex) + "…");
        updateTopStatus();
        try {
            MediaSource source = buildSource(url);
            boolean reset = resumePos <= 0;
            player.setMediaSource(source, reset);
            player.prepare();
            if (!reset) player.seekTo(resumePos);
            player.setPlayWhenReady(true);
            Log.w(TAG, "vod start ep=" + (epIndex + 1) + "/" + epUrls.size() + " from=" + fromName
                    + (softwareForced ? " [software]" : " [hardware]") + " pos=" + resumePos + " url=" + url);
        } catch (Throwable t) {
            Log.w(TAG, "vod start failed", t);
            showError("播放失败", t.getClass().getSimpleName() + (t.getMessage() == null ? "" : " · " + t.getMessage()),
                    "按 OK 重试 · ← → 切换选集 · 返回 退出");
            return;
        }
        loadStartTime = System.currentTimeMillis();
        scheduleWatchdog(token);
    }

    private void scheduleWatchdog(final int token) {
        watchdog = new Runnable() {
            @Override
            public void run() {
                watchdog = null;
                if (player == null || token != attemptToken) return;
                if (firstFrameSeen) return;
                long elapsed = System.currentTimeMillis() - loadStartTime;
                int ps = player.getPlaybackState();
                boolean buffered = ps == Player.STATE_BUFFERING && player.getBufferedPosition() > 0;
                boolean ready = ps == Player.STATE_READY;
                Log.w(TAG, "vod watchdog elapsed=" + elapsed + " exoState=" + ps + " playing=" + player.isPlaying()
                        + " buf=" + player.getBufferedPosition() + " firstFrame=" + firstFrameSeen + " sw=" + softwareForced);
                if (!softwareForced && elapsed >= 4500 && (buffered || ready)) {
                    Log.w(TAG, "vod no picture after " + elapsed + "ms with hardware decoder → retry with software decoder");
                    softwareForced = true;
                    createPlayer(true);
                    playResolved(resolvedUrl);
                    return;
                }
                if (elapsed >= 24000) {
                    showError("加载超时", "视频流在 24 秒内没有返回画面。\n可重试、切换选集，或按 返回 换一条线路。",
                            "按 OK 重试 · ← → 切换选集 · ↓ 打开选集 · 返回 退出");
                    return;
                }
                handler.postDelayed(this, 1500L);
            }
        };
        handler.postDelayed(watchdog, 1500L);
    }

    private Runnable watchdog = null;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if (player == null) return;
            if (playbackState == Player.STATE_BUFFERING) {
                if (firstFrameSeen && !pausedByUser && state != ST_ERROR && state != ST_ENDED) {
                    state = ST_LOADING;
                    showLoading("缓冲中…");
                }
            } else if (playbackState == Player.STATE_READY) {
                if (pausedByUser) {
                    state = ST_PAUSED;
                } else if (firstFrameSeen) {
                    state = ST_PLAYING;
                }
                updatePauseButton();
            } else if (playbackState == Player.STATE_ENDED) {
                if (state == ST_ERROR) return;
                // Auto-advance while episodes remain; otherwise show the finished card.
                if (epIndex + 1 < epUrls.size()) {
                    toast("自动播放下一集 · 第 " + (epIndex + 2) + " 集");
                    startEpisode(epIndex + 1, true);
                    showInfo(true);
                } else {
                    showEndedUi();
                }
            }
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            if (player == null) return;
            if (isPlaying) {
                pausedByUser = false;
                // 每次真正开始 / 恢复播放都刷新画面心跳基线，避免暂停、缓冲、后台期间被误判成「画面卡住」
                lastVideoFrameUptime = SystemClock.uptimeMillis();
                if (firstFrameSeen && state != ST_ERROR && state != ST_ENDED) {
                    state = ST_PLAYING;
                    hideLoading();
                }
                updatePauseButton();
            }
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            if (player == null) return;
            String code = error.getErrorCodeName();
            String extra = "";
            if (error.getCause() != null && error.getCause().getMessage() != null) {
                extra = " · " + error.getCause().getMessage();
            }
            Log.w(TAG, "vod onPlayerError " + code + " : " + error.getMessage(), error);
            String msg = code + extra;
            if (msg.length() > 110) msg = msg.substring(0, 110) + "…";
            showError("无法播放该集", msg + "\n可重试、切换选集，或按 返回 换一条线路。",
                    "按 OK 重试 · ← → 切换选集 · ↓ 打开选集 · 返回 退出");
        }
    };

    private final AnalyticsListener analyticsListener = new AnalyticsListener() {
        @Override
        public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
            firstFrameSeen = true;
            handler.removeCallbacks(watchdog);
            if (state != ST_ERROR && state != ST_ENDED && !pausedByUser) {
                state = ST_PLAYING;
                hideLoading();
                scheduleInfoHide();
            }
            Log.w(TAG, "vod first frame rendered (" + (softwareForced ? "software" : "hardware") + ") after "
                    + (System.currentTimeMillis() - loadStartTime) + "ms");
        }

        @Override
        public void onVideoDecoderInitialized(EventTime eventTime, String decoderName, long initializationDurationMs) {
            Log.w(TAG, "vod decoder=" + decoderName + " init=" + initializationDurationMs + "ms");
        }

        @Override
        public void onVideoInputFormatChanged(EventTime eventTime, androidx.media3.common.Format format, @Nullable DecoderReuseEvaluation decoderReuseEvaluation) {
            Log.w(TAG, "vod format " + format.width + "x" + format.height + " " + format.sampleMimeType + " " + format.codecs);
        }

        @Override
        public void onLoadError(EventTime eventTime, androidx.media3.exoplayer.source.LoadEventInfo loadEventInfo,
                                androidx.media3.exoplayer.source.MediaLoadData mediaLoadData, java.io.IOException error, boolean wasCanceled) {
            Log.w(TAG, "vod load error " + loadEventInfo.uri + " : " + error + " canceled=" + wasCanceled);
        }
    };

    private void scheduleInfoHide() {
        cancelHide();
        handler.postDelayed(hideRunnable, 4200L);
    }

    // ================================================================ input

    /** 触屏（手机）点按屏幕：显示 / 隐藏控制条；错误 / 播完时重播本集。 */
    private void onOkPressed() {
        if (state == ST_ERROR || state == ST_ENDED) {
            startEpisode(epIndex, true);
            showInfo(true);
            return;
        }
        if (infoVisible) {
            setBarsVisible(false);
            cancelHide();
        } else {
            showInfo(true);
        }
    }

    /** 电视遥控器 OK：播放中暂停、暂停中继续；出错 / 播完时重试或重播本集。 */
    private void onTvOk() {
        if (state == ST_ERROR || state == ST_ENDED) {
            startEpisode(epIndex, true);
            showInfo(true);
            return;
        }
        togglePause();
    }

    private void togglePause() {
        if (player == null || state == ST_ERROR || state == ST_ENDED) return;
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        // 用显式暂停标记决定 暂停/继续，避免缓冲或播放器状态回调把按钮锁死
        if (pausedByUser || state == ST_PAUSED) {
            pausedByUser = false;
            player.setPlayWhenReady(true);
            if (firstFrameSeen) {
                state = ST_PLAYING;
                hideLoading();
                showInfo(true);
            } else {
                state = ST_LOADING;
                showLoading("正在继续播放 · " + epName(epIndex) + "…");
                loadStartTime = System.currentTimeMillis();
                scheduleWatchdog(attemptToken);
            }
            updatePauseButton();
        } else {
            pausedByUser = true;
            player.setPlayWhenReady(false);
            handler.removeCallbacks(watchdog);
            state = ST_PAUSED;
            showPaused();
            showInfo(false);
        }
    }

    /** 手机横屏水平滑动松手：跳到 HUD 预览的目标位置，保持原来的播放 / 暂停状态不变。 */
    private void applyPhoneSeek(long targetMs, int deltaMs) {
        if (player == null || state == ST_ERROR || state == ST_ENDED) return;
        try {
            long dur = player.getDuration();
            long target = Math.max(0L, dur > 0 ? Math.min(dur, targetMs) : targetMs);
            player.seekTo(target);
            Log.w(TAG, "vod phone seek target=" + target + " delta=" + deltaMs);
            updateProgressUi();
        } catch (Throwable t) {
            Log.w(TAG, "vod phone seek failed", t);
        }
    }

    // ================================================================ 电视遥控器长按快退 / 快进

    /** 是否处于可以快退 / 快进的状态（时长已知，且不在错误 / 播完界面）。 */
    private boolean canScrub() {
        if (player == null || state == ST_ERROR || state == ST_ENDED) return false;
        long dur = 0;
        try {
            dur = player.getDuration();
        } catch (Throwable ignored) {}
        return dur > 0;
    }

    private final Runnable scrubStartRunnable = new Runnable() {
        @Override
        public void run() {
            if (seekPending) beginScrub(pendingDir);
        }
    };

    private final Runnable scrubTick = new Runnable() {
        @Override
        public void run() {
            if (!scrubbing || player == null) return;
            long dur = 0;
            try {
                dur = player.getDuration();
            } catch (Throwable ignored) {}
            if (dur <= 0) {
                finishScrub(false);
                return;
            }
            long held = Math.max(0L, SystemClock.uptimeMillis() - scrubStartWall);
            // 速度随按住时长线性增长：目标位置 = 起点 + ∫v(t)dt（ScrubCurve）
            long delta = (long) ScrubCurve.distanceMs(held);
            scrubTargetMs = Math.max(0L, Math.min(dur, scrubStartPosMs + scrubDir * delta));
            renderScrubUi();
            handler.postDelayed(this, ScrubCurve.TICK_MS);
        }
    };

    /** 长按成立：停住画面，从当前位置开始累计快退 / 快进目标；控制条保持显示。 */
    private void beginScrub(int dir) {
        handler.removeCallbacks(scrubStartRunnable);
        seekPending = false;
        pendingDir = 0;
        if (dir == 0 || !canScrub()) return; // 时长未知 / 错误界面：按住不做事，松开也不会误切集
        long pos = 0, dur = 0;
        try {
            pos = player.getCurrentPosition();
            dur = player.getDuration();
        } catch (Throwable ignored) {}
        scrubbing = true;
        scrubDir = dir;
        scrubStartPosMs = Math.max(0L, Math.min(dur, pos));
        scrubTargetMs = scrubStartPosMs;
        scrubStartWall = SystemClock.uptimeMillis();
        try {
            player.setPlayWhenReady(false); // 按住期间画面停在目标位置，松开后再继续播放
        } catch (Throwable ignored) {}
        handler.removeCallbacks(watchdog); // 按住快退 / 快进期间不触发加载超时
        cancelHide();
        setBarsVisible(true);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        renderScrubUi();
        handler.removeCallbacks(scrubTick);
        handler.postDelayed(scrubTick, ScrubCurve.TICK_MS);
    }

    private void renderScrubUi() {
        if (loadingText == null) return;
        long dur = 0;
        try {
            dur = player == null ? 0 : player.getDuration();
        } catch (Throwable ignored) {}
        long held = Math.max(0L, SystemClock.uptimeMillis() - scrubStartWall);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        loadingText.setText((scrubDir < 0 ? "快退  " : "快进  ") + fmt(scrubTargetMs)
                + "  " + ScrubCurve.speedLabel(held) + "\n松开播放");
        if (dur > 0 && progressBar != null) {
            int prog = (int) Math.max(0, Math.min(1000, scrubTargetMs * 1000L / dur));
            progressBar.setProgress(prog);
            timeCur.setText(fmt(scrubTargetMs));
            timeDur.setText(fmt(dur));
            topProgressText.setText(fmt(scrubTargetMs) + " / " + fmt(dur));
        }
    }

    /** 松开按键：跳到目标位置并继续播放；resume=false 仅取消状态（出错 / 退出 / 时长失效）。 */
    private void finishScrub(boolean resume) {
        if (!scrubbing) return;
        long target = scrubTargetMs;
        int dir = scrubDir;
        scrubbing = false;
        scrubDir = 0;
        handler.removeCallbacks(scrubTick);
        if (player == null || !resume) {
            loadingBox.setVisibility(View.GONE);
            updateProgressUi();
            return;
        }
        pausedByUser = false;
        // 画面心跳从松开这一刻重新计时：长时间快进后的跳转解码若卡死，由 guardVideoStall 自动恢复
        lastVideoFrameUptime = SystemClock.uptimeMillis();
        stallRecoveries = 0;
        try {
            player.seekTo(target);
            player.setPlayWhenReady(true);
        } catch (Throwable ignored) {}
        if (firstFrameSeen) {
            state = ST_PLAYING;
            hideLoading();
        } else {
            state = ST_LOADING;
            showLoading("正在继续播放 · " + epName(epIndex) + "…");
            loadStartTime = System.currentTimeMillis();
            scheduleWatchdog(attemptToken);
        }
        updatePauseButton();
        showInfo(true); // 松开即播放，控制条 4.5 秒后自动隐藏
        toast((dir < 0 ? "已快退到 " : "已快进到 ") + fmt(target));
    }

    /**
     * 画面卡住守护（随 500ms 时钟运行）：播放器处于「播放中」(isPlaying=true，进度 / 声音在走)，
     * 却连续 VIDEO_STALL_MS 没有渲染出任何新的视频帧 → 解码器假死（下载视频长时间快进后松开最容易触发）。
     * 处理：① 硬件解码 → 切软件解码并从当前进度重建播放器重播；② 已是软解 → 原位重新加载一次；
     * ③ 仍卡住 → 显示「画面卡住」提示，由用户按 OK 重试 / 返回退出，不再无限循环。
     */
    private void guardVideoStall() {
        if (player == null || state != ST_PLAYING || pausedByUser || scrubbing || suspended) return;
        boolean playing;
        try {
            playing = player.isPlaying() && player.getPlaybackState() == Player.STATE_READY;
        } catch (Throwable t) {
            return;
        }
        if (!playing) return; // 暂停 / 缓冲（ST_LOADING）/ 播完：由各自的逻辑和看门狗负责
        long now = SystemClock.uptimeMillis();
        long last = lastVideoFrameUptime;
        if (last <= 0L) {
            lastVideoFrameUptime = now;
            return;
        }
        long idle = now - last;
        if (idle < VIDEO_STALL_MS) {
            // 稳定播放超过 12 秒后清零恢复计数，之后偶发卡顿仍可重新走「软解重播 → 原位重载」
            if (stallRecoveries > 0 && now - lastStallRecoverAt > 12000L) stallRecoveries = 0;
            return;
        }
        recoverFromVideoStall(idle, now);
    }

    private void recoverFromVideoStall(long idleMs, long now) {
        if (lastStallRecoverAt != 0L && now - lastStallRecoverAt < 9000L) return; // 同一轮恢复不重复触发
        long pos = 0L, dur = 0L;
        try {
            pos = Math.max(0L, player.getCurrentPosition());
            dur = player.getDuration();
        } catch (Throwable ignored) {}
        Log.w(TAG, "vod video stall: no frame for " + idleMs + "ms while playing, pos=" + pos + " dur=" + dur
                + " software=" + softwareForced + " recoveries=" + stallRecoveries);
        if (stallRecoveries >= 2) {
            showError("画面卡住", "视频画面已停止刷新（声音和进度仍在继续）。\n可重试，或按 返回 退出后重新打开。",
                    "按 OK 重试 · ← → 切换选集 · 返回 退出");
            return;
        }
        stallRecoveries++;
        lastStallRecoverAt = now;
        // 回到卡住前的位置重新起播：稍微往回退 0.5 秒，避免正好落在关键帧 / 分段时间边界上再次卡住
        long back = pos > 500L ? 500L : pos;
        long target = Math.max(0L, pos - back);
        if (dur > 0) target = Math.min(dur, target);
        resumePos = target;
        boolean switchSoftware = !softwareForced;
        if (switchSoftware) {
            // 硬件解码器假死：切到软件解码重建播放器（与起播看门狗的兜底一致）
            showLoading("画面卡顿 · 正在切换解码继续播放…");
            softwareForced = true;
            createPlayer(true);
            playResolved(resolvedUrl);
        } else {
            // 已经是软解：原位重新加载当前视频源一次
            showLoading("画面卡顿 · 正在重新加载…");
            playResolved(resolvedUrl);
        }
        firstFrameSeen = false;
        lastVideoFrameUptime = SystemClock.uptimeMillis();
        toast(switchSoftware ? "画面卡住 · 已切换软解继续播放" : "画面卡住 · 已重新加载继续播放");
    }

    private void abortScrub() {
        handler.removeCallbacks(scrubStartRunnable);
        handler.removeCallbacks(scrubTick);
        seekPending = false;
        pendingDir = 0;
        scrubbing = false;
        scrubDir = 0;
    }

    // ================================================================ video quality

    /** 切集 / 重新加载时回到默认策略：多档清晰度自动固定最高档。 */
    private void resetQuality() {
        qualityPick = 0;
        qualityPinned = false;
        if (qualityBtn != null) qualityBtn.setText("清晰度 自动");
    }

    /** 每 500ms 跟随播放器轨道刷新清晰度标签；尚未手动选择时把多档清晰度默认固定到最高档。 */
    private void refreshQuality() {
        if (player == null) return;
        if (qualityPick == 0 && !qualityPinned) {
            java.util.List<VideoQuality.Option> opts = VideoQuality.options(player);
            if (opts.size() > 1) qualityPinned = VideoQuality.apply(player, opts.get(0).height);
        }
        if (qualityBtn != null) {
            // 优先用已选视频轨道，其次用解码输出尺寸：始终把当前清晰度显示在底栏按钮上
            int[] sz = VideoQuality.selectedSize(player);
            String text = sz[1] > 0 ? "清晰度 " + VideoQuality.label(sz[0], sz[1]) : "清晰度 自动";
            if (!text.contentEquals(qualityBtn.getText())) qualityBtn.setText(text);
        }
    }

    private void showQualityDialog() {
        if (player == null) return;
        final java.util.List<VideoQuality.Option> opts = VideoQuality.options(player);
        final int[] sz = VideoQuality.selectedSize(player);
        if (opts.size() <= 1) {
            if (opts.isEmpty()) {
                toast(sz[1] > 0 ? "当前视频清晰度：" + VideoQuality.detailLabel(sz[0], sz[1]) : "当前视频暂无可选清晰度");
            } else {
                VideoQuality.Option o = opts.get(0);
                int w = o.width > 0 ? o.width : (o.height == sz[1] ? sz[0] : 0);
                toast("当前视频仅提供 " + VideoQuality.detailLabel(w, o.height) + " 一档清晰度");
            }
            return;
        }
        int curH = sz[1] > 0 ? sz[1] : qualityPick;
        int checked = 0;
        String[] labels = new String[opts.size()];
        for (int i = 0; i < opts.size(); i++) {
            VideoQuality.Option o = opts.get(i);
            int w = o.width > 0 ? o.width : (o.height == curH ? sz[0] : 0);
            labels[i] = VideoQuality.detailLabel(w, o.height) + (i == 0 ? "（最高）" : "");
            if (o.height == curH) checked = i;
        }
        AppDialog.singleChoice(this, "视频清晰度", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= opts.size() || player == null) return;
                VideoQuality.Option o = opts.get(which);
                qualityPick = o.height;
                qualityPinned = true;
                if (VideoQuality.apply(player, o.height)) {
                    int w = o.width > 0 ? o.width : (o.height == sz[1] ? sz[0] : 0);
                    toast("已切换到 " + VideoQuality.detailLabel(w, o.height));
                }
            }
        });
    }

    // ================================================================ playback speed

    /** 当前倍速的短标签，如 "1.0x" / "0.75x" / "1.25x"。 */
    private static String speedLabel(float v) {
        float rounded = Math.round(v * 100f) / 100f;
        String num;
        if (Math.abs(rounded - Math.round(rounded)) < 0.001f) {
            num = String.format(Locale.ROOT, "%.1f", rounded);
        } else {
            num = String.format(Locale.ROOT, "%.2f", rounded);
            if (num.endsWith("0")) num = num.substring(0, num.length() - 1);
        }
        return num + "x";
    }

    private void updateSpeedLabel() {
        if (speedBtn != null) speedBtn.setText("倍速 " + speedLabel(turboActive ? TURBO_SPEED : playbackSpeed));
    }

    private void showSpeedDialog() {
        if (player == null) return;
        int checked = 2;
        for (int i = 0; i < PlaybackPrefs.SPEED_VALUES.length; i++) {
            if (Math.abs(PlaybackPrefs.SPEED_VALUES[i] - playbackSpeed) < 0.001f) {
                checked = i;
                break;
            }
        }
        AppDialog.singleChoice(this, "播放倍速", PlaybackPrefs.SPEED_LABELS, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= PlaybackPrefs.SPEED_VALUES.length) return;
                applyPlaybackSpeed(PlaybackPrefs.SPEED_VALUES[which]);
            }
        });
    }

    private void applyPlaybackSpeed(float v) {
        playbackSpeed = v;
        prefs.setSpeed(v);
        if (player != null) {
            try {
                player.setPlaybackSpeed(turboActive ? TURBO_SPEED : v);
            } catch (Throwable t) {
                Log.w(TAG, "vod setPlaybackSpeed failed", t);
            }
        }
        updateSpeedLabel();
        Log.w(TAG, "vod playback speed=" + v + (turboActive ? " (hold 3x active)" : ""));
        toast("播放倍速 " + speedLabel(v));
        showInfo(true);
    }

    private void stepEpisode(int delta) {
        if (epUrls.isEmpty()) return;
        int ni = epIndex + delta;
        if (ni < 0) {
            toast("已经是第一集");
            showInfo(true);
            return;
        }
        if (ni >= epUrls.size()) {
            toast(epUrls.size() > 1 ? "已经是最后一集" : "本片只有一集");
            showInfo(true);
            return;
        }
        startEpisode(ni, true);
        showInfo(true);
    }

    private void showEpisodesPanel() {
        if (epUrls.isEmpty()) return;
        epPanelVisible = true;
        cancelHide();
        setBarsVisible(true);
        panelAdapter.notifyDataSetChanged();
        episodePanel.setVisibility(View.VISIBLE);
        updateTopStatus();
        panelGrid.scrollToPosition(epIndex);
        panelGrid.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder vh = panelGrid.findViewHolderForAdapterPosition(epIndex);
                if (vh != null) {
                    vh.itemView.requestFocus();
                } else {
                    panelGrid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            RecyclerView.ViewHolder vh2 = panelGrid.findViewHolderForAdapterPosition(epIndex);
                            if (vh2 != null) vh2.itemView.requestFocus();
                            else panelGrid.requestFocus();
                        }
                    }, 80);
                }
            }
        });
    }

    private void hideEpisodesPanel() {
        epPanelVisible = false;
        episodePanel.setVisibility(View.GONE);
        clearTvFocus();
        if (state == ST_PLAYING) scheduleInfoHide();
        else if (state == ST_PAUSED) showInfo(false);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (epPanelVisible) {
            // While the episode sheet is open the RecyclerView handles D-pad / OK itself; BACK / MENU closes it.
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU)) {
                hideEpisodesPanel();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        // 电视端底栏焦点：← → 短按在「倍速 / 清晰度」间移动，长按快退 / 快进；OK 打开选择框，↑ / 返回回到画面
        if (!compact && isBarFocused()) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                int dir = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        if (!scrubbing) {
                            pendingDir = dir;
                            seekPending = true;
                            handler.removeCallbacks(scrubStartRunnable);
                            handler.postDelayed(scrubStartRunnable, ScrubCurve.START_DELAY_MS);
                        }
                    } else if (seekPending && !scrubbing && pendingDir == dir) {
                        // 长按成立：底栏保持焦点，直接快退 / 快进
                        beginScrub(dir);
                    }
                    return true;
                }
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    if (scrubbing && scrubDir == dir) {
                        finishScrub(true);
                    } else if (seekPending && pendingDir == dir) {
                        seekPending = false;
                        pendingDir = 0;
                        handler.removeCallbacks(scrubStartRunnable);
                        focusBarButton(dir < 0 ? speedBtn : qualityBtn);
                    }
                    return true;
                }
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_BACK) {
                    clearTvFocus();
                    showInfo(true);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) return true;
                if (code == KeyEvent.KEYCODE_MENU) {
                    showEpisodesPanel();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                    return super.dispatchKeyEvent(event);
                }
                // 其他遥控器按键（播放/暂停、切集等）：先取消底栏焦点，再按画面上的按键逻辑处理
                clearTvFocus();
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                return super.dispatchKeyEvent(event);
            } else {
                return true;
            }
        }
        // 电视端 ← / →：短按（松开时）上一集 / 下一集；长按快退 / 快进，松开后从目标位置继续播放
        if (!compact && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            int dir = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    if (!scrubbing) {
                        pendingDir = dir;
                        seekPending = true;
                        handler.removeCallbacks(scrubStartRunnable);
                        handler.postDelayed(scrubStartRunnable, 380L);
                    }
                } else if (seekPending && !scrubbing && pendingDir == dir) {
                    // 部分遥控器长按会连续发重复事件：提前进入快退 / 快进
                    beginScrub(dir);
                }
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (scrubbing && scrubDir == dir) {
                    finishScrub(true);
                } else if (seekPending && pendingDir == dir) {
                    seekPending = false;
                    pendingDir = 0;
                    handler.removeCallbacks(scrubStartRunnable);
                    stepEpisode(dir);
                }
                return true;
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean repeat = event.getRepeatCount() > 0;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (!repeat) stepEpisode(-1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (!repeat) stepEpisode(1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                // 电视遥控器 OK：播放 / 暂停（出错 / 播完时重试或重播）；手机保留点按切换控制条
                if (!repeat) {
                    if (compact) onOkPressed();
                    else onTvOk();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                // 电视端 ↓：展开控制条并把焦点移到「倍速 / 清晰度」底栏；手机沿用打开选集
                if (!repeat) {
                    if (compact) showEpisodesPanel();
                    else focusTvBar();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                // ↑ / 菜单键：弹出选集（与直播 TV 菜单键选台对应）
                if (!repeat) showEpisodesPanel();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                if (!repeat) {
                    if (compact) showQualityDialog();
                    else showEpisodesPanel();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                    || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                if (!repeat) togglePause();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_CHANNEL_UP) {
                if (!repeat) stepEpisode(1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                if (!repeat) stepEpisode(-1);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (epPanelVisible) {
            hideEpisodesPanel();
            return;
        }
        if (isBarFocused()) {
            clearTvFocus();
            showInfo(true);
            return;
        }
        super.onBackPressed();
    }

    // ================================================================ episode picker adapter

    private class EpisodePanelAdapter extends RecyclerView.Adapter<EpisodePanelHolder> {
        @NonNull
        @Override
        public EpisodePanelHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context c = parent.getContext();
            TextView chip = new TextView(c);
            chip.setGravity(Gravity.CENTER);
            Ui.textSize(chip, 13f);
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10));
            chip.setBackground(pal.episodeChipBg(c));
            chip.setTextColor(pal.episodeChipText());
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setFocusableInTouchMode(false);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(c, 8);
            lp.bottomMargin = Ui.dp(c, 8);
            chip.setLayoutParams(lp);
            final EpisodePanelHolder h = new EpisodePanelHolder(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p < 0 || p >= epUrls.size()) return;
                    hideEpisodesPanel();
                    startEpisode(p, true);
                    showInfo(true);
                }
            });
            chip.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int p = h.getBindingAdapterPosition();
                    if (p < 0) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && p < panelSpan) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && p + panelSpan >= epUrls.size()) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && p % panelSpan == 0) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && (p % panelSpan == panelSpan - 1 || p == epUrls.size() - 1)) return true;
                    return false;
                }
            });
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull EpisodePanelHolder h, int position) {
            TextView chip = (TextView) h.itemView;
            chip.setText(epNames.get(position));
            chip.setSelected(position == epIndex);
        }

        @Override
        public int getItemCount() {
            return epUrls.size();
        }
    }

    private static class EpisodePanelHolder extends RecyclerView.ViewHolder {
        EpisodePanelHolder(View v) {
            super(v);
        }
    }
}
