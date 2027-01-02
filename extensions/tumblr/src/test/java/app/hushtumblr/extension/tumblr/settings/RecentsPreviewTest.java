/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;

import java.util.EnumSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.privacy.RecentsPreview;

/** Hide recent apps preview: what each of Tumblr's screens tells Android, and what the row says. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RecentsPreviewTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A screen that keeps what it was told last, as Android would. */
    public static final class Screen extends Activity {
        Boolean pictured;

        @Override public void setRecentsScreenshotEnabled(boolean enabled) { pictured = enabled; }
    }

    @Before public void installedBuild() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.HIDE_RECENTS_PREVIEW);
        HookStatus.clear();
    }

    @After public void restore() {
        HookStatus.clear();
        Settings.HIDE_RECENTS_PREVIEW.resetToDefault();
        PatchFamily.inBuildForTests = null;
    }

    @Test public void aScreenIsLeftOutOnlyWhileTheSwitchIsOn() {
        Screen screen = new Screen();
        RecentsPreview.screen(screen);
        assertNull("off to start, so Android is told nothing", screen.pictured);

        Settings.HIDE_RECENTS_PREVIEW.save(true);
        RecentsPreview.screen(screen);
        assertEquals("turned on while the screen showed", Boolean.FALSE, screen.pictured);
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("screen left out 1"));

        Settings.HIDE_RECENTS_PREVIEW.save(false);
        RecentsPreview.screen(screen);
        assertEquals("turned off, the picture comes back", Boolean.TRUE, screen.pictured);
        SettingsContextRule.withoutContext(() -> assertFalse("before the settings are ready", RecentsPreview.hidden()));
    }

    /** The settings entry's callbacks reach the screen as it starts and again as it pauses. */
    @Test public void tumblrsOwnScreensAreHandedOver() {
        Settings.HIDE_RECENTS_PREVIEW.save(true);
        SettingsEntry.OpenWhenResumed entry = new SettingsEntry.OpenWhenResumed();
        RuntimeEnvironment.getApplication().registerActivityLifecycleCallbacks(entry);
        try (ActivityController<Screen> controller = Robolectric.buildActivity(Screen.class).create()) {
            assertEquals("as it was created", Boolean.FALSE, controller.get().pictured);
            controller.start().resume();
            Settings.HIDE_RECENTS_PREVIEW.save(false);
            controller.pause();
            assertEquals("as it paused", Boolean.TRUE, controller.get().pictured);
        } finally {
            RuntimeEnvironment.getApplication().unregisterActivityLifecycleCallbacks(entry);
            Utils.setActivity(null);
        }
    }

    @Test public void theRowOffersTheSwitch() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Preference row = row(controller.get());
            assertTrue(row.isEnabled());
            assertTrue(String.valueOf(row.getSummary()).startsWith("Android's recent apps screen shows a plain card"));
        }
    }

    private static Preference row(Activity activity) {
        return SettingsL10nTest.pageOf(SettingsL10nTest.show(activity)).findPreference(Settings.HIDE_RECENTS_PREVIEW.key);
    }

    /** Android 12 has no such call: nothing is asked, and the greyed row says what it needs. */
    @Test @Config(sdk = 32) public void olderAndroidIsLeftAloneAndTheRowSaysWhy() {
        Settings.HIDE_RECENTS_PREVIEW.save(true);
        Screen screen = new Screen();
        RecentsPreview.screen(screen);
        assertNull(screen.pictured);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Preference row = row(controller.get());
            assertFalse(row.isEnabled());
            assertTrue(String.valueOf(row.getSummary()).startsWith("Needs Android 13 or newer"));
        }
    }
}
