/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;

/**
 * Whether a search goes on Tumblr's list of recent ones.
 *
 * <p>Tumblr keeps your last five searches in its preferences and shows them under the search box.
 * One method adds to that list, called as a search opens. The patch puts {@link #skip} first in it
 * and returns straight away when it answers true, so the list stays as it was. Removing one search
 * and clearing them all are other methods, and keep working.
 */
public final class RecentSearches {
    private RecentSearches() {}

    /**
     * Injected at the start of the method that adds a search. True while the switch is on. False
     * with the switch off, paused, or before HushTumblr has its settings. Never throws.
     */
    public static boolean skip() {
        if (!Utils.settingsReady()) return false;
        try {
            if (!PatchFamily.Capability.RECENT_SEARCHES.installed()) return false;
            HookStatus.invoked(FamilyNames.DONT_SAVE_RECENT_SEARCHES);
            if (!Settings.DONT_SAVE_RECENT_SEARCHES.get()) return false;
            HookStatus.counted(FamilyNames.DONT_SAVE_RECENT_SEARCHES, "search not saved");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DONT_SAVE_RECENT_SEARCHES, "switch read", failure);
            return false;
        }
    }
}
