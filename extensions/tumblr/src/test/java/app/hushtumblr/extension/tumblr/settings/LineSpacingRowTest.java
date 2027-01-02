/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.preference.Preference;
import android.widget.ListView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.util.EnumSet;
import java.util.Locale;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.settings.preference.AbstractPreferenceFragment;

/** The Spacing row under Line spacing, which picks how much room goes between the lines of a post. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LineSpacingRowTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String ROW = HushTumblrPreferenceFragment.LINE_SPACING_ROW;
    private Locale before;

    @Before
    public void startClean() {
        before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.capabilitiesForTests = null;
        Settings.LINE_SPACING.save(true);
        TextSettings.LINE_SPACING_PERCENT.resetToDefault();
        AbstractPreferenceFragment.restartPending.clear();
        ShadowAlertDialog.reset();
    }

    @After
    public void restore() throws Exception {
        TextSizeRowTest.settle();
        Settings.LINE_SPACING.resetToDefault();
        TextSettings.LINE_SPACING_PERCENT.resetToDefault();
        AbstractPreferenceFragment.restartPending.clear();
        PatchFamily.inBuildForTests = null;
        Locale.setDefault(before);
    }

    @Test
    public void aTapListsBothSpacingsAndAPickSavesItAndWaitsForARestart() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushTumblrPreferenceFragment page = SettingsL10nTest.pageOf(SettingsL10nTest.show(controller.get()));
            SettingsL10nTest.openPageOf(page, ROW);
            Preference row = page.findPreference(ROW);
            assertEquals("125%", String.valueOf(row.getSummary()));
            AlertDialog list = TextSizeRowTest.open(row);
            ListView choices = list.getListView();
            assertEquals(2, choices.getCount());
            assertEquals("125%", String.valueOf(choices.getAdapter().getItem(0)));
            assertEquals("150%", String.valueOf(choices.getAdapter().getItem(1)));
            assertEquals("the saved spacing is the marked one", 0, choices.getCheckedItemPosition());
            choices.performItemClick(null, 1, 1);
            TextSizeRowTest.settle();
            assertFalse("a pick closes the list", list.isShowing());
            assertEquals("150", TextSettings.LINE_SPACING_PERCENT.persistedValue());
            assertEquals("115", TextSettings.TEXT_SIZE_PERCENT.persistedValue());
            assertEquals("150%", String.valueOf(page.findPreference(ROW).getSummary()));
            assertTrue(AbstractPreferenceFragment.restartPending.contains(TextSettings.LINE_SPACING_PERCENT.key));
            assertEquals("Saved. Restart Tumblr to apply this change.", SettingsFeedbackTest.message(page.findPreference(ROW)));
        }
    }
}
