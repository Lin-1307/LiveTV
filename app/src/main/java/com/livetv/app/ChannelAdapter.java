package com.livetv.app;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** D-pad channel rows for the live tab's right-hand list. */
public class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.VH> {

    public interface Listener {
        void onChannelFocused(int position, Channel channel);
        void onChannelClicked(int position, Channel channel);
    }

    private final Context context;
    private final Listener listener;
    private final List<Channel> items = new ArrayList<>();
    private int selectedPos = -1;

    public ChannelAdapter(Context c, Listener listener) {
        this.context = c;
        this.listener = listener;
    }

    public void setItems(List<Channel> list, int newSelectedPos) {
        items.clear();
        if (list != null) items.addAll(list);
        selectedPos = newSelectedPos;
        notifyDataSetChanged();
    }

    public void setSelectedPos(int pos) {
        if (pos == selectedPos) return;
        int old = selectedPos;
        selectedPos = pos;
        if (old >= 0 && old < items.size()) notifyItemChanged(old);
        if (pos >= 0 && pos < items.size()) notifyItemChanged(pos);
    }

    public int getSelectedPos() {
        return selectedPos;
    }

    public int getItemCount() {
        return items.size();
    }

    public Channel getItem(int pos) {
        if (pos < 0 || pos >= items.size()) return null;
        return items.get(pos);
    }

    public int indexOfUrlList(List<Channel> sameOrder) {
        return -1;
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context c = parent.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setFocusableInTouchMode(false);
        row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        row.setBackground(Ui.channelItemBg(c));
        int padH = Ui.dp(c, 11);
        row.setPadding(padH, Ui.dp(c, 9), padH, Ui.dp(c, 9));
        row.setMinimumHeight(Ui.dp(c, 62));

        TextView icon = new TextView(c);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.round(AppTheme.c(0xFF1E293B), 12, c));
        icon.setTextColor(AppTheme.c(0xFF9BB9DF));
        icon.setTypeface(Ui.font(c, 700));
        Ui.textSize(icon, 16f);
        icon.setSingleLine(true);
        icon.setIncludeFontPadding(false);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = Ui.dp(c, 13);
        row.addView(info, ilp);

        TextView name = Ui.tv(c, "", 15f, AppTheme.c(0xFFEEF3F9), 600);
        info.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sub = Ui.tv(c, "", 12f, AppTheme.c(0xFF7F92AA), 400);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(c, 4);
        info.addView(sub, slp);

        // tiny live dot shown on the active row
        View dot = new View(c);
        dot.setBackground(Ui.round(Ui.ACCENT, 4, c));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(c, 6), Ui.dp(c, 6));
        dlp.leftMargin = Ui.dp(c, 8);
        row.addView(dot, dlp);

        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(c, 8);
        row.setLayoutParams(lp);

        VH vh = new VH(row, icon, name, sub, dot);
        return vh;
    }

    @Override
    public void onBindViewHolder(@NonNull final VH h, int position) {
        final Channel ch = items.get(position);
        h.pos = position;
        h.icon.setText(ch.logo);
        // shrink logo text for 3-4 character labels
        int len = ch.logo == null ? 0 : ch.logo.length();
        Ui.textSize(h.icon, len >= 4 ? 11.5f : (len == 3 ? 13.5f : 16f));
        h.name.setText(ch.name);
        h.sub.setText(ch.desc);
        h.itemView.setSelected(position == selectedPos);
        h.dot.setVisibility(position == selectedPos ? View.VISIBLE : View.INVISIBLE);
        h.itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < items.size()) {
                        listener.onChannelFocused(p, items.get(p));
                    }
                }
            }
        });
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int p = h.getBindingAdapterPosition();
                if (p != RecyclerView.NO_POSITION && p < items.size()) {
                    listener.onChannelClicked(p, items.get(p));
                }
            }
        });
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView icon;
        final TextView name;
        final TextView sub;
        final View dot;
        int pos = -1;

        VH(View itemView, TextView icon, TextView name, TextView sub, View dot) {
            super(itemView);
            this.icon = icon;
            this.name = name;
            this.sub = sub;
            this.dot = dot;
        }
    }
}
