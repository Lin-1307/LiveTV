package com.livetv.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 云视TV home page, restyled after the 噜噜TV design: navy backdrop + glow, header with the 云视TV logo,
 * 当前源 source chip, 搜索 chip and clock (再次点击已选中的栏目标签即可刷新对应栏目), pill nav (直播 / 推荐 / 历史 /
 * 电影 / 电视剧 / 综艺 / 动漫 / … / 全部分类 / 下载 / 我的源 / 设置), 2:3 poster cards with line-health badges,
 * a focusable "show/hide unavailable" toggle, a 我的源 manager, a 下载 manager (离线下载任务 + 本地播放入口),
 * an empty state with the same actions.
 * The 直播 pill hosts the existing LiveTabView (preview + channel list + fullscreen player) and
 * the 设置 pill hosts SettingsTabView. The inline detail view (play lines + episode grid) and
 * playback hand-off are unchanged.
 */
public class VodTabView extends FrameLayout {

    public interface Listener {
        /** DPAD_DOWN on the bottom-most item: hand focus to the category nav pills. */
        void onExitToNav();

        /** 搜索 chip in the header. */
        void onOpenSearch();

        /** 从搜索结果进入的详情返回到列表时触发：恢复此前隐藏的搜索结果弹窗。 */
        void onReturnToSearch();
    }

    private static final String TAG = "LiveTV";
    private static final int ST_IDLE = 0;
    private static final int ST_LOADING = 1;
    private static final int ST_READY = 2;
    private static final int ST_ERROR = 3;
    private static final int SPAN_TV = 6;

    // responsive layout: phones (smallest width < 600dp) get compact paddings, fewer columns,
    // a two-row header, wrapped action buttons, a stacked scrollable detail page and touch hints.
    private boolean compact = false;
    private boolean portrait = false;
    private int gridSpan = SPAN_TV;
    private int epSpan = SPAN_TV;

    // rows of the browse RecyclerView
    private static final int ROW_HEAD_CONTINUE = 0;
    private static final int ROW_CONTINUE = 1;
    private static final int ROW_HEAD_MAIN = 2;
    private static final int ROW_CARD = 3;
    private static final int ROW_FOOTER = 4;
    private static final int ROW_HINT = 5;

    // state overlay kinds
    private static final int STATE_EMPTY = 0;
    private static final int STATE_LOADING = 1;
    private static final int STATE_ERROR = 2;

    // nav pill ids
    private static final String NAV_ALL = "ALL";
    private static final String NAV_MORE = "MORE";
    private static final String NAV_MINE = "MINE";
    private static final String NAV_LIVE = "LIVE";
    private static final String NAV_SETTINGS = "SETTINGS";
    private static final String NAV_HISTORY = "HISTORY";
    private static final String NAV_DOWNLOADS = "DOWNLOADS";

    private static final Set<String> MAIN_NAMES = new HashSet<>(Arrays.asList(
            "电影", "电视剧", "连续剧", "综艺", "动漫", "纪录片", "记录片", "体育", "体育赛事",
            "短剧", "爽文短剧", "预告片", "伦理片", "伦理", "资讯", "演唱会"));

    private static final String HINT_EMPTY_DESC =
            "第三方源失效是常态。你可以导入热门配置，或检查已保存源的连通性，而不是面对一片空白。";

    /** Max class pills between 历史 and 全部分类 so 下载 / 我的源 / 设置 stay visible on a 1920px screen. */
    private static final int MAX_TOP_PILLS = 7;

    private final VodRepository repo;
    private final PlaybackPrefs prefs;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);

    // ================================================================ browse state
    private GradientDrawable backdrop;
    private LinearLayout browseView;
    private LinearLayout headerWrap, headerRow1, headerRow2;
    private LinearLayout logoGroup;
    private ImageView logoIcon;
    private TextView logoView;
    private View headerSpacer1, headerSpacer2;
    private final List<View> kbdHints = new ArrayList<>();
    private LinearLayout sourceChip;
    private View sourceDot;
    private TextView sourceChipText;
    private TextView searchChip;
    private TextView clockView;
    private HorizontalScrollView navScroll;
    private LinearLayout navRow;
    private final List<TextView> navPills = new ArrayList<>();
    private final List<String> navIds = new ArrayList<>();

    private FrameLayout mainArea;
    private LiveTabView liveTab;
    private SettingsTabView settingsTab;
    private boolean liveMode = false;
    private boolean settingsMode = false;
    private boolean homeResumed = false;
    private RecyclerView grid;
    private GridLayoutManager gridLm;
    private RowAdapter gridAdapter;
    private final List<Row> rows = new ArrayList<>();

    private LinearLayout stateBox;
    private ProgressBar stateProgress;
    private TextView stateIcon;
    private TextView stateTitle;
    private TextView stateText;
    private FlowLayout stateBtnRow;
    private final List<TextView> stateBtns = new ArrayList<>();
    private TextView statePrimary;
    private TextView statePaste;
    private TextView stateHealth;
    private int stateBoxKind = -1;

    private LinearLayout sourcesView;
    private TextView mineSummary;
    private TextView mineHot;
    private TextView minePaste;
    private TextView mineHealth;
    private FlowLayout mineActionsBox;
    private TextView mineClear;
    private final List<TextView> mineActions = new ArrayList<>();
    private RecyclerView srcList;
    private SourceAdapter srcAdapter;

    // ---- 下载栏目（离线下载任务 + 本地播放）
    private LinearLayout downloadsView;
    private TextView downloadsSummary;
    private TextView downloadsDirView;
    private TextView downloadsEmpty;
    private RecyclerView dlList;
    private DownloadAdapter dlAdapter;
    private static final Object PAYLOAD_DL_REFRESH = new Object();
    /** 下载前若缺少存储权限：先记住要执行的选集 / 下载动作，授权返回后自动继续。 */
    private Runnable pendingStorageAction;
    private boolean awaitingStorageGrant = false;

    private LinearLayout footerBar;
    private TextView footerHealth;

    // 手机端下拉刷新（仅在当前栏目内容区顶部向下拖动时触发；电视遥控端仍为再次点击已选中的栏目刷新）
    private LinearLayout pullRefView;
    private ProgressBar pullRefProgress;
    private TextView pullRefText;
    private boolean pullRefreshing = false;
    private boolean pullAwaitingLoad = false;
    private boolean pullDragging = false;
    private boolean pullTouchActive = false;
    private int pullPointerId = -1;
    private float pullDownX = 0f, pullDownY = 0f, pullDistance = 0f;
    private int pullTouchSlop = 0;
    private final Runnable pullTimeoutTask = new Runnable() {
        @Override
        public void run() {
            finishPullRefresh(false);
        }
    };
    private final Runnable pullHideTask = new Runnable() {
        @Override
        public void run() {
            hidePullIndicator();
        }
    };

    private boolean clockTicking = false;
    private boolean showDead = true;
    private boolean mineMode = false;
    /** 历史标签页：只展示观看历史 / 继续观看，不再混在推荐网格里。 */
    private boolean historyMode = false;
    /** 下载标签页：离线下载任务列表（进度 / 取消 / 重试 / 删除 / 播放已下载视频）。 */
    private boolean downloadsMode = false;

    // 电视端「从哪来到哪去」返回栈：记录切换标签 / 分类前所在的位置，BACK 时逐级原路返回。
    private static final String LOC_VOD = "VOD";
    private static final String LOC_LIVE = "LIVE";
    private static final String LOC_SETTINGS = "SETTINGS";
    private static final String LOC_MINE = "MINE";
    private static final String LOC_HISTORY = "HISTORY";
    private static final String LOC_DOWNLOADS = "DOWNLOADS";
    private final java.util.ArrayList<NavLoc> navStack = new java.util.ArrayList<>();
    private boolean restoringNav = false;
    /** 电视端「焦点落在栏目胶囊上即切换栏目」：重建标签行 / 程序化恢复焦点期间暂停，避免误切。 */
    private boolean navSuppressFocusSwitch = false;
    /** 标签行重建代数：过期的焦点切换任务据此作废。 */
    private int navRowGen = 0;

    private static final class NavLoc {
        final String mode, classId, className;

        NavLoc(String mode, String classId, String className) {
            this.mode = mode;
            this.classId = classId;
            this.className = className;
        }
    }

    private VodSource source;
    private final List<VodItem> items = new ArrayList<>();
    private int state = ST_IDLE;
    private int page = 1;
    private int pageCount = 1;
    private String selectedClassId = null;
    private String selectedClassName = "全部";
    private final List<VodApi.VodClass> allClasses = new ArrayList<>();
    private final List<VodApi.VodClass> topClasses = new ArrayList<>();
    /** Class id → group pill label (电影 / 电视剧 / 综艺 / 动漫 ...) for the pills and section title. */
    private final Map<String, String> classGroup = new HashMap<>();
    private int browseToken = 0;
    private boolean loadingMore = false;
    private String loadMoreError = null;
    private int loadMoreAnchorCol = 0;
    private int loadMoreAnchorRow = -1;
    private int loadMoreFromShown = 0;
    private boolean loadedOnce = false;
    private boolean pendingFocusGrid = false;
    /** 最近一次聚焦在列表卡片上的适配器下标；焦点离开列表时清空。 */
    private int lastGridFocusPos = -1;
    /** 主动把焦点交给顶部状态栏（直播退出 / 焦点兜底）期间为 true。 */
    private boolean headerFocusRequested = false;
    /** 正在把被 RecyclerView 布局误清掉的列表焦点还回去。 */
    private boolean restoringGridFocus = false;
    private String lastError = "";
    private final Set<String> failedIds = new HashSet<>();

    private boolean hotBusy = false;
    private boolean importBusy = false;
    private boolean healthBusy = false;
    private boolean discoverBusy = false;
    private boolean autoDiscoverStarted = false;
    private int autoSwitchCount = 0;
    // system bar / cutout insets (status bar, gesture bar, landscape notch) — content keeps clear of
    // them while the navy backdrop + top-left glow stay behind them (edge to edge immersive).
    private int insetLeft = 0, insetTop = 0, insetRight = 0, insetBottom = 0;

    // ================================================================ detail state
    private LinearLayout detailView;
    private LinearLayout detailHead, detailHeadRow1, detailTitleRow;
    private LinearLayout detailBodyHost, contentRow, detailTopRow, detailCompact, leftCol, rightCol, infoCard, groupHead;
    private NestedScrollView detailScroll;
    private ScrollView descScroll;
    private PosterBox posterBox;
    private TextView detailDescFull, groupHint;
    private TextView detailBack;
    private TextView detailTitle;
    private TextView detailBadge;
    private ImageView detailPosterImg;
    private TextView detailPosterLetter;
    private TextView detailMeta;
    private TextView detailDirector;
    private TextView detailActors;
    private TextView detailDesc;
    private TextView detailSource;
    private TextView detailGroupLabel;
    private HorizontalScrollView groupScroll;
    private LinearLayout groupRow;
    private final List<TextView> groupChips = new ArrayList<>();
    private TextView epLabel;
    /** 选集标题行：左侧 选集 文字，右侧「↓ 选集下载 / ↓ 下载本片」按钮。 */
    private LinearLayout epHeadRow;
    private TextView dlBtn;
    private RecyclerView epGrid;
    private GridLayoutManager epLm;
    private EpisodeAdapter epAdapter;
    private final List<VodItem.Episode> epItems = new ArrayList<>();
    private FrameLayout epArea;
    private LinearLayout epLoadingBox;

    private boolean detailVisible = false;
    private VodSource detailSourceObj;
    private VodItem detailItem;
    private int detailToken = 0;
    private int currentGroupIndex = 0;
    private int lastOpenedPos = 0;
    /** 当前详情是否由搜索结果打开：返回列表时优先恢复搜索结果弹窗（结果保持原样）。 */
    private boolean detailFromSearch = false;
    /** 电视端从播放器（影视 / 直播全屏）返回后：下一轮 onHomeResumed 把焦点交回当前栏目的胶囊（视频 → 栏目）。 */
    private boolean returnToNavPending = false;
    /** 2027 新年主题：背景装饰层（海报字「2027」/ 毛笔「新年快乐」/ 飘雪；其他主题为 null）。 */
    private SnowfallView snowView;

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            if (clockView == null) return;
            clockView.setText(Ui.clock(System.currentTimeMillis()));
            if (clockTicking) main.postDelayed(this, 10000L);
        }
    };

    public VodTabView(@NonNull Context c, VodRepository repo, PlaybackPrefs prefs, Listener listener) {
        super(c);
        this.repo = repo;
        this.prefs = prefs;
        this.listener = listener;
        PosterLoader.init(c);
        reconcileMetrics();
        backdrop = VodTheme.backdrop();
        setBackground(backdrop);
        if (AppTheme.festive()) {
            // 2027 新年主题：背景装饰层（海报字「2027」/ 毛笔「新年快乐」/ 飘雪），
            // 位于所有内容下方，不拦截焦点与触摸；不再使用方框徽章
            snowView = new SnowfallView(c);
            addView(snowView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        buildBrowse(c);
        buildDetail(c);
        getViewTreeObserver().addOnGlobalFocusChangeListener(new ViewTreeObserver.OnGlobalFocusChangeListener() {
            @Override
            public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                onFocusMoved(newFocus);
            }
        });
        refreshHeader();
        rebuildNavRow();
        rebuildRows();
        syncStateBox();
        updateFooter();
        for (VodRepository.HistoryEntry h : repo.history()) PinyinUtil.record(h.name);
        // 离线下载引擎（任意线程回调都会被 post 到主线程，这里再刷新下载栏目 / 提示）
        VodDownloadManager.get(c).setListener(downloadsListener);
        refreshDownloads(true);
    }

    /** 下载任务列表 / 进度变化（主线程）：下载栏目可见时就地刷新，不打断焦点。 */
    private final VodDownloadManager.Listener downloadsListener = new VodDownloadManager.Listener() {
        @Override
        public void onDownloadsChanged() {
            if (downloadsMode) refreshDownloads(false);
            if (detailVisible && !downloadsMode) refreshDetailDlButton();
        }
    };

    // ================================================================ responsive (phone) layout

    /** Recomputes compact/portrait/column counts from the current configuration. */
    private boolean reconcileMetrics() {
        Context c = getContext();
        boolean wasCompact = compact;
        int oldSpan = gridSpan;
        compact = Ui.isCompact(c);
        portrait = Ui.isPortrait(c);
        gridSpan = compact ? (portrait ? 3 : 5) : SPAN_TV;
        epSpan = compact ? (portrait ? 4 : SPAN_TV) : SPAN_TV;
        return wasCompact != compact || oldSpan != gridSpan;
    }

    /** Called by the host activity after a configuration change (rotation). */
    public void onConfigChanged() {
        boolean spanChanged = reconcileMetrics();
        applyHeaderLayout();
        applyBrowseLayout();
        if (spanChanged) {
            rebuildNavRow();
            gridLm.setSpanCount(gridSpan);
            if (gridAdapter != null) gridAdapter.notifyDataSetChanged();
        }
        applyDetailLayout();
        if (liveTab != null) {
            liveTab.onConfigChanged();
            liveTab.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
        if (settingsTab != null) {
            settingsTab.onConfigChanged();
            settingsTab.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
    }

    /**
     * Edge-to-edge: the window draws behind the transparent status / navigation bars and cutouts;
     * this pads the interactive content by the reported insets while the backdrop stays full-bleed.
     */
    public void applyWindowInsets(int left, int top, int right, int bottom) {
        insetLeft = Math.max(0, left);
        insetTop = Math.max(0, top);
        insetRight = Math.max(0, right);
        insetBottom = Math.max(0, bottom);
        applyHeaderLayout();
        applyBrowseLayout();
        applyDetailLayout();
        if (liveTab != null) {
            liveTab.onConfigChanged();
            liveTab.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
        if (settingsTab != null) {
            settingsTab.onConfigChanged();
            settingsTab.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
    }

    private static void detachFromParent(View v) {
        if (v == null) return;
        ViewParent p = v.getParent();
        if (p instanceof ViewGroup) ((ViewGroup) p).removeView(v);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        VodTheme.placeBackdrop(backdrop, w, h);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        clockTicking = true;
        main.removeCallbacks(clockTick);
        main.post(clockTick);
        VodDownloadManager.get(getContext()).setListener(downloadsListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        clockTicking = false;
        main.removeCallbacks(clockTick);
        try {
            VodDownloadManager.get(getContext()).clearListener(downloadsListener);
        } catch (Throwable ignored) {}
        super.onDetachedFromWindow();
    }

    // ================================================================ home modes (推荐 / 直播 / 设置)

    /** Adds the existing live TV view and settings view behind the 直播 / 设置 pills. */
    public void attachTabs(LiveTabView live, SettingsTabView settings) {
        this.liveTab = live;
        this.settingsTab = settings;
        if (live != null) {
            live.setVisibility(View.GONE);
            live.setPadding(insetLeft, insetTop, insetRight, insetBottom);
            live.setOnExitUp(new Runnable() {
                @Override
                public void run() {
                    // 直播界面按上键：直接回到栏目菜单的「直播」标签
                    focusSelectedNavPill();
                }
            });
            mainArea.addView(live, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        if (settings != null) {
            settings.setVisibility(View.GONE);
            settings.setPadding(insetLeft, insetTop, insetRight, insetBottom);
            mainArea.addView(settings, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        if (pullRefView != null) mainArea.bringChildToFront(pullRefView);
    }

    /**
     * Restores the 直播 menu on launch when it was the last mode, or always when 电视端「直播模式」 is on
     * (开机自启 / 每次打开应用都直接进入直播界面); otherwise the 推荐 grid loads.
     */
    public void restoreInitialMode() {
        if (prefs == null || liveTab == null) return;
        if (prefs.getLastTab() != 0 && !prefs.getLiveMode()) return;
        liveMode = true;
        grid.setVisibility(View.GONE);
        stateBox.setVisibility(View.GONE);
        liveTab.setVisibility(View.VISIBLE);
        refreshNavSelection();
        liveTab.focusDefault();
        if (!loadedOnce && state != ST_LOADING) {
            // Populate the category pills / grid in the background while 直播 is on screen.
            pendingFocusGrid = false;
            loadFirstPage(true);
        }
    }

    public boolean isLiveMode() {
        return liveMode;
    }

    /** 切换应用主题后重建界面时调用：直接进入设置页（保持设置页的焦点与滚动位置）。 */
    public void showSettingsMode() {
        if (settingsTab == null || detailVisible) return;
        enterSettings();
    }

    public boolean isSettingsMode() {
        return settingsMode;
    }

    /** Called by the activity in onResume: resumes the live preview or refreshes the VOD grid. */
    public void onHomeResumed() {
        homeResumed = true;
        if (awaitingStorageGrant) handleStorageReturn();
        if (liveMode) {
            if (liveTab != null && !liveTab.isShown()) liveTab.onShown();
            if (consumeReturnToNav()) focusNavAfterResume();
            return;
        }
        if (settingsMode) {
            if (consumeReturnToNav()) focusNavAfterResume();
            return;
        }
        if (consumeReturnToNav() && !Ui.isCompact(getContext())) {
            // 电视端：从视频播放器返回 → 收起详情页，回到当前栏目并把焦点落在栏目标签上（视频 → 栏目）
            if (detailVisible) {
                detailFromSearch = false;
                showBrowse();
            }
            onShown();
            focusNavAfterResume();
            return;
        }
        onShown();
    }

    private boolean consumeReturnToNav() {
        if (!returnToNavPending) return false;
        returnToNavPending = false;
        return true;
    }

    /** 重建列表等操作结束后，把焦点放回当前栏目的标签胶囊（下一帧执行，晚于 onShown 里的焦点恢复）。 */
    private void focusNavAfterResume() {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (detailVisible) return;
                focusSelectedNavPill();
            }
        });
    }

    /** 影视播放器已关闭（宿主收到 activity result 时调用）：电视端返回后先回到栏目。 */
    public void onVideoPlayerClosed() {
        returnToNavPending = true;
    }

    /** 直播全屏播放器已关闭（宿主 onActivityResult 时调用）：电视端返回后先回到栏目。 */
    public void onLivePlayerClosed() {
        returnToNavPending = true;
    }

    /** Called by the activity in onPause: releases the live preview player. */
    public void onHomePaused() {
        homeResumed = false;
        if (liveTab != null) liveTab.onHidden();
    }

    /** Shows the 直播 menu: the existing live TV preview + channel list + fullscreen player. */
    public void enterLive() {
        enterLive(true);
    }

    public void enterLive(boolean focusContent) {
        if (detailVisible || liveTab == null) return;
        if (settingsMode) {
            settingsMode = false;
            settingsTab.setVisibility(View.GONE);
        }
        if (mineMode) {
            mineMode = false;
            sourcesView.setVisibility(View.GONE);
        }
        if (downloadsMode) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        }
        historyMode = false;
        pendingFocusGrid = false;
        liveMode = true;
        grid.setVisibility(View.GONE);
        stateBox.setVisibility(View.GONE);
        liveTab.setVisibility(View.VISIBLE);
        refreshNavSelection();
        if (prefs != null) prefs.setLastTab(0);
        if (homeResumed && !liveTab.isShown()) liveTab.onShown();
        if (focusContent) liveTab.focusDefault();
    }

    private void exitLive() {
        if (!liveMode) return;
        liveMode = false;
        if (liveTab != null) {
            liveTab.onHidden();
            liveTab.setVisibility(View.GONE);
        }
        if (!settingsMode) {
            grid.setVisibility(View.VISIBLE);
            sourcesView.setVisibility(View.GONE);
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
            rebuildRows();
            syncStateBox();
        }
        refreshNavSelection();
        if (prefs != null) prefs.setLastTab(1);
    }

    private void enterSettings() {
        enterSettings(true);
    }

    /** @param focusContent false 时只切到设置页、不把焦点从栏目胶囊移走（遥控器焦点自动切换用）。 */
    private void enterSettings(boolean focusContent) {
        if (detailVisible || settingsTab == null) return;
        if (liveMode) exitLive();
        if (mineMode) {
            mineMode = false;
            sourcesView.setVisibility(View.GONE);
        }
        if (downloadsMode) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        }
        historyMode = false;
        pendingFocusGrid = false;
        settingsMode = true;
        grid.setVisibility(View.GONE);
        stateBox.setVisibility(View.GONE);
        settingsTab.setVisibility(View.VISIBLE);
        settingsTab.refreshRows();
        refreshNavSelection();
        if (focusContent) settingsTab.focusDefault();
    }

    private void exitSettings(boolean toVod) {
        if (!settingsMode) return;
        settingsMode = false;
        if (settingsTab != null) settingsTab.setVisibility(View.GONE);
        if (toVod) {
            grid.setVisibility(View.VISIBLE);
            rebuildRows();
            syncStateBox();
        }
        refreshNavSelection();
    }

    // ================================================================ build: browse

    private void buildBrowse(Context c) {
        browseView = new LinearLayout(c);
        browseView.setOrientation(LinearLayout.VERTICAL);
        addView(browseView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // ---- header: logo · source chip · search · spacer · clock (two rows on phones)
        // Transparent: the navy backdrop with its top-left glow runs continuously under the header
        // and the transparent status bar (沉浸式状态栏 + 左上角背景).
        headerWrap = new LinearLayout(c);
        headerWrap.setOrientation(LinearLayout.VERTICAL);
        browseView.addView(headerWrap, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        headerRow1 = new LinearLayout(c);
        headerRow1.setOrientation(LinearLayout.HORIZONTAL);
        headerRow1.setGravity(Gravity.CENTER_VERTICAL);
        headerWrap.addView(headerRow1, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        headerRow2 = new LinearLayout(c);
        headerRow2.setOrientation(LinearLayout.HORIZONTAL);
        headerRow2.setGravity(Gravity.CENTER_VERTICAL);
        headerRow2.setVisibility(View.GONE);
        LinearLayout.LayoutParams hr2lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hr2lp.topMargin = Ui.dp(c, 6);
        headerWrap.addView(headerRow2, hr2lp);

        // logo group: new brand icon (TV + play) followed by wordmark 云 / 视界 (视界 in one colour)
        logoGroup = new LinearLayout(c);
        logoGroup.setOrientation(LinearLayout.HORIZONTAL);
        logoGroup.setGravity(Gravity.CENTER_VERTICAL);
        logoIcon = new ImageView(c);
        logoIcon.setImageResource(R.drawable.ic_brand_logo);
        logoIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        logoGroup.addView(logoIcon, new LinearLayout.LayoutParams(Ui.dp(c, 28), Ui.dp(c, 28)));

        logoView = new TextView(c);
        logoView.setText(VodTheme.logo(c));
        Ui.textSize(logoView, 20f);
        logoView.setTypeface(Ui.font(c, 800));
        logoView.setIncludeFontPadding(false);
        logoView.setSingleLine(true);
        logoView.setLetterSpacing(0.02f);
        LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lglp.leftMargin = Ui.dp(c, 4);
        logoGroup.addView(logoView, lglp);
        headerSpacer1 = new View(c);
        headerSpacer2 = new View(c);

        sourceChip = new LinearLayout(c);
        sourceChip.setOrientation(LinearLayout.HORIZONTAL);
        sourceChip.setGravity(Gravity.CENTER_VERTICAL);
        sourceChip.setFocusable(true);
        sourceChip.setClickable(true);
        sourceChip.setFocusableInTouchMode(false);
        sourceChip.setBackground(VodTheme.sourceChipBg(c));
        sourceChip.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));

        sourceDot = new View(c);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8));
        dlp.rightMargin = Ui.dp(c, 8);
        sourceChip.addView(sourceDot, dlp);

        sourceChipText = Ui.tv(c, "", 13f, VodTheme.MUTED, 400);
        sourceChipText.setIncludeFontPadding(false);
        sourceChipText.setTextColor(VodTheme.sourceChipText());
        sourceChip.addView(sourceChipText, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        sourceChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showSourcePicker();
            }
        });

        searchChip = new TextView(c);
        searchChip.setText("搜索");
        Ui.textSize(searchChip, 12.5f);
        searchChip.setTypeface(Ui.font(c, 500));
        searchChip.setIncludeFontPadding(false);
        searchChip.setSingleLine(true);
        searchChip.setGravity(Gravity.CENTER);
        searchChip.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
        searchChip.setBackground(VodTheme.chipBg(c));
        searchChip.setTextColor(VodTheme.pillText());
        searchChip.setFocusable(true);
        searchChip.setClickable(true);
        searchChip.setFocusableInTouchMode(false);
        searchChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onOpenSearch();
            }
        });

        clockView = Ui.tv(c, Ui.clock(System.currentTimeMillis()), 14f, VodTheme.MUTED, 400);
        clockView.setGravity(Gravity.CENTER_VERTICAL);
        applyHeaderLayout();

        // ---- category pill nav
        navScroll = new HorizontalScrollView(c);
        navScroll.setHorizontalScrollBarEnabled(false);
        navScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        navScroll.setFocusable(false);
        navScroll.setClipToPadding(false);
        browseView.addView(navScroll, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        navRow = new LinearLayout(c);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.setPadding(Ui.dp(c, 28), Ui.dp(c, 4), Ui.dp(c, 28), Ui.dp(c, 10));
        // 焦点放大（1.06x）的左右两端标签会伸入 padding 区域，不能被 padding 裁掉
        navRow.setClipToPadding(false);
        navRow.setClipChildren(false);
        navScroll.addView(navRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        View navDivider = new View(c);
        navDivider.setBackgroundColor(AppTheme.c(0x0FFFFFFF));
        browseView.addView(navDivider, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1) / 2)));

        // ---- main area: grid + state overlay + 我的源 view
        mainArea = new FrameLayout(c);
        browseView.addView(mainArea, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        grid = new RecyclerView(c);
        gridLm = new GridLayoutManager(c, gridSpan);
        gridLm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (position < 0 || position >= rows.size()) return gridSpan;
                int t = rows.get(position).type;
                return (t == ROW_CARD || t == ROW_CONTINUE) ? 1 : gridSpan;
            }
        });
        grid.setLayoutManager(gridLm);
        grid.setItemAnimator(null);
        grid.setHasFixedSize(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setClipToPadding(false);
        grid.setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 12));
        gridAdapter = new RowAdapter();
        grid.setAdapter(gridAdapter);
        // touch: swiping up to the bottom of the grid loads the next page automatically
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 0) scheduleLoadMoreOnScroll();
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) scheduleLoadMoreOnScroll();
            }
        });
        mainArea.addView(grid, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        buildStateBox(c);
        buildMineView(c);
        buildDownloadsView(c);
        buildPullRefreshView(c);

        // bottom footer bar (关键按键提示 + 线路体检) 已去除：页面内容铺满到底部手势条区域
        footerBar = null;
        footerHealth = null;
        applyBrowseLayout();
    }

    private void buildStateBox(Context c) {
        stateBox = new LinearLayout(c);
        stateBox.setOrientation(LinearLayout.VERTICAL);
        stateBox.setGravity(Gravity.CENTER);
        stateBox.setClickable(true);
        stateBox.setBackgroundColor(VodTheme.BG);
        stateBox.setPadding(Ui.dp(c, 20), Ui.dp(c, 20), Ui.dp(c, 20), Ui.dp(c, 20));
        stateBox.setVisibility(View.GONE);
        mainArea.addView(stateBox, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        stateProgress = new ProgressBar(c);
        stateProgress.setIndeterminate(true);
        stateProgress.setIndeterminateTintList(ColorStateList.valueOf(VodTheme.ACCENT));
        stateBox.addView(stateProgress, new LinearLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)));

        stateIcon = new TextView(c);
        stateIcon.setText("📡");
        Ui.textSize(stateIcon, 48f);
        stateIcon.setGravity(Gravity.CENTER);
        stateIcon.setIncludeFontPadding(false);
        stateIcon.setAlpha(0.5f);
        stateBox.addView(stateIcon, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        stateTitle = Ui.tv(c, "", 18f, VodTheme.TEXT, 700);
        stateTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        stlp.topMargin = Ui.dp(c, 14);
        stateBox.addView(stateTitle, stlp);

        stateText = Ui.multiTv(c, "", 13f, VodTheme.MUTED, 400);
        stateText.setGravity(Gravity.CENTER);
        stateText.setLineSpacing(Ui.dp(c, 5), 1f);
        stateText.setMaxWidth(Ui.dp(c, 480));
        LinearLayout.LayoutParams stxlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        stxlp.topMargin = Ui.dp(c, 10);
        stateBox.addView(stateText, stxlp);

        stateBtnRow = new FlowLayout(c);
        stateBtnRow.setSpacing(Ui.dp(c, 12), Ui.dp(c, 12));
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        brlp.topMargin = Ui.dp(c, 18);
        stateBox.addView(stateBtnRow, brlp);

        statePrimary = makeButton(c, true);
        statePaste = makeButton(c, false);
        stateHealth = makeButton(c, false);
        TextView[] btns = {statePrimary, statePaste, stateHealth};
        for (int i = 0; i < btns.length; i++) {
            TextView b = btns[i];
            stateBtns.add(b);
            stateBtnRow.addView(b, new ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            attachStateButtonKeys(b, i);
        }
        statePrimary.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (stateBoxKind == STATE_EMPTY) {
                    doHotImport();
                } else {
                    pendingFocusGrid = true;
                    loadFirstPage(false);
                }
            }
        });
        statePaste.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                promptPasteUrl();
            }
        });
        stateHealth.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                doHealthCheck();
            }
        });
    }

    private void attachStateButtonKeys(TextView b, final int index) {
        b.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    focusSelectedNavPill();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    listener.onExitToNav();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) return true;
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && index == 2) return true;
                return false;
            }
        });
    }

    private void buildMineView(Context c) {
        sourcesView = new LinearLayout(c);
        sourcesView.setOrientation(LinearLayout.VERTICAL);
        sourcesView.setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 8));
        sourcesView.setVisibility(View.GONE);
        mainArea.addView(sourcesView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        mineActionsBox = new FlowLayout(c);
        mineActionsBox.setSpacing(Ui.dp(c, 12), Ui.dp(c, 12));
        sourcesView.addView(mineActionsBox, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        mineHot = makeButton(c, true);
        mineHot.setText("一键导入热门源");
        minePaste = makeButton(c, false);
        minePaste.setText("粘贴配置地址");
        mineHealth = makeButton(c, false);
        mineHealth.setText("源体检");
        mineClear = makeButton(c, false);
        mineClear.setText("清除观看记录");
        mineActions.add(mineHot);
        mineActions.add(minePaste);
        mineActions.add(mineHealth);
        mineActions.add(mineClear);
        for (int i = 0; i < mineActions.size(); i++) {
            final TextView b = mineActions.get(i);
            mineActionsBox.addView(b, new ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            attachMineActionKeys(b, i);
        }
        mineHot.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                doHotImport();
            }
        });
        minePaste.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                promptPasteUrl();
            }
        });
        mineHealth.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                doHealthCheck();
            }
        });
        mineClear.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                doClearHistory();
            }
        });

        mineSummary = Ui.tv(c, "", 12.5f, VodTheme.MUTED, 400);
        LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mslp.topMargin = Ui.dp(c, 14);
        mslp.bottomMargin = Ui.dp(c, 10);
        sourcesView.addView(mineSummary, mslp);

        srcList = new RecyclerView(c);
        srcList.setLayoutManager(new LinearLayoutManager(c));
        srcList.setItemAnimator(null);
        srcList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        srcList.setClipToPadding(false);
        srcList.setPadding(0, 0, 0, Ui.dp(c, 12));
        srcAdapter = new SourceAdapter();
        srcList.setAdapter(srcAdapter);
        sourcesView.addView(srcList, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        updateMineSummary();
    }

    private void attachMineActionKeys(TextView b, final int index) {
        b.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    focusSelectedNavPill();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!focusFirstSourceRow()) listener.onExitToNav();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) return true;
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && index == mineActions.size() - 1) return true;
                return false;
            }
        });
    }

    // ================================================================ 下载栏目（离线下载）

    private void buildDownloadsView(Context c) {
        downloadsView = new LinearLayout(c);
        downloadsView.setOrientation(LinearLayout.VERTICAL);
        downloadsView.setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 8));
        downloadsView.setVisibility(View.GONE);
        mainArea.addView(downloadsView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        downloadsSummary = Ui.tv(c, "", 12.5f, VodTheme.MUTED, 400);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = Ui.dp(c, 3);
        downloadsView.addView(downloadsSummary, slp);

        downloadsDirView = Ui.tv(c, "", 11.5f, VodTheme.MUTED, 400);
        downloadsDirView.setSingleLine(true);
        downloadsDirView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        dlp.bottomMargin = Ui.dp(c, 9);
        downloadsView.addView(downloadsDirView, dlp);

        dlList = new RecyclerView(c);
        dlList.setLayoutManager(new LinearLayoutManager(c));
        dlList.setItemAnimator(null);
        dlList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        dlList.setClipToPadding(false);
        dlList.setPadding(0, 0, 0, Ui.dp(c, 12));
        dlAdapter = new DownloadAdapter();
        dlList.setAdapter(dlAdapter);
        downloadsView.addView(dlList, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        downloadsEmpty = Ui.multiTv(c, "还没有下载的视频\n\n在影视详情页点击「↓ 选集下载 / 下载本片」，\n勾选要下载的剧集即可缓存到本机，\n断网也能在这里离线播放。", 13f, VodTheme.MUTED, 400);
        downloadsEmpty.setGravity(Gravity.CENTER);
        downloadsEmpty.setEllipsize(null);
        downloadsEmpty.setLineSpacing(Ui.dp(c, 5), 1f);
        downloadsEmpty.setVisibility(View.GONE);
        downloadsView.addView(downloadsEmpty, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        refreshDownloads(true);
    }

    /** 小号行内按钮（下载任务行的 播放 / 取消 / 重试 / 删除）。 */
    private TextView makeRowButton(Context c, boolean primary) {
        TextView b = new TextView(c);
        Ui.textSize(b, 12.5f);
        b.setTypeface(Ui.font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(Ui.dp(c, compact ? 62 : 84));
        b.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
        b.setBackground(primary ? VodTheme.primaryBtnBg(c) : VodTheme.secondaryBtnBg(c));
        b.setTextColor(primary ? ColorStateList.valueOf(VodTheme.ACCENT_DARK) : VodTheme.secondaryBtnText());
        b.setFocusable(true);
        b.setClickable(true);
        b.setFocusableInTouchMode(false);
        VodTheme.attachFocusScale(b, 1.06f, 0f);
        return b;
    }

    private static String downloadLabel(VodDownloadManager.Task t) {
        if (t == null) return "";
        String title = t.title == null ? "" : t.title;
        String ep = t.epName == null ? "" : t.epName;
        if (title.isEmpty()) return ep;
        return ep.isEmpty() ? title : title + " · " + ep;
    }

    /** 刷新下载列表（从管理器取最新任务快照）。状态 / 进度就地重绑，不打断当前焦点。 */
    private void refreshDownloads(boolean force) {
        if (downloadsView == null || dlAdapter == null) return;
        List<VodDownloadManager.Task> now = VodDownloadManager.get(getContext()).tasks();
        dlAdapter.applyTasks(now);
        if (downloadsDirView != null) {
            Context c = getContext();
            downloadsDirView.setText("保存位置：" + DownloadStorage.displayPath(c, DownloadStorage.currentDir(c))
                    + "（可在「设置 → 离线下载」修改）");
        }
        boolean empty = now.isEmpty();
        downloadsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        dlList.setVisibility(empty ? View.GONE : View.VISIBLE);
        updateDownloadsSummary(now);
    }

    private void updateDownloadsSummary(List<VodDownloadManager.Task> list) {
        if (downloadsSummary == null) return;
        if (list == null) list = new ArrayList<>();
        if (list.isEmpty()) {
            downloadsSummary.setText("下载到本机的视频会显示在这里，断网也能离线播放");
            return;
        }
        int done = 0, running = 0, queued = 0, failed = 0;
        long bytes = 0;
        for (VodDownloadManager.Task t : list) {
            if (t.state == VodDownloadManager.ST_DONE) {
                done++;
                bytes += t.bytesTotal > 0 ? t.bytesTotal : t.bytesDone;
            } else if (t.state == VodDownloadManager.ST_RUNNING) running++;
            else if (t.state == VodDownloadManager.ST_QUEUED) queued++;
            else failed++;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(list.size()).append(" 个任务");
        if (done > 0) sb.append(" · 已完成 ").append(done).append(" 集（").append(VodDownloadManager.fmtBytes(bytes)).append("）");
        if (running + queued > 0) sb.append(" · 下载中 ").append(running + queued);
        if (failed > 0) sb.append(" · 失败 ").append(failed);
        downloadsSummary.setText(sb.toString());
    }

    private boolean focusFirstDownloadRow() {
        return focusDownloadRow(0, 0, null);
    }

    /** 聚焦下载列表第 pos 行（wantId 非空时优先按任务 id 定位）的第 col 个按钮（0 主按钮 / 1 删除）。 */
    private boolean focusDownloadRow(final int pos, final int col, final String wantId) {
        if (dlList == null || dlAdapter == null || dlAdapter.getItemCount() == 0) return false;
        int start = wantId == null ? -1 : dlAdapter.indexOfId(wantId);
        if (start < 0) start = Math.max(0, Math.min(pos, dlAdapter.getItemCount() - 1));
        dlList.scrollToPosition(start);
        final int fPos = start;
        dlList.post(new Runnable() {
            @Override
            public void run() {
                if (!downloadsMode || dlAdapter == null || dlAdapter.getItemCount() == 0) return;
                int p = wantId == null ? -1 : dlAdapter.indexOfId(wantId);
                if (p < 0) p = Math.max(0, Math.min(fPos, dlAdapter.getItemCount() - 1));
                RecyclerView.ViewHolder vh = dlList.findViewHolderForAdapterPosition(p);
                if (vh instanceof DownloadVH) {
                    ((DownloadVH) vh).focusButton(col);
                    return;
                }
                dlList.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!downloadsMode || dlAdapter == null || dlAdapter.getItemCount() == 0) return;
                        int p2 = wantId == null ? -1 : dlAdapter.indexOfId(wantId);
                        if (p2 < 0) p2 = Math.max(0, Math.min(fPos, dlAdapter.getItemCount() - 1));
                        RecyclerView.ViewHolder vh2 = dlList.findViewHolderForAdapterPosition(p2);
                        if (vh2 instanceof DownloadVH) ((DownloadVH) vh2).focusButton(col);
                        else dlList.requestFocus();
                    }
                }, 90L);
            }
        });
        return true;
    }

    /** 下载标签页：显示离线下载任务列表。 */
    private void showDownloads() {
        showDownloads(true);
    }

    private void showDownloads(final boolean focusContent) {
        if (downloadsView == null) return;
        if (mineMode) {
            mineMode = false;
            sourcesView.setVisibility(View.GONE);
        }
        historyMode = false;
        downloadsMode = true;
        pendingFocusGrid = false;
        grid.setVisibility(View.GONE);
        stateBox.setVisibility(View.GONE);
        sourcesView.setVisibility(View.GONE);
        downloadsView.setVisibility(View.VISIBLE);
        refreshNavSelection();
        refreshDownloads(true);
        if (focusContent) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (!downloadsMode || liveMode || settingsMode) return;
                    if (!focusFirstDownloadRow()) focusSelectedNavPill();
                }
            });
        }
    }

    /** 离开下载标签页（回到影视分类网格）。 */
    private void leaveDownloads() {
        if (!downloadsMode) return;
        downloadsMode = false;
        if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        sourcesView.setVisibility(View.GONE);
        refreshNavSelection();
        rebuildRows();
        syncStateBox();
    }

    /** 从通知「已下载完成」进入：直接切到下载栏目。 */
    public void openDownloadsFromOutside() {
        if (detailVisible) showBrowse();
        if (liveMode) exitLive();
        if (settingsMode) exitSettings(true);
        if (mineMode) leaveMine();
        if (historyMode) leaveHistory();
        showDownloads(true);
    }

    /** 任务被取消 / 删除后：等列表重绑完成，把丢掉的焦点拉回下载列表（列表为空则回到「下载」胶囊）。 */
    private final Runnable dlRefocusTask = new Runnable() {
        @Override
        public void run() {
            if (!downloadsMode || liveMode || settingsMode || detailVisible) return;
            View f = dlList == null ? null : dlList.findFocus();
            if (f != null) return;
            if (dlAdapter == null || dlAdapter.getItemCount() == 0) {
                focusSelectedNavPill();
            } else {
                focusDownloadRow(0, 0, null);
            }
        }
    };

    private void refocusDownloadsSoon() {
        main.removeCallbacks(dlRefocusTask);
        main.postDelayed(dlRefocusTask, 160L);
    }

    private void onDownloadPrimary(final VodDownloadManager.Task t) {
        if (t == null) return;
        final VodDownloadManager mgr = VodDownloadManager.get(getContext());
        if (t.state == VodDownloadManager.ST_RUNNING || t.state == VodDownloadManager.ST_QUEUED) {
            AppDialog.message(getContext(), "取消下载",
                    "确定取消《" + downloadLabel(t) + "》的下载吗？\n已下载的部分会被删除，之后可在详情页重新下载。", "取消下载",
                    new Runnable() {
                        @Override
                        public void run() {
                            mgr.remove(t.id);
                            Ui.toast(getContext(), "已取消下载");
                            refocusDownloadsSoon();
                        }
                    });
        } else if (t.state == VodDownloadManager.ST_FAILED) {
            mgr.retry(t.id);
            Ui.toast(getContext(), "正在重试下载");
        } else if (t.state == VodDownloadManager.ST_DONE) {
            if (!t.fileExists()) {
                Ui.toast(getContext(), "本地文件已丢失，请删除后重新下载");
                return;
            }
            playDownloaded(t);
        }
    }

    private void onDownloadDelete(final VodDownloadManager.Task t) {
        if (t == null) return;
        final VodDownloadManager mgr = VodDownloadManager.get(getContext());
        if (t.state == VodDownloadManager.ST_DONE) {
            AppDialog.message(getContext(), "删除下载",
                    "确定删除《" + downloadLabel(t) + "》吗？\n本机上的视频文件会一并删除，无法恢复。", "删除",
                    new Runnable() {
                        @Override
                        public void run() {
                            mgr.remove(t.id);
                            Ui.toast(getContext(), "已删除下载");
                            refocusDownloadsSoon();
                        }
                    });
        } else {
            mgr.remove(t.id);
            Ui.toast(getContext(), "已删除下载任务");
            refocusDownloadsSoon();
        }
    }

    /** 离线播放已下载视频：同片 / 同线路 / 同来源的全部已完成剧集按集数顺序连播。 */
    private void playDownloaded(VodDownloadManager.Task t) {
        if (t == null || !t.fileExists()) return;
        List<VodDownloadManager.Task> group = VodDownloadManager.get(getContext()).doneGroup(t);
        if (group.isEmpty()) group.add(t);
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> urls = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < group.size(); i++) {
            VodDownloadManager.Task g = group.get(i);
            String nm = g.epName == null || g.epName.isEmpty() ? "第 " + (g.epIndex + 1) + " 集" : g.epName;
            names.add(nm);
            urls.add("file://" + g.filePath);
            if (g.id.equals(t.id)) start = i;
        }
        Intent i = new Intent(getContext(), VodPlayerActivity.class);
        i.putExtra(VodPlayerActivity.EXTRA_TITLE, t.title == null ? "" : t.title);
        i.putExtra(VodPlayerActivity.EXTRA_FROM, "已下载");
        i.putExtra(VodPlayerActivity.EXTRA_EP_NAMES, names);
        i.putExtra(VodPlayerActivity.EXTRA_EP_URLS, urls);
        i.putExtra(VodPlayerActivity.EXTRA_EP_INDEX, start);
        i.putExtra(VodPlayerActivity.EXTRA_VOD_ID, t.vodId == null ? "" : t.vodId);
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_KEY, "local");
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_NAME, "已下载");
        i.putExtra(VodPlayerActivity.EXTRA_PIC, t.pic == null ? "" : t.pic);
        Log.w(TAG, "vod download play " + t.title + " ep=" + (start + 1) + "/" + urls.size() + " file=" + t.filePath);
        launchVodPlayer(i);
    }

    private void addKbdHint(LinearLayout parent, Context c, String[] keys, String label) {
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(LinearLayout.HORIZONTAL);
        g.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < keys.length; i++) {
            TextView k = new TextView(c);
            k.setText(keys[i]);
            Ui.textSize(k, 11f);
            k.setTextColor(VodTheme.KEY_TEXT);
            k.setTypeface(Ui.font(c, 500));
            k.setIncludeFontPadding(false);
            k.setSingleLine(true);
            k.setGravity(Gravity.CENTER);
            k.setPadding(Ui.dp(c, 6), Ui.dp(c, 1), Ui.dp(c, 6), Ui.dp(c, 1));
            k.setBackground(VodTheme.kbdBg(c));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) klp.leftMargin = Ui.dp(c, 3);
            g.addView(k, klp);
        }
        TextView l = Ui.tv(c, label, 12f, VodTheme.MUTED, 400);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        llp.leftMargin = Ui.dp(c, 6);
        g.addView(l, llp);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        glp.rightMargin = Ui.dp(c, 18);
        parent.addView(g, glp);
        kbdHints.add(g);
    }

    /** HTML .btn / .btn.primary: accent filled for primary, panel2 for the rest, focus ring + scale. */
    private TextView makeButton(Context c, boolean primary) {
        TextView b = new TextView(c);
        Ui.textSize(b, 13f);
        b.setTypeface(Ui.font(c, primary ? 700 : 500));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, 20), Ui.dp(c, 10), Ui.dp(c, 20), Ui.dp(c, 10));
        b.setBackground(primary ? VodTheme.primaryBtnBg(c) : VodTheme.secondaryBtnBg(c));
        b.setTextColor(primary ? ColorStateList.valueOf(VodTheme.ACCENT_DARK) : VodTheme.secondaryBtnText());
        b.setFocusable(true);
        b.setClickable(true);
        b.setFocusableInTouchMode(false);
        VodTheme.attachFocusScale(b, 1.06f, 0f);
        return b;
    }

    // ================================================================ build: detail

    private TextView makePill(Context c, String text, boolean focusable) {
        TextView t = new TextView(c);
        t.setText(text);
        Ui.textSize(t, 13f);
        t.setTypeface(Ui.font(c, 500));
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(c, 15), Ui.dp(c, 9), Ui.dp(c, 15), Ui.dp(c, 9));
        t.setBackground(Ui.chipBg(c));
        t.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFC4D2E2), 0xFFFFFFFF));
        if (focusable) {
            t.setFocusable(true);
            t.setClickable(true);
            t.setFocusableInTouchMode(false);
        }
        return t;
    }

    private void buildDetail(Context c) {
        detailView = new LinearLayout(c);
        detailView.setOrientation(LinearLayout.VERTICAL);
        detailView.setVisibility(View.GONE);
        addView(detailView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // ---- header row: back pill + title + badge
        detailHead = new LinearLayout(c);
        detailHead.setOrientation(LinearLayout.HORIZONTAL);
        detailHead.setGravity(Gravity.CENTER_VERTICAL);
        detailView.addView(detailHead, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        detailBack = makePill(c, "‹ 返回列表", true);
        detailHead.addView(detailBack);
        detailBack.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Ui.isCompact(getContext())) {
                    // 电视端「返回」按钮与遥控器返回键同一层级：详情 → 栏目
                    detailFromSearch = false;
                    showBrowse();
                    focusSelectedNavPill();
                } else {
                    showBrowse();
                }
            }
        });

        detailTitleRow = new LinearLayout(c);
        detailTitleRow.setOrientation(LinearLayout.HORIZONTAL);
        detailTitleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dtrlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        dtrlp.leftMargin = Ui.dp(c, 16);
        detailHead.addView(detailTitleRow, dtrlp);

        detailTitle = Ui.tv(c, "", 21f, AppTheme.ink(), 700);
        detailTitle.setEllipsize(TextUtils.TruncateAt.END);
        detailTitle.setMaxLines(1);
        LinearLayout.LayoutParams dtlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        dtlp.rightMargin = Ui.dp(c, 10);
        detailTitleRow.addView(detailTitle, dtlp);

        detailBadge = makePill(c, "", false);
        detailBadge.setTextColor(AppTheme.c(0xFF9BB9DF));
        detailTitleRow.addView(detailBadge);

        // ---- scroll host: on phones the whole poster / info / play lines / episodes page scrolls together
        detailScroll = new NestedScrollView(c);
        detailScroll.setVerticalScrollBarEnabled(false);
        detailScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        detailScroll.setFocusable(false);

        // ---- content: poster + info (TV: side by side, phone: stacked inside detailScroll)
        contentRow = new LinearLayout(c);
        contentRow.setOrientation(LinearLayout.HORIZONTAL);

        // left: poster + source
        leftCol = new LinearLayout(c);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        contentRow.addView(leftCol, new LinearLayout.LayoutParams(Ui.dp(c, 196), LayoutParams.MATCH_PARENT));

        posterBox = new PosterBox(c);
        leftCol.addView(posterBox, new LinearLayout.LayoutParams(Ui.dp(c, 196), LayoutParams.WRAP_CONTENT));

        detailPosterImg = new ImageView(c);
        detailPosterImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterBox.addView(detailPosterImg, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        detailPosterLetter = new TextView(c);
        detailPosterLetter.setGravity(Gravity.CENTER);
        detailPosterLetter.setTextColor(AppTheme.c(0x8CBFD6F2));
        detailPosterLetter.setTypeface(Ui.font(c, 700));
        Ui.textSize(detailPosterLetter, 56f);
        detailPosterLetter.setIncludeFontPadding(false);
        posterBox.addView(detailPosterLetter, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        detailSource = Ui.tv(c, "", 12.5f, AppTheme.c(0xFF8B9EB5), 400);
        LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        dslp.topMargin = Ui.dp(c, 12);
        leftCol.addView(detailSource, dslp);

        // right: info + play lines + episodes
        rightCol = new LinearLayout(c);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        rlp.leftMargin = Ui.dp(c, 22);
        contentRow.addView(rightCol, rlp);

        infoCard = new LinearLayout(c);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(Ui.roundStroke(AppTheme.c(0xFF12151C), 18, AppTheme.c(0x0DFFFFFF), 1f, c));
        infoCard.setPadding(Ui.dp(c, 18), Ui.dp(c, 13), Ui.dp(c, 18), Ui.dp(c, 12));
        rightCol.addView(infoCard, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        detailMeta = Ui.tv(c, "", 13.5f, AppTheme.c(0xFF9BB9DF), 500);
        infoCard.addView(detailMeta, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        detailDirector = Ui.tv(c, "", 12.5f, AppTheme.c(0xFF8B9EB5), 400);
        LinearLayout.LayoutParams ddlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ddlp.topMargin = Ui.dp(c, 5);
        infoCard.addView(detailDirector, ddlp);

        detailActors = Ui.tv(c, "", 12.5f, AppTheme.c(0xFF8B9EB5), 400);
        LinearLayout.LayoutParams dalp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        dalp.topMargin = Ui.dp(c, 4);
        infoCard.addView(detailActors, dalp);

        descScroll = new ScrollView(c);
        descScroll.setVerticalScrollBarEnabled(false);
        descScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        descScroll.setFocusable(false);
        descScroll.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        LinearLayout.LayoutParams descSlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 64));
        descSlp.topMargin = Ui.dp(c, 8);
        infoCard.addView(descScroll, descSlp);

        detailDesc = Ui.multiTv(c, "", 12.5f, AppTheme.c(0xFFC4D2E2), 400);
        detailDesc.setLineSpacing(Ui.dp(c, 4), 1f);
        descScroll.addView(detailDesc, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // play lines
        groupHead = new LinearLayout(c);
        groupHead.setOrientation(LinearLayout.HORIZONTAL);
        groupHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ghlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ghlp.topMargin = Ui.dp(c, 12);
        rightCol.addView(groupHead, ghlp);

        detailGroupLabel = Ui.tv(c, "播放线路", 13f, AppTheme.c(0xFF8BB0E5), 600);
        groupHead.addView(detailGroupLabel, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        groupHint = Ui.tv(c, "  左右切换 · 按 OK 切换线路", 11.5f, AppTheme.c(0xFF657B93), 400);
        groupHint.setSingleLine(true);
        groupHint.setEllipsize(TextUtils.TruncateAt.END);
        groupHead.addView(groupHint, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        groupScroll = new HorizontalScrollView(c);
        groupScroll.setHorizontalScrollBarEnabled(false);
        groupScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        groupScroll.setFocusable(false);
        groupScroll.setClipToPadding(false);
        LinearLayout.LayoutParams gslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        gslp.topMargin = Ui.dp(c, 7);
        rightCol.addView(groupScroll, gslp);

        groupRow = new LinearLayout(c);
        groupRow.setOrientation(LinearLayout.HORIZONTAL);
        groupRow.setGravity(Gravity.CENTER_VERTICAL);
        groupRow.setPadding(Ui.dp(c, 2), Ui.dp(c, 3), Ui.dp(c, 2), Ui.dp(c, 3));
        groupScroll.addView(groupRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        // episodes header: 选集 label + 「↓ 选集下载 / ↓ 下载本片」chip
        epHeadRow = new LinearLayout(c);
        epHeadRow.setOrientation(LinearLayout.HORIZONTAL);
        epHeadRow.setGravity(Gravity.CENTER_VERTICAL);
        epLabel = Ui.tv(c, "选集", 13f, AppTheme.c(0xFF8BB0E5), 600);
        epHeadRow.addView(epLabel, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        dlBtn = new TextView(c);
        dlBtn.setText("↓ 选集下载");
        Ui.textSize(dlBtn, 12.5f);
        dlBtn.setTypeface(Ui.font(c, 600));
        dlBtn.setIncludeFontPadding(false);
        dlBtn.setSingleLine(true);
        dlBtn.setGravity(Gravity.CENTER);
        dlBtn.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
        dlBtn.setBackground(VodTheme.chipBg(c));
        dlBtn.setTextColor(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{VodTheme.ACCENT_DARK, VodTheme.ACCENT_DARK, VodTheme.ACCENT}));
        dlBtn.setFocusable(true);
        dlBtn.setClickable(true);
        dlBtn.setFocusableInTouchMode(false);
        dlBtn.setVisibility(View.GONE);
        dlBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onDetailDownloadClick();
            }
        });
        dlBtn.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    focusSelectedGroupChip();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!epItems.isEmpty()) focusEpisode(0);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusSelectedGroupChip();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                return false;
            }
        });
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        dblp.leftMargin = Ui.dp(c, 10);
        epHeadRow.addView(dlBtn, dblp);

        LinearLayout.LayoutParams ellp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ellp.topMargin = Ui.dp(c, 10);
        rightCol.addView(epHeadRow, ellp);

        epArea = new FrameLayout(c);
        LinearLayout.LayoutParams ealp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        ealp.topMargin = Ui.dp(c, 8);
        rightCol.addView(epArea, ealp);

        epGrid = new RecyclerView(c);
        epLm = new GridLayoutManager(c, epSpan);
        epGrid.setLayoutManager(epLm);
        epGrid.setItemAnimator(null);
        epGrid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        epGrid.setClipToPadding(false);
        epGrid.setPadding(0, 0, 0, Ui.dp(c, 8));
        epAdapter = new EpisodeAdapter();
        epGrid.setAdapter(epAdapter);
        epArea.addView(epGrid, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        epLoadingBox = new LinearLayout(c);
        epLoadingBox.setOrientation(LinearLayout.HORIZONTAL);
        epLoadingBox.setGravity(Gravity.CENTER);
        epLoadingBox.setVisibility(View.GONE);
        epArea.addView(epLoadingBox, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        ProgressBar epb = new ProgressBar(c);
        epb.setIndeterminate(true);
        epb.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        epLoadingBox.addView(epb, new LinearLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26)));
        TextView ept = Ui.tv(c, "  正在获取剧集列表…", 13f, AppTheme.c(0xFF8B9EB5), 400);
        epLoadingBox.addView(ept);

        applyDetailLayout();
    }

    // ================================================================ responsive layout appliers

    /** Header: one row on TV (logo · source · search · clock); two rows on phones. */
    private void applyHeaderLayout() {
        if (headerWrap == null) return;
        Context c = getContext();
        detachFromParent(logoGroup);
        detachFromParent(sourceChip);
        detachFromParent(searchChip);
        detachFromParent(clockView);
        detachFromParent(headerSpacer1);
        detachFromParent(headerSpacer2);
        headerRow1.removeAllViews();
        headerRow2.removeAllViews();

        int padH = compact ? Ui.dp(c, 14) : tvSidePad(c);
        int chipH = Ui.dp(c, compact ? 10 : 14);
        int chipV = Ui.dp(c, compact ? 6 : 7);
        int logoPx = Ui.dp(c, compact ? 26 : 30);
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) logoIcon.getLayoutParams();
        ilp.width = logoPx;
        ilp.height = logoPx;
        logoIcon.setLayoutParams(ilp);
        Ui.textSize(logoView, compact ? 18f : 20f);
        Ui.textSize(clockView, compact ? 12.5f : 14f);
        sourceChip.setPadding(chipH, chipV, chipH, chipV);
        searchChip.setPadding(chipH, chipV, chipH, chipV);
        Ui.textSize(sourceChipText, compact ? 12f : 13f);
        Ui.textSize(searchChip, compact ? 12f : 12.5f);

        boolean stackedHeader = compact && Ui.isPortrait(c);
        if (stackedHeader) {
            headerRow1.setPadding(padH + insetLeft, Ui.dp(c, 10) + insetTop, padH + insetRight, Ui.dp(c, 2));
            headerRow2.setPadding(padH + insetLeft, Ui.dp(c, 2), padH + insetRight, Ui.dp(c, 8));
            // 手机版不显示右上角时间
            headerRow1.addView(logoGroup, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            headerSpacer1.setVisibility(View.GONE);
            clockView.setVisibility(View.GONE);
            headerRow2.setVisibility(View.VISIBLE);
            headerRow2.addView(sourceChip, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            headerRow2.addView(headerSpacer2, new LinearLayout.LayoutParams(0, 1, 1f));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            slp.leftMargin = Ui.dp(c, 6);
            headerRow2.addView(searchChip, slp);
        } else {
            // 横屏手机 / TV：当前片源、搜索与「云视TV」同一栏；手机不显示时间
            headerRow1.setPadding(padH + insetLeft, Ui.dp(c, compact ? 10 : 14) + insetTop, padH + insetRight, Ui.dp(c, compact ? 8 : 14));
            headerRow2.setVisibility(View.GONE);
            clockView.setVisibility(compact ? View.GONE : View.VISIBLE);
            headerSpacer1.setVisibility(View.VISIBLE);
            headerRow1.addView(logoGroup, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            sclp.leftMargin = Ui.dp(c, 16);
            headerRow1.addView(sourceChip, sclp);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            slp.leftMargin = Ui.dp(c, 10);
            headerRow1.addView(searchChip, slp);
            headerRow1.addView(headerSpacer1, new LinearLayout.LayoutParams(0, 1, 1f));
            headerRow1.addView(clockView, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
    }

    /** Browse paddings, footer hints and state / 我的源 action bar layouts. */
    /**
     * 电视端左右安全边距（像素）：取屏宽 5% 作为过扫描安全区，避免电视边缘裁掉内容；
     * 同时不超过当前标签行能完整放下的左右留白（至少保留 28dp），保证 1920 宽度下
     * 所有标签仍能完整显示；标签确实放不下时退回 28dp，标签行照常横向滚动。
     */
    private int tvSidePad(Context c) {
        int w = c.getResources().getDisplayMetrics().widthPixels;
        int base = Ui.dp(c, 28);
        int safe = Math.max(base, Math.round(w * 0.05f));
        if (navRow == null || navRow.getChildCount() == 0) return safe;
        int content = 0;
        for (int i = 0; i < navRow.getChildCount(); i++) {
            View ch = navRow.getChildAt(i);
            ch.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            content += ch.getMeasuredWidth();
            ViewGroup.LayoutParams lp = ch.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) content += ((ViewGroup.MarginLayoutParams) lp).rightMargin;
        }
        int fit = (w - content) / 2;
        if (fit < base) return base;
        return Math.min(safe, fit);
    }

    /** 仅刷新电视端头部栏左右安全边距（不重新挂载子视图，避免异步刷新标签时抢走搜索的焦点）。 */
    private void applyHeaderSidePadding() {
        if (compact || headerRow1 == null || headerRow1.getVisibility() != View.VISIBLE) return;
        Context c = getContext();
        int pad = tvSidePad(c);
        headerRow1.setPadding(pad + insetLeft, Ui.dp(c, 14) + insetTop, pad + insetRight, Ui.dp(c, 14));
    }

    private void applyBrowseLayout() {
        Context c = getContext();
        int side = compact ? Ui.dp(c, 12) : tvSidePad(c);
        if (navRow != null) navRow.setPadding(side + insetLeft, Ui.dp(c, 4), side + insetRight, Ui.dp(c, compact ? 8 : 10));
        if (grid != null) grid.setPadding(side + insetLeft, Ui.dp(c, compact ? 10 : 18), side + insetRight, Ui.dp(c, compact ? 8 : 12) + insetBottom);
        if (footerBar != null) footerBar.setPadding(side + insetLeft, Ui.dp(c, compact ? 6 : 10), side + insetRight, Ui.dp(c, compact ? 6 : 10) + insetBottom);
        for (View h : kbdHints) h.setVisibility(compact ? View.GONE : View.VISIBLE);
        if (footerHealth != null) {
            Ui.textSize(footerHealth, compact ? 11f : 12f);
            footerHealth.setSingleLine(compact);
            footerHealth.setEllipsize(compact ? TextUtils.TruncateAt.END : null);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    compact ? 0 : LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, compact ? 1f : 0f);
            footerHealth.setLayoutParams(flp);
        }
        if (sourcesView != null) {
            sourcesView.setPadding(side + insetLeft, Ui.dp(c, compact ? 10 : 18), side + insetRight, Ui.dp(c, compact ? 6 : 8) + insetBottom);
        }
        if (downloadsView != null) {
            downloadsView.setPadding(side + insetLeft, Ui.dp(c, compact ? 10 : 18), side + insetRight, Ui.dp(c, compact ? 6 : 8) + insetBottom);
        }
        if (mineActionsBox != null) {
            mineActionsBox.setSpacing(Ui.dp(c, compact ? 8 : 12), Ui.dp(c, compact ? 8 : 12));
        }
        if (stateBtnRow != null) {
            stateBtnRow.setSpacing(Ui.dp(c, compact ? 8 : 12), Ui.dp(c, compact ? 8 : 12));
        }
        if (stateBox != null) {
            int sp = Ui.dp(c, compact ? 14 : 20);
            stateBox.setPadding(sp, sp, sp, sp);
        }
        if (stateText != null) {
            int w = c.getResources().getDisplayMetrics().widthPixels;
            stateText.setMaxWidth(Math.max(Ui.dp(c, 200), w - Ui.dp(c, compact ? 48 : 120)));
            stateText.setPadding(0, 0, 0, 0);
        }
        int bp = Ui.dp(c, compact ? 14 : 20);
        int bv = Ui.dp(c, compact ? 9 : 10);
        for (int i = 0; i < stateBtns.size(); i++) {
            TextView b = stateBtns.get(i);
            b.setPadding(Ui.dp(c, compact ? 14 : 20), bv, Ui.dp(c, compact ? 14 : 20), bv);
        }
        for (int i = 0; i < mineActions.size(); i++) {
            TextView b = mineActions.get(i);
            b.setPadding(bp, bv, bp, bv);
        }
    }

    // ================================================================ pull-to-refresh (phone)

    /**
     * 栏目胶囊下的下拉刷新指示条：仅手机端使用，悬浮在当前栏目内容（影视网格 / 历史 / 直播 / 我的源 / 设置）顶部。
     * 电视端没有触摸手势，仍保留「再次点击已选中的栏目胶囊刷新」。
     */
    private void buildPullRefreshView(Context c) {
        pullRefView = new LinearLayout(c);
        pullRefView.setOrientation(LinearLayout.HORIZONTAL);
        pullRefView.setGravity(Gravity.CENTER_VERTICAL);
        pullRefView.setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6));
        pullRefView.setBackground(Ui.roundStroke(AppTheme.c(0xF2141B2A), 22, AppTheme.c(0x33FFFFFF), 1f, c));
        pullRefView.setClickable(false);
        pullRefView.setFocusable(false);

        pullRefProgress = new ProgressBar(c);
        pullRefProgress.setIndeterminate(true);
        pullRefProgress.setIndeterminateTintList(ColorStateList.valueOf(VodTheme.ACCENT));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16));
        plp.rightMargin = Ui.dp(c, 8);
        pullRefView.addView(pullRefProgress, plp);

        pullRefText = Ui.tv(c, "下拉刷新", 12f, AppTheme.c(0xFFE8EEF8), 600);
        pullRefText.setIncludeFontPadding(false);
        pullRefText.setSingleLine(true);
        pullRefView.addView(pullRefText, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Ui.dp(c, 8);
        pullRefView.setLayoutParams(lp);
        pullRefView.setTranslationY(pullHiddenY());
        pullRefView.setVisibility(View.GONE);
        mainArea.addView(pullRefView);
    }

    private float pullHiddenY() {
        return -Ui.dp(getContext(), 72);
    }

    private int pullThreshold() {
        return Ui.dp(getContext(), 64);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!Ui.isCompact(getContext()) || detailVisible || pullRefView == null) {
            return super.onInterceptTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pullDragging = false;
                pullTouchActive = false;
                pullPointerId = -1;
                pullDistance = 0f;
                if (!pullRefreshing && !anyBusy() && canStartPullFrom(ev)) {
                    pullTouchActive = true;
                    pullPointerId = ev.getPointerId(0);
                    pullDownX = ev.getX();
                    pullDownY = ev.getY();
                    if (pullTouchSlop <= 0) {
                        pullTouchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    }
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (pullTouchActive && !pullDragging && !pullRefreshing) {
                    int idx = ev.findPointerIndex(pullPointerId);
                    if (idx < 0) {
                        pullTouchActive = false;
                        break;
                    }
                    float x = ev.getX(idx), y = ev.getY(idx);
                    float dy = y - pullDownY, dx = x - pullDownX;
                    if (dy > pullTouchSlop && dy > Math.abs(dx) * 1.4f) {
                        pullDragging = true;
                        beginPullDrag(y);
                        return true;
                    }
                    // 向上滑（浏览下方内容）或明显横向滑动：本次手势不再作为下拉刷新
                    if (dy < -pullTouchSlop || Math.abs(dx) > pullTouchSlop * 2) {
                        pullTouchActive = false;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                pullTouchActive = false;
                pullPointerId = -1;
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!pullDragging) return super.onTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                int idx = ev.findPointerIndex(pullPointerId);
                if (idx < 0) return true;
                updatePullDrag(ev.getY(idx) - pullDownY);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                float dist = pullDistance;
                pullDragging = false;
                pullTouchActive = false;
                pullPointerId = -1;
                if (dist >= pullThreshold()) startPullRefresh();
                else hidePullIndicator();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pullDragging = false;
                pullTouchActive = false;
                pullPointerId = -1;
                hidePullIndicator();
                return true;
        }
        return true;
    }

    private boolean canStartPullFrom(MotionEvent ev) {
        if (mainArea == null || browseView == null || browseView.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        mainArea.getLocationOnScreen(loc);
        float x = ev.getRawX() - loc[0];
        float y = ev.getRawY() - loc[1];
        if (x < 0 || y < 0 || x > mainArea.getWidth() || y > mainArea.getHeight()) return false;
        View target = findTouchTargetAt(mainArea, x, y);
        for (View v = target; v != null && v != this; v = (v.getParent() instanceof View) ? (View) v.getParent() : null) {
            if (v instanceof RecyclerView || v instanceof ScrollView || v instanceof NestedScrollView) {
                if (v.canScrollVertically(-1)) return false;
            }
        }
        return true;
    }

    private View findTouchTargetAt(ViewGroup parent, float x, float y) {
        for (int i = parent.getChildCount() - 1; i >= 0; i--) {
            View ch = parent.getChildAt(i);
            if (ch.getVisibility() != View.VISIBLE || ch == pullRefView) continue;
            float l = ch.getLeft() + ch.getTranslationX();
            float t = ch.getTop() + ch.getTranslationY();
            float r = l + ch.getWidth();
            float b = t + ch.getHeight();
            if (x < l || x > r || y < t || y > b) continue;
            if (ch instanceof ViewGroup) {
                View inner = findTouchTargetAt((ViewGroup) ch, x - l, y - t);
                if (inner != null) return inner;
            }
            return ch;
        }
        return null;
    }

    private void beginPullDrag(float y) {
        main.removeCallbacks(pullHideTask);
        main.removeCallbacks(pullTimeoutTask);
        pullRefView.animate().cancel();
        pullRefView.setVisibility(View.VISIBLE);
        pullRefView.setAlpha(1f);
        pullRefView.setTranslationY(pullHiddenY());
        pullRefProgress.setVisibility(View.GONE);
        pullRefText.setText("下拉刷新");
        updatePullDrag(y - pullDownY);
    }

    private void updatePullDrag(float dy) {
        Context c = getContext();
        float threshold = pullThreshold();
        float raw = Math.max(0f, dy);
        // 超过阈值后带阻尼，避免指示条被拖得过长
        pullDistance = raw <= threshold ? raw : threshold + (raw - threshold) * 0.35f;
        float max = Ui.dp(c, 80);
        if (pullDistance > max) pullDistance = max;
        boolean ready = pullDistance >= threshold;
        pullRefText.setText(ready ? "松开刷新" : "下拉刷新");
        pullRefProgress.setVisibility(View.GONE);
        pullRefView.setVisibility(View.VISIBLE);
        pullRefView.setAlpha(Math.min(1f, 0.25f + pullDistance / threshold * 0.75f));
        pullRefView.setTranslationY(pullHiddenY() + Math.min(pullDistance, max));
    }

    private void startPullRefresh() {
        pullRefreshing = true;
        pullAwaitingLoad = false;
        pullDragging = false;
        pullTouchActive = false;
        main.removeCallbacks(pullHideTask);
        pullRefView.animate().cancel();
        pullRefView.setVisibility(View.VISIBLE);
        pullRefView.setAlpha(1f);
        pullRefView.animate().translationY(0f).setDuration(120L).start();
        pullRefProgress.setVisibility(View.VISIBLE);
        pullRefText.setText("正在刷新…");
        main.removeCallbacks(pullTimeoutTask);
        main.postDelayed(pullTimeoutTask, 12000L);
        performPullRefresh();
    }

    private void performPullRefresh() {
        if (settingsMode) {
            if (settingsTab != null) settingsTab.refreshRows();
            finishPullRefresh(true);
            return;
        }
        String id;
        if (liveMode) id = NAV_LIVE;
        else if (mineMode) id = NAV_MINE;
        else if (downloadsMode) id = NAV_DOWNLOADS;
        else if (historyMode) id = NAV_HISTORY;
        else {
            id = selectedClassId == null ? NAV_ALL : selectedClassId;
            pullAwaitingLoad = true;
        }
        refreshSelectedNav(id);
        if (!pullAwaitingLoad) finishPullRefresh(true);
    }

    private void finishPullRefresh(final boolean ok) {
        if (!pullRefreshing) return;
        pullRefreshing = false;
        pullAwaitingLoad = false;
        main.removeCallbacks(pullTimeoutTask);
        if (pullRefView == null) return;
        pullRefProgress.setVisibility(View.GONE);
        pullRefText.setText(ok ? "已刷新" : "刷新失败");
        pullRefView.setAlpha(1f);
        main.removeCallbacks(pullHideTask);
        main.postDelayed(pullHideTask, 520L);
    }

    private void hidePullIndicator() {
        if (pullRefreshing || pullDragging || pullRefView == null) return;
        pullRefView.animate().cancel();
        pullRefView.animate().translationY(pullHiddenY()).alpha(0f).setDuration(160L)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (!pullRefreshing && !pullDragging && pullRefView != null) {
                            pullRefView.setVisibility(View.GONE);
                        }
                    }
                }).start();
    }

    /** Keeps 选集标题行 + episode grid as the last two children of rightCol (order: groupScroll, epHeadRow, epArea). */
    private void ensureEpisodesInRightCol() {
        if (epHeadRow.getParent() != rightCol) {
            detachFromParent(epHeadRow);
            rightCol.addView(epHeadRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        if (epArea.getParent() != rightCol) {
            detachFromParent(epArea);
            rightCol.addView(epArea, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        if (rightCol.indexOfChild(epHeadRow) < rightCol.indexOfChild(groupScroll)) {
            detachFromParent(epHeadRow);
            rightCol.addView(epHeadRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        if (rightCol.indexOfChild(epArea) < rightCol.indexOfChild(epHeadRow)) {
            detachFromParent(epArea);
            rightCol.addView(epArea, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
    }

    /** Detail: TV = poster left + info/episodes right; phone = one scrollable page (poster / info / lines / episodes). */
    private void applyDetailLayout() {
        if (detailView == null) return;
        Context c = getContext();
        int side = compact ? Ui.dp(c, 12) : tvSidePad(c);
        detailView.setPadding(side + insetLeft, Ui.dp(c, compact ? 10 : 18) + insetTop,
                side + insetRight, Ui.dp(c, compact ? 8 : 10) + insetBottom);
        LinearLayout.LayoutParams dtrlp = (LinearLayout.LayoutParams) detailTitleRow.getLayoutParams();
        dtrlp.leftMargin = Ui.dp(c, compact ? 10 : 16);
        detailTitleRow.setLayoutParams(dtrlp);
        Ui.textSize(detailTitle, compact ? 17f : 21f);
        detailTitle.setMaxLines(compact ? 2 : 1);
        LinearLayout.LayoutParams dtlp = (LinearLayout.LayoutParams) detailTitle.getLayoutParams();
        dtlp.rightMargin = Ui.dp(c, compact ? 8 : 10);
        detailTitle.setLayoutParams(dtlp);

        if (compact) {
            // Phone: the whole detail page (poster / info / play lines / episodes) scrolls as one page.
            // The play-line chips therefore can never be sliced by a split viewport, and the episode grid
            // flows right below them instead of sitting in a half-screen box that is mostly empty.
            ensureEpisodesInRightCol();
            LinearLayout.LayoutParams ellp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            ellp.topMargin = Ui.dp(c, 8);
            epHeadRow.setLayoutParams(ellp);
            LinearLayout.LayoutParams ealp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            ealp.topMargin = Ui.dp(c, 4);
            epArea.setLayoutParams(ealp);
            epArea.setMinimumHeight(Ui.dp(c, 56));

            // episode grid grows with its rows inside the page scroll (no inner scrolling, no nested gesture conflict)
            FrameLayout.LayoutParams glp = (FrameLayout.LayoutParams) epGrid.getLayoutParams();
            glp.height = LayoutParams.WRAP_CONTENT;
            epGrid.setLayoutParams(glp);
            epGrid.setNestedScrollingEnabled(true);
            epGrid.setPadding(0, 0, 0, Ui.dp(c, 4));
            FrameLayout.LayoutParams lblp = (FrameLayout.LayoutParams) epLoadingBox.getLayoutParams();
            lblp.height = LayoutParams.WRAP_CONTENT;
            epLoadingBox.setLayoutParams(lblp);
            epLoadingBox.setPadding(0, Ui.dp(c, 14), 0, Ui.dp(c, 14));

            if (contentRow.getParent() != detailScroll) {
                detachFromParent(contentRow);
                detailScroll.removeAllViews();
                NestedScrollView.LayoutParams sp = new NestedScrollView.LayoutParams(
                        LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
                sp.topMargin = Ui.dp(c, 10);
                detailScroll.addView(contentRow, sp);
            }
            if (detailScroll.getParent() == null) {
                int idx = detailView.indexOfChild(detailHead) + 1;
                detailView.addView(detailScroll, idx, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
            }

            contentRow.setOrientation(LinearLayout.VERTICAL);

            int pw = Ui.dp(c, portrait ? 120 : 96);
            leftCol.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            leftCol.setLayoutParams(llp);
            LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(pw, LayoutParams.WRAP_CONTENT);
            posterBox.setLayoutParams(pblp);
            Ui.textSize(detailPosterLetter, portrait ? 40f : 32f);
            LinearLayout.LayoutParams dslp = (LinearLayout.LayoutParams) detailSource.getLayoutParams();
            dslp.topMargin = Ui.dp(c, 6);
            detailSource.setGravity(Gravity.CENTER_HORIZONTAL);
            detailSource.setSingleLine(true);
            detailSource.setEllipsize(TextUtils.TruncateAt.END);
            detailSource.setLayoutParams(dslp);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = 0;
            rlp.topMargin = Ui.dp(c, 10);
            rightCol.setLayoutParams(rlp);

            infoCard.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
            LinearLayout.LayoutParams dclp = (LinearLayout.LayoutParams) descScroll.getLayoutParams();
            dclp.height = LayoutParams.WRAP_CONTENT;
            descScroll.setLayoutParams(dclp);
            descScroll.setNestedScrollingEnabled(false);

            groupHint.setVisibility(View.GONE);
        } else {
            // TV: contentRow directly under the header; episodes inside the right column (unchanged TV layout)
            ensureEpisodesInRightCol();
            detachFromParent(contentRow);
            detailScroll.removeAllViews();
            detachFromParent(detailScroll);
            if (contentRow.getParent() == null) {
                int idx = detailView.indexOfChild(detailHead) + 1;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
                clp.topMargin = Ui.dp(c, 14);
                detailView.addView(contentRow, idx, clp);
            }
            LinearLayout.LayoutParams ellp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            ellp.topMargin = Ui.dp(c, 10);
            epHeadRow.setLayoutParams(ellp);
            LinearLayout.LayoutParams ealp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            ealp.topMargin = Ui.dp(c, 8);
            epArea.setLayoutParams(ealp);
            epArea.setMinimumHeight(0);
            FrameLayout.LayoutParams glp = (FrameLayout.LayoutParams) epGrid.getLayoutParams();
            glp.height = LayoutParams.MATCH_PARENT;
            epGrid.setLayoutParams(glp);
            epGrid.setNestedScrollingEnabled(false);
            FrameLayout.LayoutParams lblp = (FrameLayout.LayoutParams) epLoadingBox.getLayoutParams();
            lblp.height = LayoutParams.MATCH_PARENT;
            epLoadingBox.setLayoutParams(lblp);
            epLoadingBox.setPadding(0, 0, 0, 0);

            contentRow.setOrientation(LinearLayout.HORIZONTAL);
            leftCol.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Ui.dp(c, 196), LayoutParams.MATCH_PARENT);
            leftCol.setLayoutParams(llp);
            posterBox.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 196), LayoutParams.WRAP_CONTENT));
            Ui.textSize(detailPosterLetter, 56f);
            LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            dslp.topMargin = Ui.dp(c, 12);
            detailSource.setGravity(Gravity.START);
            detailSource.setSingleLine(false);
            detailSource.setEllipsize(null);
            detailSource.setLayoutParams(dslp);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            rlp.leftMargin = Ui.dp(c, 22);
            rightCol.setLayoutParams(rlp);

            infoCard.setPadding(Ui.dp(c, 18), Ui.dp(c, 13), Ui.dp(c, 18), Ui.dp(c, 12));
            LinearLayout.LayoutParams dclp = (LinearLayout.LayoutParams) descScroll.getLayoutParams();
            dclp.height = Ui.dp(c, 64);
            descScroll.setLayoutParams(dclp);
            descScroll.setNestedScrollingEnabled(true);

            groupHint.setVisibility(View.VISIBLE);
            groupHint.setText("  左右切换 · 按 OK 切换线路");
            epGrid.setPadding(0, 0, 0, Ui.dp(c, 8));
        }
        if (epLm != null) epLm.setSpanCount(epSpan);
        if (epAdapter != null) epAdapter.notifyDataSetChanged();
    }

    // ================================================================ lifecycle from MainActivity

    /** Called when the 影视 tab becomes visible and the activity is resumed. */
    public void onShown() {
        if (detailVisible) return;
        startAutoDiscover(false);
        if (downloadsMode) {
            // 下载栏目：从播放器 / 后台返回时刷新任务列表并保住 Downloads 列表内的焦点
            refreshDownloads(true);
            if (downloadsView != null) downloadsView.setVisibility(View.VISIBLE);
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (!downloadsMode || liveMode || settingsMode || detailVisible) return;
                    View f = dlList == null ? null : dlList.findFocus();
                    if (f != null) return;
                    if (!focusFirstDownloadRow()) focusSelectedNavPill();
                }
            });
            return;
        }
        if (!loadedOnce && state != ST_LOADING) {
            pendingFocusGrid = !historyMode;
            loadFirstPage(true);
            if (historyMode) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (historyMode && !liveMode && !settingsMode && !mineMode) {
                            if (!focusFirstContentCard()) focusSelectedNavPill();
                        }
                    }
                });
            }
            return;
        }
        // Remember which grid card held focus (e.g. 继续观看 when returning from VodPlayerActivity):
        // notifyDataSetChanged below destroys the focused child, so restore it afterwards.
        int fType = -1;
        int fItemPos = -1;
        String fHistKey = null;
        View f = findFocus();
        if (f != null && f.getParent() == grid) {
            int rp = grid.getChildAdapterPosition(f);
            if (rp >= 0 && rp < rows.size()) {
                Row r = rows.get(rp);
                fType = r.type;
                fItemPos = r.itemPos;
                if (r.hist != null) fHistKey = r.hist.sourceKey + "|" + r.hist.vodId;
            }
        }
        refreshHeader();
        rebuildRows();
        syncStateBox();
        refreshSourceList();
        updateFooter();
        if (fType >= 0) {
            int idx = -1;
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                if (r.type != fType) continue;
                if (fType == ROW_CARD && r.itemPos == fItemPos) { idx = i; break; }
                if (fType == ROW_CONTINUE && r.hist != null
                        && fHistKey != null && fHistKey.equals(r.hist.sourceKey + "|" + r.hist.vodId)) { idx = i; break; }
            }
            if (idx >= 0) refocusRowQuietly(idx);
        }
    }

    /** Called after 设置 → 刷新影视配置 or any in-tab import changed the source catalog. */
    public void onSourcesReloaded() {
        afterCatalogChanged();
        startAutoDiscover(true);
    }

    public void focusDefault() {
        if (detailVisible) {
            focusDetailInitial();
            return;
        }
        if (liveMode) {
            if (liveTab != null) liveTab.focusDefault();
            return;
        }
        if (settingsMode) {
            if (settingsTab != null) settingsTab.focusDefault();
            return;
        }
        if (mineMode) {
            focusFirstMineAction();
            return;
        }
        if (downloadsMode) {
            if (!focusFirstDownloadRow()) focusSelectedNavPill();
            return;
        }
        if (historyMode) {
            if (!focusFirstContentCard()) focusSelectedNavPill();
            return;
        }
        if (stateBox != null && stateBox.getVisibility() == View.VISIBLE
                && stateBtnRow != null && stateBtnRow.getVisibility() == View.VISIBLE) {
            statePrimary.requestFocus();
            return;
        }
        if (focusFirstContentCard()) return;
        if (focusSelectedNavPill()) return;
        focusHeaderBar();
    }

    private NavLoc currentNavLoc() {
        if (liveMode) return new NavLoc(LOC_LIVE, null, null);
        if (settingsMode) return new NavLoc(LOC_SETTINGS, null, null);
        if (mineMode) return new NavLoc(LOC_MINE, null, null);
        if (downloadsMode) return new NavLoc(LOC_DOWNLOADS, null, null);
        if (historyMode) return new NavLoc(LOC_HISTORY, null, null);
        return new NavLoc(LOC_VOD, selectedClassId, selectedClassName);
    }

    private static boolean sameNav(NavLoc a, NavLoc b) {
        if (a == null || b == null) return false;
        if (!a.mode.equals(b.mode)) return false;
        if (!LOC_VOD.equals(a.mode)) return true;
        return a.classId == null ? b.classId == null : a.classId.equals(b.classId);
    }

    /** 切换标签 / 分类前把当前位置压入返回栈（仅电视端使用）。 */
    private void pushCurrentNav(NavLoc target) {
        if (restoringNav || target == null) return;
        NavLoc cur = currentNavLoc();
        if (sameNav(cur, target)) return;
        int n = navStack.size();
        if (n == 0 || !sameNav(navStack.get(n - 1), cur)) {
            navStack.add(cur);
            if (navStack.size() > 24) navStack.remove(0);
        }
    }

    /** 电视端返回：弹出上一处位置并恢复；没有上一处时返回 false（由宿主决定退出应用）。 */
    private boolean popNavToPrevious() {
        NavLoc cur = currentNavLoc();
        NavLoc loc = null;
        while (!navStack.isEmpty()) {
            NavLoc cand = navStack.remove(navStack.size() - 1);
            if (!sameNav(cand, cur)) {
                loc = cand;
                break;
            }
        }
        if (loc == null) return false;
        restoringNav = true;
        try {
            restoreNavLoc(loc);
        } finally {
            restoringNav = false;
        }
        return true;
    }

    /**
     * 恢复到返回栈记录的上一个栏目 / 分类，并把焦点落在该栏目的标签胶囊上
     * （与栏目内按返回先回到本栏目标签的规则保持一致）。
     */
    private void restoreNavLoc(NavLoc loc) {
        if (LOC_SETTINGS.equals(loc.mode)) {
            if (detailVisible) showBrowse();
            enterSettings();
            main.post(new Runnable() {
                @Override
                public void run() {
                    focusSelectedNavPill();
                }
            });
            return;
        }
        if (LOC_LIVE.equals(loc.mode)) {
            if (detailVisible) showBrowse();
            enterLive(false);
            focusSelectedNavPill();
            return;
        }
        if (LOC_DOWNLOADS.equals(loc.mode)) {
            if (liveMode) exitLive();
            if (settingsMode) exitSettings(true);
            historyMode = false;
            showDownloads(false);
            main.post(new Runnable() {
                @Override
                public void run() {
                    focusSelectedNavPill();
                }
            });
            return;
        }
        if (LOC_MINE.equals(loc.mode)) {
            if (liveMode) exitLive();
            if (settingsMode) exitSettings(true);
            historyMode = false;
            showMine();
            main.post(new Runnable() {
                @Override
                public void run() {
                    focusSelectedNavPill();
                }
            });
            return;
        }
        if (LOC_HISTORY.equals(loc.mode)) {
            if (liveMode) exitLive();
            if (settingsMode) exitSettings(true);
            // 恢复到历史栏目：焦点落在「历史」标签胶囊上
            showHistory(true);
            return;
        }
        // ---- 影视分类（推荐 / 电影 / 电视剧 / 综艺 ...）
        if (liveMode) exitLive();
        if (settingsMode) exitSettings(true);
        if (mineMode) leaveMine();
        if (downloadsMode) leaveDownloads();
        if (historyMode) leaveHistory();
        boolean sameClass = loc.classId == null ? selectedClassId == null : loc.classId.equals(selectedClassId);
        if (sameClass && loadedOnce) {
            grid.setVisibility(View.VISIBLE);
            sourcesView.setVisibility(View.GONE);
            refreshHeader();
            refreshNavSelection();
            rebuildRows();
            syncStateBox();
            refreshSourceList();
            updateFooter();
            focusSelectedNavPill();
            return;
        }
        selectedClassId = loc.classId;
        selectedClassName = loc.className == null || loc.className.isEmpty() ? "全部" : loc.className;
        pendingFocusGrid = false;
        refreshNavSelection();
        loadFirstPage(false);
        focusSelectedNavPill();
    }

    /**
     * BACK handling. 影视详情 → 关闭详情回到打开它的卡片（电视端回到栏目胶囊）。
     * 电视端（非 compact）严格按「视频 → 栏目 → 搜索 → 退出」的层级逐级后退：
     * 任意内容区（节目 / 直播 / 视频详情 / 设置 / 下载 / 历史…）→ 当前栏目的标签胶囊；
     * 焦点已在栏目胶囊行 → 顶部「搜索」；
     * 焦点已在顶部状态栏（搜索 / 当前源）→ 返回 false，由宿主弹「再按一次退出程序」/ 退出。
     * 手机端保持原有返回逻辑。
     */
    public boolean handleBack() {
        if (detailVisible) {
            if (!Ui.isCompact(getContext())) {
                // 电视端：详情页（视频）返回 → 栏目（不直接弹回搜索结果弹窗，搜索是下一层）
                detailFromSearch = false;
                showBrowse();
                focusSelectedNavPill();
            } else {
                showBrowse();
            }
            return true;
        }
        if (!Ui.isCompact(getContext())) {
            View f = findFocus();
            if (isDescendant(navRow, f)) {
                // 栏目 → 搜索
                requestFocusCompat(searchChip);
                return true;
            }
            if (f == searchChip || f == sourceChip) {
                // 已在最高层「搜索」：交给宿主处理退出提示 / 退出
                return false;
            }
            // 视频 / 直播 / 设置 / 下载 / 历史 / 状态栏等任意位置 → 当前栏目的标签胶囊
            if (focusSelectedNavPill()) return true;
            return false;
        }
        // ---- 手机端（compact）原有逻辑
        if (liveMode) return false;
        if (settingsMode) {
            exitSettings(true);
            focusSelectedNavPill();
            return true;
        }
        if (mineMode) {
            leaveMine();
            focusSelectedNavPill();
            return true;
        }
        if (downloadsMode) {
            leaveDownloads();
            focusSelectedNavPill();
            return true;
        }
        if (historyMode) {
            leaveHistory();
            focusSelectedNavPill();
            return true;
        }
        return false;
    }

    /** Entry used by global search: open a detail straight from a result. */
    public void openDetailFromOutside(VodSource src, VodItem item) {
        if (src == null || item == null) return;
        detailFromSearch = false;
        if (liveMode) exitLive();
        if (settingsMode) exitSettings(true);
        if (mineMode || historyMode || downloadsMode) {
            mineMode = false;
            historyMode = false;
            downloadsMode = false;
            sourcesView.setVisibility(View.GONE);
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
            refreshNavSelection();
            rebuildRows();
            syncStateBox();
        }
        boolean sourceChanged = source == null || !source.key.equals(src.key);
        if (sourceChanged) {
            browseToken++; // cancel any in-flight page load for the previous source
            source = src;
            repo.setSelectedSource(src.key);
            state = ST_IDLE;
            loadedOnce = false;
            loadingMore = false;
            loadMoreError = null;
            mineMode = false;
            historyMode = false;
            downloadsMode = false;
            grid.setVisibility(View.VISIBLE);
            sourcesView.setVisibility(View.GONE);
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
            items.clear();
            allClasses.clear();
            topClasses.clear();
            classGroup.clear();
            selectedClassId = null;
            selectedClassName = "全部";
            rebuildNavRow();
            rebuildRows();
            syncStateBox();
            refreshHeader();
            refreshSourceList();
            updateFooter();
        }
        openDetail(src, item, -1);
        // 搜索进入的详情：返回列表 / BACK 时恢复搜索结果弹窗，而不是回到普通分类网格
        detailFromSearch = true;
    }

    /** 当前是否正在展示影视详情（供宿主判断从播放器 / 后台返回时是否恢复搜索弹窗）。 */
    public boolean isDetailVisible() {
        return detailVisible;
    }

    // ================================================================ browse: header / nav / footer

    private void refreshHeader() {
        VodSource s = source != null ? source : repo.selectedSource();
        if (source == null && s != null && !repo.sources().isEmpty()) source = s;
        sourceChipText.setText("当前源：" + (s == null ? "未选择" : s.name));
        Boolean h = s == null ? null : repo.healthOf(s.key);
        int color = h == null ? VodTheme.UNKNOWN : (h ? VodTheme.OK : VodTheme.BAD);
        sourceDot.setBackground(VodTheme.round(color, 30f, getContext()));
    }

    private String busyText() {
        if (hotBusy) return "正在导入热门源…";
        if (importBusy) return "正在导入配置…";
        if (healthBusy) return "正在体检线路…";
        if (discoverBusy) return "正在联网发现可用影视源…";
        return null;
    }

    private boolean anyBusy() {
        return hotBusy || importBusy || healthBusy;
    }

    private void refreshBusyUi() {
        updateFooter();
        updateMineSummary();
    }

    private void updateFooter() {
        if (footerHealth == null) return;
        String busy = busyText();
        if (busy != null) {
            footerHealth.setText("⏳ " + busy);
            footerHealth.setTextColor(VodTheme.MUTED);
            return;
        }
        List<VodSource> srcs = repo.sources();
        int total = srcs.size();
        int ok = 0, bad = 0, unknown = 0;
        for (VodSource s : srcs) {
            Boolean h = repo.healthOf(s.key);
            if (h == null) unknown++;
            else if (h) ok++;
            else bad++;
        }
        if (total == 0) {
            footerHealth.setText("线路体检：暂无采集源");
        } else {
            footerHealth.setText(VodTheme.healthSummary(ok, 0, bad, unknown));
        }
        footerHealth.setTextColor(VodTheme.MUTED);
    }

    private void updateMineSummary() {
        if (mineSummary == null) return;
        List<VodSource> srcs = repo.sources();
        int total = srcs.size();
        int ok = 0, bad = 0, unknown = 0;
        for (VodSource s : srcs) {
            Boolean h = repo.healthOf(s.key);
            if (h == null) unknown++;
            else if (h) ok++;
            else bad++;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(total).append(" 个采集源");
        if (total > 0) {
            sb.append(" · 可用 ").append(ok).append(" · 不可用 ").append(bad).append(" · 未检测 ").append(unknown);
        }
        String busy = busyText();
        if (busy != null) sb.append(" · ").append(busy);
        sb.append(compact ? "  ·  点击切换 / 重载当前采集源" : "  ·  OK 切换 / 重载当前采集源");
        mineSummary.setText(sb.toString());
    }

    private void rebuildNavRow() {
        // 记录重建前焦点所在的标签：重建后让焦点落回原标签（或当前选中标签），
        // 期间暂停「焦点即切换」，避免刷新分类 / 换源 / 自动发现后焦点跳到别的栏目。
        View oldFocus = findFocus();
        boolean navHadFocus = isDescendant(navRow, oldFocus);
        String oldFocusId = null;
        if (navHadFocus) {
            int fi = navPills.indexOf(oldFocus);
            if (fi >= 0 && fi < navIds.size()) oldFocusId = navIds.get(fi);
        }
        navRowGen++;
        navSuppressFocusSwitch = true;
        try {
            navRow.removeAllViews();
            navPills.clear();
            navIds.clear();
            // 直播固定在最前；默认进入的推荐栏目仍由 selectedClassId == null 决定，不受标签顺序影响
            addNavPill("直播", NAV_LIVE);
            addNavPill("推荐", NAV_ALL);
            addNavPill("历史", NAV_HISTORY);
            Set<String> seenLabels = new HashSet<>();
            int addedClasses = 0;
            for (VodApi.VodClass vc : topClasses) {
                if (vc.id.isEmpty() || vc.name.isEmpty()) continue;
                String label = topPillLabel(vc);
                if (!seenLabels.add(label)) continue;
                if (addedClasses >= MAX_TOP_PILLS) break;
                addNavPill(label, vc.id);
                addedClasses++;
            }
            if (!topClasses.isEmpty() && allClasses.size() > topClasses.size() + 1) {
                addNavPill("全部分类", NAV_MORE);
            }
            addNavPill("下载", NAV_DOWNLOADS);
            addNavPill("我的源", NAV_MINE);
            addNavPill("设置", NAV_SETTINGS);
            refreshNavSelection();
            // 标签数量 / 文字宽度变化会改变可用的安全边距，同步刷新标签行、网格与头部栏
            applyBrowseLayout();
            applyHeaderSidePadding();
            if (navHadFocus) {
                int target = oldFocusId == null ? -1 : navIds.indexOf(oldFocusId);
                if (target < 0) {
                    for (int i = 0; i < navIds.size(); i++) {
                        if (pillSelected(navIds.get(i))) {
                            target = i;
                            break;
                        }
                    }
                }
                if (target >= 0 && target < navPills.size()) {
                    TextView pv = navPills.get(target);
                    pv.requestFocus();
                    revealNavPill(pv);
                }
            }
        } finally {
            navSuppressFocusSwitch = false;
        }
    }

    public void addNavPill(String label, final String id) {
        Context c = getContext();
        TextView pill = new TextView(c);
        pill.setText(label);
        Ui.textSize(pill, 14f);
        pill.setTypeface(Ui.font(c, 500));
        pill.setIncludeFontPadding(false);
        pill.setSingleLine(true);
        pill.setTextColor(VodTheme.tabText());
        pill.setBackground(VodTheme.tabBg(c));
        // TV 端左右留白 / 间距略收紧（17dp / 7dp），让 13 个标签在 5% 过扫描安全边距内仍能一行放下
        boolean tv = !Ui.isCompact(c);
        int pillPadH = Ui.dp(c, tv ? 17 : 18);
        pill.setPadding(pillPadH, Ui.dp(c, 8), pillPadH, Ui.dp(c, 8));
        pill.setGravity(Gravity.CENTER);
        pill.setFocusable(true);
        pill.setClickable(true);
        pill.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(c, tv ? 6 : 10);
        navRow.addView(pill, lp);
        VodTheme.attachFocusScale(pill, 1.06f, 0f, new Runnable() {
            @Override
            public void run() {
                revealNavPill(pill);
            }
        });
        final String labelF = label;
        pill.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onNavClicked(id, labelF);
            }
        });
        // 电视端：遥控器把焦点移到某个栏目上就直接切到该栏目（无需按 OK 确认）
        final int gen = navRowGen;
        pill.setOnFocusChangeListener(new OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) onNavFocused(v, id, labelF, gen);
            }
        });
        navPills.add(pill);
        navIds.add(id);
    }

    /** Label shown on a top pill: canonical group when the leaf belongs to one. */
    private String topPillLabel(VodApi.VodClass tc) {
        if (tc == null) return "";
        String g = classGroup.get(tc.id);
        return g != null && !g.isEmpty() ? g : tc.name;
    }

    /** True when the selected leaf belongs to a top category group (电影 / 电视剧 / ...). */
    private boolean classInTopNav() {
        if (selectedClassId == null) return false;
        String g = classGroup.get(selectedClassId);
        for (int i = 0; i < topClasses.size(); i++) {
            VodApi.VodClass tc = topClasses.get(i);
            if (selectedClassId.equals(tc.id)) return true;
            if (g != null && g.equals(topPillLabel(tc))) return true;
        }
        return false;
    }

    private boolean pillSelected(String id) {
        if (NAV_LIVE.equals(id)) return liveMode;
        if (NAV_SETTINGS.equals(id)) return settingsMode;
        if (NAV_MINE.equals(id)) return mineMode && !liveMode && !settingsMode;
        if (NAV_DOWNLOADS.equals(id)) return downloadsMode && !liveMode && !settingsMode;
        if (NAV_HISTORY.equals(id)) return historyMode && !liveMode && !settingsMode && !mineMode && !downloadsMode;
        if (liveMode || settingsMode || mineMode || historyMode || downloadsMode) return false;
        if (NAV_ALL.equals(id)) return selectedClassId == null;
        if (NAV_MORE.equals(id)) return selectedClassId != null && !classInTopNav();
        if (id.equals(selectedClassId)) return true;
        String g = classGroup.get(selectedClassId);
        if (g != null) {
            for (int i = 0; i < topClasses.size(); i++) {
                VodApi.VodClass tc = topClasses.get(i);
                if (tc.id.equals(id)) return g.equals(topPillLabel(tc));
            }
        }
        return false;
    }

    private void refreshNavSelection() {
        for (int i = 0; i < navPills.size(); i++) {
            navPills.get(i).setSelected(pillSelected(navIds.get(i)));
        }
    }

    private void onNavClicked(String id, String label) {
        if (NAV_MORE.equals(id)) {
            showAllClassesDialog();
            return;
        }
        // 电视端：点击已选中的栏目 = 刷新当前栏目（切换栏目时焦点移上去就已自动切好）；
        // 手机端不再通过重复点击栏目刷新，改为在栏目内容顶部下拉刷新。
        if (pillSelected(id)) {
            if (!Ui.isCompact(getContext())) refreshSelectedNav(id);
            return;
        }
        switchNav(id, label, true);
    }

    /**
     * 电视端遥控器焦点移到栏目胶囊上即切换栏目（无需按 OK 确认）。
     * 与点击切换的区别：不把焦点自动跳进内容区，方便继续用 ← / → 浏览其它栏目；
     * 「全部分类」不是栏目页（点击才弹出分类选择框），不随焦点切换。
     */
    private void onNavFocused(final View pill, final String id, final String label, final int gen) {
        if (Ui.isCompact(getContext())) return;
        if (NAV_MORE.equals(id)) return;
        if (navSuppressFocusSwitch) return;
        if (pillSelected(id)) return;
        // 延后到下一帧：焦点在标签行内快速移动时只切换最终停留的栏目，避免连续加载中间栏目
        main.post(new Runnable() {
            @Override
            public void run() {
                if (gen != navRowGen) return;
                if (pill.getParent() != navRow || !pill.hasFocus()) return;
                if (navSuppressFocusSwitch) return;
                if (pillSelected(id) || NAV_MORE.equals(id)) return;
                switchNav(id, label, false);
            }
        });
    }

    /**
     * 切换栏目。focusContent=true（点击切换）时沿用原行为：切完把焦点移进内容区；
     * false（遥控器焦点自动切换）时焦点留在栏目胶囊上。
     */
    private void switchNav(String id, String label, boolean focusContent) {
        if (pillSelected(id)) return;
        if (!Ui.isCompact(getContext())) {
            NavLoc target;
            if (NAV_LIVE.equals(id)) target = new NavLoc(LOC_LIVE, null, null);
            else if (NAV_SETTINGS.equals(id)) target = new NavLoc(LOC_SETTINGS, null, null);
            else if (NAV_HISTORY.equals(id)) target = new NavLoc(LOC_HISTORY, null, null);
            else if (NAV_DOWNLOADS.equals(id)) target = new NavLoc(LOC_DOWNLOADS, null, null);
            else if (NAV_MINE.equals(id)) target = new NavLoc(LOC_MINE, null, null);
            else target = new NavLoc(LOC_VOD, NAV_ALL.equals(id) ? null : id, NAV_ALL.equals(id) ? "全部" : label);
            pushCurrentNav(target);
        }
        if (NAV_LIVE.equals(id)) {
            enterLive(focusContent);
            return;
        }
        if (NAV_SETTINGS.equals(id)) {
            enterSettings(focusContent);
            return;
        }
        // Every VOD pill leaves the 直播 / 设置 screens first.
        if (liveMode) exitLive();
        if (settingsMode) exitSettings(true);
        if (NAV_HISTORY.equals(id)) {
            // showHistory(focusPill)：true 保持焦点在胶囊上，false 把焦点移进首张历史卡片
            showHistory(!focusContent);
            return;
        }
        if (NAV_DOWNLOADS.equals(id)) {
            if (mineMode) {
                mineMode = false;
                sourcesView.setVisibility(View.GONE);
            }
            showDownloads(focusContent);
            return;
        }
        if (NAV_MINE.equals(id)) {
            if (downloadsMode) {
                downloadsMode = false;
                if (downloadsView != null) downloadsView.setVisibility(View.GONE);
            }
            showMine();
            if (focusContent) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        focusFirstMineAction();
                    }
                });
            }
            return;
        }
        boolean wasMine = mineMode;
        if (wasMine) {
            mineMode = false;
            sourcesView.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
            refreshNavSelection();
        }
        boolean wasHistory = historyMode;
        if (wasHistory) {
            historyMode = false;
            refreshNavSelection();
        }
        boolean wasDownloads = downloadsMode;
        if (wasDownloads) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
            refreshNavSelection();
        }
        if (NAV_ALL.equals(id)) {
            if (selectedClassId == null && state == ST_READY && loadedOnce) {
                rebuildRows();
                syncStateBox();
                if (focusContent) focusFirstContentCard();
                else focusSelectedNavPill();
                return;
            }
            selectedClassId = null;
            selectedClassName = "全部";
            refreshNavSelection();
            pendingFocusGrid = focusContent;
            loadFirstPage(false);
            return;
        }
        if (!wasMine && !wasHistory && !wasDownloads && id.equals(selectedClassId)) {
            if (!focusContent) {
                focusSelectedNavPill();
                return;
            }
            if (!focusFirstContentCard()) focusSelectedNavPill();
            return;
        }
        selectedClassId = id;
        selectedClassName = label;
        refreshNavSelection();
        pendingFocusGrid = focusContent;
        loadFirstPage(false);
    }

    /** 历史标签页：仅在此时展示观看历史 / 继续观看卡片；推荐与分类网格不再混入。 */
    private void showHistory() {
        showHistory(false);
    }

    /** @param focusPill true 时焦点落在「历史」标签胶囊（返回恢复时）；否则落在首张历史卡片。 */
    private void showHistory(final boolean focusPill) {
        if (mineMode) {
            mineMode = false;
            sourcesView.setVisibility(View.GONE);
        }
        if (downloadsMode) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        }
        historyMode = true;
        pendingFocusGrid = false;
        grid.setVisibility(View.VISIBLE);
        refreshNavSelection();
        rebuildRows();
        syncStateBox();
        grid.scrollToPosition(0);
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!historyMode || liveMode || settingsMode || mineMode) return;
                if (focusPill) {
                    focusSelectedNavPill();
                    return;
                }
                if (!focusFirstContentCard()) focusSelectedNavPill();
            }
        });
    }

    private void leaveHistory() {
        if (!historyMode) return;
        historyMode = false;
        refreshNavSelection();
        rebuildRows();
        syncStateBox();
    }

    private void showMine() {
        boolean first = !mineMode;
        if (downloadsMode) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        }
        mineMode = true;
        historyMode = false;
        grid.setVisibility(View.GONE);
        sourcesView.setVisibility(View.VISIBLE);
        refreshNavSelection();
        if (first) {
            syncStateBox();
        }
        refreshSourceList();
        updateFooter();
    }

    private void openMineFromChip() {
        if (detailVisible) return;
        showMine();
        main.post(new Runnable() {
            @Override
            public void run() {
                focusFirstMineAction();
            }
        });
    }

    /** Header 「当前源」：弹出下拉列表直接切换采集源，不再跳到「我的源」页面。 */
    private void showSourcePicker() {
        if (detailVisible) return;
        final java.util.List<VodSource> list = new ArrayList<>(repo.sources());
        if (list.isEmpty()) {
            Ui.toast(getContext(), "还没有可用采集源，请先刷新或导入配置");
            return;
        }
        final VodSource cur = source != null ? source : repo.selectedSource();
        String[] labels = new String[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            VodSource s = list.get(i);
            Boolean h = repo.healthOf(s.key);
            String state = h == null ? "" : (h ? "  ·  可用" : "  ·  异常");
            labels[i] = s.name + state;
            if (cur != null && s.key.equals(cur.key)) checked = i;
        }
        checked = Math.max(0, checked);
        // App-styled picker (navy glass card, accent focus ring, tick on current source) — same language as the app UI.
        AppDialog.singleChoice(getContext(), "切换当前源", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= list.size()) return;
                VodSource pick = list.get(which);
                selectSourceFromMine(pick);
                Ui.toast(getContext(), "当前源：" + pick.name);
            }
        });
    }

    private void leaveMine() {
        if (!mineMode) return;
        mineMode = false;
        sourcesView.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        refreshNavSelection();
        refreshHeader();
        rebuildRows();
        syncStateBox();
        refreshSourceList();
        updateFooter();
    }

    private void focusFirstMineAction() {
        if (mineHot != null) mineHot.requestFocus();
    }

    private boolean focusFirstSourceRow() {
        if (srcAdapter == null || srcAdapter.getItemCount() == 0) return false;
        srcList.scrollToPosition(0);
        srcList.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder vh = srcList.findViewHolderForAdapterPosition(0);
                if (vh != null) {
                    vh.itemView.requestFocus();
                } else {
                    srcList.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            RecyclerView.ViewHolder vh2 = srcList.findViewHolderForAdapterPosition(0);
                            if (vh2 != null) vh2.itemView.requestFocus();
                            else srcList.requestFocus();
                        }
                    }, 90);
                }
            }
        });
        return true;
    }

    private void refreshSourceList() {
        if (srcAdapter != null) srcAdapter.notifyDataSetChanged();
        updateMineSummary();
    }

    /** Rebind the 我的源 list while keeping focus on the source row the user was on. */
    private void refreshSourceListKeepFocus() {
        int pos = -1;
        if (srcList != null) {
            View f = srcList.findFocus();
            if (f != null) {
                RecyclerView.ViewHolder vh = srcList.getChildViewHolder(f);
                if (vh != null) pos = vh.getBindingAdapterPosition();
            }
        }
        refreshSourceList();
        if (pos >= 0) {
            final int restorePos = pos;
            srcList.post(new Runnable() {
                @Override
                public void run() {
                    if (srcList.findFocus() != null) return;
                    RecyclerView.ViewHolder vh = srcList.findViewHolderForAdapterPosition(restorePos);
                    if (vh != null) vh.itemView.requestFocus();
                    else focusFirstMineAction();
                }
            });
        }
    }

    /** Focuses the pill that matches the current mode (推荐 / category / 直播 / 我的源 / 设置). */
    private boolean focusSelectedNavPill() {
        if (navPills.isEmpty()) return false;
        int target = 0;
        boolean found = false;
        for (int i = 0; i < navIds.size(); i++) {
            if (pillSelected(navIds.get(i))) { target = i; found = true; break; }
        }
        if (!found) {
            for (int i = 0; i < navIds.size(); i++) {
                if (NAV_ALL.equals(navIds.get(i))) { target = i; break; }
            }
        }
        final TextView v = navPills.get(Math.min(target, navPills.size() - 1));
        boolean ok = requestFocusCompat(v);
        revealNavPill(v);
        return ok;
    }

    /**
     * 电视端焦点请求：普通 requestFocus 在窗口处于触摸模式（刚用鼠标 / 触屏点过）时会失败，
     * 此时退回 requestFocusFromTouch，保证返回键层级（视频 → 栏目 → 搜索 → 退出提示）始终生效。
     */
    private static boolean requestFocusCompat(View v) {
        if (v == null) return false;
        if (v.requestFocus()) return true;
        try {
            return v.requestFocusFromTouch();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Used by the activity / 设置 when focus has to return to the category pills. */
    public boolean focusNavSelection() {
        return focusSelectedNavPill();
    }

    /** 电视端顶部「状态栏」：当前源 / 搜索 所在的头部条。 */
    public void focusHeaderBar() {
        if (sourceChip != null) {
            headerFocusRequested = true;
            sourceChip.requestFocus();
            headerFocusRequested = false;
        }
    }

    /**
     * Scrolls the pill nav so the focused pill is fully visible. Never use
     * HorizontalScrollView.requestChildFocus here: its child is navRow, so passing a pill would
     * unfocus the pill on this Android 9 build.
     */
    private void revealNavPill(final TextView pill) {
        if (navScroll == null || pill == null) return;
        navScroll.post(new Runnable() {
            @Override
            public void run() {
                if (pill.getParent() != navRow || navRow.getWidth() == 0) return;
                Context c = getContext();
                int w = navScroll.getWidth();
                int max = Math.max(0, navRow.getWidth() - w);
                int viewLeft = navScroll.getScrollX();
                // 焦点放大 6% 会在两侧外扩约 6dp；额外留出安全边距，避免滚动后第一个 / 最后一个标签贴边被裁切
                int margin = Math.max(Ui.dp(c, 24), tvSidePad(c)) + Ui.dp(c, 6);
                int left = pill.getLeft();
                int right = pill.getRight();
                int target = viewLeft;
                if (left - viewLeft < margin) {
                    target = left - margin;              // 向左滚动，让左侧留出 margin
                } else if (right - viewLeft > w - margin) {
                    target = right + margin - w;         // 向右滚动，让右侧留出 margin
                } else {
                    return;
                }
                target = Math.max(0, Math.min(max, target));
                if (target == viewLeft) return;
                navScroll.smoothScrollTo(target, 0);
            }
        });
    }

    /**
     * 再次点击已选中的栏目：按栏目类型刷新对应数据（替代原顶栏「刷新」按钮）。
     * 直播 / 我的源 / 历史 / 设置各自刷新自己的栏目，影视分类与推荐重新拉取当前采集源。
     */
    private void refreshSelectedNav(String id) {
        if (anyBusy()) {
            Ui.toast(getContext(), "正在处理中，请稍候…");
            return;
        }
        if (NAV_LIVE.equals(id)) {
            if (liveTab != null) liveTab.refreshCatalog();
            if (settingsTab != null) settingsTab.refreshRows();
            return;
        }
        if (NAV_SETTINGS.equals(id)) {
            if (settingsTab != null) settingsTab.refreshRows();
            pendingFocusGrid = false;
            VodApi.clearPageCache();
            loadFirstPage(false);
            Ui.toast(getContext(), "已刷新采集源");
            return;
        }
        if (NAV_MINE.equals(id)) {
            refreshSourceList();
            updateFooter();
            Ui.toast(getContext(), "已刷新采集源列表");
            return;
        }
        if (NAV_HISTORY.equals(id)) {
            showHistory();
            Ui.toast(getContext(), "已刷新观看历史");
            return;
        }
        if (NAV_DOWNLOADS.equals(id)) {
            refreshDownloads(true);
            Ui.toast(getContext(), "已刷新下载列表");
            return;
        }
        pendingFocusGrid = true;
        VodApi.clearPageCache();
        if (NAV_ALL.equals(id)) {
            // 推荐：重新拉取首页与分类，导航标签随最新分类重建
            loadFirstPage(true);
        } else {
            // 分类栏目：保留当前选中分类，仅重新拉取该栏目第一页
            loadFirstPage(false);
        }
        Ui.toast(getContext(), "正在刷新当前采集源…");
    }

    private void focusContentFromNav() {
        if (liveMode) {
            // 直播：栏目胶囊按 ↓ 先到「筛选」按钮，再由筛选按 ↓ 到首个节目
            if (liveTab != null) liveTab.focusFilter();
            return;
        }
        if (settingsMode) {
            if (settingsTab != null) settingsTab.focusDefault();
            return;
        }
        if (mineMode) {
            focusFirstMineAction();
            return;
        }
        if (downloadsMode) {
            if (!focusFirstDownloadRow()) focusSelectedNavPill();
            return;
        }
        if (historyMode) {
            if (!focusFirstContentCard()) focusSelectedNavPill();
            return;
        }
        if (stateBox != null && stateBox.getVisibility() == View.VISIBLE) {
            if (statePrimary != null && statePrimary.getVisibility() == View.VISIBLE) statePrimary.requestFocus();
            return;
        }
        if (!focusFirstContentCard()) {
            if (!focusFooterRow()) focusSelectedNavPill();
        }
    }

    // ================================================================ browse: state box

    private void syncStateBox() {
        if (stateBox == null) return;
        if (mineMode || historyMode || downloadsMode) {
            stateBox.setVisibility(View.GONE);
            stateBoxKind = -1;
            return;
        }
        int kind = -1;
        if (state == ST_LOADING) kind = STATE_LOADING;
        else if (state == ST_ERROR) kind = STATE_ERROR;
        else if (rows.isEmpty()) {
            if (state == ST_READY || repo.sources().isEmpty()) {
                kind = STATE_EMPTY;
            } else if (!loadedOnce) {
                kind = STATE_LOADING;
            }
        }
        if (kind < 0) {
            stateBox.setVisibility(View.GONE);
            stateBoxKind = -1;
            return;
        }
        applyStateBox(kind);
        stateBox.setVisibility(View.VISIBLE);
    }

    private void applyStateBox(int kind) {
        stateBoxKind = kind;
        stateIcon.setText("📡");
        statePaste.setVisibility(View.VISIBLE);
        stateHealth.setVisibility(View.VISIBLE);
        if (kind == STATE_LOADING) {
            stateProgress.setVisibility(View.VISIBLE);
            stateIcon.setVisibility(View.GONE);
            stateTitle.setVisibility(View.GONE);
            Ui.textSize(stateText, 14f);
            stateText.setTextColor(VodTheme.MUTED);
            stateText.setText("正在加载片库，请稍候…");
            stateBtnRow.setVisibility(View.GONE);
        } else if (kind == STATE_ERROR) {
            stateProgress.setVisibility(View.GONE);
            stateIcon.setVisibility(View.VISIBLE);
            stateTitle.setVisibility(View.VISIBLE);
            stateTitle.setText("加载失败 · " + (source == null ? "影视" : source.name));
            String detail = lastError == null || lastError.isEmpty() ? "无法连接该采集源" : lastError;
            Ui.textSize(stateText, 13f);
            stateText.setTextColor(VodTheme.MUTED);
            stateText.setText(detail + "\n可重试、切换其他采集源，或在下方一键导入新的热门接口。");
            stateBtnRow.setVisibility(View.VISIBLE);
            statePrimary.setText("重新加载");
            statePaste.setText("粘贴配置地址");
            stateHealth.setText("源体检");
        } else {
            stateProgress.setVisibility(View.GONE);
            stateIcon.setVisibility(View.VISIBLE);
            stateTitle.setVisibility(View.VISIBLE);
            stateTitle.setText("还没有可用接口源");
            Ui.textSize(stateText, 13f);
            stateText.setTextColor(VodTheme.MUTED);
            stateText.setText(HINT_EMPTY_DESC);
            stateBtnRow.setVisibility(View.VISIBLE);
            statePrimary.setText("一键导入热门源");
            statePaste.setText("粘贴配置地址");
            stateHealth.setText("源体检");
        }
    }

    // ================================================================ browse: data loading

    /** Section heading like the design: 推荐, or 电影 / 电影 · 动作片 for a category. */
    private String mainTitleText() {
        if (selectedClassId == null) return "推荐";
        String label = selectedClassName == null || selectedClassName.isEmpty() ? "全部" : selectedClassName;
        String g = classGroup.get(selectedClassId);
        if (g == null || g.isEmpty()) return label;
        if (label.equals(g)) return g;
        String leaf = label;
        int slash = leaf.indexOf('/');
        if (slash >= 0 && slash < leaf.length() - 1) leaf = leaf.substring(slash + 1);
        if (leaf.equals(g)) return g;
        return g + " · " + leaf;
    }

    private String mainCountText() {
        StringBuilder sb = new StringBuilder();
        if (source != null) sb.append(source.name).append(" · ");
        sb.append(items.size()).append(" 部");
        if (pageCount > 1) sb.append(" · 第 ").append(page).append("/").append(pageCount).append(" 页");
        return sb.toString();
    }

    private void loadFirstPage(boolean resetCategory) {
        final VodSource src = source != null ? source : repo.selectedSource();
        if (src == null) {
            source = null;
            state = ST_IDLE;
            items.clear();
            rows.clear();
            gridAdapter.notifyDataSetChanged();
            syncStateBox();
            refreshHeader();
            refreshNavSelection();
            updateFooter();
            finishPullRefresh(false);
            return;
        }
        source = src;
        repo.setSelectedSource(src.key);
        final int token = ++browseToken;
        state = ST_LOADING;
        loadingMore = false;
        loadMoreError = null;
        items.clear();
        if (resetCategory) {
            selectedClassId = null;
            selectedClassName = "全部";
            allClasses.clear();
            topClasses.clear();
            rebuildNavRow();
        }
        refreshHeader();
        refreshNavSelection();
        rebuildRows();
        syncStateBox();
        updateFooter();
        final String typeId = selectedClassId;
        io.execute(new Runnable() {
            @Override
            public void run() {
                String err = null;
                VodApi.Page p = null;
                List<VodApi.VodClass> classes = null;
                try {
                    p = VodApi.fetchPage(src, typeId, 1, null);
                    classes = new ArrayList<>(p.classes);
                    if (classes.isEmpty() && typeId == null) {
                        try {
                            classes = VodApi.fetchClasses(src);
                        } catch (Throwable ignored) {}
                    }
                } catch (Throwable t) {
                    err = errText(t);
                }
                final String fErr = err;
                final VodApi.Page fp = p;
                final List<VodApi.VodClass> fClasses = classes;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != browseToken) return;
                        if (fp == null) {
                            repo.setHealth(src.key, false);
                            state = ST_ERROR;
                            lastError = fErr == null ? "无法连接采集源" : fErr;
                            items.clear();
                            loadingMore = false;
                            loadMoreError = null;
                            failedIds.clear();
                            rebuildRows();
                            syncStateBox();
                            refreshHeader();
                            refreshNavSelection();
                            refreshSourceList();
                            updateFooter();
                            finishPullRefresh(false);
                            if (autoSwitchToHealthy(src)) return;
                            if (pendingFocusGrid) {
                                pendingFocusGrid = false;
                                if (!liveMode && !settingsMode && statePrimary != null) statePrimary.requestFocus();
                            }
                            return;
                        }
                        repo.setHealth(src.key, true);
                        autoSwitchCount = 0;
                        loadedOnce = true;
                        if (fClasses != null && !fClasses.isEmpty() && (resetCategory || allClasses.isEmpty())) {
                            setClasses(fClasses);
                        }
                        failedIds.clear();
                        items.clear();
                        items.addAll(fp.items);
                        PinyinUtil.recordAll(fp.items);
                        page = 1;
                        pageCount = Math.max(1, fp.pageCount);
                        state = ST_READY;
                        loadingMore = false;
                        loadMoreError = null;
                        rebuildRows();
                        syncStateBox();
                        refreshNavSelection();
                        refreshHeader();
                        updateFooter();
                        finishPullRefresh(true);
                        grid.scrollToPosition(0);
                        if (pendingFocusGrid) {
                            if (!liveMode && !settingsMode && !mineMode && !historyMode) {
                                if (!focusFirstContentCard()) {
                                    if (statePrimary.getVisibility() == View.VISIBLE) statePrimary.requestFocus();
                                    else focusSelectedNavPill();
                                }
                            }
                            pendingFocusGrid = false;
                        }
                    }
                });
            }
        });
    }

    private void loadMore() {
        loadMore(loadMoreAnchorCol, -1);
    }

    private boolean loadMoreOnScrollPosted;
    private final Runnable loadMoreOnScrollTask = new Runnable() {
        @Override
        public void run() {
            loadMoreOnScrollPosted = false;
            maybeLoadMoreOnScroll();
        }
    };

    /**
     * 滚动回调（onScrolled / onScrollStateChanged）里不能直接改 RecyclerView 数据：
     * appendFooterRow() 的 notifyItemInserted 会触发 RecyclerView「Cannot call this method in a
     * scroll callback」内部错误，导致焦点丢失（跳到顶部「当前源」）或列表跳动。
     * 因此延后到下一个消息循环再判断是否需要翻页。
     */
    private void scheduleLoadMoreOnScroll() {
        if (loadMoreOnScrollPosted) return;
        loadMoreOnScrollPosted = true;
        grid.post(loadMoreOnScrollTask);
    }

    /** Touch / swipe-up infinite scroll: loads the next page once the bottom of the grid is near. */
    private void maybeLoadMoreOnScroll() {
        if (state != ST_READY || loadingMore || loadMoreError != null || source == null) return;
        if (mineMode || historyMode || downloadsMode || liveMode || settingsMode || detailVisible) return;
        if (page >= pageCount || rows.isEmpty()) return;
        if (!(grid.getLayoutManager() instanceof LinearLayoutManager)) return;
        LinearLayoutManager lm = (LinearLayoutManager) grid.getLayoutManager();
        int total = lm.getItemCount();
        int last = lm.findLastVisibleItemPosition();
        if (total <= 0 || last < 0 || last < total - 3) return;
        loadMore(gridSpan - 1, -1, true);
    }

    private void loadMore(int col, int anchorMainPos) {
        loadMore(col, anchorMainPos, false);
    }

    private void loadMore(int col, int anchorMainPos, final boolean fromScroll) {
        if (state != ST_READY || loadingMore || page >= pageCount || source == null) return;
        if (historyMode || downloadsMode) return;
        loadMoreAnchorCol = Math.max(0, Math.min(gridSpan - 1, col));
        loadMoreFromShown = mainShownCount();
        loadMoreAnchorRow = anchorMainPos >= 0 ? rowIndexForMainPos(anchorMainPos) : -1;
        if (loadMoreAnchorRow < 0) {
            int last = rowIndexForMainPos(loadMoreFromShown - 1);
            loadMoreAnchorRow = last;
        }
        loadingMore = true;
        loadMoreError = null;
        // 只追加「正在加载」页脚，不做整表 notifyDataSetChanged：保留当前聚焦卡片（电视端按 ↓ 翻页时焦点不再跳回状态栏）
        appendFooterRow();
        final int token = browseToken;
        final int nextPage = page + 1;
        final VodSource src = source;
        final String typeId = selectedClassId;
        io.execute(new Runnable() {
            @Override
            public void run() {
                String err = null;
                VodApi.Page p = null;
                try {
                    p = VodApi.fetchPage(src, typeId, nextPage, null);
                } catch (Throwable t) {
                    err = errText(t);
                }
                final String fErr = err;
                final VodApi.Page fp = p;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != browseToken) return;
                        loadingMore = false;
                        if (fp == null) {
                            loadMoreError = fErr == null ? "网络错误" : fErr;
                            int footIdx = footerRowIndex();
                            if (footIdx < 0) appendFooterRow();
                            else gridAdapter.notifyItemChanged(footIdx);
                            if (!fromScroll) focusFooterRow();
                            return;
                        }
                        int fromShown = loadMoreFromShown;
                        int baseIndex = items.size();
                        items.addAll(fp.items);
                        PinyinUtil.recordAll(fp.items);
                        page = nextPage;
                        pageCount = Math.max(page, fp.pageCount);
                        if (fp.items.isEmpty()) page = pageCount; // avoid endless empty pages
                        loadMoreError = null;
                        // 增量更新：移除页脚 + 追加新卡片（不整表刷新，保持当前焦点与滚动位置）
                        removeFooterRow();
                        int added = appendMainRows(baseIndex, fp.items);
                        if (added > 0) gridAdapter.notifyItemRangeInserted(rows.size() - added, added);
                        updateMainHeaderRow();
                        refreshHeader();
                        if (fromScroll) {
                            // page appended below the current viewport: stay at the user's scroll position
                            if (page < pageCount) grid.post(new Runnable() {
                                @Override
                                public void run() {
                                    maybeLoadMoreOnScroll();
                                }
                            });
                        } else {
                            focusFirstNewMainCard(fromShown, loadMoreAnchorCol);
                        }
                    }
                });
            }
        });
    }

    private static String errText(Throwable t) {
        String s = t == null ? null : t.getMessage();
        if (s == null || s.trim().isEmpty()) s = t == null ? "未知错误" : t.getClass().getSimpleName();
        s = s.trim();
        return s.length() > 70 ? s.substring(0, 70) + "…" : s;
    }

    // ================================================================ browse: categories

    private static boolean containsClassId(List<VodApi.VodClass> list, String id) {
        if (id == null) return false;
        for (VodApi.VodClass vc : list) if (id.equals(vc.id)) return true;
        return false;
    }

    /** Preferred representative leaf inside a root group (国产剧 / 大陆综艺 / 国产动漫 ...). */
    private static boolean preferredLeafName(String name) {
        if (name == null) return false;
        return name.contains("国产") || name.contains("大陆") || name.contains("内地")
                || name.contains("中国") || name.contains("华语");
    }

    /** Order of root groups in the pill bar: 电影, 剧集, 综艺, 动漫, 短剧, 体育, 其他, 伦理, 预告/资讯. */
    private static int rootPriority(String name) {
        if (name == null) return 6;
        if (name.contains("电影")) return 0;
        if (name.contains("短剧")) return 4;
        if (name.contains("动漫") || name.contains("动画")) return 3;
        if (name.contains("综艺")) return 2;
        if (name.contains("剧")) return 1;
        if (name.contains("体育") || name.contains("赛事") || name.contains("足球") || name.contains("篮球")) return 5;
        if (name.contains("伦理")) return 8;
        if (name.contains("预告") || name.contains("资讯") || name.contains("演唱会")) return 9;
        return 6;
    }

    /**
     * Canonical nav label for a category root / prefix so feeds that name them 电影片 / 连续剧 /
     * 综艺片 / 动漫片 show the same 电影 / 电视剧 / 综艺 / 动漫 pills as the 噜噜TV design.
     */
    private static String canonicalGroup(String name) {
        if (name == null) return "";
        String n = name.trim();
        if (n.contains("短剧")) return "短剧";
        if (n.contains("动漫") || n.contains("动画")) return "动漫";
        if (n.contains("综艺")) return "综艺";
        if (n.contains("电影")) return "电影";
        if (n.contains("剧")) return "电视剧";
        if (n.contains("体育") || n.contains("赛事") || n.contains("足球") || n.contains("篮球")) return "体育";
        return n;
    }

    /** Nav group label for a leaf bucket: 1 电影, 2 电视剧, 3 综艺, 4 动漫, 5 短剧, 6 体育. */
    private static String bucketGroupName(int bucket) {
        switch (bucket) {
            case 1: return "电影";
            case 2: return "电视剧";
            case 3: return "综艺";
            case 4: return "动漫";
            case 5: return "短剧";
            case 6: return "体育";
            default: return null;
        }
    }

    /** Genre bucket for flat (pid-less) class lists: 1 电影, 2 剧集, 3 综艺, 4 动漫, 5 短剧, 6 体育. */
    private static int leafBucket(String name) {
        if (name == null) return 7;
        if (name.contains("综艺")) return 3;
        if (name.contains("动漫") || name.contains("动画")) return 4;
        if (name.contains("短剧")) return 5;
        if (name.contains("体育") || name.contains("赛事") || name.contains("足球") || name.contains("篮球")) return 6;
        if (name.contains("剧")) return 2;
        if (name.endsWith("片")) return 1;
        return 7;
    }

    private static void collectLeafClasses(String parentId, Map<String, List<VodApi.VodClass>> children,
                                           List<VodApi.VodClass> out, int depth) {
        if (parentId == null || depth > 4) return;
        List<VodApi.VodClass> kids = children.get(parentId);
        if (kids == null) return;
        for (VodApi.VodClass k : kids) {
            if (k.id == null || k.id.isEmpty() || k.name == null || k.name.isEmpty()) continue;
            List<VodApi.VodClass> kk = children.get(k.id);
            if (kk == null || kk.isEmpty()) {
                if (!containsClassId(out, k.id)) out.add(k);
            } else {
                collectLeafClasses(k.id, children, out, depth + 1);
            }
        }
    }

    /**
     * Picks the category pills. MacCMS feeds rarely aggregate child classes under their parent
     * type id (e.g. 电影片/电视剧 often return 0 items for t=<parent>), so pills point at leaf
     * classes that actually hold content: one representative leaf per root group first
     * (动作片 / 国产剧 / 大陆综艺 / 国产动漫 ...), then more leaves of those groups.
     * Feeds with "parent/child" names and no pids (淘片, which ignores t=) get no class pills.
     */
    private void setClasses(List<VodApi.VodClass> classes) {
        allClasses.clear();
        allClasses.addAll(classes);
        topClasses.clear();
        classGroup.clear();
        boolean anyPid = false;
        for (VodApi.VodClass vc : allClasses) if (vc.pid != null && !vc.pid.isEmpty()) anyPid = true;

        List<VodApi.VodClass> picks = new ArrayList<>();
        if (anyPid) {
            final Map<String, List<VodApi.VodClass>> children = new HashMap<>();
            Set<String> parentIds = new HashSet<>();
            for (VodApi.VodClass vc : allClasses) {
                if (vc.pid == null || vc.pid.isEmpty()) continue;
                parentIds.add(vc.pid);
                List<VodApi.VodClass> l = children.get(vc.pid);
                if (l == null) {
                    l = new ArrayList<>();
                    children.put(vc.pid, l);
                }
                l.add(vc);
            }
            List<VodApi.VodClass> roots = new ArrayList<>();
            for (VodApi.VodClass vc : allClasses) {
                if (vc.id.isEmpty() || vc.name.isEmpty()) continue;
                if ("0".equals(vc.pid)) roots.add(vc);
            }
            if (roots.isEmpty()) {
                // Exotic feeds whose roots use a non-zero parent id: prefer classes nobody points at.
                for (VodApi.VodClass vc : allClasses) {
                    if (vc.id.isEmpty() || vc.name.isEmpty()) continue;
                    if ((vc.pid == null || vc.pid.isEmpty()) && !parentIds.contains(vc.id)) roots.add(vc);
                }
            }
            if (roots.isEmpty()) {
                for (VodApi.VodClass vc : allClasses) {
                    if (vc.id.isEmpty() || vc.name.isEmpty()) continue;
                    if (!parentIds.contains(vc.id)) roots.add(vc);
                }
            }
            Collections.sort(roots, new Comparator<VodApi.VodClass>() {
                @Override
                public int compare(VodApi.VodClass a, VodApi.VodClass b) {
                    int pa = rootPriority(a.name), pb = rootPriority(b.name);
                    return pa < pb ? -1 : (pa > pb ? 1 : 0);
                }
            });
            List<VodApi.VodClass> extra = new ArrayList<>();
            for (VodApi.VodClass root : roots) {
                List<VodApi.VodClass> leaves = new ArrayList<>();
                List<VodApi.VodClass> kids = children.get(root.id);
                if (kids == null || kids.isEmpty()) {
                    leaves.add(root); // top-level class without children (伦理片 / 预告片 ...)
                } else {
                    collectLeafClasses(root.id, children, leaves, 0);
                }
                if (leaves.isEmpty()) continue;
                String cg = canonicalGroup(root.name);
                for (VodApi.VodClass lf : leaves) {
                    if (lf.id != null && !lf.id.isEmpty() && !classGroup.containsKey(lf.id)) {
                        classGroup.put(lf.id, cg);
                    }
                }
                VodApi.VodClass pick = leaves.get(0);
                for (VodApi.VodClass lf : leaves) {
                    if (preferredLeafName(lf.name)) { pick = lf; break; }
                }
                if (!containsClassId(picks, pick.id)) picks.add(pick);
                for (VodApi.VodClass lf : leaves) {
                    if (!lf.id.equals(pick.id) && !containsClassId(picks, lf.id) && !containsClassId(extra, lf.id)) {
                        extra.add(lf);
                    }
                }
            }
            for (VodApi.VodClass lf : extra) {
                if (picks.size() >= MAX_TOP_PILLS) break;
                if (!containsClassId(picks, lf.id)) picks.add(lf);
            }
        } else {
            boolean slashNames = false;
            for (VodApi.VodClass vc : allClasses) if (vc.name != null && vc.name.contains("/")) { slashNames = true; break; }
            if (slashNames) {
                // Feeds such as 淘片 expose "group/leaf" names without pids but still honour t=<leaf id>.
                // Group by the prefix, pick one common leaf per group and label the pill with the group name.
                final Map<String, List<VodApi.VodClass>> groups = new HashMap<>();
                List<String> groupNames = new ArrayList<>();
                for (VodApi.VodClass vc : allClasses) {
                    if (vc.id.isEmpty() || vc.name == null) continue;
                    int slash = vc.name.indexOf('/');
                    if (slash <= 0 || slash >= vc.name.length() - 1) continue;
                    String g = vc.name.substring(0, slash);
                    List<VodApi.VodClass> l = groups.get(g);
                    if (l == null) {
                        l = new ArrayList<>();
                        groups.put(g, l);
                        groupNames.add(g);
                    }
                    l.add(vc);
                }
                Collections.sort(groupNames, new Comparator<String>() {
                    @Override
                    public int compare(String a, String b) {
                        int pa = rootPriority(a), pb = rootPriority(b);
                        return pa < pb ? -1 : (pa > pb ? 1 : 0);
                    }
                });
                for (String g : groupNames) {
                    if (picks.size() >= MAX_TOP_PILLS) break;
                    List<VodApi.VodClass> l = groups.get(g);
                    if (l == null || l.isEmpty()) continue;
                    String cg = canonicalGroup(g);
                    for (VodApi.VodClass lf : l) {
                        if (lf.id != null && !lf.id.isEmpty() && !classGroup.containsKey(lf.id)) {
                            classGroup.put(lf.id, cg);
                        }
                    }
                    VodApi.VodClass pick = l.get(0);
                    for (VodApi.VodClass lf : l) {
                        String leaf = lf.name.substring(lf.name.indexOf('/') + 1);
                        if (preferredLeafName(leaf) || (g.contains("电影") && leaf.contains("动作"))) {
                            pick = lf;
                            break;
                        }
                    }
                    picks.add(new VodApi.VodClass(pick.id, cg, "0"));
                }
            }
            if (!slashNames) {
                List<VodApi.VodClass> leaves = new ArrayList<>();
                for (VodApi.VodClass vc : allClasses) {
                    if (vc.id.isEmpty() || vc.name.isEmpty()) continue;
                    if (!MAIN_NAMES.contains(vc.name)) leaves.add(vc);
                }
                boolean mainFallback = false;
                if (leaves.size() < 4) {
                    // Feed only carries top-level names (no pid info): use them directly.
                    leaves.clear();
                    mainFallback = true;
                    for (VodApi.VodClass vc : allClasses) {
                        if (!vc.id.isEmpty() && !vc.name.isEmpty() && MAIN_NAMES.contains(vc.name)) leaves.add(vc);
                    }
                }
                boolean[] bucketUsed = new boolean[8];
                List<VodApi.VodClass> rest = new ArrayList<>();
                for (VodApi.VodClass vc : leaves) {
                    int b = leafBucket(vc.name);
                    if (b >= 1 && b <= 6 && !bucketUsed[b] && picks.size() < MAX_TOP_PILLS) {
                        bucketUsed[b] = true;
                        picks.add(vc);
                        if (!mainFallback) {
                            String g = bucketGroupName(b);
                            if (g != null) classGroup.put(vc.id, g);
                        }
                    } else {
                        rest.add(vc);
                    }
                }
                for (VodApi.VodClass vc : rest) {
                    if (picks.size() >= MAX_TOP_PILLS) break;
                    picks.add(vc);
                }
            }
        }
        if (picks.size() > MAX_TOP_PILLS) picks = new ArrayList<>(picks.subList(0, MAX_TOP_PILLS));
        topClasses.addAll(picks);
        rebuildNavRow();
    }

    private void showAllClassesDialog() {
        if (allClasses.isEmpty()) {
            Ui.toast(getContext(), "当前采集源没有分类信息");
            return;
        }
        final List<VodApi.VodClass> list = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        list.add(null);
        names.add("全部");
        for (VodApi.VodClass vc : allClasses) {
            if (vc.name.isEmpty()) continue;
            list.add(vc);
            names.add(vc.name);
        }
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            VodApi.VodClass vc = list.get(i);
            if (vc != null && vc.id.equals(selectedClassId)) { checked = i; break; }
        }
        // App-styled picker matching the 影视 / 设置 UI.
        AppDialog.singleChoice(getContext(), "全部分类 · " + (source == null ? "" : source.name),
                names.toArray(new String[0]), checked, new AppDialog.OnChoice() {
                    @Override
                    public void onChoice(int which) {
                        if (which < 0 || which >= list.size()) return;
                        VodApi.VodClass vc = list.get(which);
                        onNavClicked(vc == null ? NAV_ALL : vc.id, vc == null ? "全部" : vc.name);
                    }
                });
    }

    // ================================================================ browse: sources & status

    private static String keyOf(String sourceKey, String vodId) {
        return (sourceKey == null ? "" : sourceKey) + "|" + (vodId == null ? "" : vodId);
    }

    private boolean deadByKnownFailure(VodItem it) {
        if (it == null) return true;
        String sk = source != null ? source.key : it.sourceKey;
        if (Boolean.FALSE.equals(repo.healthOf(sk))) return true;
        return failedIds.contains(keyOf(sk, it.vodId));
    }

    /** Card status: ok direct lines, warn resolve-only lines, bad failed source/detail. */
    private int itemStatus(VodItem it) {
        if (it == null) return VodTheme.STATUS_BAD;
        if (deadByKnownFailure(it)) return VodTheme.STATUS_BAD;
        VodItem.PlayGroup g = it.bestGroup();
        if (g == null || g.eps.isEmpty()) {
            Boolean h = repo.healthOf(source != null ? source.key : it.sourceKey);
            if (h == null) return VodTheme.STATUS_UNKNOWN;
            return h ? VodTheme.STATUS_OK : VodTheme.STATUS_BAD;
        }
        return g.direct ? VodTheme.STATUS_OK : VodTheme.STATUS_WARN;
    }

    private int historyStatus(VodRepository.HistoryEntry h) {
        if (h == null || h.epUrls == null || h.epUrls.isEmpty()) return VodTheme.STATUS_BAD;
        if (Boolean.FALSE.equals(repo.healthOf(h.sourceKey))) return VodTheme.STATUS_BAD;
        boolean direct = false;
        for (String u : h.epUrls) {
            if (VodItem.isDirectUrl(u)) { direct = true; break; }
        }
        return direct ? VodTheme.STATUS_OK : VodTheme.STATUS_WARN;
    }

    private static String initialFor(String name) {
        String s = name == null ? "" : name.trim();
        if (s.isEmpty()) return "影";
        int cp = s.codePointAt(0);
        return new String(Character.toChars(cp)).toUpperCase(Locale.ROOT);
    }

    private int distinctSources(List<VodRepository.HistoryEntry> hist) {
        Set<String> keys = new HashSet<>();
        for (VodRepository.HistoryEntry h : hist) {
            keys.add(h.sourceKey == null || h.sourceKey.isEmpty() ? (h.sourceName == null ? "" : h.sourceName) : h.sourceKey);
        }
        return keys.size();
    }

    // ================================================================ browse: rows of the grid

    private int continueCountShown() {
        int n = 0;
        for (Row r : rows) if (r.type == ROW_CONTINUE) n++;
        return n;
    }

    private int mainShownCount() {
        int n = 0;
        for (Row r : rows) if (r.type == ROW_CARD) n++;
        return n;
    }

    private void rebuildRows() {
        if (gridAdapter == null) return;
        rows.clear();
        if (mineMode) {
            // 我的源：rows 留空，由 sourcesView 接管
        } else if (downloadsMode) {
            // 下载：rows 留空，由 downloadsView 接管
        } else if (historyMode) {
            buildHistoryRows();
        } else {
            buildMainRows();
        }
        gridAdapter.notifyDataSetChanged();
    }

    /** 当前 rows 中页脚行（加载中 / 加载失败重试）的下标；不存在返回 -1。 */
    private int footerRowIndex() {
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).type == ROW_FOOTER) return i;
        }
        return -1;
    }

    /** 翻页开始：只在末尾追加一行页脚（增量通知，不重建整表、不丢焦点）。 */
    private void appendFooterRow() {
        if (footerRowIndex() >= 0) return;
        rows.add(new Row(ROW_FOOTER));
        gridAdapter.notifyItemInserted(rows.size() - 1);
    }

    /** 翻页成功：移除页脚行并返回其原下标；不存在返回 -1。 */
    private int removeFooterRow() {
        int idx = footerRowIndex();
        if (idx < 0) return -1;
        rows.remove(idx);
        gridAdapter.notifyItemRemoved(idx);
        return idx;
    }

    /** 翻页成功：把新一页里的可用影片追加为卡片行（与 {@link #buildMainRows()} 的过滤规则一致）。 */
    private int appendMainRows(int baseIndex, List<VodItem> list) {
        if (list == null || list.isEmpty()) return 0;
        int mp = mainShownCount();
        int added = 0;
        for (int i = 0; i < list.size(); i++) {
            VodItem it = list.get(i);
            if (itemStatus(it) == VodTheme.STATUS_BAD && !showDead) continue;
            Row r = new Row(ROW_CARD);
            r.item = it;
            r.itemPos = baseIndex + i;
            r.mainPos = mp++;
            rows.add(r);
            added++;
        }
        return added;
    }

    /** 翻页成功：刷新列表头部的标题 / 数量 / 不可用计数，不改变头部控件焦点。 */
    private void updateMainHeaderRow() {
        int dead = 0;
        for (VodItem it : items) if (itemStatus(it) == VodTheme.STATUS_BAD) dead++;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.type != ROW_HEAD_MAIN) continue;
            r.title = mainTitleText();
            r.count = mainCountText();
            r.deadCount = dead;
            gridAdapter.notifyItemChanged(i);
            return;
        }
    }

    /** 历史标签页：观看历史 / 继续观看只在这里出现，不再混入推荐 / 分类网格。 */
    private void buildHistoryRows() {
        List<VodRepository.HistoryEntry> hist = repo.history();
        Row hc = new Row(ROW_HEAD_CONTINUE);
        hc.title = "观看历史";
        hc.count = hist.isEmpty() ? "暂无记录" : "共 " + hist.size() + " 部 · 来自 " + distinctSources(hist) + " 个源";
        rows.add(hc);
        if (hist.isEmpty()) {
            Row hint = new Row(ROW_HINT);
            hint.title = "暂无观看记录 · 在影视详情页播放后会自动记录到这里，下次点开即可继续观看";
            rows.add(hint);
            return;
        }
        int cp = 0;
        for (VodRepository.HistoryEntry e : hist) {
            PinyinUtil.record(e.name);
            Row r = new Row(ROW_CONTINUE);
            r.hist = e;
            r.contPos = cp++;
            rows.add(r);
        }
    }

    /** 推荐 / 分类网格：只包含当前分类的影片卡片（继续观看已迁到「历史」）。 */
    private void buildMainRows() {
        if (state != ST_READY) return;
        int dead = 0;
        for (VodItem it : items) if (itemStatus(it) == VodTheme.STATUS_BAD) dead++;
        Row hm = new Row(ROW_HEAD_MAIN);
        hm.title = mainTitleText();
        hm.count = mainCountText();
        hm.deadCount = dead;
        rows.add(hm);
        if (items.isEmpty()) {
            Row hint = new Row(ROW_HINT);
            hint.title = selectedClassId == null
                    ? "该采集源当前没有返回影片，试试再次点击已选中的栏目标签刷新，或切换其他采集源"
                    : "「" + hm.title + "」分类下暂无影片，试试上方其他分类或切换采集源";
            rows.add(hint);
        } else {
            int mp = 0;
            for (int i = 0; i < items.size(); i++) {
                VodItem it = items.get(i);
                boolean isDead = itemStatus(it) == VodTheme.STATUS_BAD;
                if (isDead && !showDead) continue;
                Row r = new Row(ROW_CARD);
                r.item = it;
                r.itemPos = i;
                r.mainPos = mp++;
                rows.add(r);
            }
            if (loadingMore || loadMoreError != null) {
                rows.add(new Row(ROW_FOOTER));
            }
        }
    }

    // ================================================================ browse: focus helpers

    private static View focusTargetOf(RecyclerView.ViewHolder vh) {
        if (vh instanceof HeadVH) {
            HeadVH h = (HeadVH) vh;
            if (h.toggle != null && h.toggle.getVisibility() == View.VISIBLE && h.toggle.isFocusable()) return h.toggle;
            return null;
        }
        return vh.itemView;
    }

    /** Row index to scroll to so the focused card sits in view without hiding its section header. */
    private int scrollTargetFor(int rowIndex) {
        int t = rows.get(rowIndex).type;
        if (t != ROW_CARD && t != ROW_CONTINUE) return rowIndex;
        int k = rowIndex;
        while (k > 0) {
            int pt = rows.get(k - 1).type;
            if (pt == ROW_CARD || pt == ROW_CONTINUE) k--;
            else break;
        }
        int header = -1;
        if (k > 0) {
            int ht = rows.get(k - 1).type;
            if (ht == ROW_HEAD_MAIN || ht == ROW_HEAD_CONTINUE) header = k - 1;
        }
        int offset = rowIndex - k;
        if (header >= 0 && offset < gridSpan) return header;
        return k + (offset / gridSpan) * gridSpan;
    }

    private int rowIndexForMainPos(int mainPos) {
        if (mainPos < 0) return -1;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.type == ROW_CARD && r.mainPos == mainPos) return i;
        }
        return -1;
    }

    private void onFocusMoved(View newFocus) {
        if (newFocus != null && newFocus.getParent() == grid) {
            int pos = grid.getChildAdapterPosition(newFocus);
            if (pos >= 0) lastGridFocusPos = pos;
            restoringGridFocus = false;
            return;
        }
        // 列表卡片在 RecyclerView 布局（预测动画 / 回收暂存）中被临时 detach 时，ViewGroup.removeDetachedView
        // 会 clearFocus 并由根视图把焦点交给第一个可聚焦控件 —— 电视端首页即顶部「当前源」状态栏，
        // 表现为「按下键加载更多后焦点跳回最顶上」。从卡片直接跳到状态栏不是任何按键的正常路径，这里把焦点还给原卡片。
        if (newFocus == sourceChip) {
            if (!headerFocusRequested && !restoringGridFocus && canRestoreGridFocus(lastGridFocusPos)) {
                restoreGridFocus(lastGridFocusPos);
                return;
            }
            lastGridFocusPos = -1;
            restoringGridFocus = false;
            return;
        }
        lastGridFocusPos = -1;
        restoringGridFocus = false;
    }

    private boolean canRestoreGridFocus(int pos) {
        if (grid == null || !grid.isShown() || grid.getVisibility() != View.VISIBLE) return false;
        if (detailVisible || liveMode || settingsMode || mineMode || historyMode || downloadsMode) return false;
        if (state != ST_READY || pos < 0 || pos >= rows.size()) return false;
        return rows.get(pos).type == ROW_CARD;
    }

    private void restoreGridFocus(final int pos) {
        restoringGridFocus = true;
        grid.post(new Runnable() {
            int tries = 0;
            @Override
            public void run() {
                if (!restoringGridFocus) return;
                if (pos >= rows.size() || rows.get(pos).type != ROW_CARD) {
                    restoringGridFocus = false;
                    return;
                }
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
                View target = vh == null ? null : focusTargetOf(vh);
                if (target != null && target.isAttachedToWindow() && target.requestFocus()) {
                    return; // onFocusMoved 会复位 restoringGridFocus
                }
                if (++tries > 15) {
                    restoringGridFocus = false;
                    return;
                }
                if (tries == 1 || tries % 5 == 0) grid.scrollToPosition(scrollTargetFor(pos));
                grid.postDelayed(this, 50);
            }
        });
    }

    /** Re-requests focus on a grid row after an in-place adapter rebuild, without scrolling. */
    private void refocusRowQuietly(final int rowIndex) {
        if (rowIndex < 0) return;
        grid.post(new Runnable() {
            @Override
            public void run() {
                if (rowIndex >= rows.size()) return;
                if (grid.findFocus() != null) return;
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(rowIndex);
                View target = vh == null ? null : focusTargetOf(vh);
                if (target != null) target.requestFocus();
                else focusRow(rowIndex);
            }
        });
    }

    /** After a page is appended: moves focus to the first new card (same column when possible). */
    private void focusFirstNewMainCard(int fromShown, int col) {
        int shown = mainShownCount();
        int target = -1;
        if (shown > fromShown) {
            // 新一页第一张卡片落在 fromShown % gridSpan 列；沿用它所在列，尽量保持与按下键时同一列
            int startCol = fromShown % gridSpan;
            int delta = col - startCol;
            if (delta < 0) delta += gridSpan;
            target = fromShown + delta;
            if (target >= shown) target = shown - 1;
        }
        int anchor = rowIndexForMainPos(target);
        if (anchor < 0) anchor = rowIndexForMainPos(shown - 1);
        if (anchor < 0) anchor = rowIndexForMainPos(fromShown - 1);
        if (anchor >= 0) {
            focusRow(anchor);
            return;
        }
        if (!focusFooterRow()) listener.onExitToNav();
    }

    private void focusRow(final int rowIndex) {
        if (rowIndex < 0 || rowIndex >= rows.size()) return;
        // 先记下目标：滚动布局过程中若当前聚焦卡片被回收导致焦点被甩到顶部状态栏，由 onFocusMoved 还到目标卡片
        lastGridFocusPos = rowIndex;
        RecyclerView.ViewHolder existing = grid.findViewHolderForAdapterPosition(rowIndex);
        boolean visible = existing != null
                && existing.itemView.getTop() >= grid.getPaddingTop()
                && existing.itemView.getBottom() <= grid.getHeight() - grid.getPaddingBottom();
        if (!visible) grid.scrollToPosition(scrollTargetFor(rowIndex));
        grid.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(rowIndex);
                View target = vh == null ? null : focusTargetOf(vh);
                if (target != null) {
                    target.requestFocus();
                } else {
                    grid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            RecyclerView.ViewHolder vh2 = grid.findViewHolderForAdapterPosition(rowIndex);
                            View t2 = vh2 == null ? null : focusTargetOf(vh2);
                            if (t2 != null) t2.requestFocus();
                            else grid.requestFocus();
                        }
                    }, 90);
                }
            }
        });
    }

    private boolean focusFirstContentCard() {
        for (int i = 0; i < rows.size(); i++) {
            int t = rows.get(i).type;
            if (t == ROW_CONTINUE || t == ROW_CARD) {
                focusRow(i);
                return true;
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.type == ROW_HEAD_MAIN && r.deadCount > 0) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    private boolean focusFirstMainCard() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).type == ROW_CARD) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    private boolean focusLastContentRow() {
        for (int i = rows.size() - 1; i >= 0; i--) {
            int t = rows.get(i).type;
            if (t == ROW_CARD || t == ROW_CONTINUE) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    /** Focuses a card in the first continue-row above the main section (same column when possible). */
    private boolean focusContinueCardForColumn(int col) {
        int count = 0;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).type == ROW_CONTINUE) count++;
        if (count == 0) return false;
        int lastRowStart = ((count - 1) / gridSpan) * gridSpan;
        int inRow = Math.min(gridSpan, count - lastRowStart);
        int c = Math.max(0, Math.min(col, inRow - 1));
        int target = lastRowStart + c;
        int seen = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).type == ROW_CONTINUE) {
                if (seen == target) {
                    focusRow(i);
                    return true;
                }
                seen++;
            }
        }
        return false;
    }

    private boolean focusFooterRow() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).type == ROW_FOOTER) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    /** 历史标签页：焦点从第一行卡片上移到列表头的「清空」按钮（存在且已布局时）。 */
    private boolean focusHistoryClear() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).type != ROW_HEAD_CONTINUE) continue;
            RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(i);
            View t = vh == null ? null : focusTargetOf(vh);
            if (t != null) {
                t.requestFocus();
                return true;
            }
            return false;
        }
        return false;
    }

    private boolean focusMainHeaderToggle() {
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.type == ROW_HEAD_MAIN && r.deadCount > 0) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    private boolean focusMainItem(int itemPos) {
        if (itemPos < 0) return false;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.type == ROW_CARD && r.itemPos == itemPos) {
                focusRow(i);
                return true;
            }
        }
        return false;
    }

    private boolean handleCardKey(CardVH vh, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int rp = vh.getBindingAdapterPosition();
        if (rp < 0 || rp >= rows.size()) return false;
        Row r = rows.get(rp);
        if (r.type == ROW_CONTINUE) {
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_DEL
                    || keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
                removeHistoryEntry(r.hist);
                return true;
            }
            int cont = continueCountShown();
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (r.contPos < gridSpan) {
                    if (historyMode && focusHistoryClear()) return true;
                    focusSelectedNavPill();
                    return true;
                }
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (r.contPos + gridSpan >= cont) {
                    if (focusFirstMainCard()) return true;
                    if (focusFooterRow()) return true;
                    listener.onExitToNav();
                    return true;
                }
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return r.contPos % gridSpan == 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return r.contPos % gridSpan == gridSpan - 1 || r.contPos == cont - 1;
            return false;
        }
        int shown = mainShownCount();
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (r.mainPos < gridSpan) {
                if (!focusMainHeaderToggle()) {
                    if (!focusContinueCardForColumn(r.mainPos % gridSpan)) focusSelectedNavPill();
                }
                return true;
            }
            // 网格内上移一行：自己聚焦同一列的上一行卡片（不走 RecyclerView 焦点搜索，避免翻页后错列或丢焦点）
            focusRow(rowIndexForMainPos(r.mainPos - gridSpan));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (r.mainPos + gridSpan >= shown) {
                if (loadMoreError != null) {
                    focusFooterRow();
                    return true;
                }
                if (loadingMore) return true;
                if (state == ST_READY && page < pageCount) {
                    loadMore(r.mainPos % gridSpan, r.mainPos);
                    return true;
                }
                listener.onExitToNav();
                return true;
            }
            // 网格内下移一行：自己聚焦同一列的下一行卡片（必要时先滚动到该行并等待布局完成）
            focusRow(rowIndexForMainPos(r.mainPos + gridSpan));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return r.mainPos % gridSpan == 0;
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return r.mainPos % gridSpan == gridSpan - 1 || r.mainPos == shown - 1;
        return false;
    }

    private void removeHistoryEntry(VodRepository.HistoryEntry h) {
        if (h == null) return;
        repo.removeHistory(h.sourceKey, h.vodId);
        rebuildRows();
        syncStateBox();
        Ui.toast(getContext(), "已从观看历史移除");
        if (!mineMode && grid.getVisibility() == View.VISIBLE) {
            grid.post(new Runnable() {
                @Override
                public void run() {
                    if (!focusFirstContentCard()) focusSelectedNavPill();
                }
            });
        }
    }

    private void toggleShowDead() {
        showDead = !showDead;
        rebuildRows();
        syncStateBox();
    }

    private void selectSourceFromMine(VodSource ns) {
        if (ns == null) return;
        if (liveMode) exitLive();
        if (settingsMode) exitSettings(true);
        mineMode = false;
        historyMode = false;
        if (downloadsMode) {
            downloadsMode = false;
            if (downloadsView != null) downloadsView.setVisibility(View.GONE);
        }
        sourcesView.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        autoSwitchCount = 0;
        source = ns;
        repo.setSelectedSource(ns.key);
        selectedClassId = null;
        selectedClassName = "全部";
        allClasses.clear();
        topClasses.clear();
        rebuildNavRow();
        refreshNavSelection();
        pendingFocusGrid = true;
        loadFirstPage(true);
    }

    // ================================================================ browse: catalog actions

    private void afterCatalogChanged() {
        if (source != null && repo.findSource(source.key) == null) {
            source = null;
            items.clear();
            allClasses.clear();
            topClasses.clear();
            selectedClassId = null;
            selectedClassName = "全部";
            state = ST_IDLE;
            loadedOnce = false;
            loadingMore = false;
            loadMoreError = null;
            rebuildNavRow();
        }
        if (source == null) {
            VodSource sel = repo.selectedSource();
            if (sel != null) {
                source = sel;
                repo.setSelectedSource(sel.key);
                pendingFocusGrid = !mineMode && !historyMode;
                loadFirstPage(true);
                refreshSourceList();
                return;
            }
        }
        if (!loadedOnce && state != ST_LOADING && source != null) {
            pendingFocusGrid = !mineMode && !historyMode;
            loadFirstPage(true);
            refreshSourceList();
            return;
        }
        refreshHeader();
        refreshNavSelection();
        rebuildRows();
        syncStateBox();
        refreshSourceListKeepFocus();
        updateFooter();
    }

    /**
     * 自动联网搜索影视源并加载: fetches wx.json 影视仓 + online configs in the background, probes new
     * type-1 MacCMS sites, persists the reachable ones and refreshes this page when the catalog grew.
     */
    private void startAutoDiscover(boolean force) {
        if (discoverBusy) return;
        discoverBusy = true;
        refreshBusyUi();
        repo.autoDiscoverAsync(force, new VodRepository.DiscoverCallback() {
            @Override
            public void onDone(int added, int probed, List<String> addedNames, boolean skipped, String message) {
                discoverBusy = false;
                refreshBusyUi();
                if (skipped) return;
                Log.w(TAG, "auto discover ui added=" + added + " probed=" + probed + " " + message);
                if (added > 0) {
                    StringBuilder names = new StringBuilder();
                    for (String n : addedNames) {
                        if (n == null || n.isEmpty()) continue;
                        if (names.length() > 0) names.append("、");
                        names.append(n);
                        if (names.length() > 34) break;
                    }
                    Ui.toast(getContext(), "已自动发现 " + added + " 个可用影视源" + (names.length() > 0 ? "：" + names : ""));
                    afterCatalogChanged();
                    if (state == ST_ERROR || state == ST_IDLE || rows.isEmpty()) {
                        // selected source is dead: jump to a healthy discovered source and load it
                        autoSwitchToHealthy(source);
                    }
                }
                refreshHeader();
                refreshSourceListKeepFocus();
                updateFooter();
            }
        });
    }

    /** When the selected source just failed, automatically fall back to a known healthy source. */
    private boolean autoSwitchToHealthy(VodSource failed) {
        if (autoSwitchCount >= 2) return false;
        List<VodSource> all = repo.sources();
        VodSource pick = null;
        for (VodSource s : all) {
            if (s == null || (failed != null && s.key.equals(failed.key))) continue;
            if (Boolean.TRUE.equals(repo.healthOf(s.key))) {
                pick = s;
                break;
            }
        }
        if (pick == null) return false;
        autoSwitchCount++;
        source = pick;
        repo.setSelectedSource(pick.key);
        selectedClassId = null;
        selectedClassName = "全部";
        allClasses.clear();
        topClasses.clear();
        rebuildNavRow();
        refreshNavSelection();
        Ui.toast(getContext(), "当前源不可用，已自动切换到可用源：" + pick.name);
        Log.w(TAG, "auto switch source " + (failed == null ? "?" : failed.key) + " → " + pick.key);
        loadFirstPage(true);
        return true;
    }

    private void doHotImport() {
        if (anyBusy()) {
            Ui.toast(getContext(), "正在处理中，请稍候…");
            return;
        }
        hotBusy = true;
        refreshBusyUi();
        Ui.toast(getContext(), "正在获取热门配置并检测接口，约需 20~40 秒…");
        repo.refreshAsync(new VodRepository.RefreshCallback() {
            @Override
            public void onDone(boolean ok, String message) {
                hotBusy = false;
                Ui.toast(getContext(), message == null ? "刷新完成" : message);
                afterCatalogChanged();
            }
        });
    }

    private void doHealthCheck() {
        if (anyBusy()) {
            Ui.toast(getContext(), "正在处理中，请稍候…");
            return;
        }
        final List<VodSource> srcs = repo.sources();
        if (srcs.isEmpty()) {
            Ui.toast(getContext(), "还没有可体检的采集源，先一键导入热门源");
            return;
        }
        healthBusy = true;
        refreshBusyUi();
        refreshSourceList();
        Ui.toast(getContext(), "开始体检 " + srcs.size() + " 个采集源…");
        repo.healthCheckAsync(new VodRepository.HealthCallback() {
            @Override
            public void onDone(int okCount, int total, List<String> okNames, List<String> badNames) {
                healthBusy = false;
                int bad = total - okCount;
                Ui.toast(getContext(), "源体检完成：" + okCount + "/" + total + " 个可用"
                        + (bad > 0 ? "，" + bad + " 个不可用" : ""));
                refreshHeader();
                refreshSourceListKeepFocus();
                rebuildRows();
                syncStateBox();
                updateFooter();
            }
        });
    }

    private void doClearHistory() {
        if (repo.history().isEmpty()) {
            Ui.toast(getContext(), "暂无观看记录");
            return;
        }
        repo.clearHistory();
        rebuildRows();
        syncStateBox();
        Ui.toast(getContext(), "已清空观看历史");
        if (!mineMode && !historyMode && grid.getVisibility() == View.VISIBLE) {
            grid.post(new Runnable() {
                @Override
                public void run() {
                    if (!focusFirstContentCard()) focusSelectedNavPill();
                }
            });
        }
    }

    /** 历史标签页列表头的「清空」：二次确认后再清空，避免遥控器误触。 */
    private void confirmClearHistory() {
        int n = repo.history().size();
        if (n <= 0) {
            Ui.toast(getContext(), "暂无观看记录");
            return;
        }
        post(new Runnable() {
            @Override
            public void run() {
                final int count = repo.history().size();
                if (count <= 0) return;
                AppDialog.message(getContext(), "清空观看历史",
                        "确定要清空全部 " + count + " 条观看记录吗？清空后无法恢复。", "清空",
                        new Runnable() {
                            @Override
                            public void run() {
                                doClearHistory();
                                // 列表头「清空」按钮清空后会消失：把焦点收回历史标签
                                main.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (historyMode && !liveMode && !settingsMode && !mineMode) {
                                            focusSelectedNavPill();
                                        }
                                    }
                                }, 120L);
                            }
                        });
            }
        });
    }

    private void promptPasteUrl() {
        if (anyBusy()) {
            Ui.toast(getContext(), "正在处理中，请稍候…");
            return;
        }
        final Context c = getContext();
        // App-styled input dialog (same navy card / accent focus ring / buttons as 设置 and 我的源).
        AppDialog.input(c, "粘贴配置地址",
                "https://example.com/tv  或  …/api.php/provide/vod",
                clipboardUrl(), "导入",
                "支持 TVBox 配置地址（单仓 / 多仓，如 http://xhztv.top/xhz）或 MacCMS JSON 接口地址（如 https://…/api.php/provide/vod）。导入时会逐个检测接口，只保留真正可用的采集源。",
                new AppDialog.OnText() {
                    @Override
                    public void onText(String text) {
                        startImport(text == null ? "" : text.trim());
                    }
                });
    }

    private static void hideSoftKeyboard(View v) {
        if (v == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) v.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }

    private String clipboardUrl() {
        try {
            ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return null;
            CharSequence cs = cd.getItemAt(0).coerceToText(getContext());
            if (cs == null) return null;
            String s = cs.toString().trim();
            return (s.startsWith("http://") || s.startsWith("https://")) ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** TV IMEs often insert full-width punctuation (：／。) when typing URLs; fold it back to ASCII. */
    private static String normalizePastedUrl(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == ' ' || ch == '\u3000' || ch == '\n' || ch == '\r' || ch == '\t'
                    || ch == '\u200b' || ch == '\ufeff') continue;
            if (ch >= '\uff01' && ch <= '\uff5e') ch = (char) (ch - 0xfee0);
            else if (ch == '\u3002') ch = '.';
            else if (ch == '\u3001') ch = ',';
            sb.append(ch);
        }
        return sb.toString().trim();
    }

    private void startImport(String url) {
        String u = normalizePastedUrl(url);
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            Ui.toast(getContext(), "请输入以 http:// 或 https:// 开头的配置地址");
            return;
        }
        if (anyBusy()) {
            Ui.toast(getContext(), "正在处理中，请稍候…");
            return;
        }
        importBusy = true;
        refreshBusyUi();
        Ui.toast(getContext(), "正在导入配置并检测接口…");
        repo.importFromUrlAsync(u, new VodRepository.RefreshCallback() {
            @Override
            public void onDone(boolean ok, String message) {
                importBusy = false;
                Ui.toast(getContext(), message == null ? "导入完成" : message);
                afterCatalogChanged();
            }
        });
    }

    // ================================================================ detail

    private void openDetail(VodSource src, VodItem item, int fromPos) {
        detailSourceObj = src;
        detailItem = item;
        lastOpenedPos = fromPos;
        detailFromSearch = false;
        detailVisible = true;
        browseView.setVisibility(View.GONE);
        detailView.setVisibility(View.VISIBLE);
        detailScroll.scrollTo(0, 0);
        currentGroupIndex = 0;
        renderDetail(false);
        focusDetailInitial();
        requestDetail();
    }

    private void showBrowse() {
        if (!detailVisible) return;
        boolean fromSearch = detailFromSearch;
        detailFromSearch = false;
        detailVisible = false;
        detailToken++;
        detailView.setVisibility(View.GONE);
        browseView.setVisibility(View.VISIBLE);
        if (mineMode) leaveMine();
        if (fromSearch && listener != null) {
            // 从搜索结果打开的详情：返回时恢复搜索弹窗（关键词与已加载结果保留）
            listener.onReturnToSearch();
        }
        if (!loadedOnce && state != ST_LOADING) {
            // Detail was opened straight from search for another source: load its grid now.
            pendingFocusGrid = true;
            loadFirstPage(true);
            return;
        }
        refreshHeader();
        rebuildRows();
        syncStateBox();
        refreshSourceList();
        updateFooter();
        if (!focusMainItem(lastOpenedPos)) {
            if (!focusFirstContentCard()) focusSelectedNavPill();
        }
    }

    private void requestDetail() {
        final VodSource src = detailSourceObj;
        final VodItem base = detailItem;
        if (src == null || base == null || base.vodId.isEmpty()) return;
        final int token = ++detailToken;
        io.execute(new Runnable() {
            @Override
            public void run() {
                VodItem full = null;
                String err = null;
                try {
                    full = VodApi.fetchDetail(src, base.vodId);
                } catch (Throwable t) {
                    err = errText(t);
                }
                final VodItem ff = full;
                final String fe = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != detailToken || !detailVisible) return;
                        if (ff != null) {
                            failedIds.remove(keyOf(src.key, base.vodId));
                            mergeDetail(ff);
                            if (state == ST_READY) rebuildRows();
                        } else {
                            if (detailItem.groups.isEmpty()) {
                                failedIds.add(keyOf(src.key, base.vodId));
                                showEpisodesMessage("获取剧集失败 · 按 OK 重试" + (fe == null ? "" : "（" + fe + "）"), true);
                                epLoadingBox.setVisibility(View.GONE);
                                Log.w(TAG, "vod detail failed " + src.key + " id=" + base.vodId + " : " + fe);
                                if (state == ST_READY) rebuildRows();
                            }
                        }
                    }
                });
            }
        });
    }

    private void mergeDetail(VodItem full) {
        VodItem old = detailItem;
        // keep list-card fields when the detail feed omits them
        if (full.name.isEmpty()) full.name = old.name;
        if (full.pic.isEmpty()) full.pic = old.pic;
        if (full.remarks.isEmpty()) full.remarks = old.remarks;
        if (full.year.isEmpty()) full.year = old.year;
        if (full.area.isEmpty()) full.area = old.area;
        if (full.typeName.isEmpty()) full.typeName = old.typeName;
        if (full.content.isEmpty()) full.content = old.content;
        if (full.groups.isEmpty()) full.groups.addAll(old.groups);
        full.sourceKey = detailSourceObj.key;
        full.sourceName = detailSourceObj.name;
        String keepFrom = (currentGroupIndex >= 0 && currentGroupIndex < old.groups.size())
                ? old.groups.get(currentGroupIndex).from : "";
        boolean hadEps = !epItems.isEmpty();
        detailItem = full;
        currentGroupIndex = 0;
        if (keepFrom != null && !keepFrom.isEmpty()) {
            for (int i = 0; i < full.groups.size(); i++) {
                if (keepFrom.equals(full.groups.get(i).from)) { currentGroupIndex = i; break; }
            }
        }
        boolean focusWasInEps = isDescendant(epGrid, findFocus()) || !hadEps;
        renderDetail(true);
        if (detailItem.groups.isEmpty()) {
            showEpisodesMessage("暂无可播放线路", false);
            epLoadingBox.setVisibility(View.GONE);
            focusSelectedGroupChip();
        } else if (focusWasInEps) {
            focusEpisode(0);
        }
    }

    private void renderDetail(boolean keepFocus) {
        VodItem it = detailItem;
        if (it == null) return;
        detailTitle.setText(it.name);
        String badge = !it.remarks.isEmpty() ? it.remarks
                : (!it.score.isEmpty() ? "评分 " + it.score : "点播");
        detailBadge.setText(badge);
        detailPosterLetter.setText(it.initial());
        PosterLoader.load(detailPosterImg, it.pic);
        detailSource.setText("来源 · " + (detailSourceObj == null ? it.sourceName : detailSourceObj.name));

        StringBuilder meta = new StringBuilder();
        appendMeta(meta, it.year);
        appendMeta(meta, it.area);
        appendMeta(meta, it.typeName);
        if (!it.score.isEmpty()) appendMeta(meta, "评分 " + it.score);
        if (!it.lang.isEmpty()) appendMeta(meta, it.lang);
        detailMeta.setText(meta.length() == 0 ? "暂无更多信息" : meta.toString());
        if (!it.director.isEmpty()) {
            detailDirector.setVisibility(View.VISIBLE);
            detailDirector.setText("导演：" + it.director);
        } else {
            detailDirector.setVisibility(View.GONE);
        }
        if (!it.actors.isEmpty()) {
            detailActors.setVisibility(View.VISIBLE);
            detailActors.setText("主演：" + it.actors);
        } else {
            detailActors.setVisibility(View.GONE);
        }
        String desc = it.plainContent();
        detailDesc.setText(desc.isEmpty() ? "暂无剧情简介" : desc);

        rebuildGroupChips();
        loadCurrentGroup();
    }

    private static void appendMeta(StringBuilder sb, String v) {
        if (v == null || v.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(v.trim());
    }

    private void rebuildGroupChips() {
        Context c = getContext();
        groupRow.removeAllViews();
        groupChips.clear();
        VodItem it = detailItem;
        if (it == null) return;
        for (int gi = 0; gi < it.groups.size(); gi++) {
            final int idx = gi;
            VodItem.PlayGroup g = it.groups.get(gi);
            TextView chip = new TextView(c);
            String label = (g.from.isEmpty() ? "线路 " + (gi + 1) : g.from) + " · " + (g.direct ? "直连" : "解析") + " · " + g.eps.size() + " 集";
            chip.setText(label);
            Ui.textSize(chip, 12.5f);
            chip.setTypeface(Ui.font(c, 500));
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFB9C8DA), 0xFFFFFFFF));
            chip.setBackground(Ui.chipBg(c));
            chip.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setFocusableInTouchMode(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(c, 8);
            groupRow.addView(chip, lp);
            chip.setSelected(gi == currentGroupIndex);
            chip.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (idx == currentGroupIndex) {
                        focusEpisode(0);
                        return;
                    }
                    currentGroupIndex = idx;
                    for (int k = 0; k < groupChips.size(); k++) groupChips.get(k).setSelected(k == currentGroupIndex);
                    scrollGroupChipIntoView();
                    loadCurrentGroup();
                    focusEpisode(0);
                }
            });
            chip.setOnKeyListener(new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (idx > 0) groupChips.get(idx - 1).requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (idx + 1 < groupChips.size()) {
                            groupChips.get(idx + 1).requestFocus();
                        } else if (dlBtn != null && dlBtn.getVisibility() == View.VISIBLE) {
                            // 线路行最右端按 →：进入「下载全集 / 下载本片」按钮
                            dlBtn.requestFocus();
                        }
                        return true;
                    }
                    return false;
                }
            });
            groupChips.add(chip);
        }
        scrollGroupChipIntoView();
    }

    private void scrollGroupChipIntoView() {
        if (currentGroupIndex < 0 || currentGroupIndex >= groupChips.size()) return;
        groupScroll.post(new Runnable() {
            @Override
            public void run() {
                if (currentGroupIndex >= 0 && currentGroupIndex < groupChips.size()) {
                    View v = groupChips.get(currentGroupIndex);
                    groupScroll.requestChildFocus(v, v);
                }
            }
        });
    }

    private void loadCurrentGroup() {
        epItems.clear();
        VodItem it = detailItem;
        if (it != null && currentGroupIndex >= 0 && currentGroupIndex < it.groups.size()) {
            VodItem.PlayGroup g = it.groups.get(currentGroupIndex);
            epItems.addAll(g.eps);
            detailGroupLabel.setText("播放线路 · " + (g.from.isEmpty() ? "默认" : g.from));
            epLabel.setFocusable(false);
            epLabel.setClickable(false);
            epLabel.setBackground(null);
            epLabel.setPadding(0, 0, 0, 0);
            epLabel.setTextColor(AppTheme.c(0xFF8BB0E5));
            Ui.textSize(epLabel, 13f);
            epLabel.setText("选集 · 共 " + epItems.size() + " 集 · 按 OK 播放，BACK 返回");
            epLoadingBox.setVisibility(View.GONE);
            epGrid.setVisibility(View.VISIBLE);
            epAdapter.notifyDataSetChanged();
            epGrid.scrollToPosition(0);
            refreshDetailDlButton();
        } else {
            detailGroupLabel.setText("播放线路");
            showEpisodesMessage("正在获取剧集列表…", false);
            epLoadingBox.setVisibility(View.VISIBLE);
            epGrid.setVisibility(View.GONE);
            epAdapter.notifyDataSetChanged();
            refreshDetailDlButton();
        }
    }

    private void showEpisodesMessage(String msg, boolean retry) {
        epItems.clear();
        epAdapter.notifyDataSetChanged();
        refreshDetailDlButton();
        epLabel.setFocusable(retry);
        epLabel.setClickable(retry);
        epLabel.setTextColor(AppTheme.c(0xFF9BB9DF));
        Ui.textSize(epLabel, 13f);
        epLabel.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 8), Ui.dp(getContext(), 14), Ui.dp(getContext(), 8));
        epLabel.setBackground(retry ? Ui.chipBg(getContext()) : null);
        epLabel.setText(msg);
        if (retry) {
            epLabel.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    epLabel.setText("正在获取剧集列表…");
                    epLabel.setFocusable(false);
                    epLabel.setClickable(false);
                    epLabel.setBackground(null);
                    epLoadingBox.setVisibility(View.VISIBLE);
                    requestDetail();
                }
            });
        }
    }

    private void focusDetailInitial() {
        if (!epItems.isEmpty()) {
            focusEpisode(0);
        } else if (!groupChips.isEmpty()) {
            groupChips.get(Math.min(currentGroupIndex, groupChips.size() - 1)).requestFocus();
        } else {
            detailBack.requestFocus();
        }
    }

    private void focusSelectedGroupChip() {
        if (groupChips.isEmpty()) {
            detailBack.requestFocus();
            return;
        }
        int idx = Math.max(0, Math.min(currentGroupIndex, groupChips.size() - 1));
        groupChips.get(idx).requestFocus();
        scrollGroupChipIntoView();
    }

    private void focusEpisode(final int pos) {
        if (epItems.isEmpty()) {
            focusSelectedGroupChip();
            return;
        }
        final int target = Math.max(0, Math.min(pos, epItems.size() - 1));
        epGrid.scrollToPosition(target);
        epGrid.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder vh = epGrid.findViewHolderForAdapterPosition(target);
                if (vh != null) {
                    vh.itemView.requestFocus();
                } else {
                    epGrid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            RecyclerView.ViewHolder vh2 = epGrid.findViewHolderForAdapterPosition(target);
                            if (vh2 != null) vh2.itemView.requestFocus();
                            else if (!groupChips.isEmpty()) groupChips.get(Math.min(currentGroupIndex, groupChips.size() - 1)).requestFocus();
                        }
                    }, 90);
                }
            }
        });
    }

    /** 电视端层级：详情 / 播放器返回后焦点回到当前栏目的胶囊（视频 → 栏目）。 */
    private static final int REQ_VOD_PLAYER = MainActivity.REQ_VOD_PLAYER;

    /** 打开影视播放器；统一走 startActivityForResult，返回时宿主会通知本视图（回到栏目）。 */
    private void launchVodPlayer(Intent i) {
        Context c = getContext();
        if (c instanceof Activity) {
            try {
                ((Activity) c).startActivityForResult(i, REQ_VOD_PLAYER);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "vod player startActivityForResult failed", t);
            }
        }
        c.startActivity(i);
    }

    private void playEpisode(int epIndex) {
        if (detailItem == null || currentGroupIndex < 0 || currentGroupIndex >= detailItem.groups.size()) return;
        VodItem.PlayGroup g = detailItem.groups.get(currentGroupIndex);
        if (epIndex < 0 || epIndex >= g.eps.size()) return;
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> urls = new ArrayList<>();
        for (VodItem.Episode e : g.eps) {
            names.add(e.name);
            urls.add(e.url);
        }
        Intent i = new Intent(getContext(), VodPlayerActivity.class);
        i.putExtra(VodPlayerActivity.EXTRA_TITLE, detailItem.name);
        i.putExtra(VodPlayerActivity.EXTRA_FROM, g.from);
        i.putExtra(VodPlayerActivity.EXTRA_EP_NAMES, names);
        i.putExtra(VodPlayerActivity.EXTRA_EP_URLS, urls);
        i.putExtra(VodPlayerActivity.EXTRA_EP_INDEX, epIndex);
        i.putExtra(VodPlayerActivity.EXTRA_VOD_ID, detailItem.vodId == null ? "" : detailItem.vodId);
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_KEY, detailSourceObj == null ? "" : detailSourceObj.key);
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_NAME, detailSourceObj == null ? "" : detailSourceObj.name);
        i.putExtra(VodPlayerActivity.EXTRA_PIC, detailItem.pic == null ? "" : detailItem.pic);
        launchVodPlayer(i);
    }

    // ================================================================ 详情页 · 下载视频

    /** 刷新详情页下载按钮文案：按当前线路已下载 / 正在下载 / 失败的集数显示；多集时按钮进入选集弹窗。 */
    private void refreshDetailDlButton() {
        if (dlBtn == null) return;
        VodItem it = detailItem;
        if (it == null || epItems.isEmpty() || currentGroupIndex < 0 || currentGroupIndex >= it.groups.size()) {
            dlBtn.setVisibility(View.GONE);
            return;
        }
        String sk = detailSourceObj == null ? "" : detailSourceObj.key;
        String from = it.groups.get(currentGroupIndex).from == null ? "" : it.groups.get(currentGroupIndex).from;
        String vid = it.vodId == null ? "" : it.vodId;
        VodDownloadManager mgr = VodDownloadManager.get(getContext());
        int total = epItems.size();
        int done = 0, active = 0, failed = 0;
        for (int i = 0; i < total; i++) {
            VodDownloadManager.Task t = mgr.findTask(vid, sk, from, i);
            if (t == null) continue;
            if (t.state == VodDownloadManager.ST_DONE && t.fileExists()) done++;
            else if (t.state == VodDownloadManager.ST_RUNNING || t.state == VodDownloadManager.ST_QUEUED) active++;
            else if (t.state == VodDownloadManager.ST_FAILED) failed++;
        }
        int left = Math.max(0, total - done - active);
        dlBtn.setVisibility(View.VISIBLE);
        if (total == 1) {
            dlBtn.setText(done >= 1 ? "已下载" : (active > 0 ? "下载中…" : (failed > 0 ? "↓ 重试下载" : "↓ 下载本片")));
        } else if (done >= total) {
            dlBtn.setText("已下载全集");
        } else if (left == 0 && active > 0) {
            dlBtn.setText("下载中 " + active + " 集…");
        } else if (done > 0 || active > 0) {
            dlBtn.setText("↓ 选集下载（剩 " + left + " 集）");
        } else if (failed > 0) {
            dlBtn.setText("↓ 选集下载（" + failed + " 集失败）");
        } else {
            dlBtn.setText("↓ 选集下载");
        }
    }

    /** Android 10 及以下申请存储权限的结果（由 MainActivity 转发）。 */
    public void onStoragePermissionResult(int requestCode) {
        if (requestCode != DownloadStorage.REQ_STORAGE_PERM) return;
        if (awaitingStorageGrant) handleStorageReturn();
    }

    /** 从系统授权页 / 权限弹窗返回：已授权则继续刚才的选集 / 下载动作。 */
    private void handleStorageReturn() {
        awaitingStorageGrant = false;
        Context c = getContext();
        File dir = DownloadStorage.currentDir(c);
        Runnable act = pendingStorageAction;
        pendingStorageAction = null;
        if (DownloadStorage.hasWriteAccess(c, dir)) {
            if (detailVisible && !downloadsMode) refreshDetailDlButton();
            if (act != null) main.post(act);
        } else {
            if (act != null) Ui.toast(c, "尚未授予「所有文件访问权限」，未开始下载（可在 设置 → 离线下载 检查下载目录）");
            if (detailVisible && !downloadsMode) refreshDetailDlButton();
        }
    }

    /** 确认拥有写入当前下载目录的权限后执行 action；未授权时先弹窗引导去授权，返回后自动继续。 */
    private void runWithDownloadStorage(final Runnable action) {
        if (action == null) return;
        final Context c = getContext();
        final File dir = DownloadStorage.currentDir(c);
        if (DownloadStorage.hasWriteAccess(c, dir)) {
            action.run();
            return;
        }
        pendingStorageAction = action;
        String path = DownloadStorage.displayPath(c, dir);
        AppDialog.message(c, "需要文件访问权限",
                "离线视频将保存到：\n" + path
                        + "\n\n保存到手机公共目录 / U盘 需要授予「所有文件访问权限」。授权后返回应用会自动继续；\n也可以先在「设置 → 离线下载」中检查下载目录（如 U盘 是否已插入）。",
                "去授权", new Runnable() {
                    @Override
                    public void run() {
                        awaitingStorageGrant = true;
                        DownloadStorage.requestAccess(DownloadStorage.findActivity(getContext()));
                    }
                });
    }

    /** 详情页下载按钮：先确认存储权限，再打开选集弹窗（单集直接确认）→ 确认框 → 入队。 */
    private void onDetailDownloadClick() {
        if (detailItem == null || currentGroupIndex < 0 || currentGroupIndex >= detailItem.groups.size() || epItems.isEmpty()) {
            Ui.toast(getContext(), "暂无可下载的剧集");
            return;
        }
        runWithDownloadStorage(new Runnable() {
            @Override
            public void run() {
                if (!detailVisible || detailItem == null || epItems.isEmpty()) return;
                if (epItems.size() <= 1) {
                    confirmDownloadSelected(new boolean[]{true});
                } else {
                    showDownloadPicker();
                }
            }
        });
    }

    /** 多集影视：弹出选集弹窗，默认勾选全部可下载剧集，可逐集取消 / 全选 / 清空。 */
    private void showDownloadPicker() {
        final VodItem it = detailItem;
        final int groupIdx = currentGroupIndex;
        if (it == null || groupIdx < 0 || groupIdx >= it.groups.size() || epItems.isEmpty()) return;
        final VodItem.PlayGroup g = it.groups.get(groupIdx);
        final String sk = detailSourceObj == null ? "" : detailSourceObj.key;
        final String from = g.from == null ? "" : g.from;
        final String vid = it.vodId == null ? "" : it.vodId;
        final VodDownloadManager mgr = VodDownloadManager.get(getContext());
        final int total = epItems.size();
        String[] labels = new String[total];
        String[] states = new String[total];
        int[] status = new int[total];
        int done = 0, active = 0, failed = 0, valid = 0;
        for (int i = 0; i < total; i++) {
            VodItem.Episode ep = epItems.get(i);
            String nm = ep == null || ep.name == null ? "" : ep.name.trim();
            labels[i] = nm.isEmpty() ? "第 " + (i + 1) + " 集" : nm;
            String url = ep == null || ep.url == null ? "" : ep.url.trim();
            VodDownloadManager.Task t = mgr.findTask(vid, sk, from, i);
            if (url.isEmpty()) {
                status[i] = AppDialog.EP_INVALID;
                states[i] = "地址无效";
            } else if (t != null && t.state == VodDownloadManager.ST_DONE && t.fileExists()) {
                status[i] = AppDialog.EP_DONE;
                states[i] = "已下载";
                done++;
            } else if (t != null && (t.state == VodDownloadManager.ST_RUNNING || t.state == VodDownloadManager.ST_QUEUED)) {
                status[i] = AppDialog.EP_ACTIVE;
                states[i] = "下载中";
                active++;
            } else if (t != null && t.state == VodDownloadManager.ST_FAILED) {
                status[i] = AppDialog.EP_FAILED;
                states[i] = "下载失败";
                failed++;
                valid++;
            } else {
                status[i] = AppDialog.EP_READY;
                states[i] = "";
                valid++;
            }
        }
        if (valid == 0) {
            if (done > 0 && done >= total) Ui.toast(getContext(), "本线路 " + done + " 集已全部下载，可在「下载」栏目离线播放");
            else Ui.toast(getContext(), "当前线路没有可下载的剧集（已下载或正在下载中）");
            return;
        }
        String lineName = from.isEmpty() ? "默认线路" : from;
        StringBuilder sub = new StringBuilder();
        sub.append("《").append(it.name == null ? "" : it.name).append("》· ").append(lineName)
                .append(" · 共 ").append(total).append(" 集");
        if (done > 0) sub.append(" · 已下载 ").append(done).append(" 集");
        if (active > 0) sub.append(" · 下载中 ").append(active).append(" 集");
        if (failed > 0) sub.append(" · 失败 ").append(failed).append(" 集");
        sub.append("\n勾选要下载的剧集（默认已勾选全部可下载剧集），点按可取消 / 重新勾选。");
        AppDialog.episodePicker(getContext(), "选集下载", sub.toString(), labels, states, status,
                new AppDialog.OnEpisodes() {
                    @Override
                    public void onEpisodes(boolean[] selected) {
                        if (detailItem != it || currentGroupIndex != groupIdx) return;
                        if (epItems.size() != selected.length) return;
                        confirmDownloadSelected(selected);
                    }
                });
    }

    /** 确认弹窗后把选中的剧集加入离线下载队列（已下载 / 正在下载的同地址任务自动跳过）。 */
    private void confirmDownloadSelected(final boolean[] selected) {
        final VodItem it = detailItem;
        if (it == null || currentGroupIndex < 0 || currentGroupIndex >= it.groups.size() || epItems.isEmpty()) {
            Ui.toast(getContext(), "暂无可下载的剧集");
            return;
        }
        final VodItem.PlayGroup g = it.groups.get(currentGroupIndex);
        final VodDownloadManager mgr = VodDownloadManager.get(getContext());
        final List<VodDownloadManager.Request> reqs = new ArrayList<>();
        int done = 0, active = 0, invalid = 0;
        int chosen = 0;
        for (int i = 0; i < epItems.size(); i++) {
            if (selected == null || i >= selected.length || !selected[i]) continue;
            VodItem.Episode ep = epItems.get(i);
            String url = ep == null || ep.url == null ? "" : ep.url.trim();
            if (url.isEmpty()) {
                invalid++;
                continue;
            }
            chosen++;
            VodDownloadManager.Request r = new VodDownloadManager.Request();
            r.vodId = it.vodId == null ? "" : it.vodId;
            r.title = it.name == null ? "" : it.name;
            r.pic = it.pic == null ? "" : it.pic;
            r.sourceKey = detailSourceObj == null ? "" : detailSourceObj.key;
            r.sourceName = detailSourceObj == null ? (it.sourceName == null ? "" : it.sourceName) : detailSourceObj.name;
            r.fromName = g.from == null ? "" : g.from;
            r.epName = ep.name == null ? "" : ep.name;
            r.url = url;
            r.epIndex = i;
            r.epTotal = epItems.size();
            VodDownloadManager.Task ex = mgr.findTask(r.vodId, r.sourceKey, r.fromName, r.epIndex);
            if (ex != null) {
                if (ex.state == VodDownloadManager.ST_DONE && ex.fileExists()) {
                    // 已下载完成：跳过（若线路地址变化需要重下，可先在「下载」栏目删除旧任务）
                    if (!ex.url.equals(url)) reqs.add(r); else { done++; continue; }
                } else if (ex.state == VodDownloadManager.ST_RUNNING || ex.state == VodDownloadManager.ST_QUEUED) {
                    if (!ex.url.equals(url)) reqs.add(r); else { active++; continue; }
                } else {
                    // 失败任务：按当前地址重新入队（add 会原地重试并置顶）
                    reqs.add(r);
                }
            } else {
                reqs.add(r);
            }
        }
        String lineName = g.from == null || g.from.isEmpty() ? "默认线路" : g.from;
        if (reqs.isEmpty()) {
            if (done > 0) Ui.toast(getContext(), "所选 " + done + " 集已全部下载，可在「下载」栏目离线播放");
            else if (active > 0) Ui.toast(getContext(), "所选 " + active + " 集正在下载中，可在「下载」栏目查看进度");
            else Ui.toast(getContext(), "暂无可下载的剧集");
            return;
        }
        final int totalChosen = chosen;
        String dirText = DownloadStorage.displayPath(getContext(), DownloadStorage.currentDir(getContext()));
        StringBuilder msg = new StringBuilder();
        msg.append("将下载《").append(it.name).append("》「").append(lineName).append("」的 ")
                .append(reqs.size()).append(" 集视频");
        if (totalChosen > reqs.size()) msg.append("（已选 ").append(totalChosen).append(" 集，其余已下载 / 正在下载）");
        msg.append("\n保存到：").append(dirText).append("\n下载完成后断网也能离线播放。");
        if (invalid > 0) msg.append("\n· 已选剧集中有 ").append(invalid).append(" 集地址无效，将自动跳过");
        if (done > 0) msg.append("\n· 已下载的 ").append(done).append(" 集将自动跳过");
        if (active > 0) msg.append("\n· 正在下载的 ").append(active).append(" 集保持原有任务");
        msg.append("\n\n下载期间可在「下载」栏目查看进度、取消或播放。");
        AppDialog.message(getContext(), "下载视频", msg.toString(), "开始下载", new Runnable() {
            @Override
            public void run() {
                runWithDownloadStorage(new Runnable() {
                    @Override
                    public void run() {
                        enqueueDownloadRequests(mgr, reqs, it, g);
                    }
                });
            }
        });
    }

    private void enqueueDownloadRequests(VodDownloadManager mgr, List<VodDownloadManager.Request> reqs,
                                         VodItem it, VodItem.PlayGroup g) {
        int queued = 0, skippedDone = 0, skippedActive = 0, invalid = 0;
        for (VodDownloadManager.Request r : reqs) {
            int res = mgr.add(r);
            if (res == VodDownloadManager.ADD_QUEUED) queued++;
            else if (res == VodDownloadManager.ADD_ALREADY_DONE) skippedDone++;
            else if (res == VodDownloadManager.ADD_ALREADY_ACTIVE) skippedActive++;
            else invalid++;
        }
        StringBuilder sb = new StringBuilder();
        if (queued > 0) sb.append("已加入下载队列 ").append(queued).append(" 集");
        if (skippedDone > 0) sb.append(sb.length() > 0 ? "，" : "").append(skippedDone).append(" 集已下载");
        if (skippedActive > 0) sb.append(sb.length() > 0 ? "，" : "").append(skippedActive).append(" 集正在下载");
        if (invalid > 0) sb.append(sb.length() > 0 ? "，" : "").append(invalid).append(" 集地址无效");
        if (sb.length() == 0) sb.append("没有可下载的剧集");
        sb.append("，可在「下载」栏目查看");
        Ui.toast(getContext(), sb.toString());
        Log.w(TAG, "vod download enqueue " + it.name + " from=" + g.from + " queued=" + queued
                + " done=" + skippedDone + " active=" + skippedActive + " invalid=" + invalid);
        refreshDetailDlButton();
        if (downloadsMode) refreshDownloads(true);
    }

    private void openHistory(VodRepository.HistoryEntry h) {
        if (h == null || h.epUrls == null || h.epUrls.isEmpty()) return;
        ArrayList<String> names = new ArrayList<>(h.epNames);
        while (names.size() < h.epUrls.size()) names.add("第" + (names.size() + 1) + "集");
        ArrayList<String> urls = new ArrayList<>(h.epUrls);
        int idx = Math.max(0, Math.min(h.epIndex, urls.size() - 1));
        Intent i = new Intent(getContext(), VodPlayerActivity.class);
        i.putExtra(VodPlayerActivity.EXTRA_TITLE, h.name == null ? "" : h.name);
        i.putExtra(VodPlayerActivity.EXTRA_FROM, h.fromName == null ? "" : h.fromName);
        i.putExtra(VodPlayerActivity.EXTRA_EP_NAMES, names);
        i.putExtra(VodPlayerActivity.EXTRA_EP_URLS, urls);
        i.putExtra(VodPlayerActivity.EXTRA_EP_INDEX, idx);
        i.putExtra(VodPlayerActivity.EXTRA_VOD_ID, h.vodId == null ? "" : h.vodId);
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_KEY, h.sourceKey == null ? "" : h.sourceKey);
        i.putExtra(VodPlayerActivity.EXTRA_SOURCE_NAME, h.sourceName == null ? "" : h.sourceName);
        i.putExtra(VodPlayerActivity.EXTRA_PIC, h.pic == null ? "" : h.pic);
        Log.w(TAG, "vod continue open " + h.name + " ep=" + (idx + 1) + "/" + urls.size() + " src=" + h.sourceKey);
        launchVodPlayer(i);
    }

    // ================================================================ key routing

    private static boolean isDescendant(View parent, View child) {
        if (parent == null || child == null) return false;
        View cur = child;
        while (cur != null) {
            if (cur == parent) return true;
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            View f = findFocus();
            int code = event.getKeyCode();
            if (!detailVisible) {
                boolean onChip = f == sourceChip || f == searchChip;
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (onChip) {
                        // 状态栏按下键：先到栏目胶囊行；直播界面同样先到「直播」胶囊，
                        // 再由胶囊按 ↓ 到「筛选」，筛选按 ↓ 到首个节目
                        focusSelectedNavPill();
                        return true;
                    }
                    if (isDescendant(navRow, f)) {
                        focusContentFromNav();
                        return true;
                    }
                    if (isDescendant(stateBtnRow, f)) {
                        listener.onExitToNav();
                        return true;
                    }
                } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    if (onChip) {
                        // 直播界面：从顶部状态栏继续按上键 → 回到栏目菜单（直播标签）；
                        // 其余界面保持原行为（由返回键回到上一处 / 退出）
                        if (liveMode) focusSelectedNavPill();
                        return true;
                    }
                    if (isDescendant(navRow, f)) {
                        // 栏目 → ↑ → 搜索（层级：搜索 → 栏目 → 内容）；当前源由搜索按 ← 到达
                        searchChip.requestFocus();
                        return true;
                    }
                    if (isDescendant(stateBtnRow, f)) {
                        focusSelectedNavPill();
                        return true;
                    }
                } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (f == sourceChip) return true;
                    if (f == searchChip) {
                        sourceChip.requestFocus();
                        return true;
                    }
                    if (isDescendant(navRow, f) && !navPills.isEmpty() && f == navPills.get(0)) return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (f == searchChip) return true;
                    if (f == sourceChip) {
                        searchChip.requestFocus();
                        return true;
                    }
                    if (isDescendant(navRow, f) && !navPills.isEmpty() && f == navPills.get(navPills.size() - 1)) return true;
                }
            } else {
                if (f == detailBack) {
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        focusSelectedGroupChip();
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT
                            || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        return true;
                    }
                }
                if (isDescendant(groupScroll, f)) {
                    if (code == KeyEvent.KEYCODE_DPAD_UP) {
                        detailBack.requestFocus();
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (!epItems.isEmpty()) focusEpisode(0);
                        return true;
                    }
                }
                if (epHeadRow != null && isDescendant(epHeadRow, f)) {
                    if (code == KeyEvent.KEYCODE_DPAD_UP) {
                        focusSelectedGroupChip();
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (!epItems.isEmpty()) focusEpisode(0);
                        return true;
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ================================================================ rows & cards

    private static class Row {
        final int type;
        VodItem item;
        VodRepository.HistoryEntry hist;
        int itemPos = -1;
        int mainPos = -1;
        int contPos = -1;
        int deadCount = 0;
        String title = "";
        String count = "";

        Row(int type) {
            this.type = type;
        }
    }

    private class RowAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context c = parent.getContext();
            if (viewType == ROW_HEAD_CONTINUE || viewType == ROW_HEAD_MAIN) {
                return createHeadVH(c);
            }
            if (viewType == ROW_CONTINUE || viewType == ROW_CARD) {
                MediaCard card = new MediaCard(c);
                RecyclerView.LayoutParams clp = new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = Ui.dp(c, 14);
                clp.bottomMargin = Ui.dp(c, 14);
                card.setLayoutParams(clp);
                final CardVH vh = new CardVH(card);
                card.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        int rp = vh.getBindingAdapterPosition();
                        if (rp < 0 || rp >= rows.size()) return;
                        Row r = rows.get(rp);
                        if (r.type == ROW_CONTINUE) {
                            openHistory(r.hist);
                        } else if (r.type == ROW_CARD) {
                            lastOpenedPos = r.itemPos;
                            openDetail(source, r.item, r.itemPos);
                        }
                    }
                });
                card.setOnKeyListener(new OnKeyListener() {
                    @Override
                    public boolean onKey(View v, int keyCode, KeyEvent event) {
                        return handleCardKey(vh, keyCode, event);
                    }
                });
                return vh;
            }
            if (viewType == ROW_HINT) {
                TextView hint = new TextView(c);
                hint.setGravity(Gravity.CENTER);
                Ui.textSize(hint, 13f);
                hint.setTypeface(Ui.font(c, 400));
                hint.setTextColor(VodTheme.MUTED);
                hint.setIncludeFontPadding(false);
                hint.setFocusable(false);
                hint.setClickable(false);
                hint.setPadding(Ui.dp(c, 16), Ui.dp(c, 28), Ui.dp(c, 16), Ui.dp(c, 28));
                RecyclerView.LayoutParams hlp = new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hlp.topMargin = Ui.dp(c, 4);
                hint.setLayoutParams(hlp);
                return new RecyclerView.ViewHolder(hint) {};
            }
            // footer row: animated spinner + loading / retry label (shown while a page is loading)
            LinearLayout footBox = new LinearLayout(c);
            footBox.setOrientation(LinearLayout.HORIZONTAL);
            footBox.setGravity(Gravity.CENTER);
            footBox.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
            RecyclerView.LayoutParams flp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 52));
            flp.bottomMargin = Ui.dp(c, 12);
            footBox.setLayoutParams(flp);

            final ProgressBar footSpin = new ProgressBar(c, null, android.R.attr.progressBarStyleSmall);
            footSpin.setIndeterminate(true);
            footSpin.setIndeterminateTintList(ColorStateList.valueOf(VodTheme.ACCENT));
            LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20));
            splp.rightMargin = Ui.dp(c, 8);
            footBox.addView(footSpin, splp);

            final TextView footer = new TextView(c);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            Ui.textSize(footer, 12.5f);
            footer.setTypeface(Ui.font(c, 500));
            footer.setIncludeFontPadding(false);
            footer.setSingleLine(true);
            footBox.addView(footer, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

            final FootVH fvh = new FootVH(footBox, footSpin, footer);
            footBox.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (loadMoreError != null) {
                        loadMoreError = null;
                        loadMore(loadMoreAnchorCol, -1, true);
                    } else if (!loadingMore && page < pageCount && state == ST_READY) {
                        loadMore(loadMoreAnchorCol, -1, true);
                    }
                }
            });
            footBox.setOnKeyListener(new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        focusLastContentRow();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        listener.onExitToNav();
                        return true;
                    }
                    return false;
                }
            });
            return fvh;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position < 0 || position >= rows.size()) return;
            Row r = rows.get(position);
            if (holder instanceof HeadVH) {
                HeadVH h = (HeadVH) holder;
                h.bound = r;
                h.title.setText(r.title);
                h.count.setText(r.count);
                boolean showToggle;
                if (r.type == ROW_HEAD_CONTINUE) {
                    // 历史标签页列表头：有记录时提供「清空」按钮（二次确认）
                    showToggle = !repo.history().isEmpty();
                    if (showToggle) h.toggle.setText("清空");
                } else if (r.type == ROW_HEAD_MAIN && r.deadCount > 0) {
                    showToggle = true;
                    h.toggle.setText((showDead ? "隐藏 " : "显示 ") + r.deadCount + " 个不可用");
                } else {
                    showToggle = false;
                }
                if (showToggle) {
                    h.toggle.setVisibility(View.VISIBLE);
                    h.toggle.setFocusable(true);
                    h.toggle.setClickable(true);
                    h.toggle.setFocusableInTouchMode(false);
                } else {
                    h.toggle.setVisibility(View.GONE);
                    h.toggle.setFocusable(false);
                    h.toggle.setClickable(false);
                }
            } else if (holder instanceof CardVH) {
                MediaCard card = ((CardVH) holder).card;
                if (r.type == ROW_CONTINUE) {
                    VodRepository.HistoryEntry eh = r.hist;
                    int st = historyStatus(eh);
                    boolean dead = st == VodTheme.STATUS_BAD;
                    String epText = eh.epName != null && !eh.epName.isEmpty()
                            ? eh.epName : "第 " + (eh.epIndex + 1) + " 集";
                    String srcName = eh.sourceName == null || eh.sourceName.isEmpty() ? "未知来源" : eh.sourceName;
                    bindCardVisual(card, eh.name, eh.pic, st, dead, epText + " · " + srcName);
                } else {
                    VodItem it = r.item;
                    int st = itemStatus(it);
                    boolean dead = st == VodTheme.STATUS_BAD;
                    String srcName = source != null ? source.name : (it.sourceName == null ? "" : it.sourceName);
                    String sub = (it.remarks == null || it.remarks.isEmpty() ? "" : it.remarks + " · ") + srcName;
                    bindCardVisual(card, it.name, it.pic, st, dead, sub);
                }
            } else if (holder.itemView instanceof TextView) {
                TextView hint = (TextView) holder.itemView;
                hint.setText(r.title);
            } else if (holder instanceof FootVH) {
                FootVH fvh = (FootVH) holder;
                boolean err = loadMoreError != null;
                boolean loading = !err && loadingMore;
                fvh.box.setFocusable(err);
                fvh.box.setClickable(true);
                fvh.box.setFocusableInTouchMode(false);
                fvh.spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
                if (err) {
                    fvh.label.setText(compact ? "加载失败 · 点按重试" : "加载失败 · 按 OK 重试");
                    fvh.label.setTextColor(VodTheme.ACCENT);
                    fvh.box.setBackground(VodTheme.chipBg(fvh.box.getContext()));
                } else {
                    fvh.label.setText(compact ? "正在加载更多… 上滑继续" : "正在加载更多…");
                    fvh.label.setTextColor(VodTheme.MUTED);
                    fvh.box.setBackground(null);
                }
            }
        }
    }

    private static class FootVH extends RecyclerView.ViewHolder {
        final View box;
        final ProgressBar spinner;
        final TextView label;

        FootVH(View box, ProgressBar spinner, TextView label) {
            super(box);
            this.box = box;
            this.spinner = spinner;
            this.label = label;
        }
    }

    private void bindCardVisual(MediaCard card, String name, String pic, int st, boolean dead, String sub) {
        String nm = name == null ? "" : name;
        card.name.setText(nm);
        card.letter.setText(initialFor(nm));
        card.sub.setText(sub == null ? "" : sub);
        VodTheme.styleBadge(card.badge, st, VodTheme.statusLabel(st));
        PosterLoader.load(card.poster, pic);
        card.setAlpha(dead ? 0.42f : 1f);
        if (dead) {
            card.poster.setColorFilter(VodTheme.grayFilter());
            card.letter.getPaint().setColorFilter(VodTheme.grayFilter());
        } else {
            card.poster.clearColorFilter();
            card.letter.getPaint().setColorFilter(null);
        }
    }

    private HeadVH createHeadVH(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, 6);
        lp.bottomMargin = Ui.dp(c, 12);
        row.setLayoutParams(lp);

        View bar = new View(c);
        bar.setBackground(VodTheme.round(VodTheme.ACCENT, 2f, c));
        row.addView(bar, new LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 16)));

        TextView title = Ui.tv(c, "", 16f, VodTheme.TEXT, 700);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(c, 10);
        row.addView(title, tlp);

        TextView count = Ui.tv(c, "", 12f, VodTheme.MUTED, 400);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(c, 10);
        row.addView(count, clp);

        row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView toggle = new TextView(c);
        Ui.textSize(toggle, 12.5f);
        toggle.setTypeface(Ui.font(c, 500));
        toggle.setIncludeFontPadding(false);
        toggle.setSingleLine(true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
        toggle.setBackground(VodTheme.toggleBg(c));
        toggle.setTextColor(VodTheme.toggleText());
        toggle.setVisibility(View.GONE);
        row.addView(toggle, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        final HeadVH vh = new HeadVH(row, title, count, toggle);
        toggle.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Row r = vh.bound;
                if (r != null && r.type == ROW_HEAD_CONTINUE) confirmClearHistory();
                else toggleShowDead();
            }
        });
        toggle.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                Row r = vh.bound;
                boolean histHead = r != null && r.type == ROW_HEAD_CONTINUE;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    if (histHead || !focusContinueCardForColumn(gridSpan - 1)) focusSelectedNavPill();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (histHead) {
                        if (!focusFirstContentCard()) focusSelectedNavPill();
                        return true;
                    }
                    if (!focusFirstMainCard()) {
                        if (!focusFooterRow()) listener.onExitToNav();
                    }
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                return false;
            }
        });
        return vh;
    }

    private static class HeadVH extends RecyclerView.ViewHolder {
        final TextView title, count, toggle;
        Row bound;

        HeadVH(View itemView, TextView title, TextView count, TextView toggle) {
            super(itemView);
            this.title = title;
            this.count = count;
            this.toggle = toggle;
        }
    }

    private static class CardVH extends RecyclerView.ViewHolder {
        final MediaCard card;

        CardVH(MediaCard card) {
            super(card);
            this.card = card;
        }
    }

    /** 2:3 poster card: gradient letter placeholder, status badge top-left, gradient meta overlay. */
    private static class MediaCard extends FrameLayout {
        final ImageView poster;
        final TextView letter;
        final TextView badge;
        final TextView name;
        final TextView sub;

        MediaCard(Context c) {
            super(c);
            setBackground(VodTheme.posterGradient(14f, c));
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Ui.dpf(getContext(), 14f));
                }
            });
            setFocusable(true);
            setClickable(true);
            setFocusableInTouchMode(false);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            setForeground(VodTheme.cardForeground(c));

            letter = new TextView(c);
            letter.setGravity(Gravity.CENTER);
            letter.setTextColor(AppTheme.c(0x2EFFFFFF));
            letter.setTypeface(Ui.font(c, 800));
            Ui.textSize(letter, 38f);
            letter.setIncludeFontPadding(false);
            addView(letter, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            poster = new ImageView(c);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(poster, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            LinearLayout meta = new LinearLayout(c);
            meta.setOrientation(LinearLayout.VERTICAL);
            meta.setBackground(VodTheme.metaGradient());
            meta.setPadding(Ui.dp(c, 10), Ui.dp(c, 26), Ui.dp(c, 10), Ui.dp(c, 9));
            addView(meta, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            name = Ui.tv(c, "", 13f, VodTheme.TEXT, 600);
            meta.addView(name, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            sub = Ui.tv(c, "", 11f, VodTheme.MUTED, 400);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(c, 3);
            meta.addView(sub, slp);

            badge = new TextView(c);
            Ui.textSize(badge, 10f);
            badge.setTypeface(Ui.font(c, 700));
            badge.setIncludeFontPadding(false);
            badge.setSingleLine(true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            blp.leftMargin = Ui.dp(c, 8);
            blp.topMargin = Ui.dp(c, 8);
            addView(badge, blp);

            VodTheme.attachFocusScale(this, 1.08f, 0f);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) w = Ui.dp(getContext(), 180);
            int h = Math.round(w * 1.5f); // 2:3 poster
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    // ================================================================ 我的源 list

    private class SourceAdapter extends RecyclerView.Adapter<SourceVH> {
        @NonNull
        @Override
        public SourceVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final Context c = parent.getContext();
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setClickable(true);
            row.setFocusableInTouchMode(false);
            row.setBackground(VodTheme.sourceRowBg(c));
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(c, 8);
            row.setLayoutParams(lp);

            View dot = new View(c);
            row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 9), Ui.dp(c, 9)));

            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(c, 12);
            tlp.rightMargin = Ui.dp(c, 12);
            row.addView(texts, tlp);

            TextView name = Ui.tv(c, "", 14f, VodTheme.TEXT, 600);
            texts.addView(name, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            TextView host = Ui.tv(c, "", 11.5f, VodTheme.MUTED, 400);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(c, 3);
            texts.addView(host, hlp);

            TextView cur = Ui.tv(c, "当前源", 11f, VodTheme.ACCENT, 600);
            LinearLayout.LayoutParams curlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            curlp.rightMargin = Ui.dp(c, 10);
            row.addView(cur, curlp);

            TextView badge = new TextView(c);
            Ui.textSize(badge, 10f);
            badge.setTypeface(Ui.font(c, 700));
            badge.setIncludeFontPadding(false);
            badge.setSingleLine(true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
            row.addView(badge, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

            final SourceVH vh = new SourceVH(row, dot, name, host, cur, badge);
            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = vh.getBindingAdapterPosition();
                    List<VodSource> list = repo.sources();
                    if (p < 0 || p >= list.size()) return;
                    selectSourceFromMine(list.get(p));
                }
            });
            row.setOnKeyListener(new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int p = vh.getBindingAdapterPosition();
                    int count = srcAdapter.getItemCount();
                    if (p < 0) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && p == 0) {
                        focusFirstMineAction();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && p == count - 1) {
                        listener.onExitToNav();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                    return false;
                }
            });
            return vh;
        }

        @Override
        public void onBindViewHolder(@NonNull SourceVH h, int position) {
            List<VodSource> list = repo.sources();
            if (position < 0 || position >= list.size()) return;
            VodSource s = list.get(position);
            h.name.setText(s.name);
            h.host.setText(s.host());
            Boolean hh = repo.healthOf(s.key);
            int st = hh == null ? VodTheme.STATUS_UNKNOWN : (hh ? VodTheme.STATUS_OK : VodTheme.STATUS_BAD);
            VodTheme.styleBadge(h.badge, st, VodTheme.statusLabel(st));
            h.current.setVisibility(source != null && s.key.equals(source.key) ? View.VISIBLE : View.GONE);
            h.dot.setBackground(VodTheme.round(VodTheme.statusColor(st), 30f, h.itemView.getContext()));
        }

        @Override
        public int getItemCount() {
            return repo.sources().size();
        }
    }

    private static class SourceVH extends RecyclerView.ViewHolder {
        final View dot;
        final TextView name, host, current, badge;

        SourceVH(View itemView, View dot, TextView name, TextView host, TextView current, TextView badge) {
            super(itemView);
            this.dot = dot;
            this.name = name;
            this.host = host;
            this.current = current;
            this.badge = badge;
        }
    }

    // ================================================================ 下载任务列表

    private class DownloadAdapter extends RecyclerView.Adapter<DownloadVH> {
        private final List<VodDownloadManager.Task> items = new ArrayList<>();

        /** 更新任务快照：任务集合 / 顺序不变时只重绑内容（保留焦点），否则整表刷新。 */
        void applyTasks(List<VodDownloadManager.Task> now) {
            List<VodDownloadManager.Task> src = now == null ? new ArrayList<VodDownloadManager.Task>() : now;
            boolean sameIds = items.size() == src.size();
            if (sameIds) {
                for (int i = 0; i < src.size(); i++) {
                    if (!items.get(i).id.equals(src.get(i).id)) {
                        sameIds = false;
                        break;
                    }
                }
            }
            items.clear();
            items.addAll(src);
            if (sameIds) {
                for (int i = 0; i < items.size(); i++) notifyItemChanged(i);
            } else {
                notifyDataSetChanged();
            }
        }

        int indexOfId(String id) {
            if (id == null) return -1;
            for (int i = 0; i < items.size(); i++) {
                if (id.equals(items.get(i).id)) return i;
            }
            return -1;
        }

        @NonNull
        @Override
        public DownloadVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final Context c = parent.getContext();
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(VodTheme.sourceRowBg(c));
            row.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(c, 8);
            row.setLayoutParams(lp);

            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tlp.rightMargin = Ui.dp(c, 12);
            row.addView(texts, tlp);

            TextView title = Ui.tv(c, "", 14f, VodTheme.TEXT, 600);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView status = Ui.tv(c, "", 11.5f, VodTheme.MUTED, 400);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(c, 4);
            texts.addView(status, slp);

            TextView primary = makeRowButton(c, true);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            plp.rightMargin = Ui.dp(c, 8);
            row.addView(primary, plp);

            TextView delete = makeRowButton(c, false);
            delete.setText("删除");
            row.addView(delete, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

            final DownloadVH vh = new DownloadVH(row, title, status, primary, delete);
            primary.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (vh.task != null) onDownloadPrimary(vh.task);
                }
            });
            delete.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (vh.task != null) onDownloadDelete(vh.task);
                }
            });
            OnKeyListener keys = new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    boolean dirKey = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                            || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
                    if (!dirKey) return false;
                    if (event.getRepeatCount() > 0) return true;
                    int p = vh.getBindingAdapterPosition();
                    if (p < 0 || dlAdapter == null || p >= dlAdapter.getItemCount()) return false;
                    boolean isPrimary = v == vh.primary;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (!isPrimary) vh.primary.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (isPrimary) vh.delete.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (p == 0) focusSelectedNavPill();
                        else focusDownloadRow(p - 1, isPrimary ? 0 : 1, null);
                        return true;
                    }
                    // DPAD_DOWN
                    if (p >= dlAdapter.getItemCount() - 1) listener.onExitToNav();
                    else focusDownloadRow(p + 1, isPrimary ? 0 : 1, null);
                    return true;
                }
            };
            primary.setOnKeyListener(keys);
            delete.setOnKeyListener(keys);
            return vh;
        }

        @Override
        public void onBindViewHolder(@NonNull DownloadVH h, int position) {
            if (position < 0 || position >= items.size()) return;
            VodDownloadManager.Task t = items.get(position);
            h.task = t;
            Context c = h.itemView.getContext();
            h.title.setText(downloadLabel(t));
            boolean done = t.state == VodDownloadManager.ST_DONE;
            boolean running = t.state == VodDownloadManager.ST_RUNNING;
            boolean queued = t.state == VodDownloadManager.ST_QUEUED;
            if (done) {
                long size = Math.max(t.bytesTotal, t.bytesDone);
                h.status.setText("已完成 · " + VodDownloadManager.fmtBytes(size)
                        + (t.fileExists() ? " · 可离线播放" : " · 本地文件已丢失"));
                h.status.setTextColor(t.fileExists() ? VodTheme.OK : VodTheme.BAD);
                h.primary.setText("播放");
            } else if (running) {
                StringBuilder sb = new StringBuilder();
                sb.append("下载中 ").append(t.percent()).append("%");
                if (t.unitsTotal > 0) sb.append(" · ").append(t.unitsDone).append("/").append(t.unitsTotal).append(" 片");
                sb.append(" · ").append(VodDownloadManager.fmtBytes(t.bytesDone));
                if (t.bytesTotal > 0) sb.append(" / ").append(VodDownloadManager.fmtBytes(t.bytesTotal));
                h.status.setText(sb.toString());
                h.status.setTextColor(VodTheme.ACCENT_BRIGHT);
                h.primary.setText("取消");
            } else if (queued) {
                h.status.setText("排队中，等待下载…");
                h.status.setTextColor(VodTheme.ACCENT_BRIGHT);
                h.primary.setText("取消");
            } else {
                String err = t.error == null || t.error.isEmpty() ? "网络错误" : t.error;
                h.status.setText("下载失败：" + err);
                h.status.setTextColor(VodTheme.BAD);
                h.primary.setText("重试");
            }
            boolean accent = done || (!running && !queued);
            if (accent) {
                h.primary.setBackground(VodTheme.primaryBtnBg(c));
                h.primary.setTextColor(ColorStateList.valueOf(VodTheme.ACCENT_DARK));
            } else {
                h.primary.setBackground(VodTheme.secondaryBtnBg(c));
                h.primary.setTextColor(VodTheme.secondaryBtnText());
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private static class DownloadVH extends RecyclerView.ViewHolder {
        final TextView title, status, primary, delete;
        VodDownloadManager.Task task;

        DownloadVH(View itemView, TextView title, TextView status, TextView primary, TextView delete) {
            super(itemView);
            this.title = title;
            this.status = status;
            this.primary = primary;
            this.delete = delete;
        }

        void focusButton(int col) {
            View v = col == 1 ? delete : primary;
            if (v != null) v.requestFocus();
        }
    }

    // ================================================================ episode adapter

    private class EpisodeAdapter extends RecyclerView.Adapter<EpisodeVH> {
        @NonNull
        @Override
        public EpisodeVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context c = parent.getContext();
            TextView chip = new TextView(c);
            chip.setGravity(Gravity.CENTER);
            Ui.textSize(chip, 13f);
            chip.setTypeface(Ui.font(c, 500));
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(Ui.dp(c, 8), Ui.dp(c, 9), Ui.dp(c, 8), Ui.dp(c, 9));
            chip.setBackground(episodeBg(c));
            chip.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFC4D2E2), 0xFFFFFFFF));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setFocusableInTouchMode(false);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(c, 8);
            lp.bottomMargin = Ui.dp(c, 8);
            chip.setLayoutParams(lp);
            return new EpisodeVH(chip);
        }

        @Override
        public void onBindViewHolder(@NonNull EpisodeVH h, int position) {
            final int pos = h.getBindingAdapterPosition();
            final VodItem.Episode ep = epItems.get(position);
            TextView chip = (TextView) h.itemView;
            chip.setText(ep.name);
            chip.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p < 0) p = pos;
                    playEpisode(p);
                }
            });
            chip.setOnKeyListener(new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int p = h.getBindingAdapterPosition();
                    if (p < 0) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (p < epSpan) {
                            focusSelectedGroupChip();
                            return true;
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (p + epSpan >= epItems.size()) {
                            listener.onExitToNav();
                            return true;
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (p % epSpan == 0) {
                            // left edge of the grid: jump back to the play line selector
                            focusSelectedGroupChip();
                            return true;
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (p % epSpan == epSpan - 1 || p == epItems.size() - 1) return true;
                    }
                    return false;
                }
            });
        }

        @Override
        public int getItemCount() {
            return epItems.size();
        }
    }

    private static class EpisodeVH extends RecyclerView.ViewHolder {
        EpisodeVH(View itemView) {
            super(itemView);
        }
    }

    private static StateListDrawable episodeBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, Ui.roundStroke(Ui.ACTIVE, 12, Ui.ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, Ui.roundStroke(Ui.ACTIVE, 12, Ui.ACCENT, 1.6f, c));
        s.addState(new int[]{}, Ui.roundStroke(AppTheme.c(0xFF1B202A), 12, AppTheme.c(0x14FFFFFF), 1f, c));
        return s;
    }

    /** Poster frame with a fixed 1 : 1.42 aspect ratio and rounded, clipped corners (detail page). */
    static class PosterBox extends FrameLayout {
        float ratio = 1.42f;

        PosterBox(Context c) {
            super(c);
            setBackground(Ui.round(AppTheme.c(0xFF1A2230), 12, c));
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Ui.dpf(getContext(), 12));
                }
            });
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                w = Ui.dp(getContext(), 180);
            }
            int h = Math.round(w * ratio);
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }
}
