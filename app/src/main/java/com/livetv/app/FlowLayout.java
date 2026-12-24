package com.livetv.app;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Minimal left-to-right wrapping container. Used for action button rows (empty state / 我的源) so
 * the same buttons fit on one row on a TV and wrap onto two rows on a narrow phone screen.
 */
public class FlowLayout extends ViewGroup {
    private int hSpacing;
    private int vSpacing;

    public FlowLayout(Context c) {
        super(c);
    }

    public void setSpacing(int horizontalPx, int verticalPx) {
        hSpacing = Math.max(0, horizontalPx);
        vSpacing = Math.max(0, verticalPx);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int maxWidth = widthMode == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE
                : Math.max(0, widthSize - getPaddingLeft() - getPaddingRight());
        int childWidthSpec = MeasureSpec.makeMeasureSpec(Math.min(maxWidth, 1 << 22), MeasureSpec.AT_MOST);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);

        int lineWidth = 0, lineHeight = 0, totalHeight = 0, widest = 0, visible = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            ch.measure(childWidthSpec, childHeightSpec);
            int cw = Math.min(ch.getMeasuredWidth(), maxWidth);
            int chh = ch.getMeasuredHeight();
            if (visible > 0 && lineWidth + hSpacing + cw > maxWidth) {
                widest = Math.max(widest, lineWidth);
                totalHeight += lineHeight + vSpacing;
                lineWidth = cw;
                lineHeight = chh;
            } else {
                lineWidth = visible == 0 ? cw : lineWidth + hSpacing + cw;
                lineHeight = Math.max(lineHeight, chh);
            }
            visible++;
        }
        if (visible > 0) {
            widest = Math.max(widest, lineWidth);
            totalHeight += lineHeight;
        }
        int w = widest + getPaddingLeft() + getPaddingRight();
        int h = totalHeight + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int available = Math.max(0, r - l - getPaddingLeft() - getPaddingRight());
        int x = getPaddingLeft();
        int y = getPaddingTop();
        int lineHeight = 0;
        int visible = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            int cw = Math.min(ch.getMeasuredWidth(), available);
            int chh = ch.getMeasuredHeight();
            if (visible > 0 && (x - getPaddingLeft()) + hSpacing + cw > available) {
                x = getPaddingLeft();
                y += lineHeight + vSpacing;
                lineHeight = 0;
            } else if (visible > 0) {
                x += hSpacing;
            }
            ch.layout(x, y, x + cw, y + chh);
            x += cw;
            lineHeight = Math.max(lineHeight, chh);
            visible++;
        }
    }
}
