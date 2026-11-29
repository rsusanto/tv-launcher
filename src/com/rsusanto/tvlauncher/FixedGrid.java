package com.rsusanto.tvlauncher;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Centered grid with a fixed number of equal columns, like CSS {@code grid-template-columns:
 * repeat(n, 1fr)} with column and row gaps. Rows are as tall as their tallest cell.
 * Each cell is a plain focusable view, so the D-pad moves between them on its own.
 */
final class FixedGrid extends ViewGroup {
    private final int cols, colGap, rowGap;
    private int cellW;

    FixedGrid(Context c, int cols, int colGapPx, int rowGapPx) {
        super(c);
        this.cols = cols;
        colGap = colGapPx;
        rowGap = rowGapPx;
        setClipChildren(false);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int n = getChildCount();
        cellW = 0;
        for (int i = 0; i < n; i++) {
            View v = getChildAt(i);
            v.measure(unspecified, unspecified);
            cellW = Math.max(cellW, v.getMeasuredWidth());
        }
        int h = 0;
        for (int row = 0; row * cols < n; row++) {
            if (row > 0) h += rowGap;
            h += rowHeight(row);
        }
        int w = cols * cellW + (cols - 1) * colGap;
        setMeasuredDimension(resolveSize(w, wSpec), h);
    }

    private int rowHeight(int row) {
        int h = 0;
        for (int i = row * cols; i < Math.min(getChildCount(), (row + 1) * cols); i++)
            h = Math.max(h, getChildAt(i).getMeasuredHeight());
        return h;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int x0 = (r - l - (cols * cellW + (cols - 1) * colGap)) / 2;
        int y = 0;
        for (int row = 0; row * cols < getChildCount(); row++) {
            for (int i = row * cols; i < Math.min(getChildCount(), (row + 1) * cols); i++) {
                View v = getChildAt(i);
                int x = x0 + (i - row * cols) * (cellW + colGap) + (cellW - v.getMeasuredWidth()) / 2;
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
            y += rowHeight(row) + rowGap;
        }
    }
}
