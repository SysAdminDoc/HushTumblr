/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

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
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.PatchFamilyForTests;
import app.hushtumblr.extension.tumblr.settings.Settings;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RecentSearchesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void installedBuild() {
        PatchFamilyForTests.inBuild(EnumSet.of(PatchFamily.DONT_SAVE_RECENT_SEARCHES));
        HookStatus.clear();
    }

    @After public void restore() {
        HookStatus.clear();
        Settings.DONT_SAVE_RECENT_SEARCHES.resetToDefault();
        PatchFamilyForTests.inBuild(null);
    }

    @Test public void aSearchIsLeftOffTheListOnlyWhileTheSwitchIsOn() {
        assertFalse("off to start", RecentSearches.skip());
        Settings.DONT_SAVE_RECENT_SEARCHES.save(true);
        assertTrue("on at once, no restart", RecentSearches.skip());
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("search not saved 1"));
        SettingsContextRule.withoutContext(() -> assertFalse("before the settings are ready", RecentSearches.skip()));
        Settings.DONT_SAVE_RECENT_SEARCHES.save(false);
        assertFalse(RecentSearches.skip());
    }
}
