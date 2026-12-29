package com.livetv.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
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
import android.widget.LinearLayout.LayoutParams;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Locale;

/**
 * Fullscreen live player: real HLS playback, ←/→ channel zapping, OK toggles play / pause (retries on error),
 * ↑↓ shows the info bar / opens the quality picker, number keys jump to a channel, BACK exits and returns
 * the selected channel to MainActivity. The info bars auto-hide while playing and never need OK to toggle.
 */
@UnstableApi
public class PlayerActivity extends Activity {

    private static final String TAG = "LiveTV";
    private static final String STATE_CHANNEL_INDEX = "lv_channelIndex";

    public static final String EXTRA_CHANNEL_ID = "channel_id";

    private ChannelRepository repo;
    private PlaybackPrefs prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int index = -1;
    private Channel channel;

    private PlayerView playerView;
    private PlayerController controller;
    private PlayerController.State state = PlayerController.State.IDLE;

    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private LinearLayout bottomRow, touchRow;
    private TextView bottomHints;
    private LinearLayout zapOverlay;
    private LinearLayout loadingBox;
    private LinearLayout errorBox;
    private LinearLayout numberBox;

    private TextView topIcon, topName, topStatus, topClock, toggleBtn, qualityBtn, speedBtn;
    private ProgressBar loadingSpinner;
    private TextView bottomNumber, bottomDesc;
    private TextView zapIcon, zapName, zapSub;
    private TextView loadingText, errorTitle, errorDetail, errorHint;
    private TextView numberText;

    /** 直播倍速（单次播放内有效，默认 1.0x；直播不提供按住 3x 加速）。 */
    private float liveSpeed = 1.0f;

    // ---- 电视遥控器：长按 ← / → 快退 / 快进（与影视点播一致）
    private boolean seekPending = false;
    private int pendingDir = 0;
    private boolean scrubbing = false;
    private int scrubDir = 0;
    private long scrubTargetMs = 0;
    private long scrubStartPosMs = 0;
    private long scrubStartWall = 0;
    private long scrubDurationMs = 0;

    // ---- 电视遥控器 MENU / ↑：频道选择面板
    private FrameLayout channelPanel;
    private LinearLayout panelCard;
    private TextView panelCount;
    private RecyclerView panelGrid;
    private GridLayoutManager panelLm;
    private ChannelPanelAdapter panelAdapter;
    private boolean panelVisible = false;
    private int panelSpan = 7;
    private int panelBaseL, panelBaseR, panelBaseB;

    private boolean infoVisible = true;
    private boolean pausedByUser = false;
    /** 用户手动选择的清晰度高度；0 = 跟随默认策略（多档时固定最高档）。 */
    private int qualityPick = 0;
    /** 本频道 / 本次播放是否已经按默认策略固定到最高档（避免重复覆盖）。 */
    private boolean qualityPinned = false;
    private String loadingBaseText = "正在连接直播线路…";
    private int numberBuffer = 0;
    private boolean numberActive = false;
    private boolean compact = false;
    private GestureDetector gestures;
    private PhoneGestureHelper phoneGestures;
    private PlayerPalette pal;

    // ---- notch / punch-hole / gesture-bar safe area (video stays full-bleed behind system UI)
    private View rootView;
    private int topBaseL, topBaseT, topBaseR, topBaseB;
    private int bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB;
    private int zapBaseLeft, zapBaseBottom, numberBaseTop, numberBaseRight;
    private int safeL, safeT, safeR, safeB;

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            // 下边栏聚焦 / 频道面板 / 长按快退快进期间控制条常驻
            if (isBarFocused() || panelVisible || scrubbing) return;
            hideInfo();
        }
    };

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 15_000L);
        }
    };

    private final Runnable numberTimeout = new Runnable() {
        @Override
        public void run() {
            commitNumber();
        }
    };

    private final Runnable scrubStartRunnable = new Runnable() {
        @Override
        public void run() {
            if (seekPending) beginScrub(pendingDir);
        }
    };

    private final Runnable scrubTick = new Runnable() {
        @Override
        public void run() {
            if (!scrubbing) return;
            long dur = scrubDurationMs;
            if (dur <= 0) {
                finishScrub(false);
                return;
            }
            long held = Math.max(0L, SystemClock.uptimeMillis() - scrubStartWall);
            // 速度随按住时长线性增长：目标位置 = 起点 + ∫v(t)dt（ScrubCurve）
            long delta = (long) ScrubCurve.distanceMs(held);
            scrubTargetMs = Math.max(0L, Math.min(dur, scrubStartPosMs + scrubDir * delta));
            renderScrubUi(dur);
            handler.postDelayed(this, ScrubCurve.TICK_MS);
        }
    };

    private final PlayerController.Listener controllerListener = new PlayerController.Listener() {
        @Override
        public void onPlayerState(PlayerController.State st, Channel ch, int lineIndex, int lineTotal, String why) {
            if (ch == null || channel == null || !ch.id.equals(channel.id)) return;
            // 长按快退 / 快进期间不让缓冲 / 就绪回调覆盖进度提示；出错则终止快进快退
            if (scrubbing) {
                if (st != PlayerController.State.ERROR) return;
                abortScrub();
                loadingBox.setVisibility(View.GONE);
            }
            // 已暂停时不让缓冲/就绪回调覆盖暂停提示与按钮状态；出错仍要切到错误提示
            if (pausedByUser && st != PlayerController.State.ERROR) return;
            state = st;
            int cur = Math.min(lineIndex + 1, Math.max(lineTotal, 1));
            if (st == PlayerController.State.LOADING) {
                loadingBox.setVisibility(View.VISIBLE);
                loadingSpinner.setVisibility(View.VISIBLE);
                errorBox.setVisibility(View.GONE);
                loadingBaseText = why == null || why.isEmpty() ? "正在连接直播线路…" : why;
                updateLoadingSpeed();
                topStatus.setText("正在连接 · 线路 " + cur + "/" + Math.max(lineTotal, 1));
                zapSub.setText("频道 " + num3(index + 1) + " · 正在连接线路 " + cur + "/" + Math.max(lineTotal, 1));
            } else if (st == PlayerController.State.PLAYING) {
                loadingBox.setVisibility(View.GONE);
                errorBox.setVisibility(View.GONE);
                topStatus.setText("正在直播 · 线路 " + cur + "/" + Math.max(lineTotal, 1) + " · " + ch.desc);
                zapSub.setText("频道 " + num3(index + 1) + " · 线路 " + cur + "/" + Math.max(lineTotal, 1) + " · 高清直播");
            } else if (st == PlayerController.State.ERROR) {
                if (phoneGestures != null) phoneGestures.cancelTurbo();
                pausedByUser = false;
                updateToggleLabel();
                loadingBox.setVisibility(View.GONE);
                errorBox.setVisibility(View.VISIBLE);
                errorTitle.setText("线路暂时不可用");
                errorDetail.setText(why == null || why.isEmpty() ? "所有备用线路均无法连接" : why);
                errorHint.setText(compact ? "点按屏幕重试 · 返回键退出" : "按 OK 重试 · 按 ← → 切换其他频道 · 返回键退出");
                topStatus.setText("线路不可用");
                zapSub.setText("频道 " + num3(index + 1) + " · 信号中断");
            }
        }
    };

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
        // 刘海 / 挖孔屏：画面可以铺进挖孔区域，控制条再按安全区缩进（见 applySafeInsets）
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams cutLp = getWindow().getAttributes();
            cutLp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(cutLp);
        }
        repo = ChannelRepository.get(this);
        prefs = new PlaybackPrefs(this);
        // 记住用户上次选择的倍速（与影视播放共用），再次进入直播不再恢复为 1x
        liveSpeed = prefs.getSpeed();
        String id = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_CHANNEL_ID);
        if (id == null) id = prefs.getLastChannelId();
        index = repo.indexOfId(id);
        if (savedInstanceState != null) {
            int si = savedInstanceState.getInt(STATE_CHANNEL_INDEX, -1);
            if (si >= 0 && si < repo.size()) index = si;
        }
        if (index < 0 && repo.size() > 0) index = 0;
        if (index < 0) {
            finish();
            return;
        }
        channel = repo.get(index);
        compact = Ui.isCompact(this);
        pal = PlayerPalette.resolve(this);
        if (compact) {
            // 手机端直播全屏：进入即直接横屏全屏（传感器横屏，支持左右横持）；退出全屏即随 Activity 结束恢复
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
        setContentView(buildUi());
        if (rootView != null) rootView.requestApplyInsets();
        bindChannel();
        updateToggleLabel();
        showInfo(true);
        updateClock();
    }

    /** 进入全屏即横屏 / 退出全屏回竖屏：不重建 Activity（清单已声明 configChanges），播放器继续拉流，就地刷新布局与安全区。 */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pal != null && PlayerPalette.resolve(this) != pal) {
            // 跟随系统切换深 / 浅色：重建播放器界面以整体换肤（偏好设置不受影响）
            recreate();
            return;
        }
        applyCompactLayout();
        if (rootView != null) {
            rootView.requestApplyInsets();
            rootView.post(new Runnable() {
                @Override
                public void run() {
                    positionZap();
                }
            });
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
        handler.removeCallbacks(speedRunnable);
        handler.postDelayed(speedRunnable, 500L);
        if (channel == null) return;
        if (controller == null) {
            controller = new PlayerController(this, playerView, controllerListener);
            playerView.setShutterBackgroundColor(pal.backdrop);
            controller.setPlaybackSpeed(liveSpeed);
            resetQuality();
            state = PlayerController.State.IDLE;
            controller.play(channel);
        } else {
            // 锁屏 / 切后台期间播放器一直保留（缓冲也在后台继续），解锁回来直接续播，不再重新连接
            controller.resumeFromSuspend();
        }
        showInfo(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_CHANNEL_INDEX, index);
    }

    @Override
    protected void onPause() {
        abortScrub();
        if (panelVisible) {
            panelVisible = false;
            if (channelPanel != null) channelPanel.setVisibility(View.GONE);
        }
        handler.removeCallbacks(clockRunnable);
        handler.removeCallbacks(hideRunnable);
        handler.removeCallbacks(numberTimeout);
        handler.removeCallbacks(scrubStartRunnable);
        handler.removeCallbacks(scrubTick);
        handler.removeCallbacks(speedRunnable);
        numberActive = false;
        numberBox.setVisibility(View.GONE);
        if (phoneGestures != null) phoneGestures.dismiss();
        if (controller != null) {
            // 只暂停输出，保留播放器与已缓冲数据；真正释放放到 onDestroy
            controller.suspendPlayback();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (controller != null) {
            controller.release();
            controller = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(pal.backdrop);
        // 刘海 / 挖孔 / 手势条：画面与渐变背景铺满整屏，控制条与浮层按安全区缩进，避免被遮挡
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

        playerView = new PlayerView(this);
        playerView.setFocusable(false);
        playerView.setClickable(false);
        playerView.setShutterBackgroundColor(pal.backdrop);
        root.addView(playerView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // touch: tap toggles info / retries, double tap play / pause（直播不响应左右滑动换台 / 长按加速）
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                onOkPressed();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                togglePlayPause();
                return true;
            }
        });
        // 手机横屏全屏手势：左半屏上下=亮度、右半屏上下=音量；直播不拦截水平滑动，也不做按住加速
        phoneGestures = new PhoneGestureHelper(this, root, false, new PhoneGestureHelper.Callbacks() {
            @Override
            public boolean gesturesEnabled() {
                return !numberActive && controller != null && state != PlayerController.State.ERROR;
            }

            @Override
            public boolean allowSeek() {
                return false;
            }

            @Override
            public long currentPositionMs() {
                return 0L;
            }

            @Override
            public long durationMs() {
                return 0L;
            }

            @Override
            public void onSeekCommit(long targetMs, int deltaMs) {
            }

            @Override
            public boolean canTurbo() {
                // 直播播放器不提供按住 3x 加速
                return false;
            }

            @Override
            public boolean enterTurbo() {
                return false;
            }

            @Override
            public void exitTurbo() {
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

        // ---- top bar
        int side = Ui.dp(this, compact ? 14 : 34);
        int vpad = Ui.dp(this, compact ? 10 : 16);
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBaseL = side; topBaseT = vpad; topBaseR = side; topBaseB = Ui.dp(this, compact ? 10 : 18);
        topBar.setPadding(topBaseL, topBaseT, topBaseR, topBaseB);
        topBar.setBackground(pal.topBarBg());
        FrameLayout.LayoutParams tblp = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(topBar, tblp);

        topIcon = new TextView(this);
        topIcon.setGravity(Gravity.CENTER);
        topIcon.setBackground(Ui.round(pal.popupIconBg, 13, this));
        topIcon.setTextColor(pal.popupIconText);
        topIcon.setTypeface(Ui.font(this, 700));
        Ui.textSize(topIcon, 18f);
        topIcon.setIncludeFontPadding(false);
        topIcon.setSingleLine(true);
        topBar.addView(topIcon, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));

        LinearLayout topCol = new LinearLayout(this);
        topCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tclp.leftMargin = Ui.dp(this, 14);
        topBar.addView(topCol, tclp);

        topName = Ui.tv(this, "", 18f, pal.text, 600);
        topCol.addView(topName);
        topStatus = Ui.tv(this, "", 12.5f, pal.soft, 400);
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tslp.topMargin = Ui.dp(this, 4);
        topCol.addView(topStatus, tslp);

        topClock = Ui.tv(this, "00:00", 15f, pal.text, 500);
        topBar.addView(topClock);

        // ---- bottom bar
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBaseL = side; bottomBaseR = side;
        bottomBaseT = Ui.dp(this, compact ? 12 : 20); bottomBaseB = Ui.dp(this, compact ? 12 : 20);
        bottomBar.setPadding(bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB);
        bottomBar.setBackground(pal.bottomBarBg());
        FrameLayout.LayoutParams bblp = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(bottomBar, bblp);

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        this.bottomRow = bottomRow;
        bottomBar.addView(bottomRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        // 底栏高度变化（横竖屏 / 换台卡片字号）后把换台卡片重新抬到底栏上方，避免叠字
        bottomBar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if ((b - t) != (ob - ot)) positionZap();
            }
        });

        bottomNumber = new TextView(this);
        bottomNumber.setTextColor(pal.popupIconText);
        bottomNumber.setTypeface(Ui.font(this, 600));
        Ui.textSize(bottomNumber, 13.5f);
        bottomNumber.setIncludeFontPadding(false);
        bottomNumber.setSingleLine(true);
        bottomNumber.setGravity(Gravity.CENTER);
        bottomNumber.setBackground(Ui.round(pal.pillBg, 16, this));
        bottomNumber.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        bottomRow.addView(bottomNumber, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        bottomDesc = Ui.tv(this, "", 14f, pal.text, 500);
        LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        bdlp.leftMargin = Ui.dp(this, 12);
        bottomRow.addView(bottomDesc, bdlp);

        // 倍速：显示当前档位；电视端 ↓ 把焦点移到底栏后按 OK 选择，手机端点按切换
        speedBtn = new TextView(this);
        speedBtn.setText("倍速 " + speedLabel(liveSpeed));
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
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Ui.dp(this, 10);
        bottomRow.addView(speedBtn, slp);

        // 清晰度：显示当前实际清晰度（如「清晰度 1080P」），电视端 ↓ 把焦点移到底栏后按 OK 选择；出错时可点按重试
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
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        qlp.leftMargin = Ui.dp(this, 10);
        bottomRow.addView(qualityBtn, qlp);

        if (compact) {
            LinearLayout touchRow = new LinearLayout(this);
            touchRow.setOrientation(LinearLayout.HORIZONTAL);
            touchRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            trlp.topMargin = Ui.dp(this, 12);
            bottomBar.addView(touchRow, trlp);
            this.touchRow = touchRow;

            TextView prev = pal.touchButton(this, "‹ 上一台");
            prev.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepChannel(-1); showInfo(true); }
            });
            touchRow.addView(prev, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            toggleBtn = pal.touchButton(this, "暂停");
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(this, 8);
            toggleBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { togglePlayPause(); }
            });
            touchRow.addView(toggleBtn, tlp);

            TextView next = pal.touchButton(this, "下一台 ›");
            LinearLayout.LayoutParams nlp2 = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            nlp2.leftMargin = Ui.dp(this, 8);
            next.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepChannel(1); showInfo(true); }
            });
            touchRow.addView(next, nlp2);

            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(this, 8);
            TextView hints = Ui.tv(this, "点按屏幕显示 / 隐藏信息 · 底部按钮换台 / 暂停 · 失败时点按屏幕重试", 12f, pal.muted, 400);
            bottomHints = hints;
            bottomBar.addView(hints, hlp);
        } else {
            TextView hints = Ui.tv(this, "← → 换台 · 长按 ← → 快退 / 快进 · OK 播放 / 暂停 · ↓ 倍速 / 清晰度 · 菜单键 选台 · 数字键 直达 · 返回 退出", 12.5f, pal.muted, 400);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(this, 12);
            bottomBar.addView(hints, hlp);
        }

        // ---- zapping overlay (channel switch card)
        zapOverlay = new LinearLayout(this);
        zapOverlay.setOrientation(LinearLayout.HORIZONTAL);
        zapOverlay.setGravity(Gravity.CENTER_VERTICAL);
        zapOverlay.setBackground(Ui.roundStroke(pal.popupBg, 24, pal.popupStroke, 1.2f, this));
        zapOverlay.setPadding(Ui.dp(this, 22), Ui.dp(this, 18), Ui.dp(this, 34), Ui.dp(this, 18));
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        zapBaseLeft = Ui.dp(this, compact ? 14 : 46);
        zapBaseBottom = Ui.dp(this, compact ? 110 : 108);
        zlp.leftMargin = zapBaseLeft;
        zlp.bottomMargin = zapBaseBottom;
        if (compact) zapOverlay.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        root.addView(zapOverlay, zlp);

        zapIcon = new TextView(this);
        zapIcon.setGravity(Gravity.CENTER);
        zapIcon.setBackground(Ui.round(pal.popupIconBg, 16, this));
        zapIcon.setTextColor(pal.popupIconText);
        zapIcon.setTypeface(Ui.font(this, 700));
        Ui.textSize(zapIcon, 24f);
        zapIcon.setIncludeFontPadding(false);
        zapIcon.setSingleLine(true);
        zapOverlay.addView(zapIcon, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));

        LinearLayout zapCol = new LinearLayout(this);
        zapCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams zclp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        zclp.leftMargin = Ui.dp(this, 16);
        zapOverlay.addView(zapCol, zclp);

        zapName = Ui.tv(this, "", 26f, pal.text, 700);
        zapCol.addView(zapName);
        zapSub = Ui.tv(this, "", 13.5f, pal.popupSub, 500);
        LinearLayout.LayoutParams zslp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        zslp.topMargin = Ui.dp(this, 6);
        zapCol.addView(zapSub, zslp);

        // ---- loading overlay
        loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.VERTICAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setBackgroundColor(pal.loadingOverlay);
        loadingBox.setClickable(false);
        // 放在控制条下层，暂停遮罩不会挡住「继续播放」按钮
        root.addView(loadingBox, 1, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        loadingSpinner = new ProgressBar(this);
        loadingSpinner.setIndeterminate(true);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(pal.accent));
        loadingBox.addView(loadingSpinner, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        loadingText = Ui.tv(this, "正在连接直播线路…", 14.5f, pal.overlayTitle, 500);
        loadingText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ltlp.topMargin = Ui.dp(this, 14);
        loadingBox.addView(loadingText, ltlp);

        // ---- error overlay
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        errorBox.setPadding(Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40), Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40));
        errorBox.setBackgroundColor(pal.errorOverlay);
        errorBox.setVisibility(View.GONE);
        root.addView(errorBox, 2, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        errorTitle = Ui.tv(this, "线路暂时不可用", 24f, pal.overlayTitle, 700);
        errorTitle.setGravity(Gravity.CENTER);
        errorBox.addView(errorTitle);

        errorDetail = Ui.multiTv(this, "", 14f, pal.overlayDetail, 400);
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setMaxWidth(Ui.dp(this, compact ? 300 : 760));
        errorDetail.setLineSpacing(Ui.dp(this, 4), 1f);
        LinearLayout.LayoutParams edlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        edlp.topMargin = Ui.dp(this, 12);
        errorBox.addView(errorDetail, edlp);

        errorHint = Ui.tv(this, "按 OK 重试 · ← → 切换其他频道 · 菜单键 选台 · 返回键退出", 13.5f, pal.overlayHint, 500);
        errorHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ehlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ehlp.topMargin = Ui.dp(this, 18);
        errorBox.addView(errorHint, ehlp);

        // ---- number input box
        numberBox = new LinearLayout(this);
        numberBox.setOrientation(LinearLayout.HORIZONTAL);
        numberBox.setGravity(Gravity.CENTER_VERTICAL);
        numberBox.setBackground(Ui.roundStroke(pal.popupBg, 18, pal.accent, 1.6f, this));
        numberBox.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        numberBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        numberBaseTop = Ui.dp(this, 84);
        numberBaseRight = Ui.dp(this, 34);
        nlp.topMargin = numberBaseTop;
        nlp.rightMargin = numberBaseRight;
        root.addView(numberBox, nlp);

        numberText = new TextView(this);
        numberText.setTextColor(pal.text);
        numberText.setTypeface(Ui.font(this, 600));
        Ui.textSize(numberText, 19f);
        numberText.setIncludeFontPadding(false);
        numberText.setSingleLine(true);
        numberBox.addView(numberText);

        // 手机横屏（全屏直播）：压紧底栏，避免换台卡片与频道信息行叠在一起
        applyCompactLayout();
        // keep overlays from stealing focus
        makeNonFocusable(root);
        if (!compact) {
            // 电视端：底栏「倍速 / 清晰度」可聚焦选择；MENU / ↑ 打开频道选择面板
            // 仅做样式，不提前打开焦点路径：否则进入播放时窗口会把焦点自动落到「倍速」上。
            pal.styleTvBarButton(speedBtn);
            pal.styleTvBarButton(qualityBtn);
            buildChannelPanel(root);
        }
        return root;
    }

    /** 手机端横屏压紧底栏并缩小换台卡片；竖屏恢复原尺寸。电视端（非 compact）不做任何改动。 */
    private void applyCompactLayout() {
        if (!compact || bottomBar == null) return;
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        bottomBaseT = Ui.dp(this, land ? 6 : 12);
        bottomBaseB = Ui.dp(this, land ? 6 : 12);
        bottomBar.setPadding(bottomBaseL + safeL, bottomBaseT, bottomBaseR + safeR, bottomBaseB + safeB);
        if (bottomRow != null) bottomRow.setVisibility(land ? View.GONE : View.VISIBLE);
        if (touchRow != null && touchRow.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) touchRow.getLayoutParams();
            int m = Ui.dp(this, land ? 0 : 12);
            if (lp.topMargin != m) {
                lp.topMargin = m;
                touchRow.setLayoutParams(lp);
            }
        }
        if (bottomHints != null && bottomHints.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bottomHints.getLayoutParams();
            int m = Ui.dp(this, land ? 4 : 8);
            if (lp.topMargin != m) {
                lp.topMargin = m;
                bottomHints.setLayoutParams(lp);
            }
        }
        if (zapOverlay != null) {
            zapOverlay.setPadding(Ui.dp(this, land ? 10 : 14), Ui.dp(this, land ? 8 : 12),
                    Ui.dp(this, land ? 16 : 20), Ui.dp(this, land ? 8 : 12));
        }
        if (zapIcon != null && zapIcon.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) zapIcon.getLayoutParams();
            int sz = Ui.dp(this, land ? 48 : 68);
            if (lp.width != sz || lp.height != sz) {
                lp.width = sz;
                lp.height = sz;
                zapIcon.setLayoutParams(lp);
            }
            Ui.textSize(zapIcon, land ? 18f : 24f);
        }
        if (zapName != null) Ui.textSize(zapName, land ? 20f : 26f);
        if (zapSub != null) Ui.textSize(zapSub, land ? 12f : 13.5f);
        if (zapName != null && zapName.getParent() instanceof LinearLayout) {
            LinearLayout col = (LinearLayout) zapName.getParent();
            if (col.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) col.getLayoutParams();
                int m = Ui.dp(this, land ? 12 : 16);
                if (lp.leftMargin != m) {
                    lp.leftMargin = m;
                    col.setLayoutParams(lp);
                }
            }
        }
        positionZap();
    }

    /** 换台卡片始终悬在当前底栏上方（底栏高度随横竖屏 / 安全区变化），不再与频道信息行重叠。 */
    private void positionZap() {
        if (zapOverlay == null || !(zapOverlay.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) zapOverlay.getLayoutParams();
        int barH = bottomBar == null ? 0 : bottomBar.getHeight();
        int bottom = (barH > 0 ? barH + Ui.dp(this, compact ? 8 : 10) : zapBaseBottom) + safeB;
        int left = zapBaseLeft + safeL;
        if (lp.leftMargin != left || lp.bottomMargin != bottom) {
            lp.leftMargin = left;
            lp.bottomMargin = bottom;
            zapOverlay.setLayoutParams(lp);
        }
    }

    /** Offsets the control bars / floating boxes by the system-bar + cutout safe insets. */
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
        positionZap();
        if (numberBox != null && numberBox.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) numberBox.getLayoutParams();
            lp.topMargin = numberBaseTop + safeT;
            lp.rightMargin = numberBaseRight + safeR;
            numberBox.setLayoutParams(lp);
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
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            g.setFocusable(false);
            g.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            for (int i = 0; i < g.getChildCount(); i++) makeNonFocusable(g.getChildAt(i));
        } else {
            v.setFocusable(false);
        }
    }

    // ------------------------------------------------------------------ state

    private static String num3(int n) {
        return String.format(Locale.ROOT, "%03d", n);
    }

    /** Refresh all static labels for the current channel. */
    private void bindChannel() {
        if (channel == null) return;
        int len = channel.logo == null ? 0 : channel.logo.length();
        Ui.textSize(topIcon, len >= 4 ? 11.5f : (len == 3 ? 14f : 18f));
        topIcon.setText(channel.logo);
        topName.setText(channel.name);

        Ui.textSize(zapIcon, len >= 4 ? 17f : (len == 3 ? 21f : 25f));
        zapIcon.setText(channel.logo);
        zapName.setText(channel.name);

        bottomNumber.setText("频道 " + num3(index + 1) + " / " + repo.size());
        bottomDesc.setText(channel.name + " · " + channel.desc);

        int total = channel.urls.size();
        zapSub.setText("频道 " + num3(index + 1) + " · 共 " + total + " 条线路");
        topStatus.setText(channel.desc);
        playerView.setResizeMode(prefs.resizeMode());
    }

    private void updateClock() {
        long now = System.currentTimeMillis();
        topClock.setText(Ui.clock(now));
        if (channel != null && state == PlayerController.State.PLAYING && infoVisible) {
            // keep static text untouched; this is just the system clock
        }
    }

    private void showInfo(boolean autoHide) {
        infoVisible = true;
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        zapOverlay.setVisibility(View.VISIBLE);
        updateClock();
        handler.removeCallbacks(hideRunnable);
        if (autoHide) handler.postDelayed(hideRunnable, 4500L);
    }

    private void hideInfo() {
        infoVisible = false;
        topBar.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        zapOverlay.setVisibility(View.GONE);
    }

    private void switchTo(int newIndex) {
        if (newIndex < 0 || newIndex >= repo.size()) return;
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        clearNumber();
        index = newIndex;
        channel = repo.get(index);
        prefs.setLastChannelId(channel.id);
        bindChannel();
        state = PlayerController.State.LOADING;
        pausedByUser = false;
        updateToggleLabel();
        resetQuality();
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);
        loadingBaseText = "正在连接 " + channel.name + "…";
        updateLoadingSpeed();
        errorBox.setVisibility(View.GONE);
        showInfo(true);
        if (controller != null) controller.play(channel);
    }

    private void stepChannel(int delta) {
        if (repo.size() <= 1) return;
        int n = repo.size();
        int next = ((index + delta) % n + n) % n;
        switchTo(next);
    }

    /** 出错时重试全部线路（OK / 点按屏幕都会走到这里）。 */
    private void retryFromError() {
        errorBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);
        loadingBaseText = "正在重试全部线路…";
        updateLoadingSpeed();
        showInfo(true);
        if (controller != null) controller.retry();
    }

    /** 触屏（手机）点按屏幕：显示 / 隐藏信息栏；数字输入中确认频道；错误时重试。 */
    private void onOkPressed() {
        if (numberActive) {
            commitNumber();
            return;
        }
        if (state == PlayerController.State.ERROR) {
            retryFromError();
            return;
        }
        if (infoVisible) {
            hideInfo();
        } else {
            showInfo(true);
        }
    }

    private void onDigit(int d) {
        if (numberBuffer > 999 || (numberBuffer == 0 && d == 0 && !numberActive)) {
            numberBuffer = d;
        } else {
            numberBuffer = numberBuffer * 10 + d;
        }
        if (numberBuffer > 9999) numberBuffer = d;
        numberActive = true;
        numberText.setText("输入频道  " + numberBuffer);
        numberBox.setVisibility(View.VISIBLE);
        handler.removeCallbacks(numberTimeout);
        handler.postDelayed(numberTimeout, 2200L);
    }

    private void commitNumber() {
        handler.removeCallbacks(numberTimeout);
        if (!numberActive) return;
        int target = numberBuffer;
        clearNumber();
        if (target >= 1 && target <= repo.size()) {
            int newIndex = target - 1;
            if (newIndex == index) {
                showInfo(true);
            } else {
                switchTo(newIndex);
            }
        } else {
            Ui.toast(getApplicationContext(), "频道 " + target + " 不存在（共 " + repo.size() + " 个频道）");
        }
    }

    private void clearNumber() {
        numberActive = false;
        numberBuffer = 0;
        numberBox.setVisibility(View.GONE);
        handler.removeCallbacks(numberTimeout);
    }

    private void updateToggleLabel() {
        if (toggleBtn != null) toggleBtn.setText(pausedByUser ? "继续播放" : "暂停");
    }

    private void updateLoadingSpeed() {
        if (loadingText == null) return;
        String base = loadingBaseText == null ? "" : loadingBaseText;
        boolean loading = !pausedByUser
                && (state == PlayerController.State.LOADING || state == PlayerController.State.IDLE);
        if (loading && controller != null) {
            loadingText.setText(base + "\n缓冲速度 " + controller.speedText());
        } else {
            loadingText.setText(base);
        }
    }

    private final Runnable speedRunnable = new Runnable() {
        @Override
        public void run() {
            if (loadingBox != null && loadingBox.getVisibility() == View.VISIBLE) updateLoadingSpeed();
            refreshQuality();
            handler.postDelayed(this, 500L);
        }
    };

    private void togglePlayPause() {
        if (controller == null) return;
        if (phoneGestures != null) phoneGestures.cancelTurbo();
        if (pausedByUser) {
            // 继续播放
            pausedByUser = false;
            controller.resume();
            if (state == PlayerController.State.PLAYING) {
                loadingBox.setVisibility(View.GONE);
            } else {
                loadingBox.setVisibility(View.VISIBLE);
                loadingSpinner.setVisibility(View.VISIBLE);
                loadingBaseText = "正在继续播放…";
                updateLoadingSpeed();
            }
            errorBox.setVisibility(View.GONE);
            updateToggleLabel();
            showInfo(true);
            return;
        }
        if (state == PlayerController.State.ERROR) {
            retryFromError();
            return;
        }
        // 暂停：保留控制条 / 暂停提示，方便看到「按 OK 继续播放」
        pausedByUser = true;
        controller.pause();
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        loadingBaseText = compact ? "已暂停 · 点击「继续播放」或双击屏幕继续" : "已暂停 · 按 OK 继续播放";
        updateLoadingSpeed();
        updateToggleLabel();
        showInfo(false);
    }

    // ------------------------------------------------------------------ video quality

    /** 切频道 / 重新进入播放时回到默认策略：多档清晰度自动固定最高档。 */
    private void resetQuality() {
        qualityPick = 0;
        qualityPinned = false;
        if (qualityBtn != null) qualityBtn.setText("清晰度 自动");
    }

    /** 每 500ms 跟随播放器轨道刷新清晰度标签；尚未手动选择时把多档清晰度默认固定到最高档。 */
    private void refreshQuality() {
        androidx.media3.common.Player p = controller == null ? null : controller.getPlayer();
        if (p == null) return;
        if (qualityPick == 0 && !qualityPinned) {
            java.util.List<VideoQuality.Option> opts = VideoQuality.options(p);
            if (opts.size() > 1) {
                qualityPinned = VideoQuality.apply(p, opts.get(0).height);
            }
        }
        if (qualityBtn != null) {
            // 优先用已选视频轨道，其次用解码输出尺寸：始终把当前清晰度显示在底栏按钮上
            int[] sz = VideoQuality.selectedSize(p);
            String text = sz[1] > 0 ? "清晰度 " + VideoQuality.label(sz[0], sz[1]) : "清晰度 自动";
            if (!text.contentEquals(qualityBtn.getText())) qualityBtn.setText(text);
        }
    }

    private void showQualityDialog() {
        final androidx.media3.common.Player p = controller == null ? null : controller.getPlayer();
        final java.util.List<VideoQuality.Option> opts = VideoQuality.options(p);
        final int[] sz = VideoQuality.selectedSize(p);
        if (opts.size() <= 1) {
            if (opts.isEmpty()) {
                Ui.toast(getApplicationContext(), sz[1] > 0
                        ? "当前视频清晰度：" + VideoQuality.detailLabel(sz[0], sz[1])
                        : "当前视频暂无可选清晰度");
            } else {
                VideoQuality.Option o = opts.get(0);
                int w = o.width > 0 ? o.width : (o.height == sz[1] ? sz[0] : 0);
                Ui.toast(getApplicationContext(), "当前视频仅提供 " + VideoQuality.detailLabel(w, o.height) + " 一档清晰度");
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
                if (which < 0 || which >= opts.size()) return;
                VideoQuality.Option o = opts.get(which);
                qualityPick = o.height;
                qualityPinned = true;
                if (VideoQuality.apply(p, o.height)) {
                    int w = o.width > 0 ? o.width : (o.height == sz[1] ? sz[0] : 0);
                    Ui.toast(getApplicationContext(), "已切换到 " + VideoQuality.detailLabel(w, o.height));
                }
            }
        });
    }

    // ------------------------------------------------------------------ 电视遥控器：倍速 / 清晰度底栏 & 频道选择面板

    /** 当前焦点是否在底栏「倍速 / 清晰度」按钮上（仅电视端）。 */
    private boolean isBarFocused() {
        return !compact && ((speedBtn != null && speedBtn.hasFocus()) || (qualityBtn != null && qualityBtn.hasFocus()));
    }

    /**
     * makeNonFocusable(root) 会把整棵视图树设为 FOCUS_BLOCK_DESCENDANTS；对需要被遥控器聚焦的
     * 控件（底栏按钮 / 频道面板网格）沿祖先链恢复 AFTER_DESCENDANTS，让焦点能落到这些控件上。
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
        handler.removeCallbacks(hideRunnable);
        showInfo(false);
        handler.removeCallbacks(hideRunnable);
        // 只有按下 ↓ 时才打开底栏焦点路径，进入播放时不预先落焦点
        allowFocusPath(speedBtn);
        speedBtn.requestFocus();
    }

    private void clearTvFocus() {
        // 先屏蔽底栏焦点可达性且不再恢复：clearFocus() 后焦点不会自动重新分配给「倍速」，
        // 退出底栏 / 关闭频道面板后要保持无焦点状态，下次需再按 ↓ 才进入底栏。
        if (bottomBar != null) {
            bottomBar.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
        View f = getCurrentFocus();
        if (f != null) f.clearFocus();
    }

    /** 倍速短标签，如 "1.0x" / "0.75x" / "1.25x"。 */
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
        if (speedBtn != null) speedBtn.setText("倍速 " + speedLabel(liveSpeed));
    }

    /** 直播底栏「倍速」：选择后持久保存（play_speed），下次进入直播 / 影视播放沿用（默认 1.0x）。 */
    private void showSpeedDialog() {
        int checked = 2;
        for (int i = 0; i < PlaybackPrefs.SPEED_VALUES.length; i++) {
            if (Math.abs(PlaybackPrefs.SPEED_VALUES[i] - liveSpeed) < 0.001f) {
                checked = i;
                break;
            }
        }
        AppDialog.singleChoice(this, "直播倍速", PlaybackPrefs.SPEED_LABELS, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= PlaybackPrefs.SPEED_VALUES.length) return;
                applyLiveSpeed(PlaybackPrefs.SPEED_VALUES[which]);
            }
        });
    }

    private void applyLiveSpeed(float v) {
        liveSpeed = v;
        if (prefs != null) prefs.setSpeed(v);
        if (controller != null) controller.setPlaybackSpeed(v);
        updateSpeedLabel();
        Log.w(TAG, "live playback speed=" + v);
        Ui.toast(getApplicationContext(), "直播倍速 " + speedLabel(v));
        if (!isBarFocused()) showInfo(true);
    }

    // ------------------------------------------------------------------ 电视遥控器长按 ← / → 快退 / 快进

    /** 只有播放器给出了有效时长（可回看 / 时移）才允许长按快退快进；纯直播流时长未知时长按不做事，松开也不换台。 */
    private boolean canScrub() {
        if (controller == null) return false;
        androidx.media3.common.Player p = controller.getPlayer();
        if (p == null || state == PlayerController.State.ERROR) return false;
        try {
            return p.getDuration() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void beginScrub(int dir) {
        handler.removeCallbacks(scrubStartRunnable);
        seekPending = false;
        pendingDir = 0;
        if (dir == 0 || !canScrub()) return;
        androidx.media3.common.Player p = controller.getPlayer();
        long pos = 0, dur = 0;
        try {
            pos = p.getCurrentPosition();
            dur = p.getDuration();
        } catch (Throwable ignored) {}
        if (dur <= 0) return;
        scrubbing = true;
        scrubDir = dir;
        scrubStartPosMs = Math.max(0L, Math.min(dur, pos));
        scrubTargetMs = scrubStartPosMs;
        scrubDurationMs = dur;
        scrubStartWall = SystemClock.uptimeMillis();
        try {
            p.setPlayWhenReady(false); // 按住期间画面停在目标位置，松开后再继续播放
        } catch (Throwable ignored) {}
        handler.removeCallbacks(hideRunnable);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        renderScrubUi(dur);
        handler.removeCallbacks(scrubTick);
        handler.postDelayed(scrubTick, ScrubCurve.TICK_MS);
    }

    private void renderScrubUi(long dur) {
        if (loadingText == null) return;
        long held = Math.max(0L, SystemClock.uptimeMillis() - scrubStartWall);
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.GONE);
        loadingText.setText((scrubDir < 0 ? "快退  " : "快进  ") + fmt(scrubTargetMs)
                + "  " + ScrubCurve.speedLabel(held) + "\n松开播放");
    }

    /** 松开按键：跳到目标位置并继续播放；resume=false 仅取消状态（出错 / 退出 / 时长失效）。 */
    private void finishScrub(boolean resume) {
        if (!scrubbing) return;
        long target = scrubTargetMs;
        int dir = scrubDir;
        scrubbing = false;
        scrubDir = 0;
        handler.removeCallbacks(scrubTick);
        androidx.media3.common.Player p = controller == null ? null : controller.getPlayer();
        if (p == null || !resume) {
            loadingBox.setVisibility(View.GONE);
            return;
        }
        pausedByUser = false;
        try {
            p.seekTo(target);
            p.setPlayWhenReady(true);
        } catch (Throwable ignored) {}
        loadingBox.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);
        loadingBaseText = "正在继续播放…";
        updateLoadingSpeed();
        updateToggleLabel();
        if (dir != 0) Ui.toast(getApplicationContext(), (dir < 0 ? "已快退到 " : "已快进到 ") + fmt(target));
        showInfo(true);
    }

    private void abortScrub() {
        handler.removeCallbacks(scrubStartRunnable);
        handler.removeCallbacks(scrubTick);
        seekPending = false;
        pendingDir = 0;
        scrubbing = false;
        scrubDir = 0;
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

    // ------------------------------------------------------------------ 频道选择面板（电视端 MENU / ↑）

    private void buildChannelPanel(FrameLayout root) {
        channelPanel = new FrameLayout(this);
        channelPanel.setBackgroundColor(pal.panelScrim);
        channelPanel.setClickable(true);
        channelPanel.setVisibility(View.GONE);
        channelPanel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideChannelPanel(); }
        });
        root.addView(channelPanel, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout card = new LinearLayout(this);
        panelCard = card;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(pal.panelCard, 22, pal.panelStroke, 1.2f, this));
        card.setPadding(Ui.dp(this, 24), Ui.dp(this, 18), Ui.dp(this, 24), Ui.dp(this, 16));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, Ui.dp(this, 470), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        panelBaseL = Ui.dp(this, 36);
        panelBaseR = Ui.dp(this, 36);
        panelBaseB = Ui.dp(this, 22);
        clp.leftMargin = panelBaseL;
        clp.rightMargin = panelBaseR;
        clp.bottomMargin = panelBaseB;
        channelPanel.addView(card, clp);

        LinearLayout pHead = new LinearLayout(this);
        pHead.setOrientation(LinearLayout.HORIZONTAL);
        pHead.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(pHead, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        TextView title = Ui.tv(this, "频道列表", 19f, pal.text, 700);
        pHead.addView(title, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        panelCount = Ui.tv(this, "", 12.5f, pal.panelCountText, 500);
        panelCount.setBackground(Ui.round(pal.panelCountBg, 16, this));
        panelCount.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        pHead.addView(panelCount);

        panelSpan = 7;
        panelGrid = new RecyclerView(this);
        panelLm = new GridLayoutManager(this, panelSpan);
        panelGrid.setLayoutManager(panelLm);
        panelGrid.setItemAnimator(null);
        panelGrid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        panelGrid.setClipToPadding(false);
        panelGrid.setPadding(0, Ui.dp(this, 12), 0, 0);
        panelAdapter = new ChannelPanelAdapter();
        panelGrid.setAdapter(panelAdapter);
        LinearLayout.LayoutParams pglp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        pglp.topMargin = Ui.dp(this, 2);
        card.addView(panelGrid, pglp);
        // 让面板网格内的频道按钮可以被遥控器聚焦
        allowFocusPath(panelGrid);
    }

    private void showChannelPanel() {
        if (channelPanel == null || repo.size() == 0 || panelVisible) return;
        panelVisible = true;
        showInfo(false);
        handler.removeCallbacks(hideRunnable);
        clearNumber();
        panelCount.setText("共 " + repo.size() + " 个频道");
        panelAdapter.notifyDataSetChanged();
        channelPanel.setVisibility(View.VISIBLE);
        panelGrid.scrollToPosition(index);
        panelGrid.post(new Runnable() {
            @Override
            public void run() {
                if (!panelVisible) return;
                RecyclerView.ViewHolder vh = panelGrid.findViewHolderForAdapterPosition(index);
                if (vh != null) {
                    vh.itemView.requestFocus();
                } else {
                    panelGrid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!panelVisible) return;
                            RecyclerView.ViewHolder vh2 = panelGrid.findViewHolderForAdapterPosition(index);
                            if (vh2 != null) vh2.itemView.requestFocus();
                            else panelGrid.requestFocus();
                        }
                    }, 80);
                }
            }
        });
    }

    private void hideChannelPanel() {
        if (!panelVisible) return;
        panelVisible = false;
        if (channelPanel != null) channelPanel.setVisibility(View.GONE);
        clearTvFocus();
        if (state == PlayerController.State.ERROR) {
            handler.removeCallbacks(hideRunnable);
        } else if (infoVisible) {
            handler.removeCallbacks(hideRunnable);
            handler.postDelayed(hideRunnable, 4200L);
        }
    }

    private class ChannelPanelAdapter extends RecyclerView.Adapter<ChannelPanelHolder> {
        @NonNull
        @Override
        public ChannelPanelHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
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
            final ChannelPanelHolder h = new ChannelPanelHolder(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p < 0 || p >= repo.size()) return;
                    hideChannelPanel();
                    if (p != index) {
                        switchTo(p);
                    } else {
                        showInfo(true);
                    }
                }
            });
            chip.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int p = h.getBindingAdapterPosition();
                    if (p < 0) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && p < panelSpan) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && p + panelSpan >= repo.size()) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && p % panelSpan == 0) return true;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                            && (p % panelSpan == panelSpan - 1 || p == repo.size() - 1)) return true;
                    return false;
                }
            });
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull ChannelPanelHolder h, int position) {
            TextView chip = (TextView) h.itemView;
            Channel ch = repo.get(position);
            chip.setText(num3(position + 1) + "  " + ch.name);
            chip.setSelected(position == index);
        }

        @Override
        public int getItemCount() {
            return repo.size();
        }
    }

    private static class ChannelPanelHolder extends RecyclerView.ViewHolder {
        ChannelPanelHolder(View v) {
            super(v);
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // 频道选择面板打开时：列表 / 网格自己处理方向与 OK，BACK / MENU 关闭面板
        if (panelVisible) {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU)) {
                hideChannelPanel();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        // 数字键直达频道 / 遥控器频道键 / 媒体播放暂停键：任何焦点状态下都生效
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean repeat = event.getRepeatCount() > 0;
            if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                if (!repeat) onDigit(code - KeyEvent.KEYCODE_0);
                return true;
            }
            if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) {
                if (!repeat) onDigit(code - KeyEvent.KEYCODE_NUMPAD_0);
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                if (!repeat) stepChannel(1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                if (!repeat) stepChannel(-1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                if (!repeat) togglePlayPause();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DEL) {
                if (numberActive) {
                    numberBuffer = numberBuffer / 10;
                    if (numberBuffer <= 0) clearNumber();
                    else numberText.setText("输入频道  " + numberBuffer);
                }
                return true;
            }
        }
        // 电视端底栏焦点：← → 短按在「倍速 / 清晰度」间移动，长按快退 / 快进；OK 交给按钮打开选择框，↑ / 返回回到画面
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
                    showChannelPanel();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                    return super.dispatchKeyEvent(event);
                }
                // 其他按键：先取消底栏焦点，再按画面上的按键逻辑处理
                clearTvFocus();
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                return super.dispatchKeyEvent(event);
            } else {
                return true;
            }
        }
        // 电视端 ← / →：短按（松开时）换台；长按快退 / 快进，松开后从目标位置继续播放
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
                    // 部分遥控器长按连续发重复事件：提前进入快退 / 快进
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
                    stepChannel(dir);
                }
                return true;
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean repeat = event.getRepeatCount() > 0;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (!repeat) stepChannel(-1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (!repeat) stepChannel(1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                // 电视遥控器 OK：播放 / 暂停（出错时重试；数字输入中确认频道）；手机保留点按切换信息栏
                if (!repeat) {
                    if (numberActive) commitNumber();
                    else if (compact) onOkPressed();
                    else togglePlayPause();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (!repeat) {
                    if (!compact) {
                        // 电视端：↓ 移到底栏选倍速 / 清晰度；↑ 打开频道选择面板
                        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                            focusTvBar();
                        } else {
                            showChannelPanel();
                        }
                    } else if (!infoVisible) {
                        showInfo(true);
                    } else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        showQualityDialog();
                    }
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                if (!repeat) {
                    // 电视端菜单键弹出频道选择面板（选择集数逻辑与影视点播一致）
                    if (!compact) showChannelPanel();
                    else showQualityDialog();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (panelVisible) {
            hideChannelPanel();
            return;
        }
        if (isBarFocused()) {
            clearTvFocus();
            showInfo(true);
            return;
        }
        Intent data = new Intent();
        if (channel != null) {
            data.putExtra(EXTRA_CHANNEL_ID, channel.id);
            setResult(RESULT_OK, data);
        } else {
            setResult(RESULT_CANCELED);
        }
        finish();
    }
}
