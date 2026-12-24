package com.livetv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

/**
 * Single-page 云视界 home host. {@link VodTabView} draws the whole home (header logo + 当前源 /
 * 刷新 / 搜索 chips, 推荐 / 电影 / 电视剧 / 综艺 / 动漫 / 全部分类 / 直播 / 我的源 / 设置 pills,
 * grid, 继续观看, 我的源, inline detail + player hand-off). The existing {@link LiveTabView} and
 * {@link SettingsTabView} are embedded behind the 直播 / 设置 pills.
 *
 * This activity only wires global search, fullscreen live playback, settings callbacks and BACK:
 * detail → grid, 设置 → grid, 我的源 → grid, grid → 直播, 直播 → exit.
 */
public class MainActivity extends Activity {

    private static final int REQ_PLAYER = 1001;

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
        setupImmersiveWindow();
        repo = ChannelRepository.get(this);
        vodRepo = VodRepository.get(this);
        prefs = new PlaybackPrefs(this);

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
            public void onExitToNav() {
                if (vodTab != null) vodTab.focusNavSelection();
            }
        });

        vodTab.attachTabs(liveTab, settingsTab);
        setContentView(vodTab, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        vodTab.restoreInitialMode();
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
        w.setBackgroundDrawable(new ColorDrawable(0xFF0B0E14));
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
        w.getDecorView().setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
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
    }

    @Override
    protected void onPause() {
        vodTab.onHomePaused();
        super.onPause();
    }

    /** Rotation on phones (configChanges keeps the activity alive): re-apply responsive layouts. */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 搜索弹窗按竖屏尺寸布局：旋转后关闭，避免卡片被裁切
        if (searchDlg != null) {
            try {
                searchDlg.dismiss();
            } catch (Throwable ignored) {}
            searchDlg = null;
        }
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
        if (requestCode == REQ_PLAYER && resultCode == RESULT_OK && data != null) {
            String id = data.getStringExtra(PlayerActivity.EXTRA_CHANNEL_ID);
            int idx = repo.indexOfId(id);
            if (idx >= 0) {
                liveTab.setChannelFromOutside(idx);
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Reliable DOWN-out of 设置's last row: the ScrollView would otherwise keep the key and
        // leave focus trapped at the bottom; hand it to the 设置 pill instead.
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && vodTab != null && vodTab.isSettingsMode() && settingsTab.isLastRowFocused()) {
            vodTab.focusNavSelection();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (vodTab.handleBack()) return;
        if (vodTab.isLiveMode()) {
            super.onBackPressed();
            return;
        }
        // Grid (or any non-live home screen) BACK → 直播, same as the old bottom-nav behaviour.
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

    private void openSearch() {
        if (searchDlg != null && searchDlg.isShowing()) return;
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
                if (searchDlg == dialog) searchDlg = null;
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
