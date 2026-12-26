package com.livetv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 直播 tab: large now-playing preview card (real HLS playback), 4 programme-guide cards,
 * and a D-pad channel list on the right that previews channels as focus moves.
 */
@UnstableApi
public class LiveTabView extends LinearLayout {

    public interface Listener {
        void onChannelChanged(int index, Channel channel);
        void onOpenFullscreen(int index, Channel channel);
    }

    private static final int GUIDE_COUNT = 4;

    private final ChannelRepository repo;
    private final PlaybackPrefs prefs;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // preview card
    private FrameLayout previewCard;
    private PlayerView playerView;
    private LinearLayout placeholder;
    private TextView logoBig;
    private TextView placeholderTitle;
    private TextView placeholderSub;
    private ProgressBar progress;
    private TextView infoIcon;
    private TextView infoName;
    private TextView infoStatus;
    private TextView infoTime;
    private LinearLayout infoBar;
    private TextView fullscreenBtn;

    // guide
    private LinearLayout guideRow;
    private final LinearLayout[] guideCards = new LinearLayout[GUIDE_COUNT];
    private final TextView[] guideTimes = new TextView[GUIDE_COUNT];
    private final TextView[] guideTitles = new TextView[GUIDE_COUNT];
    private final TextView[] guideChannels = new TextView[GUIDE_COUNT];
    private final int[] guideTargets = new int[GUIDE_COUNT];

    // channel list
    private LinearLayout previewSection;
    private View sectionGap, hgap;
    private LinearLayout listPanel;
    private TextView listTitle;
    private LinearLayout filterBtn;
    private RecyclerView recycler;
    private LinearLayoutManager layoutManager;
    private ChannelAdapter adapter;
    private final List<Channel> filtered = new ArrayList<>();
    private final List<String> filterOptions = new ArrayList<>();
    private int filterIndex = 0;

    // state
    private PlayerController controller;
    private PlayerController.State state = PlayerController.State.IDLE;
    private int currentIndex = 0;
    private boolean shown = false;
    private int lineIdx = 0;
    private int lineCount = 0;
    private String detail = "";
    /** Host hook: DPAD_UP from 筛选 / preview / fullscreen hands focus to the top bar (状态栏). */
    private Runnable onExitUp;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshClockUi();
            if (shown) handler.postDelayed(this, 30_000L);
        }
    };

    private final PlayerController.Listener controllerListener = new PlayerController.Listener() {
        @Override
        public void onPlayerState(PlayerController.State st, Channel ch, int lineIndex, int lineTotal, String why) {
            Log.w("LiveTV", "ui state=" + st + " ch=" + (ch == null ? "null" : ch.id)
                    + " cur=" + (currentChannel() == null ? "null" : currentChannel().id)
                    + " line=" + (lineIndex + 1) + "/" + lineTotal + " shown=" + shown + " detail=" + why);
            if (ch == null || ch != currentChannel()) return; // stale callback from a previous channel
            state = st;
            lineIdx = lineIndex;
            lineCount = lineTotal;
            detail = why == null ? "" : why;
            if (st == PlayerController.State.LOADING) {
                showLoadingUi(ch, lineIndex, lineTotal, detail);
            } else if (st == PlayerController.State.PLAYING) {
                showPlayingUi(ch, lineIndex, lineTotal);
            } else if (st == PlayerController.State.ERROR) {
                showErrorUi(ch, detail);
            } else {
                showIdleUi(ch);
            }
        }
    };

    public LiveTabView(@NonNull Context c, ChannelRepository repo, PlaybackPrefs prefs, Listener listener, int initialIndex) {
        super(c);
        this.repo = repo;
        this.prefs = prefs;
        this.listener = listener;
        this.currentIndex = clampIndex(initialIndex);

        setOrientation(HORIZONTAL);
        setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 8));
        setClipChildren(false);
        setClipToPadding(false);

        filterOptions.add("全部");
        filterOptions.addAll(repo.categories());

        previewSection = new LinearLayout(c);
        previewSection.setOrientation(VERTICAL);
        LayoutParams plp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 2.2f);
        addView(previewSection, plp);

        buildPreviewCard(c, previewSection);

        // 底部「精彩节目」导视卡片已去除：左侧仅保留预览播放卡片
        sectionGap = new View(c);
        guideRow = null;

        hgap = new View(c);
        LayoutParams hglp = new LayoutParams(Ui.dp(c, 24), 1);
        addView(hgap, hglp);

        listPanel = new LinearLayout(c);
        listPanel.setOrientation(VERTICAL);
        listPanel.setBackground(Ui.roundStroke(Ui.PANEL, 24, AppTheme.c(0x0DFFFFFF), 1f, c));
        listPanel.setPadding(Ui.dp(c, 12), Ui.dp(c, 18), Ui.dp(c, 12), Ui.dp(c, 10));
        LayoutParams llp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        addView(listPanel, llp);
        buildChannelList(c, listPanel);

        applyFilter();
        refreshGuideTargets();
        refreshClockUi();
        updateStaticUi(currentChannel());
        applyResponsiveLayout();
    }

    /** Phones in portrait stack the preview above the channel list; landscape keeps the split. */
    public void onConfigChanged() {
        applyResponsiveLayout();
    }

    private void applyResponsiveLayout() {
        Context c = getContext();
        boolean compact = Ui.isCompact(c);
        boolean stacked = compact && Ui.isPortrait(c);
        if (stacked) {
            setOrientation(VERTICAL);
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 6));
            previewSection.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1.12f));
            sectionGap.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 10)));
            hgap.setLayoutParams(new LayoutParams(1, Ui.dp(c, 10)));
            listPanel.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
            listPanel.setPadding(Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 8));
            // 手机竖屏信息栏窄：隐藏节目时间段，只留频道名 / 状态 / 全屏按钮
            infoTime.setVisibility(GONE);
            infoBar.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
            infoBar.setMinimumHeight(Ui.dp(c, 60));
        } else if (compact) {
            setOrientation(HORIZONTAL);
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 6));
            previewSection.setLayoutParams(new LayoutParams(0, LayoutParams.MATCH_PARENT, 2f));
            sectionGap.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 12)));
            hgap.setLayoutParams(new LayoutParams(Ui.dp(c, 12), 1));
            listPanel.setLayoutParams(new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            listPanel.setPadding(Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 8));
            infoTime.setVisibility(GONE);
            infoBar.setPadding(Ui.dp(c, 14), Ui.dp(c, 9), Ui.dp(c, 14), Ui.dp(c, 9));
            infoBar.setMinimumHeight(Ui.dp(c, 62));
        } else {
            setOrientation(HORIZONTAL);
            setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 8));
            previewSection.setLayoutParams(new LayoutParams(0, LayoutParams.MATCH_PARENT, 2.2f));
            sectionGap.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 16)));
            hgap.setLayoutParams(new LayoutParams(Ui.dp(c, 24), 1));
            listPanel.setLayoutParams(new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            listPanel.setPadding(Ui.dp(c, 12), Ui.dp(c, 18), Ui.dp(c, 12), Ui.dp(c, 10));
            // 电视 / 大屏：信息栏较宽，节目时间段与全屏按钮并排显示
            infoTime.setVisibility(VISIBLE);
            infoBar.setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10));
            infoBar.setMinimumHeight(Ui.dp(c, 68));
        }
    }

    // ------------------------------------------------------------------ build UI

    private void buildPreviewCard(Context c, LinearLayout parent) {
        previewCard = new FrameLayout(c);
        previewCard.setFocusable(true);
        previewCard.setClickable(true);
        previewCard.setFocusableInTouchMode(false);
        previewCard.setBackground(Ui.cardBg(c));
        previewCard.setForeground(Ui.focusBorder(c));
        previewCard.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Ui.dpf(c, 24));
            }
        });
        previewCard.setClipToOutline(true);
        previewCard.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onPreviewClick();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        parent.addView(previewCard, lp);

        LinearLayout inner = new LinearLayout(c);
        inner.setOrientation(VERTICAL);
        previewCard.addView(inner, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- video region
        FrameLayout videoBox = new FrameLayout(c);
        videoBox.setBackgroundColor(0xFF000000);
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        inner.addView(videoBox, vblp);

        playerView = new PlayerView(c);
        playerView.setLayoutParams(new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        playerView.setFocusable(false);
        playerView.setClickable(false);
        videoBox.addView(playerView);

        placeholder = new LinearLayout(c);
        placeholder.setOrientation(VERTICAL);
        placeholder.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        placeholder.setPadding(Ui.dp(c, 24), Ui.dp(c, 12), Ui.dp(c, 24), Ui.dp(c, 12));
        videoBox.addView(placeholder, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        logoBig = new TextView(c);
        logoBig.setGravity(Gravity.CENTER);
        logoBig.setTextColor(AppTheme.c(0xFFB3C7E5));
        logoBig.setTypeface(Ui.font(c, 700));
        Ui.textSize(logoBig, 50f);
        logoBig.setIncludeFontPadding(false);
        logoBig.setSingleLine(true);
        logoBig.setShadowLayer(18f, 0f, 0f, AppTheme.c(0x553BA6FF));
        placeholder.addView(logoBig, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        placeholderTitle = new TextView(c);
        placeholderTitle.setGravity(Gravity.CENTER);
        placeholderTitle.setTextColor(AppTheme.c(0xFFCBD5E1));
        placeholderTitle.setTypeface(Ui.font(c, 500));
        Ui.textSize(placeholderTitle, 15.5f);
        placeholderTitle.setIncludeFontPadding(false);
        placeholderTitle.setSingleLine(true);
        placeholderTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        placeholderTitle.setBackground(Ui.round(AppTheme.c(0x80000000), 30, c));
        placeholderTitle.setPadding(Ui.dp(c, 18), Ui.dp(c, 7), Ui.dp(c, 18), Ui.dp(c, 7));
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ptlp.topMargin = Ui.dp(c, 12);
        placeholder.addView(placeholderTitle, ptlp);

        FrameLayout barWrap = new FrameLayout(c);
        LinearLayout.LayoutParams bwlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 4));
        bwlp.topMargin = Ui.dp(c, 16);
        bwlp.leftMargin = Ui.dp(c, 96);
        bwlp.rightMargin = Ui.dp(c, 96);
        placeholder.addView(barWrap, bwlp);

        progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(AppTheme.c(0x26FFFFFF)));
        barWrap.addView(progress, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 4), Gravity.CENTER));

        placeholderSub = new TextView(c);
        placeholderSub.setGravity(Gravity.CENTER);
        placeholderSub.setTextColor(AppTheme.c(0xFF8B9EB5));
        placeholderSub.setTypeface(Ui.font(c, 400));
        Ui.textSize(placeholderSub, 12.5f);
        placeholderSub.setIncludeFontPadding(false);
        placeholderSub.setSingleLine(true);
        placeholderSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams pslp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        pslp.topMargin = Ui.dp(c, 12);
        placeholder.addView(placeholderSub, pslp);

        // 不在视频画面上叠加任何角标 / 文字：频道自带的台标、字幕完整露出，直播状态写在下方信息栏。
        // --- info bar
        infoBar = new LinearLayout(c);
        infoBar.setOrientation(HORIZONTAL);
        infoBar.setGravity(Gravity.CENTER_VERTICAL);
        infoBar.setBackgroundColor(Ui.PANEL);
        infoBar.setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10));
        infoBar.setMinimumHeight(Ui.dp(c, 68));
        inner.addView(infoBar, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        infoIcon = new TextView(c);
        infoIcon.setGravity(Gravity.CENTER);
        infoIcon.setBackground(Ui.round(AppTheme.c(0xFF1E293B), 12, c));
        infoIcon.setTextColor(AppTheme.c(0xFF8BB0E0));
        infoIcon.setTypeface(Ui.font(c, 700));
        Ui.textSize(infoIcon, 16f);
        infoIcon.setIncludeFontPadding(false);
        infoIcon.setSingleLine(true);
        infoBar.addView(infoIcon, new LinearLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)));

        LinearLayout textCol = new LinearLayout(c);
        textCol.setOrientation(VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tclp.leftMargin = Ui.dp(c, 13);
        infoBar.addView(textCol, tclp);

        infoName = Ui.tv(c, "", 15.5f, AppTheme.ink(), 600);
        textCol.addView(infoName, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        infoStatus = Ui.tv(c, "", 12.5f, AppTheme.c(0xFF8B9EB5), 400);
        LinearLayout.LayoutParams islp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        islp.topMargin = Ui.dp(c, 4);
        textCol.addView(infoStatus, islp);

        infoTime = new TextView(c);
        infoTime.setTextColor(AppTheme.c(0xFFB0C1D6));
        infoTime.setTypeface(Ui.font(c, 500));
        Ui.textSize(infoTime, 13f);
        infoTime.setIncludeFontPadding(false);
        infoTime.setSingleLine(true);
        infoTime.setGravity(Gravity.CENTER);
        infoTime.setBackground(Ui.round(AppTheme.c(0xFF1E2530), 20, c));
        infoTime.setPadding(Ui.dp(c, 15), Ui.dp(c, 7), Ui.dp(c, 15), Ui.dp(c, 7));
        LinearLayout.LayoutParams itlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        itlp.leftMargin = Ui.dp(c, 10);
        infoBar.addView(infoTime, itlp);

        // 全屏按钮：信息栏右侧的可见按钮，D-pad 可聚焦，触摸可直接点按；只有点它 / 点预览画面才进全屏。
        fullscreenBtn = new TextView(c);
        fullscreenBtn.setText("全屏");
        fullscreenBtn.setGravity(Gravity.CENTER);
        Ui.textSize(fullscreenBtn, 13f);
        fullscreenBtn.setTypeface(Ui.font(c, 600));
        fullscreenBtn.setIncludeFontPadding(false);
        fullscreenBtn.setSingleLine(true);
        fullscreenBtn.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFFE8EDF5), 0xFFFFFFFF));
        fullscreenBtn.setBackground(Ui.chipBg(c));
        fullscreenBtn.setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10));
        fullscreenBtn.setMinHeight(Ui.dp(c, 44));
        fullscreenBtn.setMinWidth(Ui.dp(c, 72));
        fullscreenBtn.setFocusable(true);
        fullscreenBtn.setClickable(true);
        fullscreenBtn.setFocusableInTouchMode(false);
        fullscreenBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                openFullscreenFromCard();
            }
        });
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        fblp.leftMargin = Ui.dp(c, 10);
        infoBar.addView(fullscreenBtn, fblp);
    }

    /** Opens the fullscreen player for the channel currently playing in the left preview. */
    private void openFullscreenFromCard() {
        Channel ch = currentChannel();
        if (ch != null) listener.onOpenFullscreen(currentIndex, ch);
    }

    private void buildGuideRow(Context c, LinearLayout parent) {
        guideRow = new LinearLayout(c);
        guideRow.setOrientation(HORIZONTAL);
        guideRow.setClipChildren(false);
        guideRow.setClipToPadding(false);
        parent.addView(guideRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 92)));

        for (int i = 0; i < GUIDE_COUNT; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setFocusableInTouchMode(false);
            card.setBackground(Ui.smallCardBg(c));
            card.setPadding(Ui.dp(c, 13), Ui.dp(c, 11), Ui.dp(c, 13), Ui.dp(c, 10));
            card.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i < GUIDE_COUNT - 1) clp.rightMargin = Ui.dp(c, 12);
            guideRow.addView(card, clp);

            TextView time = Ui.tv(c, "00:00", 11f, AppTheme.c(0xFF92A5BC), 500);
            time.setLetterSpacing(0.03f);
            card.addView(time, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView title = Ui.tv(c, "精彩节目", 14.5f, AppTheme.c(0xFFE3EAF2), 600);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Ui.dp(c, 7);
            card.addView(title, tlp);

            TextView chn = Ui.tv(c, "频道", 12f, AppTheme.c(0xFF657B93), 400);
            LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            chlp.topMargin = Ui.dp(c, 4);
            card.addView(chn, chlp);

            card.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    onGuideClick(idx);
                }
            });

            guideCards[i] = card;
            guideTimes[i] = time;
            guideTitles[i] = title;
            guideChannels[i] = chn;
        }
    }

    private void buildChannelList(Context c, LinearLayout panel) {
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 6), 0);
        panel.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        listTitle = Ui.tv(c, "所有频道", 16f, AppTheme.c(0xFFD6E0EB), 600);
        listTitle.setLetterSpacing(0.01f);
        header.addView(listTitle, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        filterBtn = new LinearLayout(c);
        filterBtn.setOrientation(HORIZONTAL);
        filterBtn.setGravity(Gravity.CENTER_VERTICAL);
        filterBtn.setFocusable(true);
        filterBtn.setClickable(true);
        filterBtn.setFocusableInTouchMode(false);
        filterBtn.setBackground(Ui.chipBg(c));
        filterBtn.setPadding(Ui.dp(c, 12), Ui.dp(c, 7), Ui.dp(c, 10), Ui.dp(c, 7));
        filterBtn.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        TextView filterLabel = Ui.tv(c, "筛选", 12.5f, AppTheme.c(0xFF8A9BB0), 500);
        filterLabel.setTextColor(Ui.interactiveTextColor(AppTheme.c(0xFF8A9BB0), 0xFFFFFFFF));
        filterBtn.addView(filterLabel);
        IconView filterIcon = new IconView(c, IconView.FILTER);
        LinearLayout.LayoutParams filp = new LinearLayout.LayoutParams(Ui.dp(c, 14), Ui.dp(c, 14));
        filp.leftMargin = Ui.dp(c, 6);
        filterBtn.addView(filterIcon, filp);
        filterBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                filterIndex = (filterIndex + 1) % filterOptions.size();
                applyFilter();
                int pos = adapter.getSelectedPos();
                recycler.scrollToPosition(pos >= 0 ? pos : 0);
            }
        });
        header.addView(filterBtn, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        recycler = new RecyclerView(c);
        recycler.setLayoutManager(new LinearLayoutManager(c));
        layoutManager = (LinearLayoutManager) recycler.getLayoutManager();
        recycler.setHasFixedSize(false);
        recycler.setItemAnimator(null);
        recycler.setOverScrollMode(View.OVER_SCROLL_NEVER);
        recycler.setClipToPadding(false);
        recycler.setPadding(0, 0, 0, Ui.dp(c, 4));
        adapter = new ChannelAdapter(c, new ChannelAdapter.Listener() {
            @Override
            public void onChannelFocused(int position, Channel channel) {
                // 上下键只是在列表里移动焦点 / 选中，不自动切换左侧预览；按 OK 才播放到左侧预览
            }

            @Override
            public void onChannelClicked(int position, Channel channel) {
                onListChannelClicked(channel);
            }
        });
        recycler.setAdapter(adapter);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        rlp.topMargin = Ui.dp(c, 12);
        panel.addView(recycler, rlp);
    }

    // ------------------------------------------------------------------ data helpers

    private int clampIndex(int idx) {
        if (repo.size() == 0) return -1;
        if (idx < 0) return 0;
        if (idx >= repo.size()) return repo.size() - 1;
        return idx;
    }

    private Channel currentChannel() {
        if (currentIndex < 0 || currentIndex >= repo.size()) return null;
        return repo.get(currentIndex);
    }

    private int indexOfFiltered(String id) {
        for (int i = 0; i < filtered.size(); i++) {
            if (filtered.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private String filterLabelFor(int idx) {
        if (idx <= 0) return "所有频道";
        String cat = filterOptions.get(idx);
        if ("影视".equals(cat)) return "影视剧场";
        if ("纪录".equals(cat)) return "纪录频道";
        return cat + "频道";
    }

    private void applyFilter() {
        filtered.clear();
        String want = filterIndex <= 0 ? null : filterOptions.get(filterIndex);
        for (Channel ch : repo.all()) {
            if (want == null || want.equals(ch.category)) filtered.add(ch);
        }
        Channel cur = currentChannel();
        int sel = cur == null ? -1 : indexOfFiltered(cur.id);
        adapter.setItems(new ArrayList<>(filtered), sel);
        listTitle.setText(filterLabelFor(filterIndex) + " · " + filtered.size());
    }

    private void refreshGuideTargets() {
        if (guideRow == null) return;
        List<Channel> feat = repo.featured();
        if (feat == null || feat.isEmpty()) return;
        for (int i = 0; i < GUIDE_COUNT; i++) {
            Channel ch = feat.get(i % feat.size());
            guideTargets[i] = repo.indexOfId(ch.id);
        }
        refreshGuideTexts();
    }

    private void refreshGuideTexts() {
        if (guideRow == null) return;
        long now = System.currentTimeMillis();
        long slot = ProgramGuide.nextSlot(now);
        for (int i = 0; i < GUIDE_COUNT; i++) {
            int abs = guideTargets[i];
            if (abs < 0 || abs >= repo.size()) continue;
            Channel ch = repo.get(abs);
            long s = slot + i * ProgramGuide.SLOT_MS;
            guideTimes[i].setText(Ui.hhmm(s));
            guideTitles[i].setText(ProgramGuide.titleFor(ch, s));
            guideChannels[i].setText(ch.name);
        }
    }

    private void refreshClockUi() {
        infoTime.setText(ProgramGuide.blockLabel(System.currentTimeMillis()));
        refreshGuideTexts();
    }

    // ------------------------------------------------------------------ state rendering

    private void updateStaticUi(Channel ch) {
        if (ch == null) {
            infoName.setText("暂无频道");
            infoStatus.setText("直播源为空 · 请到设置中刷新直播源");
            infoIcon.setText("TV");
            logoBig.setText("TV");
            placeholderTitle.setText("暂无可用频道");
            placeholderSub.setText("请到 设置 → 刷新直播源");
            progress.setVisibility(GONE);
            return;
        }
        int len = ch.logo == null ? 0 : ch.logo.length();
        Ui.textSize(infoIcon, len >= 4 ? 10.5f : (len == 3 ? 12.5f : 16f));
        infoIcon.setText(ch.logo);
        infoName.setText(ch.name);
        Ui.textSize(logoBig, len >= 4 ? 38f : (len == 3 ? 46f : 52f));
        logoBig.setText(ch.logo);
        placeholderTitle.setText(ch.name);
        placeholderSub.setText(ch.desc);
        if (shown && controller != null) {
            if (state == PlayerController.State.PLAYING) showPlayingUi(ch, lineIdx, lineCount);
            else if (state == PlayerController.State.ERROR) showErrorUi(ch, detail);
            else showLoadingUi(ch, lineIdx, lineCount, detail);
        } else {
            showIdleUi(ch);
        }
    }

    private void showIdleUi(Channel ch) {
        placeholder.setVisibility(VISIBLE);
        progress.setVisibility(GONE);
        placeholderTitle.setText(ch.name);
        placeholderSub.setText(ch.desc + " · 即将开始播放");
        infoStatus.setText("准备播放 · " + ch.desc);
        infoTime.setText(ProgramGuide.blockLabel(System.currentTimeMillis()));
    }

    private void showLoadingUi(Channel ch, int line, int total, String why) {
        int len = ch.logo == null ? 0 : ch.logo.length();
        Ui.textSize(infoIcon, len >= 4 ? 10.5f : (len == 3 ? 12.5f : 16f));
        infoIcon.setText(ch.logo);
        infoName.setText(ch.name);
        Ui.textSize(logoBig, len >= 4 ? 38f : (len == 3 ? 46f : 52f));
        logoBig.setText(ch.logo);
        placeholder.setVisibility(VISIBLE);
        progress.setVisibility(VISIBLE);
        placeholderTitle.setText(ch.name);
        String s = (why == null || why.isEmpty()) ? "正在连接直播线路…" : why;
        placeholderSub.setText(s);
        int cur = Math.max(0, Math.min(total, line + 1));
        String lineTxt = total > 0 ? "线路 " + cur + "/" + total : "";
        infoStatus.setText("正在连接 · " + ch.desc + (lineTxt.isEmpty() ? "" : " · " + lineTxt));
    }

    private void showPlayingUi(Channel ch, int line, int total) {
        placeholder.setVisibility(GONE);
        // 直播状态只写在下方信息栏，不在画面上叠任何文字，避免遮挡频道台标 / 字幕。
        infoIcon.setText(ch.logo);
        infoName.setText(ch.name);
        infoStatus.setText("正在直播 · " + ch.desc + " · 线路 " + (line + 1) + "/" + Math.max(total, 1));
    }

    private void showErrorUi(Channel ch, String why) {
        placeholder.setVisibility(VISIBLE);
        progress.setVisibility(GONE);
        logoBig.setText(ch.logo);
        placeholderTitle.setText("线路暂时不可用");
        String tail = "按 OK 重试" + (ch.urls.size() > 1 ? " · 自动尝试了 " + ch.urls.size() + " 条线路" : "");
        placeholderSub.setText(tail);
        infoStatus.setText("线路不可用 · 按 OK 重试");
    }

    // ------------------------------------------------------------------ playback control

    /** Called by MainActivity when the live tab becomes visible and the activity is resumed. */
    public void onShown() {
        shown = true;
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        Channel ch = currentChannel();
        if (ch == null) {
            updateStaticUi(null);
            return;
        }
        if (controller == null) {
            controller = new PlayerController(getContext(), playerView, controllerListener);
        }
        state = PlayerController.State.IDLE;
        controller.play(ch);
    }

    /** Called when leaving the live tab or when the activity pauses (releases the preview player). */
    public void onHidden() {
        shown = false;
        handler.removeCallbacks(ticker);
        if (controller != null) {
            controller.release();
            controller = null;
        }
        state = PlayerController.State.IDLE;
    }

    public boolean isShown() {
        return shown;
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    /** 在频道列表里按 OK：把选中的频道播放到左侧预览，不自动进入全屏。 */
    private void onListChannelClicked(Channel ch) {
        int abs = repo.indexOfId(ch.id);
        if (abs < 0) return;
        if (abs != currentIndex || controller == null || controller.getState() == PlayerController.State.ERROR) {
            switchChannel(abs);
        }
    }

    private void onGuideClick(int i) {
        int abs = guideTargets[i];
        if (abs < 0 || abs >= repo.size()) return;
        switchChannel(abs);
        int pos = indexOfFiltered(repo.get(abs).id);
        if (pos >= 0) recycler.scrollToPosition(pos);
    }

    private void onPreviewClick() {
        Channel ch = currentChannel();
        if (ch == null) return;
        if (controller != null && controller.getState() == PlayerController.State.ERROR) {
            controller.retry();
            return;
        }
        if (controller == null || controller.getState() == PlayerController.State.IDLE) {
            if (shown && controller != null) controller.play(ch);
            return;
        }
        listener.onOpenFullscreen(currentIndex, ch);
    }

    /** Plays the given absolute channel index in the preview and marks it active. */
    private void switchChannel(int abs) {
        if (abs < 0 || abs >= repo.size()) return;
        currentIndex = abs;
        Channel ch = repo.get(abs);
        prefs.setLastChannelId(ch.id);
        listener.onChannelChanged(abs, ch);
        int pos = indexOfFiltered(ch.id);
        if (pos >= 0) {
            adapter.setSelectedPos(pos);
        }
        state = PlayerController.State.LOADING;
        lineIdx = 0;
        lineCount = ch.urls.size();
        detail = "";
        if (controller != null) {
            controller.play(ch); // synchronously reports LOADING → showLoadingUi via listener
            if (controller.getState() != PlayerController.State.LOADING) {
                showLoadingUi(ch, 0, ch.urls.size(), "正在连接线路 1/" + ch.urls.size() + "…");
            }
        } else {
            updateStaticUi(ch);
        }
    }

    /**
     * Called by MainActivity when the channel is switched from another screen (电影 / 频道 / 全屏播放器).
     * Does not start playback while hidden; onShown() will.
     */
    public void setChannelFromOutside(int abs) {
        int idx = clampIndex(abs);
        if (idx < 0) return;
        boolean changed = idx != currentIndex;
        currentIndex = idx;
        Channel ch = repo.get(idx);
        prefs.setLastChannelId(ch.id);
        int pos = indexOfFiltered(ch.id);
        if (pos < 0 && filterIndex != 0) {
            filterIndex = 0;
            applyFilter();
            pos = indexOfFiltered(ch.id);
        }
        if (pos >= 0) {
            adapter.setSelectedPos(pos);
            recycler.scrollToPosition(pos);
        }
        if (controller != null && shown) {
            if (changed || controller.getState() == PlayerController.State.IDLE) {
                controller.play(ch);
                state = PlayerController.State.LOADING;
            } else {
                updateStaticUi(ch);
            }
        } else {
            updateStaticUi(ch);
        }
    }

    /** Applies changed playback settings: aspect applies immediately, decoder/buffer require a new player. */
    public void onSettingsChanged(boolean rebuildPlayer) {
        if (rebuildPlayer) {
            if (shown && controller != null && currentChannel() != null) {
                controller.release();
                controller = null;
                controller = new PlayerController(getContext(), playerView, controllerListener);
                state = PlayerController.State.IDLE;
                controller.play(currentChannel());
            }
        } else if (controller != null) {
            controller.setAspectMode(prefs.resizeMode());
        }
    }

    /** Called after the catalog was reloaded from assets. */
    public void onCatalogReloaded(int newIndex) {
        filterOptions.clear();
        filterOptions.add("全部");
        filterOptions.addAll(repo.categories());
        if (filterIndex >= filterOptions.size()) filterIndex = 0;
        currentIndex = clampIndex(newIndex);
        applyFilter();
        refreshGuideTargets();
        refreshClockUi();
        Channel ch = currentChannel();
        updateStaticUi(ch);
        if (shown && controller != null && ch != null) {
            controller.play(ch);
        }
    }

    /** 直播栏目刷新（再次点击已选中的「直播」标签）：重新读取内置直播源并刷新频道列表 / 预览。 */
    public void refreshCatalog() {
        repo.reload();
        onCatalogReloaded(currentIndex);
        Ui.toast(getContext(), "直播源已刷新 · " + repo.size() + " 个频道 / " + repo.totalLines() + " 条线路");
    }

    // ------------------------------------------------------------------ focus helpers

    private View listFocusTarget() {
        if (filtered.isEmpty()) {
            previewCard.requestFocus();
            return recycler;
        }
        int pos = adapter.getSelectedPos();
        if (pos < 0) pos = 0;
        if (pos >= filtered.size()) pos = filtered.size() - 1;
        focusListPosition(pos);
        return recycler;
    }

    /** 聚焦频道列表第一个节目（筛选按钮按下键 / 回到列表顶部）。 */
    private void focusFirstChannel() {
        if (filtered.isEmpty()) {
            previewCard.requestFocus();
            return;
        }
        recycler.scrollToPosition(0);
        focusListPosition(0);
    }

    private void focusListPosition(final int pos) {
        if (pos < 0 || pos >= filtered.size()) {
            previewCard.requestFocus();
            return;
        }
        View v = layoutManager.findViewByPosition(pos);
        if (v != null) {
            v.requestFocus();
        } else {
            recycler.scrollToPosition(pos);
            recycler.post(new Runnable() {
                @Override
                public void run() {
                    View vv = layoutManager.findViewByPosition(pos);
                    if (vv != null) {
                        vv.requestFocus();
                    } else {
                        recycler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                View v3 = layoutManager.findViewByPosition(pos);
                                if (v3 != null) v3.requestFocus();
                                else previewCard.requestFocus();
                            }
                        }, 80);
                    }
                }
            });
        }
    }

    /** Focus the now-playing preview card (opened from 电影 / 频道 / 搜索 picks). */
    public void focusPreview() {
        previewCard.requestFocus();
    }

    /** Host (云视TV home) uses this to receive DPAD_UP from 筛选 / preview and focus the top bar (状态栏). */
    public void setOnExitUp(Runnable r) {
        onExitUp = r;
    }

    public void focusDefault() {
        if (filtered.isEmpty()) {
            previewCard.requestFocus();
            return;
        }
        int pos = adapter.getSelectedPos();
        if (pos < 0) pos = 0;
        if (pos >= filtered.size()) pos = filtered.size() - 1;
        focusListPosition(pos);
    }

    public void focusFilter() {
        if (filterBtn != null) filterBtn.requestFocus();
    }

    private boolean isDescendant(View parent, View child) {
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
            View f = getRootView().findFocus();
            int code = event.getKeyCode();
            // 频道列表：↑↓ 逐行移动选中，OK 才播放到左侧预览（不自动切预览、不自动进全屏）
            if (isDescendant(recycler, f)) {
                int pos = recycler.getChildAdapterPosition(f);
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    if (pos <= 0) {
                        // 走到第一个频道后再往上：聚焦右侧面板的「筛选」按钮
                        if (filterBtn != null) filterBtn.requestFocus();
                        else if (onExitUp != null) onExitUp.run();
                    } else {
                        focusListPosition(pos - 1);
                    }
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (pos < 0) listFocusTarget();
                    else if (pos < filtered.size() - 1) focusListPosition(pos + 1);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    previewCard.requestFocus();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            }
            // 筛选按钮：↑ 到顶部状态栏，↓ 回频道列表，← 回预览画面
            if (f == filterBtn) {
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    if (onExitUp != null) onExitUp.run();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    // 从筛选按钮按下键固定落到第一个节目（频道列表首行），而不是当前正在播放的那一行
                    focusFirstChannel();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    previewCard.requestFocus();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            }
            // 全屏按钮（信息栏右侧）：↑ / ← 回预览画面，→ / ↓ 去频道列表
            if (f == fullscreenBtn) {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    previewCard.requestFocus();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    listFocusTarget();
                    return true;
                }
            }
            // 预览画面：↑ 到筛选按钮（再 ↑ 到顶部状态栏），↓ 到全屏按钮，→ 去频道列表
            if (f == previewCard) {
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    if (filterBtn != null) filterBtn.requestFocus();
                    else if (onExitUp != null) onExitUp.run();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (fullscreenBtn != null && fullscreenBtn.getVisibility() == VISIBLE) {
                        fullscreenBtn.requestFocus();
                        return true;
                    }
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    listFocusTarget();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
