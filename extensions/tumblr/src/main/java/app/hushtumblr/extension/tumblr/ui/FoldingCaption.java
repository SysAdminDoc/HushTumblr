/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.text.Layout;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;

import app.hushtumblr.extension.shared.L10n;

/**
 * An image description under its picture. Tumblr takes up to 4,096 characters, enough to push a
 * post off the screen, so one drawn on more than {@link #FOLD_OVER} lines shows its first
 * {@link #SHOWN} and a Show all button that opens the rest in place. How many lines it takes is only
 * known once it's measured, so the fold is settled there, and a wider screen or smaller text
 * settles it again. A description opened once stays open when its post scrolls away and back.
 *
 * <p>Tumblr's own description on the picture is what TalkBack reads, so nothing here is offered to
 * it. Used on the main thread only.
 */
final class FoldingCaption extends ViewGroup {
    static final int FOLD_OVER = 8;
    static final int SHOWN = 5;
    /** How many opened descriptions are remembered, the oldest forgotten first. */
    private static final int REMEMBERED = 50;

    private static final Map<String, Boolean> OPENED = new LinkedHashMap<String, Boolean>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > REMEMBERED;
        }
    };

    private final TextView text;
    private final TextView showAll;
    private boolean folded;

    FoldingCaption(TextView text) {
        super(text.getContext());
        this.text = text;
        String description = text.getText().toString();
        showAll = new TextView(getContext());
        showAll.setText(L10n.t("Show all"));
        showAll.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        showAll.setTypeface(Typeface.DEFAULT_BOLD);
        showAll.setTextColor(text.getTextColors());
        showAll.setGravity(Gravity.CENTER_VERTICAL);
        int tap = Math.round(48 * getResources().getDisplayMetrics().density);
        showAll.setMinHeight(tap);
        showAll.setMinWidth(tap);
        showAll.setPaddingRelative(text.getPaddingStart(), 0, text.getPaddingEnd(), 0);
        showAll.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        TypedArray pressed = getContext().obtainStyledAttributes(new int[] { android.R.attr.selectableItemBackground });
        showAll.setBackground(pressed.getDrawable(0));
        pressed.recycle();
        showAll.setOnClickListener(tapped -> {
            OPENED.put(description, Boolean.TRUE);
            requestLayout();
        });
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(text);
        addView(showAll);
    }

    /** A fresh process, for tests. */
    static void forgetForTests() {
        OPENED.clear();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        text.measure(widthSpec, any);
        int width = text.getMeasuredWidth();
        int height = text.getMeasuredHeight();
        Layout lines = text.getLayout();
        folded = lines != null && lines.getLineCount() > FOLD_OVER && !OPENED.containsKey(text.getText().toString());
        if (folded) {
            int first = text.getTotalPaddingTop() + lines.getLineBottom(SHOWN - 1) + text.getTotalPaddingBottom();
            text.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(first, MeasureSpec.EXACTLY));
            showAll.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), any);
            height = first + showAll.getMeasuredHeight();
        }
        setMeasuredDimension(resolveSize(width, widthSpec), resolveSize(height, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int width = right - left;
        int under = text.getMeasuredHeight();
        text.layout(0, 0, width, under);
        // With nothing folded the button has no size, so it can't be seen or tapped.
        int wide = folded ? showAll.getMeasuredWidth() : 0;
        int tall = folded ? showAll.getMeasuredHeight() : 0;
        int start = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? width - wide : 0;
        showAll.layout(start, under, start + wide, under + tall);
    }
}
