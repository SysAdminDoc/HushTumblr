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
import org.robolectric.shadows.ShadowLooper;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.settings.Setting;
import app.hushtumblr.extension.tumblr.ui.FakeFolder;
import app.hushtumblr.extension.tumblr.ui.SaveFolder;

/** Auto-export: the settings file kept in a picked folder, written once a run of changes stops. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AutoExportTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String ROW = HushTumblrPreferenceFragment.AUTO_EXPORT_ROW;

    @Before
    public void pickTheFolder() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        FakeFolder.install();
        AutoExport.resetForTests();
    }

    @After
    public void restore() throws Exception {
        settle(Duration.ZERO);
        TextSettings.AUTO_EXPORT_FOLDER.resetToDefault();
        Settings.HIDE_ADS.resetToDefault();
        Settings.HIDE_REBLOGS.resetToDefault();
        Setting.preferences.preferences.edit().remove(AutoExport.WRITTEN_KEY).commit();
        AutoExport.resetForTests();
        PatchFamily.inBuildForTests = null;
    }

    /** A run of taps makes one write, after the last one, and the next run replaces that copy. */
    @Test
    public void aRunOfChangesWritesOneCopyOnceTheyStop() throws Exception {
        FakeFolder.allow(RuntimeEnvironment.getApplication());
        TextSettings.AUTO_EXPORT_FOLDER.save(SaveFolder.saved(FakeFolder.PICKED, "Tumblr"));
        AutoExport.watch();

        Settings.HIDE_ADS.save(false);
        settle(Duration.ofSeconds(2));
        Settings.HIDE_REBLOGS.save(true);
        settle(Duration.ofSeconds(2));
        assertEquals("nothing is written while changes keep coming", Collections.emptySet(), FakeFolder.names());

        settle(Duration.ofSeconds(2));
        assertEquals(Collections.singleton(AutoExport.fileName()), FakeFolder.names());
        assertEquals("the copy is what Export settings writes", SettingsBackup.create(), FakeFolder.read(AutoExport.fileName()));
        assertTrue(SettingsBackup.parse(FakeFolder.read(AutoExport.fileName())).changes().isEmpty());

        Settings.HIDE_ADS.save(true);
        settle(Duration.ofSeconds(4));
        assertEquals("the copy is replaced, not added to", Collections.singleton(AutoExport.fileName()), FakeFolder.names());
        assertEquals(SettingsBackup.create(), FakeFolder.read(AutoExport.fileName()));
        assertEquals(AutoExport.Outcome.SAVED, AutoExport.lastOutcome());
    }

    /** The restart button ends Tumblr inside the quiet seconds, so the next start has to copy that change. */
    @Test
    public void aStartCopiesTheChangeARestartCutOffAndNothingElse() throws Exception {
        FakeFolder.allow(RuntimeEnvironment.getApplication());
        TextSettings.AUTO_EXPORT_FOLDER.save(SaveFolder.saved(FakeFolder.PICKED, "Tumblr"));
        AutoExport.watch();
        Settings.HIDE_ADS.save(false);
        settle(Duration.ofSeconds(4));
        String before = FakeFolder.read(AutoExport.fileName());

        Settings.HIDE_REBLOGS.save(true);
        AutoExport.resetForTests(); // The process ended: what it had queued is gone.
        settle(Duration.ofSeconds(4));
        assertEquals("the change never reached the copy", before, FakeFolder.read(AutoExport.fileName()));
        AutoExport.catchUp();
        settle(Duration.ofSeconds(4));
        assertEquals(SettingsBackup.create(), FakeFolder.read(AutoExport.fileName()));
        assertFalse("the file carries no trace of the hash", FakeFolder.read(AutoExport.fileName()).contains(AutoExport.WRITTEN_KEY));

        // Same settings: the file isn't touched, which one put there by hand shows.
        FakeFolder.put(AutoExport.fileName());
        AutoExport.catchUp();
        settle(Duration.ofSeconds(4));
        assertEquals("a start with nothing new wrote anyway", "\u0001", FakeFolder.read(AutoExport.fileName()));

        // A write that failed is tried again by the next start, though no setting changed since.
        FakeFolder.refuse(RuntimeEnvironment.getApplication());
        Settings.HIDE_REBLOGS.save(false);
        settle(Duration.ofSeconds(4));
        assertEquals(AutoExport.Outcome.NO_ACCESS, AutoExport.lastOutcome());
        FakeFolder.allow(RuntimeEnvironment.getApplication());
        AutoExport.resetForTests();
        AutoExport.catchUp();
        settle(Duration.ofSeconds(4));
        assertEquals(AutoExport.Outcome.SAVED, AutoExport.lastOutcome());
        assertEquals(SettingsBackup.create(), FakeFolder.read(AutoExport.fileName()));
    }

    /** A cloned Tumblr, which the test's own package stands for, leaves the regular one's copy in the folder alone. */
    @Test
    public void aSecondTumblrKeepsACopyOfItsOwn() throws Exception {
        String clone = RuntimeEnvironment.getApplication().getPackageName();
        assertEquals("hushtumblr-settings-auto-" + clone + ".json", AutoExport.fileName());
        FakeFolder.allow(RuntimeEnvironment.getApplication());
        FakeFolder.put("hushtumblr-settings-auto.json");
        TextSettings.AUTO_EXPORT_FOLDER.save(SaveFolder.saved(FakeFolder.PICKED, "Tumblr"));
        assertEquals(AutoExport.Outcome.SAVED, AutoExport.write(RuntimeEnvironment.getApplication()));
        assertEquals("the regular Tumblr's copy changed", "\u0001", FakeFolder.read("hushtumblr-settings-auto.json"));
        assertEquals(SettingsBackup.create(), FakeFolder.read(AutoExport.fileName()));
    }

    /** A folder Android closed, or one that won't take the file, shows on the row and stops nothing else. */
    @Test
    public void aFolderThatWontTakeTheCopyShowsOnTheRow() throws Exception {
        TextSettings.AUTO_EXPORT_FOLDER.save(SaveFolder.saved(FakeFolder.PICKED, "Tumblr"));
        assertEquals(AutoExport.Outcome.NO_ACCESS, AutoExport.write(RuntimeEnvironment.getApplication()));

        FakeFolder.allow(RuntimeEnvironment.getApplication());
        FakeFolder.full = true;
        AutoExport.watch();
        Settings.HIDE_REBLOGS.save(true);
        settle(Duration.ofSeconds(4));
        assertEquals(AutoExport.Outcome.FAILED, AutoExport.lastOutcome());
        assertFalse(FakeFolder.names().contains(AutoExport.fileName()));
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushTumblrPreferenceFragment page = SettingsL10nTest.pageOf(SettingsL10nTest.show(controller.get()));
            assertEquals("The last copy to Tumblr didn't save. Check the folder is still there, or tap to pick another.",
                    String.valueOf(page.findPreference(ROW).getSummary()));

            FakeFolder.refuse(RuntimeEnvironment.getApplication());
            page.refreshSwitches();
            assertEquals("Tumblr can't write to Tumblr anymore, so your settings aren't being copied. Tap to pick a folder again.",
                    String.valueOf(page.findPreference(ROW).getSummary()));
        }
    }

    /** Android's access to a folder belongs to this phone, so a settings file can't carry it. */
    @Test
    public void aBackupLeavesTheFolderOut() {
        assertFalse(SettingsBackup.carries(TextSettings.AUTO_EXPORT_FOLDER.key));
    }

    private static void settle(Duration time) throws Exception {
        ShadowLooper.idleMainLooper(time.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        for (int round = 0; round < 3; round++) {
            Utils.awaitBackgroundTasksForTests();
            ShadowLooper.idleMainLooper();
        }
    }
}
