package com.livetv.app;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

/** 设置 tab: working playback options, source refresh, restore defaults and about. */
public class SettingsTabView extends ScrollView {

    public interface Listener {
        /** rebuildPlayer=false → aspect only; true → decoder/buffer/reset changed and preview should restart. */
        void onSettingsChanged(boolean rebuildPlayer);

        /** Catalog was reloaded from assets. */
        void onCatalogReloaded();

        /** 影视 source catalog was refreshed from GitHub configs. */
        void onVodReloaded();

        /** 应用主题（全局深浅色）改变：需重建界面以套用新配色。 */
        void onThemeChanged();

        /** DPAD_DOWN on the last row: leave the ScrollView and focus the bottom nav bar. */
        void onExitToNav();
    }

    private final ChannelRepository repo;
    private final VodRepository vodRepo;
    private final PlaybackPrefs prefs;
    private final Listener listener;

    private SettingRow aspectRow;
    private SettingRow decoderRow;
    private SettingRow bufferRow;
    private SettingRow failoverRow;
    private SettingRow themeRow;
    private SettingRow refreshRow;
    private SettingRow resetRow;
    private SettingRow aboutRow;
    private SettingRow infoRow;
    private SettingRow vodInfoRow;
    private SettingRow vodRefreshRow;
    private SettingRow updateRow;
    private SettingRow firstRow;
    private AppUpdater updater;
    private final AppUpdater.Listener updateListener = new AppUpdater.Listener() {
        @Override
        public void onUpdateState(int state, String message) {
            refreshUpdateRow();
        }
    };
    private LinearLayout rootView;
    private TextView subView;
    private final java.util.List<TextView> valueViews = new java.util.ArrayList<>();
    private final java.util.List<SettingRow> rowViews = new java.util.ArrayList<>();

    public SettingsTabView(@NonNull Context c, ChannelRepository repo, VodRepository vodRepo, Listener listener) {
        super(c);
        this.repo = repo;
        this.vodRepo = vodRepo;
        this.prefs = new PlaybackPrefs(c);
        this.listener = listener;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        setFocusable(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setClipChildren(true);
        setClipToPadding(true);

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 22));
        addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        rootView = root;

        TextView head = Ui.tv(c, "设置", 22f, AppTheme.ink(), 700);
        root.addView(head, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        TextView sub = Ui.tv(c, "播放、解码与直播 / 影视源管理 · 方向键左右可直接切换选项", 13f, AppTheme.c(0xFF8B9EB5), 400);
        subView = sub;
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(c, 6);
        root.addView(sub, slp);
        updater = AppUpdater.get(c);
        updater.setListener(updateListener);

        // ---------------- 播放设置
        LinearLayout playCard = addSection(root, "播放设置");
        aspectRow = addRow(playCard, IconView.ASPECT, "画面比例", "调整直播画面的显示比例与缩放方式 · 按 OK 选择");
        decoderRow = addRow(playCard, IconView.DECODER, "解码方式", "自动优先硬解；兼容模式优先软解 · 按 OK 选择");
        bufferRow = addRow(playCard, IconView.BUFFER, "缓冲策略", "快速起播 / 标准 / 流畅优先（抗卡顿）· 按 OK 选择");
        failoverRow = addRow(playCard, IconView.FALLBACK, "自动切换备用线路", "播放失败时自动尝试下一条已验证线路 · 按 OK 选择");
        themeRow = addRow(playCard, IconView.THEME, "应用主题", "跟随系统、深色或浅色 · 全局生效（首页、影视、直播、设置、弹窗与播放器）· 按 OK 选择");
        firstRow = aspectRow;

        // 点击 / OK 弹出选项框选择；← → 仍保留快速切换
        aspectRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showAspectPicker();
            }
        });
        aspectRow.setOnLeft(new Runnable() {
            @Override
            public void run() {
                cycleAspect(-1);
            }
        });
        aspectRow.setOnRight(new Runnable() {
            @Override
            public void run() {
                cycleAspect(1);
            }
        });

        decoderRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showDecoderPicker();
            }
        });
        decoderRow.setOnLeft(new Runnable() {
            @Override
            public void run() {
                cycleDecoder();
            }
        });
        decoderRow.setOnRight(new Runnable() {
            @Override
            public void run() {
                cycleDecoder();
            }
        });

        bufferRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showBufferPicker();
            }
        });
        bufferRow.setOnLeft(new Runnable() {
            @Override
            public void run() {
                cycleBuffer(-1);
            }
        });
        bufferRow.setOnRight(new Runnable() {
            @Override
            public void run() {
                cycleBuffer(1);
            }
        });

        failoverRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showFailoverPicker();
            }
        });
        failoverRow.setOnLeft(new Runnable() {
            @Override
            public void run() {
                toggleFailover();
            }
        });
        failoverRow.setOnRight(new Runnable() {
            @Override
            public void run() {
                toggleFailover();
            }
        });

        themeRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showThemePicker();
            }
        });
        themeRow.setOnLeft(new Runnable() {
            @Override
            public void run() {
                cycleTheme(-1);
            }
        });
        themeRow.setOnRight(new Runnable() {
            @Override
            public void run() {
                cycleTheme(1);
            }
        });

        // ---------------- 直播源
        LinearLayout sourceCard = addSection(root, "直播源");
        infoRow = addInfoRow(sourceCard, IconView.INFO, "当前直播源", "内置验证源 · 版本 1.0.0");
        refreshRow = addRow(sourceCard, IconView.REFRESH, "刷新直播源", "重新载入内置频道与已验证线路");
        refreshRow.setValue("重新载入", false);
        refreshRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                doRefreshSource();
            }
        });

        // ---------------- 影视点播
        LinearLayout vodCard = addSection(root, "影视点播");
        vodInfoRow = addInfoRow(vodCard, IconView.FILM, "影视采集源", "MacCMS JSON 采集源，可用于电影 / 剧集点播");
        vodRefreshRow = addRow(vodCard, IconView.REFRESH, "刷新影视配置", "从 GitHub 影视配置同步可用采集源（需联网）");
        vodRefreshRow.setValue("刷新", false);
        vodRefreshRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                doRefreshVod();
            }
        });

        // ---------------- 软件更新（GitHub Releases，发布仓库固定为 Lin-1307/LiveTV）
        LinearLayout updateCard = addSection(root, "软件更新");
        updateRow = addRow(updateCard, IconView.REFRESH, "检查更新",
                "从 GitHub 发布仓库 " + AppUpdater.REPO + " 的 Releases 检查新版本并下载 APK 安装（当前 v" + appVersion() + "）");
        updateRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                onUpdateRowClick();
            }
        });

        // ---------------- 其他
        LinearLayout otherCard = addSection(root, "其他");
        resetRow = addRow(otherCard, IconView.RESET, "恢复默认设置", "还原画面、解码、缓冲、线路切换与应用主题设置");
        resetRow.setValue("还原", false);
        resetRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                prefs.resetDefaults();
                refreshRows();
                Ui.toast(getContext(), "已恢复默认设置");
                listener.onSettingsChanged(true);
            }
        });

        aboutRow = addRow(otherCard, IconView.LIST, "关于云视界", "版本 " + appVersion() + " · 直播与影视点播");
        aboutRow.setValue("查看", false);
        aboutRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showAbout();
            }
        });

        refreshRows();
        applyResponsiveLayout();
    }

    /** Compact paddings + capped value pills on phone widths (also after rotation). */
    public void onConfigChanged() {
        applyResponsiveLayout();
    }

    private void applyResponsiveLayout() {
        Context c = getContext();
        boolean compact = Ui.isCompact(c);
        int side = Ui.dp(c, compact ? 12 : 28);
        if (rootView != null) {
            rootView.setPadding(side, Ui.dp(c, compact ? 10 : 18), side, Ui.dp(c, compact ? 14 : 22));
        }
        if (subView != null) {
            subView.setText(compact ? "点击条目打开选项 · 直播 / 影视源管理" : "播放、解码与直播 / 影视源管理 · OK 打开选项，方向键左右快速切换");
            subView.setTextSize(compact ? 12f : 13f);
        }
        int maxW = compact ? Ui.dp(c, 132) : Integer.MAX_VALUE;
        for (int i = 0; i < valueViews.size(); i++) {
            TextView v = valueViews.get(i);
            v.setMaxWidth(maxW);
            v.setEllipsize(maxW == Integer.MAX_VALUE ? null : android.text.TextUtils.TruncateAt.END);
        }
        for (int i = 0; i < rowViews.size(); i++) {
            SettingRow r = rowViews.get(i);
            r.setPadding(Ui.dp(c, compact ? 8 : 14), Ui.dp(c, compact ? 8 : 11),
                    Ui.dp(c, compact ? 8 : 14), Ui.dp(c, compact ? 8 : 11));
            r.setMinimumHeight(Ui.dp(c, compact ? 58 : 66));
        }
    }

    /**
     * ScrollView normally swallows DPAD_DOWN to scroll itself, so the last row can never reach
     * the bottom navigation. Hand the key over to MainActivity once the last row is focused.
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && isLastRowFocused()) {
            listener.onExitToNav();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** UP from the first row returns to the 设置 pill; the host focuses the selected nav pill. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                && firstRow != null && firstRow.hasFocus()) {
            listener.onExitToNav();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** True while the very last row (关于) owns focus; MainActivity also checks this as a fallback. */
    public boolean isLastRowFocused() {
        return aboutRow != null && aboutRow.hasFocus();
    }

    private LinearLayout addSection(LinearLayout root, String title) {
        Context c = getContext();
        TextView t = Ui.tv(c, title, 13f, AppTheme.c(0xFF8BB0E5), 600);
        t.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(c, 6);
        tlp.topMargin = Ui.dp(c, 18);
        tlp.bottomMargin = Ui.dp(c, 8);
        root.addView(t, tlp);

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(AppTheme.c(0xFF12151C), 20, AppTheme.c(0x0DFFFFFF), 1f, c));
        card.setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
        root.addView(card, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return card;
    }

    private void addDivider(LinearLayout card) {
        Context c = getContext();
        View d = new View(c);
        d.setBackgroundColor(AppTheme.c(0x12FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1)));
        lp.leftMargin = Ui.dp(c, 58);
        lp.rightMargin = Ui.dp(c, 14);
        card.addView(d, lp);
    }

    private SettingRow addRow(LinearLayout card, int icon, String title, String sub) {
        Context c = getContext();
        if (card.getChildCount() > 0) addDivider(card);
        SettingRow row = new SettingRow(c, icon, title, sub, true);
        card.addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return row;
    }

    private SettingRow addInfoRow(LinearLayout card, int icon, String title, String sub) {
        Context c = getContext();
        if (card.getChildCount() > 0) addDivider(card);
        SettingRow row = new SettingRow(c, icon, title, sub, false);
        card.addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return row;
    }

    // ------------------------------------------------------------------ actions

    /** 点击「画面比例」弹出应用风格单选题：OK 选择，← → 仍可快速切换。 */
    private void showAspectPicker() {
        final String[] labels = PlaybackPrefs.ASPECT_LABELS;
        AppDialog.singleChoice(getContext(), "画面比例", labels, prefs.getAspect(), new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= labels.length || which == prefs.getAspect()) return;
                prefs.setAspect(which);
                refreshRows();
                listener.onSettingsChanged(false);
            }
        });
    }

    private void showDecoderPicker() {
        final String[] labels = PlaybackPrefs.DECODER_LABELS;
        AppDialog.singleChoice(getContext(), "解码方式", labels, prefs.getDecoder(), new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= labels.length || which == prefs.getDecoder()) return;
                prefs.setDecoder(which);
                refreshRows();
                listener.onSettingsChanged(true);
            }
        });
    }

    private void showBufferPicker() {
        final String[] labels = PlaybackPrefs.BUFFER_LABELS;
        AppDialog.singleChoice(getContext(), "缓冲策略", labels, prefs.getBuffer(), new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= labels.length || which == prefs.getBuffer()) return;
                prefs.setBuffer(which);
                refreshRows();
                listener.onSettingsChanged(true);
            }
        });
    }

    private void showFailoverPicker() {
        final String[] labels = {"开启", "关闭"};
        int checked = prefs.isAutoFailover() ? 0 : 1;
        AppDialog.singleChoice(getContext(), "自动切换备用线路", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                boolean on = which == 0;
                if (on == prefs.isAutoFailover()) return;
                prefs.setAutoFailover(on);
                refreshRows();
            }
        });
    }

    private void cycleAspect(int dir) {
        int n = PlaybackPrefs.ASPECT_LABELS.length;
        int v = ((prefs.getAspect() + dir) % n + n) % n;
        prefs.setAspect(v);
        refreshRows();
        listener.onSettingsChanged(false);
    }

    private void cycleDecoder() {
        prefs.setDecoder(prefs.getDecoder() == 0 ? 1 : 0);
        refreshRows();
        listener.onSettingsChanged(true);
    }

    private void cycleBuffer(int dir) {
        int n = PlaybackPrefs.BUFFER_LABELS.length;
        int v = ((prefs.getBuffer() + dir) % n + n) % n;
        prefs.setBuffer(v);
        refreshRows();
        listener.onSettingsChanged(true);
    }

    private void toggleFailover() {
        prefs.setAutoFailover(!prefs.isAutoFailover());
        refreshRows();
    }

    /** 点击 / OK：弹出应用主题单选题（跟随系统 / 深色 / 浅色），切换后整个应用立即换肤；← → 仍可快速切换。 */
    private void showThemePicker() {
        final String[] labels = PlaybackPrefs.THEME_LABELS;
        AppDialog.singleChoice(getContext(), "应用主题", labels, prefs.getThemeMode(), new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= labels.length || which == prefs.getThemeMode()) return;
                prefs.setThemeMode(which);
                refreshRows();
                Ui.toast(getContext(), "应用主题：" + labels[which]);
                listener.onThemeChanged();
            }
        });
    }

    private void cycleTheme(int dir) {
        int n = PlaybackPrefs.THEME_LABELS.length;
        int v = ((prefs.getThemeMode() + dir) % n + n) % n;
        prefs.setThemeMode(v);
        refreshRows();
        Ui.toast(getContext(), "应用主题：" + PlaybackPrefs.THEME_LABELS[v]);
        listener.onThemeChanged();
    }

    private void doRefreshSource() {
        repo.reload();
        refreshRows();
        listener.onCatalogReloaded();
    }

    private void doRefreshVod() {
        if (vodRepo.isRefreshing()) {
            Ui.toast(getContext(), "正在刷新影视配置，请稍候…");
            return;
        }
        vodRefreshRow.setValue("刷新中…", true);
        Ui.toast(getContext(), "正在从 GitHub 同步影视配置…");
        vodRepo.refreshAsync(new VodRepository.RefreshCallback() {
            @Override
            public void onDone(boolean ok, String message) {
                refreshRows();
                Ui.toast(getContext(), message);
                if (ok) listener.onVodReloaded();
            }
        });
    }

    public void refreshRows() {
        if (updater != null) updater.syncInstalledVersion(appVersion());
        aspectRow.setValue(PlaybackPrefs.ASPECT_LABELS[prefs.getAspect()], true);
        decoderRow.setValue(PlaybackPrefs.DECODER_LABELS[prefs.getDecoder()], true);
        bufferRow.setValue(PlaybackPrefs.BUFFER_LABELS[prefs.getBuffer()], true);
        failoverRow.setValue(prefs.isAutoFailover() ? "已开启" : "已关闭", prefs.isAutoFailover());
        themeRow.setValue(PlaybackPrefs.THEME_LABELS[prefs.getThemeMode()], prefs.getThemeMode() != PlaybackPrefs.THEME_DARK);
        infoRow.setValue(repo.size() + " 个频道 · " + repo.totalLines() + " 条线路 · 更新 " + repo.updated(), false);
        if (vodInfoRow != null) vodInfoRow.setValue(
                vodRepo.sources().size() + " 个采集源 · 内置 " + vodRepo.builtinCount() + " · 更新 " + vodRepo.updated(), false);
        if (vodRefreshRow != null) vodRefreshRow.setValue(vodRepo.isRefreshing() ? "刷新中…" : "刷新", vodRepo.isRefreshing());
        refreshUpdateRow();
    }

    // ------------------------------------------------------------------ GitHub 软件更新

    private void refreshUpdateRow() {
        if (updateRow == null || updater == null) return;
        String repo = updater.getRepo();
        int st = updater.getState();
        String value;
        boolean accent = false;
        switch (st) {
            case AppUpdater.STATE_CHECKING:
                value = "检查中…";
                accent = true;
                break;
            case AppUpdater.STATE_DOWNLOADING:
                value = "下载中 " + Math.max(0, updater.getProgress()) + "%";
                accent = true;
                break;
            case AppUpdater.STATE_AVAILABLE:
                value = "发现 v" + updater.getLatestVersion();
                accent = true;
                break;
            case AppUpdater.STATE_DOWNLOADED:
                value = "安装 v" + updater.getLatestVersion();
                accent = true;
                break;
            case AppUpdater.STATE_LATEST:
                value = "已是最新";
                break;
            case AppUpdater.STATE_ERROR:
                value = "重试";
                break;
            default:
                value = "检查";
                break;
        }
        updateRow.setValue(value, accent);
        String msg = updater.getStateMessage();
        String base = "当前 v" + appVersion() + " · 发布仓库 " + repo;
        updateRow.setSub(msg == null || msg.isEmpty() ? base : base + " · " + msg);
    }

    private void onUpdateRowClick() {
        if (updater == null) return;
        int st = updater.getState();
        if (st == AppUpdater.STATE_CHECKING) {
            Ui.toast(getContext(), "正在检查更新，请稍候…");
            return;
        }
        if (st == AppUpdater.STATE_DOWNLOADING) {
            Ui.toast(getContext(), "正在下载新版本 " + Math.max(0, updater.getProgress()) + "%");
            return;
        }
        if (st == AppUpdater.STATE_AVAILABLE) {
            String notes = updater.getReleaseNotes();
            if (notes == null || notes.trim().isEmpty()) notes = "GitHub 已发布新版本，建议更新体验最新修复。";
            if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
            String msg = "最新版本：v" + updater.getLatestVersion() + "（当前 v" + appVersion() + "）"
                    + (updater.getApkSizeText().isEmpty() ? "" : "\n安装包大小：" + updater.getApkSizeText())
                    + "\n\n更新内容：\n" + notes
                    + "\n\n下载完成后会自动拉起系统安装器，请按提示允许安装。";
            AppDialog.message(getContext(), "发现新版本 v" + updater.getLatestVersion(), msg, "下载并安装", new Runnable() {
                @Override
                public void run() {
                    updater.download();
                    refreshUpdateRow();
                }
            });
            return;
        }
        if (st == AppUpdater.STATE_DOWNLOADED) {
            updater.installDownloaded();
            refreshUpdateRow();
            return;
        }
        doCheckUpdate();
    }

    private void doCheckUpdate() {
        updater.check(appVersion());
        refreshUpdateRow();
        Ui.toast(getContext(), "正在从 " + AppUpdater.REPO + " 检查最新版本…");
    }

    public void focusDefault() {
        post(new Runnable() {
            @Override
            public void run() {
                if (firstRow != null) firstRow.requestFocus();
            }
        });
    }

    /** 读取构建时自动叠加的版本名（每次生成 APK 时 versionCode / versionName 自动 +1）。 */
    private String appVersion() {
        try {
            return getContext().getPackageManager()
                    .getPackageInfo(getContext().getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "1.0.0";
        }
    }

    private void showAbout() {
        String msg = "云视界 v" + appVersion() + "\n\n"
                + "这是一个个人自用的电视直播与影视聚合播放器，把公开网络上的直播频道和影视采集源集中到一个界面，方便在电视和手机上观看。\n\n"
                + "软件不提供、不上传、不存储任何视频内容，所有直播源与片源均来自公开网络，版权归原作者及原平台所有；本软件仅供个人学习与自用观看，请勿用于商业用途，也请勿传播或二次分发。\n\n"
                + "当前内置 " + repo.size() + " 个直播频道、" + repo.totalLines() + " 条直播线路（更新 " + repo.updated() + "）；"
                + "影视采集源 " + vodRepo.sources().size() + " 个（更新 " + vodRepo.updated() + "）。\n"
                + "若个别频道或采集源临时失效，可刷新直播源、切换其他来源，或在 我的源 中导入自己的源。\n\n"
                + "━━━━━━━━━━━━━━━━━━━━\n\n"
                + LegalDocs.TERMS;
        AppDialog.messageScrollable(getContext(), "关于云视界", msg, "知道了", null);
    }

    // ------------------------------------------------------------------ row view

    private class SettingRow extends LinearLayout {
        private final TextView valueView;
        private TextView subView;
        private Runnable onClick;
        private Runnable onLeft;
        private Runnable onRight;

        SettingRow(Context c, int icon, String title, String sub, boolean focusable) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(Ui.rowBg(c));
            setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            setMinimumHeight(Ui.dp(c, 66));
            setFocusable(focusable);
            setClickable(focusable);
            setFocusableInTouchMode(false);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

            FrameLayout tile = new FrameLayout(c);
            tile.setBackground(Ui.round(AppTheme.c(0xFF1E293B), 10, c));
            IconView iv = new IconView(c, icon);
            iv.setColor(AppTheme.c(0xFF8BB0E5));
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20), Gravity.CENTER);
            tile.addView(iv, ilp);
            addView(tile, new LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            LayoutParams clp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Ui.dp(c, 13);
            addView(col, clp);

            TextView titleView = Ui.tv(c, title, 15.5f, AppTheme.c(0xFFEEF3F9), 500);
            col.addView(titleView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView subView = Ui.tv(c, sub, 12.5f, AppTheme.c(0xFF7F92AA), 400);
            this.subView = subView;
            LayoutParams slp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(c, 3);
            col.addView(subView, slp);

            valueView = new TextView(c);
            valueView.setTypeface(Ui.font(c, 500));
            valueView.setTextSize(13f);
            valueView.setIncludeFontPadding(false);
            valueView.setSingleLine(true);
            valueView.setGravity(Gravity.CENTER);
            valueView.setPadding(Ui.dp(c, 13), Ui.dp(c, 7), Ui.dp(c, 13), Ui.dp(c, 7));
            LayoutParams vlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = Ui.dp(c, 12);
            addView(valueView, vlp);
            valueViews.add(valueView);
            rowViews.add(this);

            if (focusable) {
                TextView chevron = Ui.tv(c, "›", 20f, AppTheme.c(0xFF657B93), 400);
                LayoutParams chlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
                chlp.leftMargin = Ui.dp(c, 8);
                addView(chevron, chlp);
                setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (onClick != null) onClick.run();
                    }
                });
            }
        }

        void setOnClick(Runnable r) {
            this.onClick = r;
        }

        void setOnLeft(Runnable r) {
            this.onLeft = r;
        }

        void setOnRight(Runnable r) {
            this.onRight = r;
        }

        void setSub(String text) {
            if (subView != null) subView.setText(text == null ? "" : text);
        }

        void setValue(String text, boolean highlight) {
            valueView.setText(text);
            if (!isFocusable()) {
                valueView.setBackground(null);
                valueView.setPadding(0, 0, 0, 0);
                valueView.setTextColor(AppTheme.c(0xFF7F92AA));
                valueView.setTextSize(12.5f);
            } else {
                valueView.setBackground(Ui.round(AppTheme.c(0xFF1E2530), 16, getContext()));
                valueView.setTextColor(highlight ? AppTheme.c(0xFF8BB0E5) : AppTheme.c(0xFF9AA9BC));
                valueView.setTextSize(13f);
            }
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent event) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && onLeft != null) {
                onLeft.run();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && onRight != null) {
                onRight.run();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
    }
}
