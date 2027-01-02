/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import androidx.annotation.Nullable;

import java.text.NumberFormat;

import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;
import app.hushtumblr.extension.tumblr.settings.TextSettings;

/**
 * Line spacing in posts. Each of Tumblr's paragraph styles has a line height of its own, a multiple
 * of what its font needs (1.25 for regular text), and the one class that draws post text asks the
 * style for it twice: to draw a paragraph, and to work out a post's height before it's on screen.
 * Both answers go through {@link #of}, so a post gets the height its text takes.
 *
 * <p>Code keeps Tumblr's spacing, since pictures made of characters come apart without it. The
 * count that cuts a long post goes by characters, so it stays as it was.
 *
 * <p>A change waits for a restart: Tumblr works heights out ahead of time, and one read before the
 * change would go with text drawn after it.
 */
public final class LineSpacing {
    /** What the diagnostic report counts. Fixed text only. */
    static final String SPACED = "paragraph spaced out";

    private LineSpacing() {
    }

    /**
     * Injected where Tumblr has just got a paragraph's line height from its style, with the style
     * and that height. Answers the height to use: more while the switch is on, or the same. Never throws.
     */
    public static float of(@Nullable Object style, float height) {
        try {
            if (!Utils.settingsReady() || !PatchFamily.Capability.POST_LINE_SPACING.installed()) return height;
            HookStatus.invoked(FamilyNames.LINE_SPACING);
            if (!Settings.LINE_SPACING.get() || !(height > 0f)) return height;
            if (style instanceof Enum && PlainPostText.CODE_STYLE.equals(((Enum<?>) style).name())) return height;
            HookStatus.counted(FamilyNames.LINE_SPACING, SPACED);
            return height * percent(TextSettings.LINE_SPACING_PERCENT.get()) / 100f;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.LINE_SPACING, "line height", failure);
            return height;
        }
    }

    /** The percentage {@code saved} names. One its row never offers reads as the default. */
    private static int percent(String saved) {
        return Integer.parseInt(TextSettings.LINE_SPACINGS.contains(saved) ? saved
                : TextSettings.LINE_SPACING_PERCENT.defaultValue);
    }

    /** The choice {@code saved} names as the phone writes a percentage, such as 125% in English and 125 % in German. */
    public static String label(String saved) {
        return NumberFormat.getPercentInstance().format(percent(saved) / 100.0);
    }
}
