package com.livetv.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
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
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 设置 tab: working playback options, source refresh, restore defaults and about. */
public class SettingsTabView extends ScrollView {

    /** 自定义下载目录：系统文件夹选择器（ACTION_OPEN_DOCUMENT_TREE）的请求码。 */
    public static final int REQ_DOWNLOAD_DIR = 0x5756;

    public interface Listener {
        /** rebuildPlayer=false → aspect only; true → decoder/buffer/reset changed and preview should restart. */
        void onSettingsChanged(boolean rebuildPlayer);

        /** Catalog was reloaded from assets. */
        void onCatalogReloaded();

        /** 影视 source catalog was refreshed from GitHub configs. */
        void onVodReloaded();

        /** 应用主题（全局深浅色）改变：需重建界面以套用新配色。 */
        void onThemeChanged();

        /** DPAD_UP on the first row: leave the ScrollView and focus the bottom nav bar. */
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
    private SettingRow dlDirRow;
    /** 电视端「直播模式」（仅电视端布局创建）。 */
    private SettingRow liveModeRow;
    private SettingRow firstRow;
    /** 已拉起「所有文件访问权限」设置页，等返回应用后提示授权结果。 */
    private boolean awaitingStorageGrant = false;
    private AppUpdater updater;
    /** 更新内容对话框是否正在展示（避免自动弹窗与手动点击重复弹出）。 */
    private boolean updateDialogVisible = false;
    /** 本轮检查已经自动弹过更新内容对话框的版本号；重新检查或手动点击时清空。 */
    private String autoPromptedVersion = "";
    private final AppUpdater.Listener updateListener = new AppUpdater.Listener() {
        @Override
        public void onUpdateState(int state, String message) {
            refreshUpdateRow();
            // 检查更新完成后若发现新版本：直接弹出更新内容，无需再点一次「检查更新」
            if (state == AppUpdater.STATE_AVAILABLE && updater != null && isShown()) {
                String ver = updater.getLatestVersion();
                if (!ver.isEmpty() && !ver.equals(autoPromptedVersion)) {
                    autoPromptedVersion = ver;
                    showUpdateDialog();
                }
            }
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
        failoverRow = addRow(playCard, IconView.FAILOVER, "自动切换备用线路", "播放失败时自动尝试下一条已验证线路 · 按 OK 选择");
        themeRow = addRow(playCard, IconView.THEME, "应用主题", "跟随系统、深色、浅色或 2027新年主题 · 全局生效（首页、影视、直播、设置、弹窗与播放器）· 按 OK 选择");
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

        // ---------------- 电视直播（仅电视端显示）
        if (!Ui.isCompact(c)) {
            LinearLayout tvCard = addSection(root, "电视直播");
            liveModeRow = addRow(tvCard, IconView.TV, "直播模式",
                    "开机自动进入直播界面，打开应用也默认进入「直播」· OK 选择（Android 10+ 需在系统设置中允许「显示在其他应用上层」，电视盒子如有限制请同时允许自启动）");
            liveModeRow.setOnClick(new Runnable() {
                @Override
                public void run() {
                    showLiveModePicker();
                }
            });
            liveModeRow.setOnLeft(new Runnable() {
                @Override
                public void run() {
                    toggleLiveMode();
                }
            });
            liveModeRow.setOnRight(new Runnable() {
                @Override
                public void run() {
                    toggleLiveMode();
                }
            });
        }

        // ---------------- 直播源
        LinearLayout sourceCard = addSection(root, "直播源");
        infoRow = addInfoRow(sourceCard, IconView.LIVE_SOURCE, "当前直播源", "内置验证源 · 版本 " + repo.version());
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
        vodInfoRow = addInfoRow(vodCard, IconView.VOD_SOURCE, "影视采集源", "MacCMS JSON 采集源，可用于电影 / 剧集点播");
        vodRefreshRow = addRow(vodCard, IconView.REFRESH_VOD, "刷新影视配置", "从 GitHub 影视配置同步可用采集源（需联网）");
        vodRefreshRow.setValue("刷新", false);
        vodRefreshRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                doRefreshVod();
            }
        });

        // ---------------- 离线下载
        LinearLayout downloadCard = addSection(root, "离线下载");
        dlDirRow = addRow(downloadCard, IconView.UPDATE, "下载目录",
                "离线视频保存位置 · 默认手机 Download 目录（Download/云视TV），按 OK 修改");
        dlDirRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                showDownloadDirPicker();
            }
        });

        // ---------------- 软件更新（GitHub Releases，发布仓库固定为 Lin-1307/LiveTV）
        LinearLayout updateCard = addSection(root, "软件更新");
        updateRow = addRow(updateCard, IconView.UPDATE, "检查更新",
                "从 GitHub 发布仓库 " + AppUpdater.REPO + " 的 Releases 检查新版本并下载 APK 安装（当前 v" + appVersion() + "）");
        updateRow.setOnClick(new Runnable() {
            @Override
            public void run() {
                onUpdateRowClick();
            }
        });

        // ---------------- 其他
        LinearLayout otherCard = addSection(root, "其他");
        resetRow = addRow(otherCard, IconView.RESET, "恢复默认设置", "还原画面、解码、缓冲、线路切换、应用主题、下载目录与直播模式设置");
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

        aboutRow = addRow(otherCard, IconView.ABOUT, "关于云视TV", "版本 " + appVersion() + " · 直播与影视点播");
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
            Ui.textSize(subView, compact ? 12f : 13f);
        }
        int maxW = compact ? Ui.dp(c, 132) : Integer.MAX_VALUE;
        for (int i = 0; i < valueViews.size(); i++) {
            TextView v = valueViews.get(i);
            v.setMaxWidth(maxW);
            v.setEllipsize(maxW == Integer.MAX_VALUE ? null : android.text.TextUtils.TruncateAt.END);
        }
        for (int i = 0; i < rowViews.size(); i++) {
            SettingRow r = rowViews.get(i);
            r.setPadding(Ui.dp(c, compact ? 8 : 14), Ui.dp(c, compact ? 8 : 12),
                    Ui.dp(c, compact ? 8 : 14), Ui.dp(c, compact ? 8 : 12));
            r.setMinimumHeight(Ui.dp(c, compact ? 58 : 74));
        }
    }

    /**
     * 电视端：焦点在最后一行（关于）时再按 ↓ 只消费按键、留在原地，不再跳到栏目菜单。
     * 返回栏目菜单需按 ↑ 逐行回到第一行再按 ↑，或直接按返回键。
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 电视端：焦点在最后一行（关于）时再按 ↓ 只消费按键、停在原地；
        // 不跳回栏目菜单，需按 ↑ 逐行返回或按返回键回到栏目菜单。
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && isLastRowFocused()) {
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

    /** True while the very last row (关于) owns focus. */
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

    /** 电视端「直播模式」：OK 弹出 开启 / 关闭 单选，← → 直接切换。 */
    private void showLiveModePicker() {
        final String[] labels = {"开启", "关闭"};
        int checked = prefs.getLiveMode() ? 0 : 1;
        AppDialog.singleChoice(getContext(), "直播模式", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                boolean on = which == 0;
                if (on == prefs.getLiveMode()) {
                    // 已开启时再次选择「开启」：补授 Android 10+ 的后台弹出界面权限
                    if (on) ensureOverlayForLiveMode();
                    return;
                }
                prefs.setLiveMode(on);
                refreshRows();
                Ui.toast(getContext(), on ? "已开启直播模式：开机后将自动进入直播界面" : "已关闭直播模式");
                if (on) ensureOverlayForLiveMode();
            }
        });
    }

    private void toggleLiveMode() {
        prefs.setLiveMode(!prefs.getLiveMode());
        refreshRows();
        Ui.toast(getContext(), prefs.getLiveMode() ? "已开启直播模式：开机后将自动进入直播界面" : "已关闭直播模式");
        if (prefs.getLiveMode()) ensureOverlayForLiveMode();
    }

    /**
     * Android 10+ 限制后台启动界面：开机广播里拉起直播界面需要「显示在其他应用上层（悬浮窗）」权限。
     * 开启直播模式时若尚未授权，直接引导到系统授权页；老系统（Android 9 及以下）或已授权则无需处理。
     */
    private void ensureOverlayForLiveMode() {
        if (Build.VERSION.SDK_INT < 29) return;
        final Context c = getContext();
        try {
            if (Settings.canDrawOverlays(c)) return;
        } catch (Throwable ignored) {
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + c.getPackageName()));
            Activity a = DownloadStorage.findActivity(c);
            if (a != null) {
                a.startActivity(i);
            } else {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            }
            Ui.toast(c, "请允许「显示在其他应用上层」，开机后才能自动进入直播界面");
        } catch (Throwable t) {
            Ui.toast(c, "请在系统设置中允许云视TV「显示在其他应用上层 / 自启动」，开机后才能自动进入直播界面");
        }
    }

    /** 点击 / OK：弹出应用主题单选题（跟随系统 / 深色 / 浅色 / 2027新年），切换后整个应用立即换肤；← → 仍可快速切换。 */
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

    // ------------------------------------------------------------------ 下载目录

    /**
     * 点击「下载目录」：手机 / 内部存储 Download 目录（默认）、自动检测到的 U盘 / 存储卡
     * （保存在 <U盘根目录>/云视TV）、自定义目录（系统文件夹选择器）。
     */
    private void showDownloadDirPicker() {
        final Context c = getContext();
        final List<DownloadStorage.Volume> vols = DownloadStorage.removableVolumes(c);
        List<String> items = new ArrayList<>();
        items.add("手机 / 内部存储 Download（默认）");
        for (DownloadStorage.Volume v : vols) {
            StringBuilder sb = new StringBuilder();
            sb.append(v.label);
            if (!v.mounted) {
                sb.append("（未连接）");
            } else {
                sb.append(" · 保存到 ").append(DownloadStorage.DEFAULT_SUBDIR);
                long free = DownloadStorage.freeBytes(v.root);
                if (free > 0) sb.append("（剩 ").append(DownloadStorage.formatSize(free)).append("）");
            }
            items.add(sb.toString());
        }
        items.add("自定义目录…");
        final String[] labels = items.toArray(new String[0]);
        final int customIdx = labels.length - 1;
        int checked = 0;
        if (prefs.getDownloadDirMode() == PlaybackPrefs.DOWNLOAD_DIR_CUSTOM) {
            checked = customIdx;
            String custom = prefs.getCustomDownloadDir();
            if (custom != null && !custom.trim().isEmpty()) {
                for (int i = 0; i < vols.size(); i++) {
                    if (DownloadStorage.sameDir(vols.get(i).dir, custom)) {
                        checked = 1 + i;
                        break;
                    }
                }
            }
        }
        AppDialog.singleChoice(c, "下载目录", labels, checked, new AppDialog.OnChoice() {
            @Override
            public void onChoice(int which) {
                if (which < 0 || which >= labels.length) return;
                if (which == 0) {
                    prefs.setDownloadDirMode(PlaybackPrefs.DOWNLOAD_DIR_PUBLIC);
                    refreshRows();
                    File dir = DownloadStorage.currentDir(c);
                    Ui.toast(c, "下载目录：" + DownloadStorage.displayPath(c, dir));
                    ensureDownloadDirAccess();
                } else if (which == customIdx) {
                    pickCustomDownloadDir();
                } else {
                    DownloadStorage.Volume v = vols.get(which - 1);
                    if (!v.mounted) {
                        Ui.toast(c, "该存储当前未连接，请插入 U盘 / 存储卡后再试");
                        return;
                    }
                    // U盘 / 存储卡：固定保存在 <卷根目录>/云视TV，按自定义目录记录（拔出后自动回退到默认目录）
                    prefs.setCustomDownloadDir(v.dir.getAbsolutePath());
                    prefs.setDownloadDirMode(PlaybackPrefs.DOWNLOAD_DIR_CUSTOM);
                    refreshRows();
                    Ui.toast(c, "下载目录：" + DownloadStorage.displayPath(c, v.dir));
                    ensureDownloadDirAccess();
                }
            }
        });
    }

    private void pickCustomDownloadDir() {
        final Activity a = DownloadStorage.findActivity(getContext());
        if (a == null) {
            Ui.toast(getContext(), "无法打开文件夹选择器");
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            a.startActivityForResult(i, REQ_DOWNLOAD_DIR);
        } catch (Throwable t) {
            Ui.toast(getContext(), "无法打开文件夹选择器，请确认设备支持文件管理");
        }
    }

    /** MainActivity 转发：系统文件夹选择器返回。 */
    public void onDownloadDirActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_DOWNLOAD_DIR) return;
        if (resultCode != Activity.RESULT_OK || data == null) return;
        final Context c = getContext();
        Uri tree = data.getData();
        String path = DownloadStorage.treeUriToPath(tree);
        if (path == null) {
            Ui.toast(c, "请选择本机存储中的文件夹（如 内部存储 / Download）");
            return;
        }
        final File dir = new File(path);
        prefs.setCustomDownloadDir(dir.getAbsolutePath());
        prefs.setDownloadDirMode(PlaybackPrefs.DOWNLOAD_DIR_CUSTOM);
        refreshRows();
        if (!DownloadStorage.hasWriteAccess(c, dir)) {
            ensureDownloadDirAccess();
        } else if (!DownloadStorage.ensureWritable(dir)) {
            Ui.toast(c, "该文件夹无法写入，请换一个文件夹或检查存储状态");
        } else {
            Ui.toast(c, "下载目录已设为：" + DownloadStorage.displayPath(c, dir));
        }
    }

    /** 当前下载目录需要存储授权但还没授权时，引导去系统设置授权。 */
    private void ensureDownloadDirAccess() {
        final Context c = getContext();
        final File dir = DownloadStorage.currentDir(c);
        if (DownloadStorage.hasWriteAccess(c, dir)) return;
        AppDialog.message(c, "需要文件访问权限",
                "保存到：\n" + DownloadStorage.displayPath(c, dir)
                        + "\n\n需要授予「所有文件访问权限」，才能把离线视频写入手机公共目录 / U盘。\n授权后返回应用即可生效；也可以改选无需授权的其他位置。",
                "去授权", new Runnable() {
                    @Override
                    public void run() {
                        awaitingStorageGrant = true;
                        DownloadStorage.requestAccess(DownloadStorage.findActivity(getContext()));
                    }
                });
    }

    /** MainActivity.onResume 调用：从系统授权页返回后刷新状态并提示。 */
    public void onHostResumed() {
        if (!awaitingStorageGrant) return;
        awaitingStorageGrant = false;
        afterStorageReturn();
    }

    /** MainActivity 转发 Android 10 及以下存储权限申请结果。 */
    public void onStoragePermissionResult(int requestCode) {
        if (requestCode != DownloadStorage.REQ_STORAGE_PERM) return;
        if (!awaitingStorageGrant) return;
        awaitingStorageGrant = false;
        afterStorageReturn();
    }

    private void afterStorageReturn() {
        Context c = getContext();
        if (c == null) return;
        File dir = DownloadStorage.currentDir(c);
        boolean ok = DownloadStorage.hasWriteAccess(c, dir);
        refreshRows();
        if (!ok) {
            Ui.toast(c, "尚未获得「所有文件访问权限」，无法保存到公共目录");
        } else if (!DownloadStorage.ensureWritable(dir)) {
            Ui.toast(c, "已获得访问权限，但该目录无法写入（U盘可能已满、写保护或已拔出），请检查下载目录设置");
        } else {
            Ui.toast(c, "已获得文件访问权限，可以下载到该目录");
        }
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
        if (liveModeRow != null) {
            liveModeRow.setValue(prefs.getLiveMode() ? "已开启" : "已关闭", prefs.getLiveMode());
        }
        if (dlDirRow != null) {
            Context c = getContext();
            File dir = DownloadStorage.currentDir(c);
            boolean writable = DownloadStorage.hasWriteAccess(c, dir);
            dlDirRow.setValue(DownloadStorage.modeName(c), writable);
            dlDirRow.setSub("保存到：" + DownloadStorage.displayPath(c, dir)
                    + (writable ? "" : "（未授权，下载前需授予文件访问权限）") + " · 按 OK 修改");
        }
        infoRow.setValue(repo.size() + " 个频道 · " + repo.totalLines() + " 条线路 · 更新 " + repo.updated(), false);
        infoRow.setSub("内置验证源 · 版本 " + repo.version());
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
            case AppUpdater.STATE_ERROR: {
                boolean resume = updater.canRetryDownload() && updater.getProgress() > 0;
                value = resume ? "继续下载" : "重试";
                accent = resume;
                break;
            }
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
            showUpdateDialog();
            return;
        }
        if (st == AppUpdater.STATE_ERROR && updater.canRetryDownload()) {
            // 下载中断后直接断点续传，不必重新检查更新
            requestNotificationPermissionForUpdate();
            updater.download();
            refreshUpdateRow();
            return;
        }
        if (st == AppUpdater.STATE_DOWNLOADED) {
            updater.installDownloaded();
            refreshUpdateRow();
            return;
        }
        doCheckUpdate();
    }

    /** 弹出「发现新版本」对话框，完整展示本次更新内容（GitHub Release 说明，已去掉 Markdown 符号）。 */
    private void showUpdateDialog() {
        if (updater == null || updateDialogVisible) return;
        Context c = getContext();
        if (c == null) return;
        final String ver = updater.getLatestVersion();
        final int resumePct = updater.getProgress();
        String action = resumePct > 0 ? "继续下载" : "下载并安装";
        String notes = prettyReleaseNotes(updater.getReleaseNotes());
        if (notes.isEmpty()) notes = "GitHub 已发布新版本，建议更新体验最新修复。";
        if (notes.length() > 2400) notes = notes.substring(0, 2400) + "…";
        String msg = "最新版本：v" + ver + "（当前 v" + appVersion() + "）"
                + (updater.getApkSizeText().isEmpty() ? "" : " · 安装包 " + updater.getApkSizeText())
                + (resumePct > 0 ? " · 已下载 " + resumePct + "%" : "")
                + "\n\n更新内容\n" + notes
                + "\n\n下载支持断点续传与息屏 / 后台继续：中断后再次下载会从已下载进度继续；亮屏在前台时完成后自动拉起安装器，息屏或后台完成后点按通知即可安装。";
        updateDialogVisible = true;
        try {
            AppDialog d = AppDialog.message(c, "发现新版本 v" + ver, msg, action, new Runnable() {
                @Override
                public void run() {
                    requestNotificationPermissionForUpdate();
                    updater.download();
                    refreshUpdateRow();
                }
            });
            d.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    updateDialogVisible = false;
                }
            });
        } catch (Throwable t) {
            updateDialogVisible = false;
        }
    }

    /** 把 GitHub Release 的 Markdown 正文整理成适合应用内阅读的纯文本（保留段落与条目标题）。 */
    private static String prettyReleaseNotes(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (s.isEmpty()) return "";
        // 「文件校验」是给下载页核对用的，应用内不展示
        int cut = s.indexOf("文件校验");
        if (cut > 60) s = s.substring(0, cut).trim();
        // 图片 / 链接 / 标题 / 列表 / 引用 / 强调符号
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "");
        s = s.replaceAll("(?m)^\\s*[-*+]\\s+", "• ");
        s = s.replaceAll("(?m)^\\s*>\\s?", "");
        s = s.replace("**", "").replace("__", "").replace("`", "");
        s = s.replaceAll("[ \\t]+\\n", "\n");
        s = s.replaceAll("\\n{3,}", "\n\n");
        // 去掉文末遗留的空标题 / 分隔线
        s = s.replaceAll("(?m)^\\s*[-*_]{3,}\\s*$", "");
        return s.trim();
    }

    /** Android 13+ 下载更新前申请通知权限：进度通知与「点按安装」通知需要它。拒绝也不影响下载。 */
    private void requestNotificationPermissionForUpdate() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Context c = getContext();
            while (c instanceof ContextWrapper && !(c instanceof Activity)) {
                Context base = ((ContextWrapper) c).getBaseContext();
                if (base == null || base == c) break;
                c = base;
            }
            if (!(c instanceof Activity)) return;
            if (ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
            ActivityCompat.requestPermissions((Activity) c, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0x5754);
        } catch (Throwable ignored) {}
    }

    private void doCheckUpdate() {
        autoPromptedVersion = "";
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
        String msg = "云视TV v" + appVersion() + "\n\n"
                + "这是一个个人自用的电视直播与影视聚合播放器，把公开网络上的直播频道和影视采集源集中到一个界面，方便在电视和手机上观看。\n\n"
                + "软件不提供、不上传、不存储任何视频内容，所有直播源与片源均来自公开网络，版权归原作者及原平台所有；本软件仅供个人学习与自用观看，请勿用于商业用途，也请勿传播或二次分发。\n\n"
                + "当前内置 " + repo.size() + " 个直播频道、" + repo.totalLines() + " 条直播线路（更新 " + repo.updated() + "）；"
                + "影视采集源 " + vodRepo.sources().size() + " 个（更新 " + vodRepo.updated() + "）。\n"
                + "若个别频道或采集源临时失效，可刷新直播源、切换其他来源，或在 我的源 中导入自己的源。\n\n"
                + "━━━━━━━━━━━━━━━━━━━━\n\n"
                + LegalDocs.TERMS;
        AppDialog.messageScrollable(getContext(), "关于云视TV", msg, "知道了", null);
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
            boolean compact = Ui.isCompact(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(Ui.rowBg(c));
            setPadding(Ui.dp(c, compact ? 14 : 14), Ui.dp(c, compact ? 11 : 12),
                    Ui.dp(c, compact ? 14 : 14), Ui.dp(c, compact ? 11 : 12));
            setMinimumHeight(Ui.dp(c, compact ? 66 : 74));
            setFocusable(focusable);
            setClickable(focusable);
            setFocusableInTouchMode(false);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

            FrameLayout tile = new FrameLayout(c);
            tile.setBackground(Ui.round(AppTheme.c(0xFF1E293B), 10, c));
            IconView iv = new IconView(c, icon);
            iv.setColor(AppTheme.c(0xFF8BB0E5));
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(c, compact ? 20 : 22), Ui.dp(c, compact ? 20 : 22), Gravity.CENTER);
            tile.addView(iv, ilp);
            addView(tile, new LayoutParams(Ui.dp(c, compact ? 38 : 42), Ui.dp(c, compact ? 38 : 42)));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            LayoutParams clp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Ui.dp(c, compact ? 13 : 15);
            addView(col, clp);

            TextView titleView = Ui.tv(c, title, compact ? 15.5f : 16.5f, AppTheme.c(0xFFEEF3F9), 500);
            col.addView(titleView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            TextView subView = Ui.tv(c, sub, compact ? 12.5f : 13.5f, AppTheme.c(0xFF7F92AA), 400);
            this.subView = subView;
            LayoutParams slp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(c, 3);
            col.addView(subView, slp);

            valueView = new TextView(c);
            valueView.setTypeface(Ui.font(c, 500));
            Ui.textSize(valueView, compact ? 13f : 14f);
            valueView.setIncludeFontPadding(false);
            valueView.setSingleLine(true);
            valueView.setGravity(Gravity.CENTER);
            valueView.setPadding(Ui.dp(c, compact ? 13 : 14), Ui.dp(c, compact ? 7 : 8),
                    Ui.dp(c, compact ? 13 : 14), Ui.dp(c, compact ? 7 : 8));
            LayoutParams vlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = Ui.dp(c, compact ? 12 : 14);
            addView(valueView, vlp);
            valueViews.add(valueView);
            rowViews.add(this);

            if (focusable) {
                TextView chevron = Ui.tv(c, "›", compact ? 20f : 22f, AppTheme.c(0xFF657B93), 400);
                LayoutParams chlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
                chlp.leftMargin = Ui.dp(c, compact ? 8 : 10);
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
            boolean compact = Ui.isCompact(getContext());
            valueView.setText(text);
            if (!isFocusable()) {
                valueView.setBackground(null);
                valueView.setPadding(0, 0, 0, 0);
                valueView.setTextColor(AppTheme.c(0xFF7F92AA));
                Ui.textSize(valueView, compact ? 12.5f : 13.5f);
            } else {
                valueView.setBackground(Ui.round(AppTheme.c(0xFF1E2530), 16, getContext()));
                valueView.setTextColor(highlight ? AppTheme.c(0xFF8BB0E5) : AppTheme.c(0xFF9AA9BC));
                Ui.textSize(valueView, compact ? 13f : 14f);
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
