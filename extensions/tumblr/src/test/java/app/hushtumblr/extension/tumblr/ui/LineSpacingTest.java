/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.shared.settings.HushTumblrPause;
import app.hushtumblr.extension.shared.settings.PauseForTests;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.PatchFamilyForTests;
import app.hushtumblr.extension.tumblr.settings.Settings;
import app.hushtumblr.extension.tumblr.settings.TextSettings;

/** The line height a paragraph is drawn and measured with, spaced out by the picked percentage. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LineSpacingTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Tumblr's paragraph styles, by the names R8 leaves in their enum. */
    private enum Style { REGULAR, CODE }

    @Before
    public void aBuildWithThePatch() {
        PatchFamilyForTests.inBuild(EnumSet.allOf(PatchFamily.class));
        PatchFamilyForTests.capabilities(EnumSet.allOf(PatchFamily.Capability.class));
        HookStatus.clear();
        Settings.LINE_SPACING.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        PatchFamilyForTests.inBuild(null);
        PatchFamilyForTests.capabilities(null);
        Settings.LINE_SPACING.resetToDefault();
        TextSettings.LINE_SPACING_PERCENT.resetToDefault();
        HookStatus.clear();
    }

    private static void assertHeight(float expected, Style style) {
        assertEquals(expected, LineSpacing.of(style, 1.25f), 0.0001f);
    }

    @Test
    public void textSpreadsByThePickedPercentageAndCodeStays() {
        assertHeight(1.25f * 1.25f, Style.REGULAR);
        TextSettings.LINE_SPACING_PERCENT.save("150");
        assertHeight(1.25f * 1.5f, Style.REGULAR);
        assertHeight(1.25f, Style.CODE);
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains(LineSpacing.SPACED + " 2"));
        TextSettings.LINE_SPACING_PERCENT.save("900");
        assertHeight(1.25f * 1.25f, Style.REGULAR);
    }

    @Test
    public void offPausedOrWithoutItsHookEveryLineHeightIsTumblrs() {
        assertFalse(Settings.LINE_SPACING.defaultValue);
        assertTrue("a height measured before a change would go with text drawn after it", Settings.LINE_SPACING.rebootApp);
        assertTrue(TextSettings.LINE_SPACING_PERCENT.rebootApp);
        PauseForTests.pause(HushTumblrPause.Reason.SWITCH);
        assertHeight(1.25f, Style.REGULAR);
        PauseForTests.resume();
        PatchFamilyForTests.capabilities(EnumSet.noneOf(PatchFamily.Capability.class));
        assertHeight(1.25f, Style.REGULAR);
        PatchFamilyForTests.capabilities(EnumSet.allOf(PatchFamily.Capability.class));
        Settings.LINE_SPACING.save(false);
        assertHeight(1.25f, Style.REGULAR);
    }
}
