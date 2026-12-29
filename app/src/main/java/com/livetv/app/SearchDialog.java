package com.livetv.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 影视搜索 overlay：只搜索影视点播（电影 / 剧集 / 综艺 / 动漫 / 短剧…），不再混入直播频道。
 * 支持中文片名与拼音首字母：输入 "lldq" 时给出「猜你想搜」联想词，同时联网检索全部影视采集源；
 * 首字母检索命中较多的源会自动翻页收集更多片名，只保留首字母匹配的条目（最接近的排在前面）。
 * 点选联想词 / 结果跳到影视详情与选集，BACK 关闭。
 */
public class SearchDialog extends Dialog {

    public interface OnVodPicked {
        void onPicked(VodSource source, VodItem item);
    }

    /** 快捷关键词：直接作为影视片名关键词搜索。 */
    private static final String[] QUICK = {"电影", "电视剧", "综艺", "动漫", "纪录片", "短剧", "体育", "少儿"};
    private static final int VOD_DEBOUNCE_MS = 420;
    private static final int VOD_MAX_RESULTS = 90;
    private static final int VOD_MAX_PAGES = 10;   // 首字母检索时单个源最多翻页数（每页约 20 条）
    private static final int VOD_POOL_SIZE = 8;
    private static final int VOD_SUGGEST_MAX = 8;
    private static final int VOD_CONNECT_MS = 4500;
    private static final int VOD_READ_MS = 6500;

    private final VodRepository vodRepo;
    private final OnVodPicked vodCallback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService vodPool = Executors.newFixedThreadPool(VOD_POOL_SIZE);
    /** 选中结果进入详情时只隐藏窗口（检索线程池与已加载结果保留），从详情返回列表时恢复到原搜索结果。 */
    private boolean closed = false;
    /**
     * 显式可见 / 隐藏状态：部分电视系统（Android 9 / API 28）在 Dialog.hide() 之后
     * isShowing() 仍为 true，不能靠 isShowing() 判断弹窗是「显示中」还是「为进入详情而隐藏」。
     */
    private boolean visibleFlag = false;
    private boolean hiddenForPick = false;
    private int lastPickedPos = 0;
    private int restorePos = -1;

    private EditText editText;
    private TextView titleView;
    private TextView hintView;
    private TextView countView;
    private TextView resHint;
    private TextView emptyView;
    /** 搜索卡片在输入法弹出时按剩余高度收缩并上移，保证搜索框始终可见。 */
    private FrameLayout dialogRoot;
    private LinearLayout dialogCard;
    private int dialogCardDesiredW, dialogCardDesiredH;
    private boolean hasLastInsets = false;
    private int lastInsetL, lastInsetT, lastInsetR, lastInsetB;
    private static final String TAG = "LiveTV";
    private RecyclerView resultsView;
    private LinearLayoutManager layoutManager;
    private ProgressBar searchSpinner;
    private LinearLayout chipsRow;
    private HorizontalScrollView suggestScroll;
    private LinearLayout suggestRow;
    private final List<String> currentSuggestions = new ArrayList<>();
    private final List<TextView> chipViews = new ArrayList<>();
    /** 搜索历史列表（输入框为空时展示，点按任一条直接搜索）。 */
    private ScrollView historyScroll;
    private LinearLayout historyBox;
    private final List<String> historyItems = new ArrayList<>();

    private final ResultAdapter adapter = new ResultAdapter();
    /** 影视结果列表（每部片名只保留一条，带采集源标签）。 */
    private final List<VodHit> items = new ArrayList<>();
    private final Set<String> vodSeenNames = new HashSet<>();

    private String activeKeyword = null;
    private boolean suppressWatcher = false;
    /** 当前正在展示的关键词（已 trim；快捷筛选时为筛选词）。 */
    private String query = "";
    /** 每次输入 / 筛选变化都会 +1，用于丢弃过期的影视异步结果。 */
    private volatile int vodToken = 0;
    private String vodKeyword = "";
    private boolean vodStarted = false;
    private boolean vodSearching = false;
    private boolean vodUnavailable = false;
    /** 当前关键词是纯拉丁字母（可带数字），按拼音首字母检索并只保留首字母匹配的片名。 */
    private boolean vodPinyin = false;
    private int vodTotal = 0;
    private int vodDone = 0;

    private final Runnable vodDebounce = new Runnable() {
        @Override
        public void run() {
            if (query.isEmpty()) {
                updateCount();
                updateEmpty();
                return;
            }
            // 边输入边联想触发的自动检索不记入搜索历史，避免把「流」「流浪」等半截关键词也记下来
            startVodSearch(query, false);
        }
    };

    public SearchDialog(@NonNull Context context, VodRepository vodRepo, OnVodPicked vodCallback) {
        super(context, android.R.style.Theme_Material_Dialog_NoActionBar);
        this.vodRepo = vodRepo;
        this.vodCallback = vodCallback;
        // 先把历史上看过 / 搜到过的片名载入本地首字母索引，输入首字母即可立即联想
        PinyinUtil.init(context);
        try {
            if (vodRepo != null) {
                for (VodRepository.HistoryEntry h : vodRepo.history()) PinyinUtil.record(h.name);
            }
        } catch (Throwable ignored) {}
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCancelable(true);
        setCanceledOnTouchOutside(true);
        buildUi();
    }

    private void buildUi() {
        Context c = getContext();
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        boolean compact = Ui.isCompact(c);
        int cardW = compact ? Math.min(Ui.dp(c, 920), dm.widthPixels - Ui.dp(c, 20))
                : Math.min(Ui.dp(c, 920), dm.widthPixels - Ui.dp(c, 56));
        int cardH = compact ? Math.min(Ui.dp(c, 650), dm.heightPixels - Ui.dp(c, 64))
                : Math.min(Ui.dp(c, 650), dm.heightPixels - Ui.dp(c, 44));

        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(Color.TRANSPARENT);

        // Same navy glass card as AppDialog (设置 / 我的源 dialogs) so every popup shares the app UI.
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.gradientStroke(new int[]{AppTheme.c(0xFF172231), AppTheme.c(0xFF11161F)},
                GradientDrawable.Orientation.TOP_BOTTOM, 22, AppTheme.c(0x332F4B6E), 1.2f, c));
        card.setPadding(Ui.dp(c, compact ? 14 : 26), Ui.dp(c, compact ? 12 : 18),
                Ui.dp(c, compact ? 14 : 26), Ui.dp(c, compact ? 12 : 18));
        card.setClickable(true);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(cardW, cardH, Gravity.CENTER);
        root.addView(card, clp);
        dialogRoot = root;
        dialogCard = card;
        dialogCardDesiredW = cardW;
        dialogCardDesiredH = cardH;
        // 输入法弹出后：按 IME / 系统栏 inset 收缩卡片并居中到键盘上方，避免整窗被 ADJUST_PAN 顶出屏幕
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    Log.w(TAG, "search insets sys=" + sys + " ime=" + ime);
                    lastInsetL = sys.left;
                    lastInsetT = sys.top;
                    lastInsetR = sys.right;
                    lastInsetB = Math.max(sys.bottom, ime.bottom);
                } else {
                    // Android 9/10 由窗口 ADJUST_RESIZE 负责收缩；这里只避开顶部状态栏 / 刘海
                    lastInsetL = 0;
                    lastInsetT = insets.getSystemWindowInsetTop();
                    lastInsetR = 0;
                    lastInsetB = 0;
                }
                hasLastInsets = true;
                applyCardLayout(lastInsetL, lastInsetT, lastInsetR, lastInsetB);
                return insets;
            }
        });
        // 弹窗首次显示时根布局 height 可能还是旧值：布局尺寸变化后按同一 insets 重新摆放一次
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (hasLastInsets && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) {
                    applyCardLayout(lastInsetL, lastInsetT, lastInsetR, lastInsetB);
                }
            }
        });

        // ---- header
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View titleBar = new View(c);
        titleBar.setBackground(Ui.round(VodTheme.ACCENT, 2, c));
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18));
        tblp.rightMargin = Ui.dp(c, compact ? 8 : 10);
        header.addView(titleBar, tblp);

        titleView = Ui.tv(c, "搜索影视", compact ? 18f : 21f, VodTheme.TEXT, 700);
        header.addView(titleView, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        hintView = Ui.tv(c, "片名 / 首字母，如 流浪地球、lldq", 12f, AppTheme.c(0xFF657B93), 400);
        if (compact) hintView.setVisibility(View.GONE);
        header.addView(hintView);

        // ---- search box（搜索影视点播：片名或拼音首字母）
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setAddStatesFromChildren(true);
        StateListDrawable boxBg = new StateListDrawable();
        boxBg.addState(new int[]{android.R.attr.state_focused}, Ui.roundStroke(AppTheme.c(0xFF10151F), 12, Ui.ACCENT, 1.6f, c));
        boxBg.addState(new int[]{}, Ui.roundStroke(AppTheme.c(0xFF10151F), 12, AppTheme.c(0x33FFFFFF), 1f, c));
        box.setBackground(boxBg);
        box.setPadding(Ui.dp(c, compact ? 12 : 16), Ui.dp(c, compact ? 8 : 11), Ui.dp(c, compact ? 12 : 16), Ui.dp(c, compact ? 8 : 11));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, compact ? 10 : 14);
        card.addView(box, blp);

        IconView searchIcon = new IconView(c, IconView.SEARCH);
        searchIcon.setColor(AppTheme.c(0xFF8B9EB5));
        box.addView(searchIcon, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));

        editText = new EditText(c);
        editText.setBackground(null);
        editText.setTextColor(AppTheme.ink());
        editText.setHintTextColor(AppTheme.c(0xFF657B93));
        editText.setHint("搜索影视，如 流浪地球、庆余年、lldq…");
        Ui.textSize(editText, compact ? 16f : 18f);
        editText.setTypeface(Ui.font(c, 400));
        editText.setSingleLine(true);
        editText.setIncludeFontPadding(false);
        editText.setInputType(InputType.TYPE_CLASS_TEXT);
        editText.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editText.setPadding(Ui.dp(c, 12), 0, 0, 0);
        editText.setFocusable(true);
        editText.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        box.addView(editText, elp);

        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressWatcher) return;
                if (activeKeyword != null) {
                    activeKeyword = null;
                    refreshChipSelection();
                }
                // 联想词立即刷新，影视结果在网络端防抖后自动追加到列表
                runQuery(false);
            }
        });
        editText.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    main.removeCallbacks(vodDebounce);
                    if (!query.isEmpty()) {
                        if (!vodStarted) {
                            startVodSearch(query, true);
                        } else if (activeKeyword == null || !query.equals(activeKeyword)) {
                            // 回车前防抖检索已经发起：按回车同样视为确认搜索，记入历史
                            SearchHistory.add(getContext(), query);
                        }
                    }
                    focusFirstResult();
                    return true;
                }
                return false;
            }
        });
        editText.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return true;
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (historyShown() && focusHistoryFirst()) return true;
                    focusQuickChip(0);
                    return true;
                }
                return false;
            }
        });

        // ---- quick chips（影视关键词；手机上横向滚动，不会挤压 / 裁切）
        chipsRow = new LinearLayout(c);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView chipScroll = new HorizontalScrollView(c);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chipScroll.setFocusable(false);
        chipScroll.setClipToPadding(false);
        chipScroll.addView(chipsRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        chlp.topMargin = Ui.dp(c, compact ? 9 : 12);
        card.addView(chipScroll, chlp);

        for (int i = 0; i < QUICK.length; i++) {
            final int idx = i;
            TextView chip = new TextView(c);
            chip.setText(QUICK[i]);
            Ui.textSize(chip, 13.5f);
            chip.setTypeface(Ui.font(c, 500));
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFB4C2D4), 0xFFFFFFFF));
            chip.setBackground(Ui.chipBg(c));
            chip.setPadding(Ui.dp(c, compact ? 13 : 15), Ui.dp(c, compact ? 8 : 9), Ui.dp(c, compact ? 13 : 15), Ui.dp(c, compact ? 8 : 9));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setFocusableInTouchMode(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i < QUICK.length - 1) lp.rightMargin = Ui.dp(c, 8);
            chipsRow.addView(chip, lp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyQuickChip(idx);
                }
            });
            chip.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        editText.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (!focusSuggestion(0)) focusFirstResult();
                        return true;
                    }
                    return false;
                }
            });
            chipViews.add(chip);
        }

        // ---- auto suggestions (title prefix / pinyin initials like lldq → 流浪地球), hidden while empty
        suggestScroll = new HorizontalScrollView(c);
        suggestScroll.setHorizontalScrollBarEnabled(false);
        suggestScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        suggestScroll.setFocusable(false);
        suggestScroll.setClipToPadding(false);
        LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sslp.topMargin = Ui.dp(c, 8);
        card.addView(suggestScroll, sslp);
        suggestScroll.setVisibility(View.GONE);

        suggestRow = new LinearLayout(c);
        suggestRow.setOrientation(LinearLayout.HORIZONTAL);
        suggestRow.setGravity(Gravity.CENTER_VERTICAL);
        suggestScroll.addView(suggestRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        // ---- result header
        LinearLayout resHeader = new LinearLayout(c);
        resHeader.setOrientation(LinearLayout.HORIZONTAL);
        resHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rhlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rhlp.topMargin = Ui.dp(c, compact ? 8 : 13);
        rhlp.bottomMargin = Ui.dp(c, compact ? 5 : 7);
        rhlp.leftMargin = Ui.dp(c, 4);
        rhlp.rightMargin = Ui.dp(c, 4);
        card.addView(resHeader, rhlp);

        // 检索中旋转圆圈：网络检索或防抖等待期间显示，检索完成 / 无结果 / 未输入时隐藏
        searchSpinner = new ProgressBar(c, null, android.R.attr.progressBarStyleSmall);
        searchSpinner.setIndeterminate(true);
        searchSpinner.setIndeterminateTintList(ColorStateList.valueOf(VodTheme.ACCENT));
        searchSpinner.setVisibility(View.GONE);
        searchSpinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18));
        splp.rightMargin = Ui.dp(c, 8);
        resHeader.addView(searchSpinner, splp);

        countView = Ui.tv(c, "", 13f, AppTheme.c(0xFF8BB0E5), 600);
        resHeader.addView(countView, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        resHint = Ui.tv(c, "OK 打开所选结果 · 返回关闭", 12f, AppTheme.c(0xFF657B93), 400);
        if (compact) resHint.setVisibility(View.GONE);
        resHeader.addView(resHint);

        // ---- results（影视列表）
        FrameLayout resArea = new FrameLayout(c);
        card.addView(resArea, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        resultsView = new RecyclerView(c);
        layoutManager = new LinearLayoutManager(c);
        resultsView.setLayoutManager(layoutManager);
        resultsView.setItemAnimator(null);
        resultsView.setHasFixedSize(false);
        resultsView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        resultsView.setClipToPadding(false);
        resultsView.setPadding(0, 0, 0, Ui.dp(c, 4));
        resultsView.setAdapter(adapter);
        resArea.addView(resultsView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        emptyView = new TextView(c);
        emptyView.setTextColor(AppTheme.c(0xFF7F92AA));
        emptyView.setTypeface(Ui.font(c, 400));
        Ui.textSize(emptyView, 14f);
        emptyView.setIncludeFontPadding(false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setLineSpacing(Ui.dp(c, 6), 1f);
        emptyView.setVisibility(View.GONE);
        resArea.addView(emptyView, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // ---- 搜索历史（输入框为空时展示；点按历史记录直接搜索）
        historyScroll = new ScrollView(c);
        historyScroll.setVerticalScrollBarEnabled(false);
        historyScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        historyScroll.setFocusable(false);
        historyScroll.setClipToPadding(false);
        historyScroll.setPadding(0, 0, 0, Ui.dp(c, 4));
        historyBox = new LinearLayout(c);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        historyScroll.addView(historyBox, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        historyScroll.setVisibility(View.GONE);
        resArea.addView(historyScroll, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        setContentView(root);

        Window w = getWindow();
        if (w != null) {
            configureWindow(w);
        }

        activeKeyword = null;
        refreshChipSelection();
        runQuery(false);
    }

    /**
     * 按系统栏 / 输入法 inset 重新摆放搜索卡片：始终水平居中、垂直位于状态栏与键盘之间，
     * 高度不足时优先压缩结果列表（卡片内 result 区域权重为 1），保证顶部标题、搜索框与筛选 chips 可见。
     */
    private void applyCardLayout(int left, int top, int right, int bottom) {
        if (dialogRoot == null || dialogCard == null) return;
        Context c = getContext();
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int rw = dialogRoot.getWidth() > 0 ? dialogRoot.getWidth() : dm.widthPixels;
        int rh = dialogRoot.getHeight() > 0 ? dialogRoot.getHeight() : dm.heightPixels;
        int mh = Ui.dp(c, 8);
        int mv = Ui.dp(c, 8);
        int availW = rw - left - right - 2 * mh;
        int availH = rh - top - bottom - 2 * mv;
        if (availW <= 0 || availH <= 0) return;
        int w = Math.min(dialogCardDesiredW, availW);
        int h = Math.min(dialogCardDesiredH, availH);
        if (!(dialogCard.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dialogCard.getLayoutParams();
        int ml = left + mh, mr = right + mh;
        // 显式 TOP + 计算居中偏移：比依赖 FrameLayout 的 CENTER + 上下 margin 更可控，避免键盘弹出或布局抖动时卡片被顶出屏幕
        int mt = top + mv + Math.max(0, availH - h) / 2;
        if (lp.width == w && lp.height == h && lp.leftMargin == ml && lp.rightMargin == mr
                && lp.topMargin == mt && lp.bottomMargin == 0
                && lp.gravity == (Gravity.TOP | Gravity.CENTER_HORIZONTAL)) {
            return;
        }
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.width = w;
        lp.height = h;
        lp.leftMargin = ml;
        lp.rightMargin = mr;
        lp.topMargin = mt;
        lp.bottomMargin = 0;
        dialogCard.setLayoutParams(lp);
        Log.w(TAG, "search layout in root=" + rw + "x" + rh + " insets=" + left + "," + top + "," + right + "," + bottom
                + " -> card=" + w + "x" + h + " top=" + mt);
        dialogCard.post(new Runnable() {
            @Override
            public void run() {
                if (dialogCard == null || dialogRoot == null) return;
                int[] loc = new int[2];
                dialogCard.getLocationOnScreen(loc);
                Log.w(TAG, "search layout out rootH=" + dialogRoot.getHeight() + " cardTop=" + dialogCard.getTop()
                        + " cardH=" + dialogCard.getHeight() + " cardBottom=" + dialogCard.getBottom()
                        + " screenY=" + loc[1]);
            }
        });
    }

    /** 搜索弹窗自身也走沉浸式全屏：隐藏状态栏 / 导航栏，键盘弹出时状态栏不再突然出现，内容区由 IME inset 自行避让。 */
    private void configureWindow(Window w) {
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        WindowManager.LayoutParams attrs = w.getAttributes();
        attrs.dimAmount = AppTheme.light() ? 0.42f : 0.72f;
        if (Build.VERSION.SDK_INT >= 28) {
            attrs.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            attrs.setFitInsetsTypes(0);
            w.setDecorFitsSystemWindows(false);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        } else {
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        w.setAttributes(attrs);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctl = w.getInsetsController();
            if (ctl != null) {
                ctl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void show() {
        closed = false;
        visibleFlag = true;
        hiddenForPick = false;
        super.show();
        final Window w = getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            configureWindow(w);
        }
        final int restore = restorePos;
        restorePos = -1;
        if (restore >= 0 && resultsView != null) {
            // 从播放界面返回：滚回并聚焦进入播放前所选的那条结果，不再弹出输入法
            resultsView.post(new Runnable() {
                @Override
                public void run() {
                    if (closed || resultsView == null) return;
                    if (items.isEmpty()) {
                        if (editText != null) editText.requestFocus();
                        return;
                    }
                    final int pos = Math.max(0, Math.min(restore, items.size() - 1));
                    resultsView.scrollToPosition(pos);
                    resultsView.post(new Runnable() {
                        @Override
                        public void run() {
                            if (closed || resultsView == null) return;
                            View v = layoutManager.findViewByPosition(pos);
                            if (v != null) v.requestFocus();
                            else if (editText != null) editText.requestFocus();
                        }
                    });
                }
            });
        } else {
            editText.post(new Runnable() {
                @Override
                public void run() {
                    editText.requestFocus();
                }
            });
        }
        if (dialogRoot != null) {
            dialogRoot.post(new Runnable() {
                @Override
                public void run() {
                    if (dialogRoot == null) return;
                    dialogRoot.requestApplyInsets();
                    Window ww = getWindow();
                    if (ww != null) configureWindow(ww);
                }
            });
        }
    }

    @Override
    public void dismiss() {
        closed = true;
        visibleFlag = false;
        hiddenForPick = false;
        cancelVodSearch();
        main.removeCallbacks(vodDebounce);
        try {
            PinyinUtil.save(getContext());
        } catch (Throwable ignored) {}
        try {
            vodPool.shutdownNow();
        } catch (Throwable ignored) {}
        super.dismiss();
    }

    /** 大屏选中结果后只隐藏窗口（检索线程池与已加载结果保留），返回时由 {@link #showAgainAtResult()} 恢复。 */
    private void hideForPick(int pos) {
        if (closed) return;
        lastPickedPos = Math.max(0, pos);
        main.removeCallbacks(vodDebounce);
        hiddenForPick = true;
        visibleFlag = false;
        try {
            hide();
        } catch (Throwable ignored) {}
    }

    /** 从播放界面返回：重新显示搜索弹窗并聚焦上次进入播放的那条结果。 */
    public void showAgainAtResult() {
        if (closed) return;
        restorePos = lastPickedPos;
        show();
    }

    public boolean isClosed() {
        return closed;
    }

    /** 当前是否因选中结果进入详情而隐藏（而非用户关闭）。 */
    public boolean isHiddenForPick() {
        return !closed && hiddenForPick;
    }

    /** 当前是否处于可见显示状态（不依赖各系统版本表现不一的 Dialog.isShowing()）。 */
    public boolean isVisibleNow() {
        return !closed && visibleFlag && !hiddenForPick;
    }

    // ------------------------------------------------------------------ query handling (vod only)

    /** 快捷关键词：选中 / 取消一个关键词，按该关键词搜索影视。 */
    private void applyQuickChip(int idx) {
        if (idx < 0 || idx >= QUICK.length) return;
        String kw = QUICK[idx];
        activeKeyword = kw.equals(activeKeyword) ? null : kw;
        suppressWatcher = true;
        editText.setText("");
        suppressWatcher = false;
        refreshChipSelection();
        runQuery(true);
    }

    private void refreshChipSelection() {
        for (int i = 0; i < chipViews.size(); i++) {
            chipViews.get(i).setSelected(activeKeyword != null && activeKeyword.equals(QUICK[i]));
        }
    }

    /**
     * 按当前关键词重建结果：先刷新联想词，影视检索等待防抖后联网（快捷词 / 点选联想 / 搜索键立即发起）。
     *
     * @param immediateVod true = 立即发起影视检索，false = 防抖。
     */
    private void runQuery(boolean immediateVod) {
        main.removeCallbacks(vodDebounce);
        query = activeKeyword != null ? activeKeyword.trim()
                : (editText.getText() == null ? "" : editText.getText().toString().trim());
        cancelVodSearch();
        items.clear();
        vodSeenNames.clear();
        adapter.notifyDataSetChanged();
        resultsView.scrollToPosition(0);
        refreshSuggestions(query);
        refreshHistory();
        if (!query.isEmpty() && immediateVod) {
            // 立即检索只由明确操作触发（快捷筛选 / 点选联想词 / 点击历史记录），此时记入搜索历史
            startVodSearch(query, true);
            return;
        }
        updateCount();
        updateEmpty();
        if (!query.isEmpty()) main.postDelayed(vodDebounce, VOD_DEBOUNCE_MS);
    }

    // ------------------------------------------------------------------ vod search

    private static class VodHit {
        final VodSource source;
        final VodItem item;

        VodHit(VodSource source, VodItem item) {
            this.source = source;
            this.item = item;
        }
    }

    /** 作废正在进行 / 排队中的影视检索（过期结果会被 token 丢弃）。 */
    private void cancelVodSearch() {
        vodToken++;
        vodStarted = false;
        vodSearching = false;
        vodUnavailable = false;
        vodPinyin = false;
        vodKeyword = "";
        vodTotal = 0;
        vodDone = 0;
    }

    /**
     * 发起影视检索。
     *
     * @param remember true = 记入搜索历史（按回车 / 点搜索结果 / 点联想词 / 点历史记录 / 快捷筛选）。
     *                 输入过程中的防抖自动检索传 false，避免半截关键词进入历史。
     */
    private void startVodSearch(String rawKw, boolean remember) {
        final String kw = rawKw == null ? "" : rawKw.trim();
        if (kw.isEmpty()) return;
        // 记录搜索历史（快捷筛选词本身常驻快捷栏，不重复记入历史）
        if (remember && (activeKeyword == null || !kw.equals(activeKeyword))) SearchHistory.add(getContext(), kw);
        final int token = ++vodToken;
        vodKeyword = kw;
        vodStarted = true;
        vodSearching = false;
        vodUnavailable = false;
        // 拉丁字母关键词 = 拼音首字母检索：既当关键词搜，也按首字母过滤 / 排序（流浪地球 ← "lldq"）
        vodPinyin = PinyinUtil.isAsciiLetters(kw) && kw.length() >= 2;
        vodTotal = 0;
        vodDone = 0;
        if (vodRepo == null || vodRepo.sources().isEmpty()) {
            vodUnavailable = true;
            updateCount();
            updateEmpty();
            return;
        }
        final List<VodSource> ordered = new ArrayList<>(vodRepo.sources());
        // 优先并发检索已知可用的采集源，未知状态次之，已知失效的源排最后，避免慢源 / 死源拖住首屏结果
        try {
            java.util.Collections.sort(ordered, new java.util.Comparator<VodSource>() {
                private int rank(VodSource s) {
                    Boolean h = s == null ? null : vodRepo.healthOf(s.key);
                    return h == null ? 1 : (h.booleanValue() ? 0 : 2);
                }

                @Override
                public int compare(VodSource a, VodSource b) {
                    return rank(a) - rank(b);
                }
            });
        } catch (Throwable ignored) {}
        if (vodPinyin) {
            // 暴风资源的服务端搜索支持首字母（wd=lldq → 流浪地球…），排到队首让联想词尽快出现
            for (int i = 0; i < ordered.size(); i++) {
                if ("baofeng".equals(ordered.get(i).key)) {
                    ordered.add(0, ordered.remove(i));
                    break;
                }
            }
        }
        vodSearching = true;
        vodTotal = ordered.size();
        final boolean pinyinQuery = vodPinyin;
        updateCount();
        updateEmpty();
        refreshSuggestions(kw);
        for (final VodSource src : ordered) {
            vodPool.execute(new Runnable() {
                @Override
                public void run() {
                    // 用户已继续输入 / 关闭弹窗：排队中的旧任务直接跳过，不再发起无效请求
                    if (vodToken != token || Thread.currentThread().isInterrupted()) return;
                    VodApi.Page page;
                    try {
                        page = VodApi.searchPage(src, kw, 1, VOD_CONNECT_MS, VOD_READ_MS);
                    } catch (Throwable t) {
                        page = null;
                    }
                    final VodApi.Page fp = page;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            onVodPageDone(token, src, kw, 1, fp);
                        }
                    });
                    if (fp == null || fp.pageCount <= 1) return;
                    // 首页就出现首字母匹配：同一线程继续翻页收集更多同首字母影片（不排到其他源后面）
                    boolean matched = false;
                    if (pinyinQuery) {
                        for (VodItem it : fp.items) {
                            if (it != null && it.name != null && PinyinUtil.matches(it.name, kw)) {
                                matched = true;
                                break;
                            }
                        }
                    }
                    if (!matched) return;
                    int last = Math.min(fp.pageCount, VOD_MAX_PAGES);
                    for (int pg = 2; pg <= last; pg++) {
                        if (vodToken != token || Thread.currentThread().isInterrupted()) return;
                        VodApi.Page more;
                        try {
                            more = VodApi.searchPage(src, kw, pg, VOD_CONNECT_MS, VOD_READ_MS);
                        } catch (Throwable t) {
                            more = null;
                        }
                        final VodApi.Page fm = more;
                        final int pageNo = pg;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                onVodPageDone(token, src, kw, pageNo, fm);
                            }
                        });
                    }
                }
            });
        }
    }

    /**
     * 一页检索结果返回：拼音模式下只保留首字母匹配的片名（按匹配程度排序）；
     * 首页命中较多时把后续翻页计入进度（同一工作线程会继续取第 2…VOD_MAX_PAGES 页）。
     */
    private void onVodPageDone(final int token, final VodSource src, final String kw, final int pg,
                               final VodApi.Page page) {
        if (token != vodToken || closed || !vodSearching) return;
        List<VodItem> picked = new ArrayList<>();
        if (page != null) {
            if (vodPinyin) {
                for (VodItem it : page.items) {
                    if (it != null && it.name != null && PinyinUtil.matches(it.name, kw)) picked.add(it);
                }
                // 首字母完全命中（前缀）的排在包含命中的前面，稳定排序保留服务端顺序
                sortByMatch(picked, kw);
            } else {
                picked.addAll(page.items);
            }
        }
        addVodHits(src, picked);
        if (vodPinyin && pg == 1 && page != null && !picked.isEmpty() && page.pageCount > 1) {
            vodTotal += Math.min(page.pageCount, VOD_MAX_PAGES) - 1;
        }
        vodDone++;
        afterVodProgress();
    }

    private static void sortByMatch(List<VodItem> list, final String kw) {
        try {
            java.util.Collections.sort(list, new java.util.Comparator<VodItem>() {
                @Override
                public int compare(VodItem a, VodItem b) {
                    return PinyinUtil.matchScore(a.name, kw) - PinyinUtil.matchScore(b.name, kw);
                }
            });
        } catch (Throwable ignored) {}
    }

    private void addVodHits(VodSource src, List<VodItem> found) {
        int start = items.size();
        int added = 0;
        for (VodItem it : found) {
            if (it == null || it.name == null || it.name.trim().isEmpty()) continue;
            PinyinUtil.record(it.name);
            String key = it.name.trim();
            if (vodSeenNames.contains(key)) continue;
            if (items.size() >= VOD_MAX_RESULTS) break;
            vodSeenNames.add(key);
            VodHit hit = new VodHit(src, it);
            items.add(hit);
            added++;
        }
        if (added > 0) {
            adapter.notifyItemRangeInserted(start, added);
            updateEmpty();
            refreshSuggestions(vodKeyword);
        }
    }

    private void afterVodProgress() {
        refreshSuggestions(query);
        boolean finished = vodDone >= vodTotal || items.size() >= VOD_MAX_RESULTS;
        if (finished) {
            vodSearching = false;
            vodToken++; // stop accepting late responses from the remaining sources
        }
        updateCount();
        updateEmpty();
    }

    /** 结果计数行：影视检索进度 / 最终数量（仅影视，不再包含直播频道）。 */
    private void updateCount() {
        updateSearchSpinner();
        if (countView == null) return;
        if (query.isEmpty()) {
            if (historyShown()) countView.setText("搜索历史 · 最近 " + historyItems.size() + " 条，点按可直接搜索");
            else countView.setText("输入片名或首字母搜索影视，如 流浪地球、lldq");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("“").append(query).append("” · 影视");
        if (vodUnavailable) {
            sb.append(" · 暂无影视采集源");
        } else if (vodSearching) {
            sb.append("检索中 ").append(vodDone).append("/").append(vodTotal);
            if (vodPinyin) sb.append("（首字母联想）");
            sb.append(" · 已找到 ").append(items.size()).append(" 部");
        } else if (vodStarted) {
            sb.append(" ").append(items.size()).append(" 部");
        } else {
            sb.append(" · 正在准备搜索…");
        }
        countView.setText(sb.toString());
    }

    /** 是否处于「正在搜索」状态：已输入且正在联网检索，或防抖等待 / 刚发起尚未返回。 */
    private void updateSearchSpinner() {
        if (searchSpinner == null) return;
        boolean active = !query.isEmpty() && !vodUnavailable
                && (vodSearching || (!vodStarted && activeKeyword == null));
        int want = active ? View.VISIBLE : View.GONE;
        if (searchSpinner.getVisibility() != want) searchSpinner.setVisibility(want);
    }

    /** 列表为空时的占位文字：区分「正在按首字母联想 / 检索」与「检索完成仍无结果」。 */
    private void updateEmpty() {
        if (emptyView == null) return;
        if (!items.isEmpty()) {
            emptyView.setVisibility(View.GONE);
            return;
        }
        emptyView.setVisibility(View.VISIBLE);
        if (query.isEmpty()) {
            if (historyShown()) {
                emptyView.setVisibility(View.GONE);
                return;
            }
            emptyView.setText("输入片名或首字母搜索影视\n例如：流浪地球、庆余年、狂飙、lldq（首字母）\n搜过的关键词会保留在「搜索历史」里，点按即可再次搜索");
            return;
        }
        if (vodUnavailable) {
            emptyView.setText("没有找到匹配 “" + query + "” 的影视\n当前暂无可用影视采集源，可稍后回到 我的源 刷新 / 导入热门源");
            return;
        }
        if (vodSearching) {
            emptyView.setText(vodPinyin
                    ? "正在按首字母联想影视片名…\n例如输入 lldq 可找到「流浪地球」"
                    : "正在检索影视采集源，请稍候…");
            return;
        }
        if (vodStarted) {
            emptyView.setText(vodPinyin
                    ? "没有找到匹配 “" + query + "” 的影视\n换个首字母或直接输入中文片名试试，例如：流浪地球"
                    : "没有找到匹配 “" + query + "” 的影视\n换个关键词试试，例如：流浪地球、庆余年、狂飙");
            return;
        }
        emptyView.setText("正在搜索影视…");
    }

    // ------------------------------------------------------------------ search history

    private boolean historyShown() {
        return historyScroll != null && historyScroll.getVisibility() == View.VISIBLE && !historyItems.isEmpty();
    }

    /** 按当前输入状态刷新搜索历史区域：仅当输入框为空且有历史记录时显示，点按任一历史记录直接搜索。 */
    private void refreshHistory() {
        if (historyScroll == null || historyBox == null) return;
        List<String> items = SearchHistory.list(getContext());
        historyItems.clear();
        historyItems.addAll(items);
        if (query.isEmpty()) updateCount();
        if (query.isEmpty() && items.isEmpty()) {
            if (historyScroll.getVisibility() == View.VISIBLE) historyScroll.setVisibility(View.GONE);
            return;
        }
        if (!query.isEmpty()) {
            if (historyScroll.getVisibility() == View.VISIBLE) historyScroll.setVisibility(View.GONE);
            return;
        }
        Context c = getContext();
        boolean compact = Ui.isCompact(c);
        View oldFocus = historyBox.findFocus();
        String focusedKeyword = oldFocus != null && oldFocus.getTag() instanceof String ? (String) oldFocus.getTag() : null;
        historyBox.removeAllViews();

        // 标题行：搜索历史 + 清空
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 2), Ui.dp(c, 6));
        TextView label = Ui.tv(c, "搜索历史", compact ? 13f : 13.5f, AppTheme.c(0xFF8BB0E5), 600);
        label.setIncludeFontPadding(false);
        header.addView(label, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        final TextView clear = new TextView(c);
        clear.setText("清空");
        Ui.textSize(clear, 12.5f);
        clear.setTypeface(Ui.font(c, 500));
        clear.setIncludeFontPadding(false);
        clear.setSingleLine(true);
        clear.setGravity(Gravity.CENTER);
        clear.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFB4C2D4), 0xFFFFFFFF));
        clear.setBackground(Ui.chipBg(c));
        clear.setPadding(Ui.dp(c, 13), Ui.dp(c, 6), Ui.dp(c, 13), Ui.dp(c, 6));
        clear.setFocusable(true);
        clear.setClickable(true);
        clear.setFocusableInTouchMode(false);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SearchHistory.clear(getContext());
                refreshHistory();
                updateCount();
                updateEmpty();
                if (editText != null) editText.requestFocus();
            }
        });
        clear.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!focusHistoryFirst()) editText.requestFocus();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    editText.requestFocus();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams clrp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        clrp.leftMargin = Ui.dp(c, 8);
        header.addView(clear, clrp);
        historyBox.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < items.size(); i++) {
            final String kw = items.get(i);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setClickable(true);
            row.setFocusableInTouchMode(false);
            row.setBackground(Ui.channelItemBg(c));
            row.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 14), Ui.dp(c, 9));
            row.setMinimumHeight(Ui.dp(c, 46));
            row.setTag(kw);
            IconView ic = new IconView(c, IconView.SEARCH);
            ic.setColor(AppTheme.c(0xFF8BB0E5));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16));
            ilp.leftMargin = Ui.dp(c, 4);
            ilp.rightMargin = Ui.dp(c, 12);
            row.addView(ic, ilp);
            TextView name = Ui.tv(c, kw, compact ? 14.5f : 15f, AppTheme.c(0xFFEEF3F9), 500);
            name.setIncludeFontPadding(false);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFEEF3F9), 0xFFFFFFFF));
            name.setDuplicateParentStateEnabled(true);
            row.addView(name, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            TextView go = Ui.tv(c, "搜索", compact ? 12f : 12.5f, AppTheme.c(0xFF8BB0E5), 500);
            go.setIncludeFontPadding(false);
            go.setSingleLine(true);
            go.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFF8BB0E5), 0xFFFFFFFF));
            go.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            glp.leftMargin = Ui.dp(c, 10);
            row.addView(go, glp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyHistory(kw);
                }
            });
            row.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        editText.requestFocus();
                        return true;
                    }
                    return false;
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(c, 8);
            historyBox.addView(row, rlp);
        }
        historyScroll.setVisibility(View.VISIBLE);
        historyScroll.scrollTo(0, 0);
        if (focusedKeyword != null && historyBox.findFocus() == null) {
            for (int i = 1; i < historyBox.getChildCount(); i++) {
                View ch = historyBox.getChildAt(i);
                if (focusedKeyword.equals(ch.getTag())) {
                    ch.requestFocus();
                    break;
                }
            }
        }
    }

    private boolean focusHistoryFirst() {
        if (historyBox == null || historyBox.getChildCount() < 2) return false;
        // child 0 是标题行（含「清空」），历史条目从 child 1 开始
        View first = historyBox.getChildAt(1);
        if (first == null || first.getVisibility() != View.VISIBLE) return false;
        first.requestFocus();
        return true;
    }

    /** 点按 / OK 选择一条搜索历史：直接以它为关键词搜索。 */
    private void applyHistory(String kw) {
        if (kw == null || kw.trim().isEmpty() || editText == null) return;
        String t = kw.trim();
        suppressWatcher = true;
        editText.setText(t);
        editText.setSelection(editText.getText().length());
        suppressWatcher = false;
        activeKeyword = null;
        refreshChipSelection();
        runQuery(true);
        editText.requestFocus();
    }

    // ------------------------------------------------------------------ suggestions

    private void refreshSuggestions(String q) {
        List<String> next = new ArrayList<>();
        if (q != null && !q.trim().isEmpty()) {
            String kw = q.trim();
            // 1) 本地标题索引（浏览过 / 搜到过的片名，已持久化），立即可用
            for (String t : PinyinUtil.suggest(kw, VOD_SUGGEST_MAX)) {
                if (next.size() >= VOD_SUGGEST_MAX) break;
                if (!next.contains(t)) next.add(t);
            }
            // 2) 本次联网检索到的片名（按首字母匹配程度排序，最接近的排前面）
            List<String> cand = new ArrayList<>();
            List<Integer> scores = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                VodItem it = items.get(i).item;
                String nm = it == null ? null : it.name;
                if (nm == null || nm.trim().isEmpty() || next.contains(nm) || cand.contains(nm)) continue;
                int score = PinyinUtil.matchScore(nm, kw);
                if (score < 0) continue;
                cand.add(nm);
                scores.add(score);
            }
            for (int s = 0; s <= 3 && next.size() < VOD_SUGGEST_MAX; s++) {
                for (int i = 0; i < cand.size() && next.size() < VOD_SUGGEST_MAX; i++) {
                    if (scores.get(i) == s) next.add(cand.get(i));
                }
            }
        }
        if (next.equals(currentSuggestions)) return;
        currentSuggestions.clear();
        currentSuggestions.addAll(next);
        rebuildSuggestionRow();
    }

    private void rebuildSuggestionRow() {
        if (suggestRow == null) return;
        Context c = getContext();
        int focusedIdx = -1;
        View f = suggestRow.findFocus();
        if (f != null) {
            for (int i = 0; i < suggestRow.getChildCount(); i++) {
                if (suggestRow.getChildAt(i) == f) {
                    focusedIdx = i - 1;
                    break;
                }
            }
        }
        suggestRow.removeAllViews();
        if (currentSuggestions.isEmpty()) {
            suggestScroll.setVisibility(View.GONE);
            return;
        }
        suggestScroll.setVisibility(View.VISIBLE);
        TextView lead = Ui.tv(c, "猜你想搜", 12f, AppTheme.c(0xFF657B93), 500);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        llp.rightMargin = Ui.dp(c, 8);
        suggestRow.addView(lead, llp);
        for (int i = 0; i < currentSuggestions.size(); i++) {
            final String title = currentSuggestions.get(i);
            TextView chip = new TextView(c);
            chip.setText(title);
            Ui.textSize(chip, 13f);
            chip.setTypeface(Ui.font(c, 500));
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFCFE3FF), 0xFFFFFFFF));
            chip.setBackground(Ui.chipBg(c));
            chip.setPadding(Ui.dp(c, 13), Ui.dp(c, 7), Ui.dp(c, 13), Ui.dp(c, 7));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setFocusableInTouchMode(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(c, 8);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applySuggestion(title);
                }
            });
            chip.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        editText.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        focusFirstResult();
                        return true;
                    }
                    return false;
                }
            });
            suggestRow.addView(chip, lp);
        }
        if (focusedIdx >= 0 && focusedIdx + 1 < suggestRow.getChildCount()) {
            suggestRow.getChildAt(focusedIdx + 1).requestFocus();
        }
    }

    private boolean focusSuggestion(int idx) {
        if (suggestScroll == null || suggestScroll.getVisibility() != View.VISIBLE) return false;
        int child = idx + 1; // child 0 is the "猜你想搜" label
        if (child < 0 || child >= suggestRow.getChildCount()) return false;
        suggestRow.getChildAt(child).requestFocus();
        return true;
    }

    /** Picking a suggestion fills the box with the full title and searches vod with it. */
    private void applySuggestion(String title) {
        if (title == null || title.isEmpty()) return;
        suppressWatcher = true;
        editText.setText(title);
        editText.setSelection(editText.getText().length());
        suppressWatcher = false;
        activeKeyword = null;
        refreshChipSelection();
        runQuery(true);
    }

    private void focusQuickChip(int idx) {
        if (chipViews.isEmpty()) return;
        int i = Math.max(0, Math.min(idx, chipViews.size() - 1));
        chipViews.get(i).requestFocus();
    }

    private void focusFirstResult() {
        if (items.isEmpty()) return;
        resultsView.scrollToPosition(0);
        resultsView.post(new Runnable() {
            @Override
            public void run() {
                View v = layoutManager.findViewByPosition(0);
                if (v != null) v.requestFocus();
            }
        });
    }

    // ------------------------------------------------------------------ row builder

    private static class RowViews {
        final LinearLayout row;
        final TextView icon, name, desc, tag;

        RowViews(LinearLayout row, TextView icon, TextView name, TextView desc, TextView tag) {
            this.row = row;
            this.icon = icon;
            this.name = name;
            this.desc = desc;
            this.tag = tag;
        }
    }

    private static RowViews buildRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setFocusableInTouchMode(false);
        row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        row.setBackground(Ui.channelItemBg(c));
        row.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        row.setMinimumHeight(Ui.dp(c, 56));
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(c, 8);
        row.setLayoutParams(lp);

        TextView icon = new TextView(c);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.round(AppTheme.c(0xFF1E293B), 11, c));
        icon.setTextColor(AppTheme.c(0xFF9BB9DF));
        icon.setTypeface(Ui.font(c, 700));
        Ui.textSize(icon, 15f);
        icon.setIncludeFontPadding(false);
        icon.setSingleLine(true);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(c, 12);
        row.addView(col, clp);

        TextView name = Ui.tv(c, "", 15f, AppTheme.c(0xFFEEF3F9), 600);
        col.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView desc = Ui.tv(c, "", 12f, AppTheme.c(0xFF7F92AA), 400);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(c, 3);
        col.addView(desc, dlp);

        TextView tag = new TextView(c);
        tag.setTextColor(AppTheme.c(0xFF8BB0E5));
        tag.setTypeface(Ui.font(c, 500));
        Ui.textSize(tag, 11.5f);
        tag.setIncludeFontPadding(false);
        tag.setSingleLine(true);
        tag.setGravity(Gravity.CENTER);
        tag.setBackground(Ui.round(AppTheme.c(0xFF1E2A3A), 16, c));
        tag.setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(c, 10);
        row.addView(tag, tlp);
        return new RowViews(row, icon, name, desc, tag);
    }

    private void attachRowUpKey(View row) {
        row.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    // Only the first row jumps back up to the suggestions / search box; others move normally.
                    if (v.getParent() instanceof RecyclerView) {
                        RecyclerView rv = (RecyclerView) v.getParent();
                        RecyclerView.ViewHolder vh = rv.getChildViewHolder(v);
                        if (vh != null && vh.getBindingAdapterPosition() == 0) {
                            if (!focusSuggestion(0)) editText.requestFocus();
                            return true;
                        }
                    }
                }
                return false;
            }
        });
    }

    // ------------------------------------------------------------------ result adapter

    private class ResultAdapter extends RecyclerView.Adapter<ResultVH> {
        @NonNull
        @Override
        public ResultVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            RowViews r = buildRow(parent.getContext());
            attachRowUpKey(r.row);
            return new ResultVH(r);
        }

        @Override
        public void onBindViewHolder(@NonNull final ResultVH h, int position) {
            final VodHit hit = items.get(position);
            final VodItem it = hit.item;
            h.icon.setText(it.initial());
            Ui.textSize(h.icon, 15f);
            h.name.setText(it.name);
            StringBuilder sb = new StringBuilder();
            String meta = it.metaLine();
            if (!meta.isEmpty()) sb.append(meta);
            if (!it.remarks.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(it.remarks);
            }
            if (sb.length() == 0 && !it.actors.isEmpty()) sb.append(it.actors);
            h.desc.setText(sb.toString());
            h.tag.setText(hit.source.name);
            h.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int pos = h.getBindingAdapterPosition();
                    if (pos < 0) pos = position;
                    // 点开某条结果说明这次搜索有效（手机端边输入边出结果、无需按回车），把当前关键词记入搜索历史
                    String q = query;
                    if (q != null && !q.isEmpty() && (activeKeyword == null || !q.equals(activeKeyword))) {
                        SearchHistory.add(getContext(), q);
                    }
                    // 手机与电视一致：不销毁结果，只隐藏弹窗；从详情返回列表时恢复原搜索结果
                    hideForPick(pos);
                    if (vodCallback != null) vodCallback.onPicked(hit.source, it);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private static class ResultVH extends RecyclerView.ViewHolder {
        final TextView icon, name, desc, tag;

        ResultVH(RowViews r) {
            super(r.row);
            this.icon = r.icon;
            this.name = r.name;
            this.desc = r.desc;
            this.tag = r.tag;
        }
    }
}
