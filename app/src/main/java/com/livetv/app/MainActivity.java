package com.livetv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

/**
 * Single-page 云视TV home host. {@link VodTabView} draws the whole home (header logo + 当前源 /
 * 刷新 / 搜索 chips, 推荐 / 电影 / 电视剧 / 综艺 / 动漫 / 全部分类 / 直播 / 我的源 / 设置 pills,
 * grid, 继续观看, 我的源, inline detail + player hand-off). The existing {@link LiveTabView} and
 * {@link SettingsTabView} are embedded behind the 直播 / 设置 pills.
 *
 * This activity only wires global search, fullscreen live playback, settings callbacks and BACK:
 * detail → grid, 设置 → grid, 我的源 → grid, grid → 直播, 直播 → exit.
 */
public class MainActivity extends Activity {

    private static final int REQ_PLAYER = 1001;
    /** 影视点播播放器：返回后电视端焦点先回到栏目胶囊（视频 → 栏目）。 */
    static final int REQ_VOD_PLAYER = 1002;
    /** 电视端「再按一次退出程序」提示的有效时间（毫秒）。 */
    private static final long EXIT_CONFIRM_MS = 2500L;
    /** 首次按返回键后进入退出确认的截止时刻（uptimeMillis）；0 表示未处于确认状态。 */
    private long exitArmedUntil = 0L;
    private static final String STATE_RETHEME_SETTINGS = "retheme_to_settings";
    /** 主题改变后重建界面：重建完成后回到设置页（原先正在设置页切换主题）。 */
    private boolean rethemeToSettings = false;

    private ChannelRepository repo;
    private VodRepository vodRepo;
    private PlaybackPrefs prefs;

    private LiveTabView liveTab;
    private VodTabView vodTab;
    private SettingsTabView settingsTab;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppTheme.apply(this);
        setupImmersiveWindow();
        repo = ChannelRepository.get(this);
        vodRepo = VodRepository.get(this);
        prefs = new PlaybackPrefs(this);
        handleUpdateIntent(getIntent());

        int lastIdx = repo.indexOfId(prefs.getLastChannelId());
        if (lastIdx < 0) lastIdx = 0;

        liveTab = new LiveTabView(this, repo, prefs, new LiveTabView.Listener() {
            @Override
            public void onChannelChanged(int index, Channel channel) {
                // preview channel changed by focus debounce; nothing else to sync here
            }

            @Override
            public void onOpenFullscreen(int index, Channel channel) {
                openFullscreen(channel);
            }
        }, lastIdx);

        vodTab = new VodTabView(this, vodRepo, prefs, new VodTabView.Listener() {
            @Override
            public void onExitToNav() {
                if (vodTab != null) vodTab.focusNavSelection();
            }

            @Override
            public void onOpenSearch() {
                openSearch();
            }

            @Override
            public void onReturnToSearch() {
                // 从搜索结果进入详情后返回列表：恢复被隐藏的搜索弹窗（关键词与结果都还在）
                if (hasHiddenSearch()) searchDlg.showAgainAtResult();
            }
        });

        settingsTab = new SettingsTabView(this, repo, vodRepo, new SettingsTabView.Listener() {
            @Override
            public void onSettingsChanged(boolean rebuildPlayer) {
                liveTab.onSettingsChanged(rebuildPlayer);
            }

            @Override
            public void onCatalogReloaded() {
                handleCatalogReloaded();
            }

            @Override
            public void onVodReloaded() {
                if (vodTab != null) vodTab.onSourcesReloaded();
            }

            @Override
            public void onThemeChanged() {
                AppTheme.apply(MainActivity.this);
                rethemeToSettings = true;
                recreate();
            }

            @Override
            public void onExitToNav() {
                if (vodTab != null) vodTab.focusNavSelection();
            }
        });

        vodTab.attachTabs(liveTab, settingsTab);
        setContentView(vodTab, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        vodTab.restoreInitialMode();
        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_RETHEME_SETTINGS, false)) {
            // 切换主题后重建：重新进入设置页，保持原来的浏览位置
            rethemeToSettings = false;
            vodTab.showSettingsMode();
        }
        handleOpenDownloadsIntent(getIntent());
        handleLiveModeIntent(getIntent());
        vodTab.post(new Runnable() {
            @Override
            public void run() {
                if (vodTab != null) applyInsetsFromDecor();
            }
        });
    }

    /**
     * 沉浸式：内容铺满整块屏幕（含状态栏、刘海、手势条区域），状态栏 / 导航栏完全透明，
     * 由页面自己的深蓝渐变背景从左上角一直铺到状态栏底部；内容再用 insets 避开遮挡。
     */
    private void setupImmersiveWindow() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.setBackgroundDrawable(new ColorDrawable(AppTheme.c(0xFF0B0E14)));
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            w.setAttributes(lp);
        } else {
            View decor = w.getDecorView();
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
        }
        View decorView = w.getDecorView();
        if (AppTheme.light()) {
            // 浅色主题：状态栏 / 导航栏使用深色图标，避免白色图标融进浅色背景
            int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) lightFlags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decorView.setSystemUiVisibility(decorView.getSystemUiVisibility() | lightFlags);
        }
        decorView.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int l, t, r, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = i.left;
                    t = i.top;
                    r = i.right;
                    b = i.bottom;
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
                if (vodTab != null) vodTab.applyWindowInsets(l, t, r, b);
                return insets;
            }
        });
        w.getDecorView().requestApplyInsets();
    }

    /** Re-reads the decor insets (eg. after a configuration change that did not re-dispatch them). */
    private void applyInsetsFromDecor() {
        if (vodTab == null) return;
        if (Build.VERSION.SDK_INT >= 23) vodTab.requestApplyInsets();
    }

    @Override
    protected void onResume() {
        super.onResume();
        vodTab.onHomeResumed();
        if (settingsTab != null) settingsTab.onHostResumed();
        // 退到后台再回来时若仍停留在搜索结果对应的详情页，不抢弹搜索窗；详情 → 返回列表由 onReturnToSearch 恢复
        if (restoreSearchOnResume) {
            restoreSearchOnResume = false;
            if (hasHiddenSearch() && vodTab != null && !vodTab.isDetailVisible()) searchDlg.showAgainAtResult();
        }
    }

    @Override
    protected void onPause() {
        // 离开应用时记下被隐藏的搜索结果；返回时由 onResume 视所在页面决定是否恢复
        if (hasHiddenSearch() && vodTab != null && !vodTab.isDetailVisible()) restoreSearchOnResume = true;
        vodTab.onHomePaused();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_RETHEME_SETTINGS, rethemeToSettings);
    }

    /** Rotation on phones (configChanges keeps the activity alive): re-apply responsive layouts. */
    /** 点击更新通知「点按安装」进入：拉起系统安装器安装已下载的 APK。 */
    private void handleUpdateIntent(Intent intent) {
        if (intent == null) return;
        if (UpdateDownloadService.ACTION_INSTALL_UPDATE.equals(intent.getAction())) {
            intent.setAction(null);
            AppUpdater.get(this).installDownloaded();
        }
    }

    /** 点击下载完成通知「已下载完成」进入：切到「下载」栏目并聚焦首个下载任务。 */
    private void handleOpenDownloadsIntent(Intent intent) {
        if (intent == null || vodTab == null) return;
        if (VodDownloadService.ACTION_OPEN_DOWNLOADS.equals(intent.getAction())) {
            intent.setAction(null);
            restoreSearchOnResume = false;
            if (hasHiddenSearch()) {
                SearchDialog d = searchDlg;
                searchDlg = null;
                try {
                    d.dismiss();
                } catch (Throwable ignored) {}
            }
            vodTab.openDownloadsFromOutside();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleUpdateIntent(intent);
        handleOpenDownloadsIntent(intent);
        handleLiveModeIntent(intent);
    }

    /** 电视端「直播模式」开机自启：收到 BootReceiver 的标记后直接进入「直播」界面。 */
    private void handleLiveModeIntent(Intent intent) {
        if (intent == null || vodTab == null) return;
        if (!intent.getBooleanExtra(BootReceiver.EXTRA_LIVE_MODE, false)) return;
        intent.removeExtra(BootReceiver.EXTRA_LIVE_MODE);
        restoreSearchOnResume = false;
        vodTab.enterLive(true);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 跟随系统：系统深色 / 浅色切换时整个界面需要重建以套用新主题（2027新年主题固定，不随系统重建）
        if (PlayerPalette.resolve(this).kind != AppTheme.kind()) {
            rethemeToSettings = settingsTab != null && vodTab != null && vodTab.isSettingsMode();
            recreate();
            return;
        }
        // 搜索弹窗按竖屏尺寸布局：旋转后关闭，避免卡片被裁切
        if (searchDlg != null) {
            try {
                searchDlg.dismiss();
            } catch (Throwable ignored) {}
            searchDlg = null;
        }
        restoreSearchOnResume = false;
        if (vodTab != null) {
            vodTab.onConfigChanged();
            vodTab.post(new Runnable() {
                @Override
                public void run() {
                    applyInsetsFromDecor();
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PLAYER) {
            if (resultCode == RESULT_OK && data != null) {
                String id = data.getStringExtra(PlayerActivity.EXTRA_CHANNEL_ID);
                int idx = repo.indexOfId(id);
                if (idx >= 0) {
                    liveTab.setChannelFromOutside(idx);
                }
            }
            // 电视端：从全屏直播返回后，焦点回到当前栏目的胶囊（视频 → 栏目）
            if (vodTab != null) vodTab.onLivePlayerClosed();
        } else if (requestCode == REQ_VOD_PLAYER) {
            // 影视播放器关闭：电视端收起详情并把焦点交给栏目胶囊（视频 → 栏目）
            if (vodTab != null) vodTab.onVideoPlayerClosed();
        } else if (requestCode == SettingsTabView.REQ_DOWNLOAD_DIR && settingsTab != null) {
            settingsTab.onDownloadDirActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (vodTab != null) vodTab.onStoragePermissionResult(requestCode);
        if (settingsTab != null) settingsTab.onStoragePermissionResult(requestCode);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // 电视端：遥控器「菜单」键随时快速唤起搜索弹窗（手机端无此键，保持原行为）。
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_MENU
                && event.getRepeatCount() == 0
                && !Ui.isCompact(this)) {
            openSearch();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (vodTab.handleBack()) {
            exitArmedUntil = 0L;
            // 从详情页 / 设置等返回首页时，不再弹出被隐藏的搜索结果
            if (hasHiddenSearch()) {
                restoreSearchOnResume = false;
                SearchDialog d = searchDlg;
                searchDlg = null;
                try {
                    d.dismiss();
                } catch (Throwable ignored) {}
            }
            return;
        }
        if (!Ui.isCompact(this)) {
            // 电视端返回层级：视频 → 栏目 → 搜索 → 退出提示 → 退出。
            // 焦点已在顶部「搜索 / 当前源」时 handleBack 返回 false：第一次提示，2.5 秒内再按一次退出。
            long now = SystemClock.uptimeMillis();
            if (exitArmedUntil != 0L && now < exitArmedUntil) {
                exitArmedUntil = 0L;
                super.onBackPressed();
            } else {
                exitArmedUntil = now + EXIT_CONFIRM_MS;
                Ui.toast(this, "再按一次退出程序");
            }
            return;
        }
        exitArmedUntil = 0L;
        if (vodTab.isLiveMode()) {
            super.onBackPressed();
            return;
        }
        // Grid (or any non-live home screen) BACK → 直播 (phone behaviour kept).
        vodTab.enterLive(true);
    }

    // ------------------------------------------------------------------ actions

    private void openFullscreen(Channel channel) {
        if (channel == null) return;
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channel.id);
        startActivityForResult(i, REQ_PLAYER);
    }

    /** Switch to the 直播 menu with the chosen channel previewing; focus to preview or live default. */
    private void openChannelInLive(final Channel channel, final boolean focusPreview) {
        if (channel == null) return;
        int idx = repo.indexOfId(channel.id);
        if (idx < 0) return;
        liveTab.setChannelFromOutside(idx);
        vodTab.enterLive(false);
        liveTab.post(new Runnable() {
            @Override
            public void run() {
                if (focusPreview) liveTab.focusPreview();
                else liveTab.focusDefault();
            }
        });
    }

    /** Open a 影视 detail from global search: leave any mode and show its episode list. */
    private void openVodFromSearch(VodSource source, VodItem item) {
        if (source == null || item == null) return;
        vodTab.openDetailFromOutside(source, item);
        vodTab.focusDefault();
    }

    private SearchDialog searchDlg;
    /** onPause 时存在被隐藏的搜索结果弹窗 → onResume 时恢复。 */
    private boolean restoreSearchOnResume = false;

    /** 搜索结果弹窗被 hide() 隐藏但尚未 dismiss（已进入详情 / 播放）。不依赖 isShowing()。 */
    private boolean hasHiddenSearch() {
        return searchDlg != null && searchDlg.isHiddenForPick();
    }

    private void openSearch() {
        if (searchDlg != null) {
            if (searchDlg.isVisibleNow()) return;
            if (searchDlg.isHiddenForPick()) {
                // 处于详情 / 播放流程中再次唤起搜索：直接恢复原结果弹窗
                searchDlg.showAgainAtResult();
                return;
            }
            // 残留的隐藏弹窗：先彻底关闭再重新打开（Android 9 上 isShowing() 可能残留为 true）
            SearchDialog old = searchDlg;
            searchDlg = null;
            try {
                old.dismiss();
            } catch (Throwable ignored) {}
        }
        SearchDialog dlg = new SearchDialog(this, vodRepo,
                new SearchDialog.OnVodPicked() {
                    @Override
                    public void onPicked(VodSource source, VodItem item) {
                        openVodFromSearch(source, item);
                    }
                });
        searchDlg = dlg;
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface dialog) {
                if (searchDlg == dialog) {
                    searchDlg = null;
                    restoreSearchOnResume = false;
                }
            }
        });
        dlg.show();
    }

    private void handleCatalogReloaded() {
        liveTab.onCatalogReloaded(liveTab.getCurrentIndex());
        settingsTab.refreshRows();
        Ui.toast(this, "直播源已刷新 · " + repo.size() + " 个频道 / " + repo.totalLines() + " 条线路");
    }
}
