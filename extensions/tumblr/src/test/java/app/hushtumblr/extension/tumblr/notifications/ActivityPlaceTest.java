/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.notifications;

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
@Config(sdk = 28)
public class ActivityPlaceTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for Tumblr's list state, which the patch teaches to say its first row. */
    private static final class Rows implements HushScrollList {
        int first;

        Rows(int first) {
            this.first = first;
        }

        @Override public int hushFirstRow() {
            return first;
        }
    }

    @Before public void installedBuild() {
        PatchFamilyForTests.inBuild(EnumSet.of(PatchFamily.KEEP_ACTIVITY_PLACE));
        PatchFamilyForTests.capabilities(EnumSet.of(PatchFamily.Capability.ACTIVITY_PLACE));
        Settings.KEEP_ACTIVITY_PLACE.save(true);
        ActivityPlace.forgetForTests();
        HookStatus.clear();
    }

    @After public void restore() {
        HookStatus.clear();
        ActivityPlace.forgetForTests();
        Settings.KEEP_ACTIVITY_PLACE.resetToDefault();
        PatchFamilyForTests.capabilities(null);
        PatchFamilyForTests.inBuild(null);
    }

    @Test public void theListStaysAtItsRowUntilItStartsOver() {
        // The first load: it belongs at the top, and the list is known from then on.
        Rows rows = new Rows(0);
        ActivityPlace.loading(false);
        assertFalse("a first load goes to the top", ActivityPlace.staysAt(rows));
        assertFalse("at the top, coming back loads what's new", ActivityPlace.staysPut());

        rows.first = 30;
        assertTrue("below the top, coming back loads nothing", ActivityPlace.staysPut());
        assertTrue("and the redrawn screen doesn't scroll up", ActivityPlace.staysAt(rows));
        assertTrue("however often", ActivityPlace.staysAt(new Rows(30)));

        // A pull down keeps the same list. Another blog or filter starts over, from wherever it was.
        ActivityPlace.loading(true);
        assertTrue(ActivityPlace.staysAt(rows));
        ActivityPlace.loading(false);
        assertFalse("nothing to stay on while it loads", ActivityPlace.staysPut());
        assertFalse("another blog's list goes to the top", ActivityPlace.staysAt(rows));
        assertTrue("once", ActivityPlace.staysAt(rows));
    }

    @Test public void tumblrsOwnWayRunsWithTheSwitchOffAndBeforeTheSettingsAreReady() {
        Settings.KEEP_ACTIVITY_PLACE.save(false);
        Rows rows = new Rows(30);
        assertFalse(ActivityPlace.staysAt(rows));
        assertFalse(ActivityPlace.staysPut());
        Settings.KEEP_ACTIVITY_PLACE.save(true);
        assertTrue("turned on, it knows the list already", ActivityPlace.staysPut());
        SettingsContextRule.withoutContext(() -> {
            assertFalse(ActivityPlace.staysAt(rows));
            assertFalse(ActivityPlace.staysPut());
        });
        assertFalse("anything else isn't a list", ActivityPlace.staysAt("rows"));
        assertFalse(ActivityPlace.staysAt(null));
    }

    /** For the paused-build test: a list thirty rows down isn't loaded again. */
    public static boolean isNotLoadedAgain() {
        ActivityPlace.forgetForTests();
        Rows rows = new Rows(30);
        ActivityPlace.staysAt(rows);
        return ActivityPlace.staysPut() && rows.first == 30;
    }

    /** For the paused-build test: a list thirty rows down isn't scrolled up. */
    public static boolean isNotScrolledUp() {
        ActivityPlace.forgetForTests();
        return ActivityPlace.staysAt(new Rows(30));
    }
}
