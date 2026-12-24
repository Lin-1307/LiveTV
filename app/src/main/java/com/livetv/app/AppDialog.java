package com.livetv.app;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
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

    private final Context c;
    private final boolean compact;
    private final DisplayMetrics dm;

    private AppDialog(Context c) {
        super(c, android.R.style.Theme_Translucent_NoTitleBar);
        this.c = c;
        this.compact = Ui.isCompact(c);
        this.dm = c.getResources().getDisplayMetrics();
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
            row.setBackground(rowBg(c, selected));
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            row.setMinimumHeight(rowH);
            row.setFocusable(true);
            row.setClickable(true);
            row.setSelected(selected);

            TextView mark = Ui.tv(c, selected ? "✓" : "", 16f, VodTheme.ACCENT, 700);
            mark.setGravity(Gravity.CENTER);
            mark.setIncludeFontPadding(false);
            mark.setTextColor(rowTextColor(selected, true));
            row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 24), LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView label = Ui.tv(c, labels[i] == null ? "" : labels[i], 14.5f,
                    selected ? VodTheme.TEXT : VodTheme.SOFT, selected ? 600 : 500);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setTextColor(rowTextColor(selected, false));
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

    /** Scrollable message dialog (e.g. 关于云视界). */
    public static AppDialog message(Context c, String title, String message, String positiveLabel, final Runnable onPositive) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 560);
        d.addHeader(card, title);

        TextView body = Ui.tv(c, message == null ? "" : message, d.compact ? 14f : 14.5f, VodTheme.SOFT, 400);
        body.setLineSpacing(Ui.dp(c, 4), 1f);
        MaxScrollView sv = new MaxScrollView(c, d.bodyMaxHeight(0.56f, d.compact ? 230 : 270));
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

    /** Single-line input dialog with hint text and 取消 / positive buttons. */
    public static AppDialog input(Context c, String title, String hint, String initial, String positiveLabel,
                                  String help, final OnText onText) {
        final AppDialog d = new AppDialog(c);
        FrameLayout root = d.newRoot();
        LinearLayout card = d.createCard(root, 600);
        d.addHeader(card, title);

        final EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setTextSize(d.compact ? 14.5f : 15f);
        input.setTextColor(VodTheme.TEXT);
        input.setHintTextColor(VodTheme.FAINT);
        input.setHint(hint == null ? "" : hint);
        input.setTypeface(Ui.font(c, 400));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setBackground(inputBg(c));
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
            TextView helpView = Ui.tv(c, help, 12f, VodTheme.MUTED, 400);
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
        return root;
    }

    private LinearLayout createCard(FrameLayout root, int widthDp) {
        int padH = Ui.dp(c, compact ? 16 : 24);
        int padV = Ui.dp(c, compact ? 14 : 20);
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = Ui.gradientStroke(new int[]{0xFF172231, 0xFF11161F},
                GradientDrawable.Orientation.TOP_BOTTOM, 22, 0x332F4B6E, 1.2f, c);
        card.setBackground(bg);
        card.setPadding(padH, padV, padH, padV);
        card.setClickable(true);
        card.setClipChildren(false);
        card.setClipToPadding(false);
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
        bar.setBackground(Ui.round(VodTheme.ACCENT, 2, c));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18));
        blp.rightMargin = Ui.dp(c, 10);
        head.addView(bar, blp);

        TextView titleView = Ui.tv(c, title == null ? "" : title, compact ? 18f : 19.5f, VodTheme.TEXT, 700);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = Ui.tv(c, "✕", 13f, VodTheme.MUTED, 600);
        close.setGravity(Gravity.CENTER);
        close.setIncludeFontPadding(false);
        close.setFocusable(true);
        close.setClickable(true);
        close.setBackground(closeBg(c));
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
        b.setTextSize(14.5f);
        b.setTypeface(Ui.font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(Ui.dp(c, 88));
        b.setPadding(Ui.dp(c, 22), Ui.dp(c, 11), Ui.dp(c, 22), Ui.dp(c, 11));
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(primary ? VodTheme.primaryBtnBg(c) : VodTheme.secondaryBtnBg(c));
        b.setTextColor(primary ? ColorStateList.valueOf(VodTheme.ACCENT_DARK) : VodTheme.secondaryBtnText());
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
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.dimAmount = 0.72f;
            w.setAttributes(lp);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            if (adjustResize) {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            }
        }
        show();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
        if (focus != null) focus.requestFocus();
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

    private static StateListDrawable rowBg(Context c, boolean selected) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                VodTheme.stroke(VodTheme.ACCENT, 12, VodTheme.ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                VodTheme.stroke(VodTheme.ACCENT, 12, VodTheme.ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_selected},
                VodTheme.stroke(0xFF16283F, 12, VodTheme.ACCENT_SOFT, 1.4f, c));
        s.addState(new int[]{},
                VodTheme.stroke(0xFF171E29, 12, 0x14FFFFFF, 1f, c));
        return s;
    }

    private static ColorStateList rowTextColor(boolean selected, boolean mark) {
        int normal = mark ? (selected ? VodTheme.ACCENT : 0x00000000)
                : (selected ? VodTheme.TEXT : VodTheme.SOFT);
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{VodTheme.ACCENT_DARK, VodTheme.ACCENT_DARK, normal});
    }

    private static StateListDrawable inputBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(0xFF10151F, 12, VodTheme.ACCENT, 1.6f, c));
        s.addState(new int[]{},
                Ui.roundStroke(0xFF10151F, 12, 0x33FFFFFF, 1f, c));
        return s;
    }

    private static StateListDrawable closeBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(VodTheme.ACCENT, 10, VodTheme.ACCENT_RING, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(VodTheme.ACCENT, 10, VodTheme.ACCENT_RING, 1.6f, c));
        s.addState(new int[]{},
                Ui.roundStroke(VodTheme.PANEL2, 10, 0x14FFFFFF, 1f, c));
        return s;
    }

    private static ColorStateList closeTextColor() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{VodTheme.ACCENT_DARK, VodTheme.ACCENT_DARK, VodTheme.MUTED});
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
            setClipToPadding(false);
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
