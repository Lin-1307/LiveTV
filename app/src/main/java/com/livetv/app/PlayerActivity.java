package com.livetv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.DisplayCutout;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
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

import java.util.Locale;

/**
 * Fullscreen live player: real HLS playback, ←/→ channel zapping, OK toggles play / pause (retries on error),
 * ↑↓ shows the info bar / opens the quality picker, number keys jump to a channel, BACK exits and returns
 * the selected channel to MainActivity. The info bars auto-hide while playing and never need OK to toggle.
 */
@UnstableApi
public class PlayerActivity extends Activity {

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

    private TextView topIcon, topName, topStatus, topClock, toggleBtn, qualityBtn;
    private ProgressBar loadingSpinner;
    private TextView bottomNumber, bottomDesc;
    private TextView zapIcon, zapName, zapSub;
    private TextView loadingText, errorTitle, errorDetail, errorHint;
    private TextView numberText;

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

    // ---- notch / punch-hole / gesture-bar safe area (video stays full-bleed behind system UI)
    private View rootView;
    private int topBaseL, topBaseT, topBaseR, topBaseB;
    private int bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB;
    private int zapBaseLeft, zapBaseBottom, numberBaseTop, numberBaseRight;
    private int safeL, safeT, safeR, safeB;

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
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

    private final PlayerController.Listener controllerListener = new PlayerController.Listener() {
        @Override
        public void onPlayerState(PlayerController.State st, Channel ch, int lineIndex, int lineTotal, String why) {
            if (ch == null || channel == null || !ch.id.equals(channel.id)) return;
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
                pausedByUser = false;
                updateToggleLabel();
                loadingBox.setVisibility(View.GONE);
                errorBox.setVisibility(View.VISIBLE);
                errorTitle.setText("线路暂时不可用");
                errorDetail.setText(why == null || why.isEmpty() ? "所有备用线路均无法连接" : why);
                errorHint.setText(compact ? "点按屏幕重试 · 左右滑动切换频道 · 返回键退出" : "按 OK 重试 · 按 ← → 切换其他频道 · 返回键退出");
                topStatus.setText("线路不可用");
                zapSub.setText("频道 " + num3(index + 1) + " · 信号中断");
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
        handler.removeCallbacks(clockRunnable);
        handler.post(clockRunnable);
        handler.removeCallbacks(speedRunnable);
        handler.postDelayed(speedRunnable, 500L);
        if (channel == null) return;
        if (controller == null) {
            controller = new PlayerController(this, playerView, controllerListener);
        }
        resetQuality();
        state = PlayerController.State.IDLE;
        controller.play(channel);
        showInfo(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_CHANNEL_INDEX, index);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(clockRunnable);
        handler.removeCallbacks(hideRunnable);
        handler.removeCallbacks(numberTimeout);
        handler.removeCallbacks(speedRunnable);
        numberActive = false;
        numberBox.setVisibility(View.GONE);
        if (phoneGestures != null) phoneGestures.dismiss();
        if (controller != null) {
            controller.release();
            controller = null;
        }
        super.onPause();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(0xFF000000);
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
        root.addView(playerView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // touch: tap toggles info / retries, swipe left-right zaps channels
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

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Ui.dp(PlayerActivity.this, 60) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    stepChannel(dx < 0 ? 1 : -1);
                    return true;
                }
                return false;
            }
        });
        // 手机横屏全屏手势：左半屏上下=亮度、右半屏上下=音量；直播没有进度条，水平滑动仍交给原逻辑换台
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
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xD9000000, 0x00000000}));
        FrameLayout.LayoutParams tblp = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(topBar, tblp);

        topIcon = new TextView(this);
        topIcon.setGravity(Gravity.CENTER);
        topIcon.setBackground(Ui.round(0xFF1E293B, 13, this));
        topIcon.setTextColor(0xFF9BB9DF);
        topIcon.setTypeface(Ui.font(this, 700));
        topIcon.setTextSize(18f);
        topIcon.setIncludeFontPadding(false);
        topIcon.setSingleLine(true);
        topBar.addView(topIcon, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));

        LinearLayout topCol = new LinearLayout(this);
        topCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tclp.leftMargin = Ui.dp(this, 14);
        topBar.addView(topCol, tclp);

        topName = Ui.tv(this, "", 18f, 0xFFFFFFFF, 600);
        topCol.addView(topName);
        topStatus = Ui.tv(this, "", 12.5f, 0xFFD6E0EB, 400);
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tslp.topMargin = Ui.dp(this, 4);
        topCol.addView(topStatus, tslp);

        topClock = Ui.tv(this, "00:00", 15f, 0xFFEEF3F9, 500);
        topBar.addView(topClock);

        // ---- bottom bar
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBaseL = side; bottomBaseR = side;
        bottomBaseT = Ui.dp(this, compact ? 12 : 20); bottomBaseB = Ui.dp(this, compact ? 12 : 20);
        bottomBar.setPadding(bottomBaseL, bottomBaseT, bottomBaseR, bottomBaseB);
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xE6000000}));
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
        bottomNumber.setTextColor(0xFF8BB0E5);
        bottomNumber.setTypeface(Ui.font(this, 600));
        bottomNumber.setTextSize(13.5f);
        bottomNumber.setIncludeFontPadding(false);
        bottomNumber.setSingleLine(true);
        bottomNumber.setGravity(Gravity.CENTER);
        bottomNumber.setBackground(Ui.round(0xFF1E2A3A, 16, this));
        bottomNumber.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        bottomRow.addView(bottomNumber, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        bottomDesc = Ui.tv(this, "", 14f, 0xFFEEF3F9, 500);
        LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        bdlp.leftMargin = Ui.dp(this, 12);
        bottomRow.addView(bottomDesc, bdlp);

        // 清晰度：显示当前档位，点击 / 按 ↓（信息栏展开时）/ 菜单键打开选择框
        qualityBtn = new TextView(this);
        qualityBtn.setText("清晰度");
        qualityBtn.setTextColor(0xFF8BB0E5);
        qualityBtn.setTypeface(Ui.font(this, 600));
        qualityBtn.setTextSize(13.5f);
        qualityBtn.setIncludeFontPadding(false);
        qualityBtn.setSingleLine(true);
        qualityBtn.setGravity(Gravity.CENTER);
        qualityBtn.setBackground(Ui.round(0xFF1E2A3A, 16, this));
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

            TextView prev = Ui.touchButton(this, "‹ 上一台");
            prev.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepChannel(-1); showInfo(true); }
            });
            touchRow.addView(prev, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            toggleBtn = Ui.touchButton(this, "暂停");
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(this, 8);
            toggleBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { togglePlayPause(); }
            });
            touchRow.addView(toggleBtn, tlp);

            TextView next = Ui.touchButton(this, "下一台 ›");
            LinearLayout.LayoutParams nlp2 = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            nlp2.leftMargin = Ui.dp(this, 8);
            next.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stepChannel(1); showInfo(true); }
            });
            touchRow.addView(next, nlp2);

            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(this, 8);
            TextView hints = Ui.tv(this, "点按屏幕显示 / 隐藏信息 · 左右滑动换台 · 失败时点按屏幕重试", 12f, 0xFF9FB2C8, 400);
            bottomHints = hints;
            bottomBar.addView(hints, hlp);
        } else {
            TextView hints = Ui.tv(this, "← → 换台   ·   OK 播放 / 暂停   ·   ↑↓ / 菜单键 清晰度   ·   数字键 直达频道   ·   返回 退出全屏", 12.5f, 0xFF9FB2C8, 400);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(this, 12);
            bottomBar.addView(hints, hlp);
        }

        // ---- zapping overlay (channel switch card)
        zapOverlay = new LinearLayout(this);
        zapOverlay.setOrientation(LinearLayout.HORIZONTAL);
        zapOverlay.setGravity(Gravity.CENTER_VERTICAL);
        zapOverlay.setBackground(Ui.roundStroke(0xE612151C, 24, 0x332F4B6E, 1.2f, this));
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
        zapIcon.setBackground(Ui.round(0xFF1E293B, 16, this));
        zapIcon.setTextColor(0xFF9BB9DF);
        zapIcon.setTypeface(Ui.font(this, 700));
        zapIcon.setTextSize(24f);
        zapIcon.setIncludeFontPadding(false);
        zapIcon.setSingleLine(true);
        zapOverlay.addView(zapIcon, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));

        LinearLayout zapCol = new LinearLayout(this);
        zapCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams zclp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        zclp.leftMargin = Ui.dp(this, 16);
        zapOverlay.addView(zapCol, zclp);

        zapName = Ui.tv(this, "", 26f, 0xFFFFFFFF, 700);
        zapCol.addView(zapName);
        zapSub = Ui.tv(this, "", 13.5f, 0xFF8BB0E5, 500);
        LinearLayout.LayoutParams zslp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        zslp.topMargin = Ui.dp(this, 6);
        zapCol.addView(zapSub, zslp);

        // ---- loading overlay
        loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.VERTICAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setBackgroundColor(0x66000000);
        loadingBox.setClickable(false);
        // 放在控制条下层，暂停遮罩不会挡住「继续播放」按钮
        root.addView(loadingBox, 1, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        loadingSpinner = new ProgressBar(this);
        loadingSpinner.setIndeterminate(true);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        loadingBox.addView(loadingSpinner, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        loadingText = Ui.tv(this, "正在连接直播线路…", 14.5f, 0xFFEEF3F9, 500);
        loadingText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ltlp.topMargin = Ui.dp(this, 14);
        loadingBox.addView(loadingText, ltlp);

        // ---- error overlay
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        errorBox.setPadding(Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40), Ui.dp(this, compact ? 20 : 60), Ui.dp(this, 40));
        errorBox.setBackgroundColor(0x99000000);
        errorBox.setVisibility(View.GONE);
        root.addView(errorBox, 2, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        errorTitle = Ui.tv(this, "线路暂时不可用", 24f, 0xFFFFFFFF, 700);
        errorTitle.setGravity(Gravity.CENTER);
        errorBox.addView(errorTitle);

        errorDetail = Ui.multiTv(this, "", 14f, 0xFFB7C6D8, 400);
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setMaxWidth(Ui.dp(this, compact ? 300 : 760));
        errorDetail.setLineSpacing(Ui.dp(this, 4), 1f);
        LinearLayout.LayoutParams edlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        edlp.topMargin = Ui.dp(this, 12);
        errorBox.addView(errorDetail, edlp);

        errorHint = Ui.tv(this, "按 OK 重试 · 按 ← → 切换其他频道 · 返回键退出", 13.5f, 0xFF8BB0E5, 500);
        errorHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ehlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ehlp.topMargin = Ui.dp(this, 18);
        errorBox.addView(errorHint, ehlp);

        // ---- number input box
        numberBox = new LinearLayout(this);
        numberBox.setOrientation(LinearLayout.HORIZONTAL);
        numberBox.setGravity(Gravity.CENTER_VERTICAL);
        numberBox.setBackground(Ui.roundStroke(0xF212151C, 18, Ui.ACCENT, 1.6f, this));
        numberBox.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        numberBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        numberBaseTop = Ui.dp(this, 84);
        numberBaseRight = Ui.dp(this, 34);
        nlp.topMargin = numberBaseTop;
        nlp.rightMargin = numberBaseRight;
        root.addView(numberBox, nlp);

        numberText = new TextView(this);
        numberText.setTextColor(0xFFFFFFFF);
        numberText.setTypeface(Ui.font(this, 600));
        numberText.setTextSize(19f);
        numberText.setIncludeFontPadding(false);
        numberText.setSingleLine(true);
        numberBox.addView(numberText);

        // 手机横屏（全屏直播）：压紧底栏，避免换台卡片与频道信息行叠在一起
        applyCompactLayout();
        // keep overlays from stealing focus
        makeNonFocusable(root);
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
            zapIcon.setTextSize(land ? 18f : 24f);
        }
        if (zapName != null) zapName.setTextSize(land ? 20f : 26f);
        if (zapSub != null) zapSub.setTextSize(land ? 12f : 13.5f);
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
        topIcon.setTextSize(len >= 4 ? 11.5f : (len == 3 ? 14f : 18f));
        topIcon.setText(channel.logo);
        topName.setText(channel.name);

        zapIcon.setTextSize(len >= 4 ? 17f : (len == 3 ? 21f : 25f));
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
        if (qualityBtn != null) qualityBtn.setText("清晰度");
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
        int h = VideoQuality.selectedHeight(p);
        if (h > 0 && qualityBtn != null) {
            String label = VideoQuality.label(h);
            if (!label.contentEquals(qualityBtn.getText())) qualityBtn.setText(label);
        }
    }

    private void showQualityDialog() {
        final androidx.media3.common.Player p = controller == null ? null : controller.getPlayer();
        final java.util.List<VideoQuality.Option> opts = VideoQuality.options(p);
        if (opts.size() <= 1) {
            Ui.toast(getApplicationContext(), opts.isEmpty() ? "当前视频暂无可选清晰度"
                    : "当前视频仅提供 " + opts.get(0).label + " 一档清晰度");
            return;
        }
        int cur = qualityPick > 0 ? qualityPick : VideoQuality.selectedHeight(p);
        int checked = 0;
        String[] labels = new String[opts.size()];
        for (int i = 0; i < opts.size(); i++) {
            labels[i] = opts.get(i).label + (i == 0 ? "（最高）" : "");
            if (opts.get(i).height == cur) checked = i;
        }
        AppDialog.singleChoice(this, "视频清晰度", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= opts.size()) return;
                VideoQuality.Option o = opts.get(which);
                qualityPick = o.height;
                qualityPinned = true;
                if (VideoQuality.apply(p, o.height)) {
                    Ui.toast(getApplicationContext(), "已切换到 " + o.label);
                }
            }
        });
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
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
                    if (!infoVisible) showInfo(true);
                    else if (code == KeyEvent.KEYCODE_DPAD_DOWN) showQualityDialog();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                if (!repeat) showQualityDialog();
                return true;
            }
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
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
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
