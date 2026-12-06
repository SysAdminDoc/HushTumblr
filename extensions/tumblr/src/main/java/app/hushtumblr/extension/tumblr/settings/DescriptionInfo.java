/*
 * Ported from https://github.com/SysAdminDoc/HushGram (GPL-3.0), DescriptionInfo.java,
 * modified for HushTumblr (Tumblr), 2026.
 */
package app.hushtumblr.extension.tumblr.settings;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.hushtumblr.extension.shared.L10n;

/**
 * A switch's description behind a small "?" at the end of its title, so a page of switches reads
 * as a short list of names. A touch on the "?" opens the description; the rest of the row still
 * flips the switch. A search shows descriptions in place, since a row can be found by a word of its
 * description, and so does a screen reader, which reads the whole row out.
 */
final class DescriptionInfo {
    /** The title's tag while it carries the "?", so a reused row can be put back. */
    static final String TAG = "hushtumblr_description_info";
    /** Set while a search is on: a row found by a word of its description shows that word. */
    static volatile boolean searching;

    private DescriptionInfo() { }

    /** Puts [description] behind the "?" on [row], or the row back as Android drew it. */
    @SuppressLint("ClickableViewAccessibility") // A screen reader keeps the description shown instead.
    static void bind(View row, @Nullable CharSequence description) {
        TextView title = row.findViewById(android.R.id.title);
        TextView summary = row.findViewById(android.R.id.summary);
        if (title == null || summary == null) return;
        if (!wanted(row.getContext(), description)) {
            if (TAG.equals(title.getTag())) {
                title.setCompoundDrawablesRelative(null, null, null, null);
                title.setTag(null);
            }
            title.setOnTouchListener(null);
            return;
        }
        // Android's own bind shows the summary again on the next bind. A switch Tumblr can see keeps
        // its red line in sight.
        if (!TumblrSees.keepOnlyLine(summary)) summary.setVisibility(View.GONE);
        // As tall as the title's letters, so a larger font size grows it along with them.
        int size = Math.max(dp(title, 16), Math.round(title.getTextSize()));
        ScreenColors colors = ScreenColors.DEFAULT;
        Mark mark = new Mark(Mark.fill(colors), colors.heading, size);
        mark.setBounds(0, 0, size, size);
        title.setCompoundDrawablesRelative(null, null, mark, null);
        title.setCompoundDrawablePadding(dp(title, 8));
        title.setTag(TAG);
        title.setOnTouchListener((view, event) -> {
            if (!onMark((TextView) view, event.getX())) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) show(view.getContext(), title.getText(), description);
            return true;
        });
    }

    /** Whether a row with [description] shows it behind the "?" now. */
    static boolean wanted(Context context, @Nullable CharSequence description) {
        if (TextUtils.isEmpty(description) || searching) return false;
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        return accessibility == null || !accessibility.isTouchExplorationEnabled();
    }

    /** Whether [x] in [title] falls on its "?", with a finger's width of give before it. */
    static boolean onMark(TextView title, float x) {
        Drawable end = title.getCompoundDrawablesRelative()[2];
        if (end == null) return false;
        int reach = end.getBounds().width() + title.getCompoundDrawablePadding() + dp(title, 12);
        boolean rtl = title.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return rtl ? x <= title.getPaddingLeft() + reach : x >= title.getWidth() - title.getPaddingRight() - reach;
    }

    /** The description in a dialog in the screen's colours, with one button that closes it. */
    static AlertDialog show(Context context, CharSequence title, CharSequence description) {
        AlertDialog dialog = new AlertDialog.Builder(HushTumblrPreferenceFragment.themed(context))
                .setTitle(title)
                .setMessage(description)
                .setPositiveButton(L10n.t("Got it"), null)
                .show();
        ScreenColors.dialog(dialog);
        return dialog;
    }

    private static int dp(View view, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                view.getResources().getDisplayMetrics()));
    }

    /**
     * A small round badge with a "?" in it: the heading blue on a disc of that blue at a quarter
     * strength over the card.
     */
    static final class Mark extends Drawable {
        /** The "?" it shows. */
        static final String GLYPH = "?";
        final int fill;
        final int color;
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(int fill, int color, int size) {
            this.fill = fill;
            this.color = color;
            disc.setStyle(Paint.Style.FILL);
            disc.setColor(fill);
            letter.setColor(color);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTextSize(size * 0.66f);
            letter.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }

        /** The disc: the heading blue at 25% over the card. */
        static int fill(ScreenColors colors) {
            return blend(colors.heading, colors.card, 0.25f);
        }

        static int blend(int top, int under, float amount) {
            int r = Math.round(((top >> 16) & 0xFF) * amount + ((under >> 16) & 0xFF) * (1 - amount));
            int g = Math.round(((top >> 8) & 0xFF) * amount + ((under >> 8) & 0xFF) * (1 - amount));
            int b = Math.round((top & 0xFF) * amount + (under & 0xFF) * (1 - amount));
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float radius = Math.min(bounds.width(), bounds.height()) / 2f;
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, disc);
            Paint.FontMetrics metrics = letter.getFontMetrics();
            float baseline = bounds.exactCenterY() - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(GLYPH, bounds.exactCenterX(), baseline, letter);
        }

        @Override public void setAlpha(int alpha) { disc.setAlpha(alpha); letter.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(@Nullable ColorFilter filter) { disc.setColorFilter(filter); letter.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
