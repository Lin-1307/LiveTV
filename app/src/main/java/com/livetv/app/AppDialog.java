package com.livetv.app;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * App-styled dialogs (navy glass card, accent focus ring, rounded pills) used everywhere instead of
 * the stock Material AlertDialog: single-choice pickers, messages and URL input.
 * Works with both touch and D-pad / OK / BACK.
 */
public final class AppDialog extends Dialog {

    public interface OnChoice {
        void onChoice(int which);
    }

    public interface OnText {
        void onText(String text);
    }

    /** 影视下载选集回调：selected[i] 表示第 i 集是否勾选。 */
    public interface OnEpisodes {
        void onEpisodes(boolean[] selected);
    }

    /** 选集弹窗里每集的状态（用于展示与是否可勾选）。 */
    public static final int EP_READY = 0;   // 未下载，可勾选
    public static final int EP_DONE = 1;    // 已下载，不可勾选
    public static final int EP_ACTIVE = 2;  // 下载中 / 排队中，不可勾选
    public static final int EP_FAILED = 3;  // 之前失败，可勾选重试
    public static final int EP_INVALID = 4; // 无有效地址，不可勾选

    private final Context c;
    private final boolean compact;
    private final DisplayMetrics dm;
    private final PlayerPalette pal;
    /** 长文本弹窗的滚动正文；遥控器上下键在 Dialog 层直接翻页，不依赖正文自身获得焦点。 */
    private MaxScrollView scrollBody;
    /** 弹窗显示后需要落焦点的控件（窗口真正拿到焦点时再补一次 requestFocus）。 */
    private View pendingFocus;

    /**
     * 弹窗内文字尺寸：电视端不做额外的 1.2× 放大（Ui.textSize 只保留基准大小），避免放大后的正文超出卡片被裁切；
     * 手机端按传入尺寸原样使用（并跟随系统字体大小）。
     */
    private float dsp(float sp) {
        return compact ? sp : sp / Ui.TV_FONT_SCALE;
    }

    private AppDialog(Context c) {
        super(c, android.R.style.Theme_Translucent_NoTitleBar);
        this.c = c;
        this.compact = Ui.isCompact(c);
        this.dm = c.getResources().getDisplayMetrics();
        this.pal = PlayerPalette.forDialog(c);
    }

    // ================================================================ public builders

    /** Single-choice list with a check mark on the current item. */
    public static AppDialog singleChoice(Context c, String title, String[] labels, int checked, final OnChoice onChoice) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 600);
        d.addHeader(card, title);

        final int n = labels == null ? 0 : labels.length;
        int checkedIndex = (checked >= 0 && checked < n) ? checked : 0;
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout[] rows = new LinearLayout[n];
        int rowH = Ui.dp(c, 48);
        int gap = Ui.dp(c, 7);
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final boolean selected = i == checked;
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(d.pal.dialogRowBg(c));
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            row.setMinimumHeight(rowH);
            row.setFocusable(true);
            row.setClickable(true);
            row.setSelected(selected);

            TextView mark = Ui.tv(c, selected ? "✓" : "", d.dsp(16f), d.pal.accent, 700);
            mark.setGravity(Gravity.CENTER);
            mark.setIncludeFontPadding(false);
            mark.setTextColor(d.rowTextColor(selected, true));
            mark.setDuplicateParentStateEnabled(true);
            row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 24), LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView label = Ui.tv(c, labels[i] == null ? "" : labels[i], d.dsp(14.5f),
                    selected ? d.pal.text : d.pal.soft, selected ? 600 : 500);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setTextColor(d.rowTextColor(selected, false));
            // 跟随行的聚焦状态切换文字颜色（遥控器聚焦时行背景为高亮色，文字需变为深色才清晰）
            label.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            llp.leftMargin = Ui.dp(c, 6);
            row.addView(label, llp);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                    if (onChoice != null) onChoice.onChoice(idx);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < n - 1) rlp.bottomMargin = gap;
            list.addView(row, rlp);
            rows[i] = row;
        }

        int maxH = d.bodyMaxHeight(0.55f, d.compact ? 230 : 280);
        MaxScrollView sv = new MaxScrollView(c, maxH);
        sv.addView(list, new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = Ui.dp(c, 12);
        card.addView(sv, svlp);

        LinearLayout btns = d.addButtonRow(card);
        TextView cancel = d.makeButton("取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        btns.addView(cancel);

        d.showWith(root, n > 0 ? rows[checkedIndex] : cancel, false, false);
        return d;
    }

    /**
     * 影视下载选集弹窗：剧集列表可逐集勾选 / 取消（默认勾选全部可下载剧集），顶部提供「全选 / 清空」快捷操作，
     * 已下载 / 下载中的剧集只展示状态不可勾选。底部「开始下载 (N 集)」实时显示已选数量。
     * 手机触屏与电视遥控器（方向键 + OK）均可操作。
     */
    public static AppDialog episodePicker(Context c, String title, String subtitle,
                                         String[] labels, String[] states, final int[] status,
                                         final OnEpisodes onOk) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 620);
        d.addHeader(card, title);

        final int n = labels == null ? 0 : labels.length;
        TextView sub = Ui.tv(c, subtitle == null ? "" : subtitle, d.dsp(12.5f), d.pal.muted, 400);
        sub.setLineSpacing(Ui.dp(c, 3), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(c, 8);
        card.addView(sub, subLp);

        final boolean[] selectable = new boolean[n];
        final boolean[] selected = new boolean[n];
        int initCount = 0;
        for (int i = 0; i < n; i++) {
            int st = status != null && i < status.length ? status[i] : EP_READY;
            selectable[i] = st == EP_READY || st == EP_FAILED;
            selected[i] = selectable[i];
            if (selected[i]) initCount++;
        }
        final int[] count = new int[]{initCount};
        final TextView[] okHolder = new TextView[1];

        // 快捷选择行：全选 / 清空 / 已选数量
        LinearLayout quick = new LinearLayout(c);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qlp.topMargin = Ui.dp(c, 12);
        card.addView(quick, qlp);
        final TextView allBtn = d.makeQuickChip("全选");
        final TextView noneBtn = d.makeQuickChip("清空");
        quick.addView(allBtn);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = Ui.dp(c, 8);
        quick.addView(noneBtn, nlp);
        final TextView countView = Ui.tv(c, "", d.dsp(12.5f), d.pal.soft, 500);
        countView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(c, 10);
        quick.addView(countView, clp);

        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout[] rows = new LinearLayout[n];
        final TextView[] marks = new TextView[n];
        final TextView[] labelViews = new TextView[n];
        final TextView[] stateViews = new TextView[n];
        int gap = Ui.dp(c, 6);
        View firstSelectable = null;
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final int st = status != null && i < status.length ? status[i] : EP_READY;
            final boolean canPick = selectable[i];
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(d.pal.dialogRowBg(c));
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10));
            row.setMinimumHeight(Ui.dp(c, 46));
            row.setFocusable(canPick);
            row.setClickable(canPick);
            row.setFocusableInTouchMode(false);

            TextView mark = Ui.tv(c, "", d.dsp(15f), d.pal.accent, 700);
            mark.setGravity(Gravity.CENTER);
            mark.setIncludeFontPadding(false);
            mark.setDuplicateParentStateEnabled(true);
            row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 24), LinearLayout.LayoutParams.WRAP_CONTENT));
            marks[i] = mark;

            TextView label = Ui.tv(c, labels[i] == null ? "" : labels[i], d.dsp(14.5f), d.pal.text, 500);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            llp.leftMargin = Ui.dp(c, 6);
            row.addView(label, llp);
            labelViews[i] = label;

            String stateText = states != null && i < states.length && states[i] != null ? states[i] : "";
            TextView stv = Ui.tv(c, stateText, d.dsp(12f), d.pal.muted, 500);
            stv.setSingleLine(true);
            stv.setDuplicateParentStateEnabled(true);
            if (!stateText.isEmpty()) {
                LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                slp2.leftMargin = Ui.dp(c, 10);
                row.addView(stv, slp2);
            }
            stateViews[i] = stv;

            if (canPick) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        selected[idx] = !selected[idx];
                        d.stylePickRow(rows[idx], marks[idx], labelViews[idx], stateViews[idx], selected[idx], st, true);
                        d.syncPickCount(countView, okHolder[0], selected, selectable, count);
                    }
                });
                if (firstSelectable == null) firstSelectable = row;
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < n - 1) rlp.bottomMargin = gap;
            list.addView(row, rlp);
            rows[i] = row;
        }

        int maxH = d.bodyMaxHeight(d.compact ? 0.46f : 0.5f, d.compact ? 300 : 280);
        MaxScrollView sv = new MaxScrollView(c, maxH);
        sv.addView(list, new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = Ui.dp(c, 10);
        card.addView(sv, svlp);

        LinearLayout btns = d.addButtonRow(card);
        TextView cancel = d.makeButton("取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        btns.addView(cancel);
        final TextView ok = d.makeButton("开始下载", true);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = Ui.dp(c, 10);
        btns.addView(ok, olp);
        okHolder[0] = ok;

        allBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (int i = 0; i < n; i++) {
                    if (!selectable[i]) continue;
                    selected[i] = true;
                    int st = status != null && i < status.length ? status[i] : EP_READY;
                    d.stylePickRow(rows[i], marks[i], labelViews[i], stateViews[i], true, st, true);
                }
                d.syncPickCount(countView, okHolder[0], selected, selectable, count);
            }
        });
        noneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (int i = 0; i < n; i++) {
                    if (!selectable[i]) continue;
                    selected[i] = false;
                    int st = status != null && i < status.length ? status[i] : EP_READY;
                    d.stylePickRow(rows[i], marks[i], labelViews[i], stateViews[i], false, st, true);
                }
                d.syncPickCount(countView, okHolder[0], selected, selectable, count);
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (count[0] <= 0) {
                    Ui.toast(c, "请先勾选要下载的剧集");
                    return;
                }
                d.dismiss();
                if (onOk != null) onOk.onEpisodes(selected.clone());
            }
        });

        for (int i = 0; i < n; i++) {
            int st = status != null && i < status.length ? status[i] : EP_READY;
            d.stylePickRow(rows[i], marks[i], labelViews[i], stateViews[i], selected[i], st, selectable[i]);
        }
        d.syncPickCount(countView, ok, selected, selectable, count);
        View focus = firstSelectable != null ? firstSelectable : ok;
        d.showWith(root, focus, false, false);
        return d;
    }

    private TextView makeQuickChip(String text) {
        TextView b = new TextView(c);
        b.setText(text);
        Ui.textSize(b, dsp(12.5f));
        b.setTypeface(Ui.font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, 16), Ui.dp(c, 7), Ui.dp(c, 16), Ui.dp(c, 7));
        b.setFocusable(true);
        b.setClickable(true);
        b.setFocusableInTouchMode(false);
        b.setBackground(pal.secondaryBtnBg(c));
        b.setTextColor(pal.secondaryBtnText());
        VodTheme.attachFocusScale(b, 1.05f, 0f);
        return b;
    }

    private void stylePickRow(LinearLayout row, TextView mark, TextView label, TextView stateView,
                              boolean selected, int status, boolean selectable) {
        if (row == null) return;
        row.setSelected(selected);
        if (selectable) {
            mark.setText(selected ? "✓" : "○");
            mark.setTextColor(pickRowText(selected ? pal.accent : pal.muted));
            label.setTextColor(pickRowText(selected ? pal.text : pal.soft));
            label.setTypeface(Ui.font(c, selected ? 600 : 500));
        } else {
            mark.setText(status == EP_DONE ? "✓" : "");
            mark.setTextColor(pickRowText(pal.muted));
            label.setTextColor(pickRowText(pal.muted));
            label.setTypeface(Ui.font(c, 400));
        }
        if (stateView != null && stateView.getText().length() > 0) {
            int col = pal.muted;
            if (status == EP_DONE) col = pal.accent;
            else if (status == EP_ACTIVE) col = pal.soft;
            else if (status == EP_FAILED) col = 0xFFFFB74D;
            stateView.setTextColor(pickRowText(col));
        }
    }

    /** 选集行内文字颜色：默认用各自颜色，所在行被遥控器聚焦 / 按下时统一变为高亮背景上的深色。 */
    private ColorStateList pickRowText(int normal) {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{pal.accentDark, pal.accentDark, normal});
    }

    private void syncPickCount(TextView countView, TextView ok, boolean[] selected, boolean[] selectable, int[] count) {
        int n = 0;
        for (int i = 0; i < selected.length; i++) {
            if (i < selectable.length && selectable[i] && selected[i]) n++;
        }
        count[0] = n;
        if (countView != null) countView.setText("已选 " + n + " 集");
        if (ok != null) ok.setText(n > 0 ? "开始下载 (" + n + " 集)" : "开始下载");
    }

    /** Scrollable message dialog (e.g. 关于云视TV). */
    public static AppDialog message(Context c, String title, String message, String positiveLabel, final Runnable onPositive) {
        return messageImpl(c, title, message, positiveLabel, onPositive, false);
    }

    /**
     * Scrollable long-text dialog (用户协议与免责声明): on TV the scroll area itself takes focus
     * first so D-pad / OK page through the text; once the end is reached DOWN moves to 知道了.
     */
    public static AppDialog messageScrollable(Context c, String title, String message, String positiveLabel, final Runnable onPositive) {
        return messageImpl(c, title, message, positiveLabel, onPositive, true);
    }

    private static AppDialog messageImpl(Context c, String title, String message, String positiveLabel, final Runnable onPositive, boolean dpadScroll) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 560);
        d.addHeader(card, title);

        TextView body = Ui.multiTv(c, message == null ? "" : message, d.dsp(d.compact ? 14f : 14.5f), d.pal.soft, 400);
        body.setLineSpacing(Ui.dp(c, 4), 1f);
        // 电视端所有长文本弹窗都可遥控器上下键翻页：较长的更新说明 / 免责声明不会再被卡片裁掉。
        // 滚动由 Dialog.dispatchKeyEvent 直接处理，初始焦点始终落在「知道了」按钮上，避免正文区拿不到焦点。
        int maxH = d.bodyMaxHeight(d.compact ? 0.56f : 0.68f, d.compact ? 230 : 200);
        MaxScrollView sv = new MaxScrollView(c, maxH);
        d.scrollBody = sv;
        sv.addView(body, new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = Ui.dp(c, 12);
        card.addView(sv, svlp);

        LinearLayout btns = d.addButtonRow(card);
        TextView ok = d.makeButton(positiveLabel == null || positiveLabel.isEmpty() ? "知道了" : positiveLabel, true);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (onPositive != null) onPositive.run();
            }
        });
        btns.addView(ok);

        d.showWith(root, ok, false, false);
        return d;
    }

    /** 当前是否还没有任何子控件拿到焦点（焦点落在窗口装饰 / 根容器 / 空）。 */
    private boolean isWindowFocusPending() {
        View cur = getCurrentFocus();
        if (cur == null) return true;
        return !(cur instanceof TextView) && cur == getWindow().getDecorView();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pendingFocus != null && !pendingFocus.hasFocus()) pendingFocus.requestFocus();
    }

    /**
     * 长文本弹窗的遥控器翻页：上下键 / 翻页键先滚动正文，滚到顶或底后把按键交还系统焦点导航
     * （电视上按 ↓ 读完全文后自然落到「知道了」，手机上滚动到底后 ↑ 也可回到按钮）。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && pendingFocus != null
                && !pendingFocus.hasFocus() && isWindowFocusPending()
                && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
            // 兜底：个别机型窗口焦点回调晚于首次按键，确定键先用于落焦点而不是误触遮罩
            pendingFocus.requestFocus();
            return true;
        }
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && scrollBody != null && scrollBody.isAttachedToWindow()) {
            int kc = event.getKeyCode();
            boolean down = kc == KeyEvent.KEYCODE_DPAD_DOWN || kc == KeyEvent.KEYCODE_PAGE_DOWN;
            boolean up = kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_PAGE_UP;
            int dir = down ? 1 : (up ? -1 : 0);
            if (dir != 0 && scrollBody.canScrollVertically(dir)) {
                int viewport = scrollBody.getHeight() - scrollBody.getPaddingTop() - scrollBody.getPaddingBottom();
                int step = Math.max(Ui.dp(c, 24), (int) (viewport * 0.72f));
                scrollBody.smoothScrollBy(0, dir * step);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** Single-line input dialog with hint text and 取消 / positive buttons. */
    public static AppDialog input(Context c, String title, String hint, String initial, String positiveLabel,
                                  String help, final OnText onText) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 600);
        d.addHeader(card, title);

        final EditText input = new EditText(c);
        input.setSingleLine(true);
        Ui.textSize(input, d.dsp(d.compact ? 14.5f : 15f));
        input.setTextColor(d.pal.text);
        input.setHintTextColor(d.pal.faint);
        input.setHint(hint == null ? "" : hint);
        input.setTypeface(Ui.font(c, 400));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setBackground(d.pal.dialogInputBg(c));
        input.setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
        input.setFocusable(true);
        input.setFocusableInTouchMode(true);
        if (initial != null && !initial.isEmpty()) {
            input.setText(initial);
            input.setSelection(initial.length());
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(c, 14);
        card.addView(input, ilp);

        if (help != null && !help.isEmpty()) {
            TextView helpView = Ui.tv(c, help, d.dsp(12f), d.pal.muted, 400);
            helpView.setLineSpacing(Ui.dp(c, 3), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(c, 10);
            card.addView(helpView, hlp);
        }

        LinearLayout btns = d.addButtonRow(card);
        TextView cancel = d.makeButton("取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.hideKeyboard(input);
                d.dismiss();
            }
        });
        btns.addView(cancel);
        final TextView ok = d.makeButton(positiveLabel == null || positiveLabel.isEmpty() ? "确定" : positiveLabel, true);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = Ui.dp(c, 10);
        btns.addView(ok, olp);

        final Runnable submit = new Runnable() {
            @Override
            public void run() {
                Editable e = input.getText();
                String text = e == null ? "" : e.toString().trim();
                if (text.isEmpty()) {
                    Ui.toast(c, "请输入配置地址");
                    input.requestFocus();
                    return;
                }
                d.hideKeyboard(input);
                d.dismiss();
                if (onText != null) onText.onText(text);
            }
        };
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submit.run();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    submit.run();
                    return true;
                }
                return false;
            }
        });
        input.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    // Single-line EditText swallows D-pad DOWN for cursor movement; hand focus to 导入 instead.
                    d.hideKeyboard(input);
                    ok.requestFocus();
                    return true;
                }
                return false;
            }
        });

        boolean hasInitial = initial != null && !initial.isEmpty();
        View focusTarget = hasInitial ? ok : input;
        d.showWith(root, focusTarget, true, !hasInitial && d.compact);
        return d;
    }

    // ================================================================ construction helpers

    private FrameLayout newRoot() {
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        // 只负责点空白关闭：不能自己成为焦点（否则初始焦点落空时，遥控器按下确定会误触遮罩直接关掉弹窗）
        root.setFocusable(false);
        root.setFocusableInTouchMode(false);
        return root;
    }

    private LinearLayout createCard(FrameLayout root, int widthDp) {
        int padH = Ui.dp(c, compact ? 16 : 24);
        int padV = Ui.dp(c, compact ? 14 : 20);
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(pal.dialogCardBg(c));
        card.setPadding(padH, padV, padH, padV);
        card.setClickable(true);
        // 卡片只拦截点击（防止穿透到遮罩关闭弹窗），自身不参与焦点导航
        card.setFocusable(false);
        card.setFocusableInTouchMode(false);
        // 保持默认的 clipChildren=true：卡片关闭裁剪会把 RenderNode.setClipToBounds(false) 传给子视图
        // （Android 14+），导致滚动区域里的长文本溢出并盖住弹窗标题与按钮。
        card.setClipChildren(true);
        card.setClipToPadding(true);
        int w = Math.min(Ui.dp(c, widthDp), dm.widthPixels - Ui.dp(c, compact ? 28 : 120));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w,
                LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(card, lp);
        return card;
    }

    private void addHeader(LinearLayout card, String title) {
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(head, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View bar = new View(c);
        bar.setBackground(Ui.round(pal.accent, 2, c));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18));
        blp.rightMargin = Ui.dp(c, 10);
        head.addView(bar, blp);

        TextView titleView = Ui.tv(c, title == null ? "" : title, dsp(compact ? 18f : 19.5f), pal.text, 700);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = Ui.tv(c, "✕", dsp(13f), pal.muted, 600);
        close.setGravity(Gravity.CENTER);
        close.setIncludeFontPadding(false);
        close.setFocusable(true);
        close.setClickable(true);
        close.setBackground(closeBg());
        close.setTextColor(closeTextColor());
        close.setPadding(Ui.dp(c, 9), Ui.dp(c, 7), Ui.dp(c, 9), Ui.dp(c, 7));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(c, 12);
        head.addView(close, clp);
    }

    private LinearLayout addButtonRow(LinearLayout card) {
        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, compact ? 14 : 18);
        card.addView(btns, blp);
        return btns;
    }

    private TextView makeButton(String text, boolean primary) {
        TextView b = new TextView(c);
        b.setText(text);
        Ui.textSize(b, dsp(14.5f));
        b.setTypeface(Ui.font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(Ui.dp(c, 88));
        b.setPadding(Ui.dp(c, 22), Ui.dp(c, 11), Ui.dp(c, 22), Ui.dp(c, 11));
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(primary ? pal.primaryBtnBg(c) : pal.secondaryBtnBg(c));
        b.setTextColor(primary ? ColorStateList.valueOf(pal.accentDark) : pal.secondaryBtnText());
        VodTheme.attachFocusScale(b, 1.04f, 0f);
        return b;
    }

    private int bodyMaxHeight(float fraction, int reservedDp) {
        int maxH = Math.min((int) (dm.heightPixels * fraction), dm.heightPixels - Ui.dp(c, reservedDp));
        return Math.max(Ui.dp(c, 96), maxH);
    }

    private void showWith(View root, View focus, boolean adjustResize, boolean showIme) {
        setContentView(root);
        setCancelable(true);
        setCanceledOnTouchOutside(true);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.dimAmount = AppTheme.light() ? 0.42f : 0.72f;
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                        ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            if (Build.VERSION.SDK_INT >= 30) {
                // 沉浸式全屏：状态栏 / 导航栏区域也由弹窗自己铺底，避免浅色主题下弹窗打开时系统栏变黑
                // （输入框弹窗仍让出输入法高度，卡片居中在键盘上方）
                lp.setFitInsetsTypes(adjustResize ? WindowInsets.Type.ime() : 0);
                w.setDecorFitsSystemWindows(false);
            } else {
                View decor = w.getDecorView();
                decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            }
            if (adjustResize) {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            }
            w.setAttributes(lp);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) {
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            }
            boolean light = AppTheme.light();
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctl = w.getInsetsController();
                if (ctl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctl.setSystemBarsAppearance(light ? mask : 0, mask);
                }
            } else {
                View decor = w.getDecorView();
                int vis = decor.getSystemUiVisibility();
                if (light) {
                    vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    vis &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
                }
                decor.setSystemUiVisibility(vis);
            }
        }
        show();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
        pendingFocus = focus;
        if (focus != null) {
            // show() 刚返回时窗口往往还没完成附着，直接 requestFocus 会失败；post 一次 + onWindowFocusChanged 再补一次
            focus.requestFocus();
            final View target = focus;
            target.post(new Runnable() {
                @Override
                public void run() {
                    if (pendingFocus == target && !target.hasFocus()) target.requestFocus();
                }
            });
        }
        if (showIme && focus != null) {
            final View target = focus;
            target.postDelayed(new Runnable() {
                @Override
                public void run() {
                    showKeyboard(target);
                }
            }, 140L);
        }
    }

    // ================================================================ drawables / colors

    private ColorStateList rowTextColor(boolean selected, boolean mark) {
        return pal.dialogRowText(selected, mark);
    }

    private StateListDrawable closeBg() {
        return pal.dialogCloseBg(c);
    }

    private ColorStateList closeTextColor() {
        return pal.dialogCloseText();
    }

    // ================================================================ misc

    private void hideKeyboard(View v) {
        try {
            InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private void showKeyboard(View v) {
        try {
            InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
        } catch (Throwable ignored) {}
    }

    /** ScrollView with a maximum height instead of always filling its cap. */
    private static final class MaxScrollView extends ScrollView {
        private final int maxHeight;

        MaxScrollView(Context c, int maxHeight) {
            super(c);
            this.maxHeight = maxHeight;
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_NEVER);
            setFocusable(false);
            setClipChildren(true);
            setClipToPadding(true);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int cap = maxHeight;
            if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                cap = Math.min(cap, MeasureSpec.getSize(heightMeasureSpec));
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Math.max(0, cap), MeasureSpec.AT_MOST));
        }
    }
}
