/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.notifications;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;

/**
 * Keep your place in Activity: the row you were reading stays where it was when you come back.
 *
 * <p>Tumblr loads the whole list again each time the screen comes back with a different unread count
 * than it left with, and the answer takes the place of every row loaded so far. So a like that came
 * in while you read a post ends with you at the top of a list one page long. {@link #staysPut} stops
 * that load while the list is below its first row. At the first row it goes ahead, since nothing is
 * lost there, and pulling down loads what's new as ever.
 *
 * <p>The screen also scrolls its list to the top after a first load and every time it's drawn
 * afresh, as it is when you come back to the tab. {@link #staysAt} stops the second and not the
 * first. {@link #loading} tells them apart: Tumblr marks a pull down or a return as refreshing, and
 * a first load, another blog or another filter as not.
 *
 * <p>All of it runs on the main thread.
 */
public final class ActivityPlace {
    private ActivityPlace() {}

    private static final String FAMILY = FamilyNames.KEEP_ACTIVITY_PLACE;
    /** The list on screen, as of the last time Tumblr was about to scroll it. */
    private static WeakReference<HushScrollList> list = new WeakReference<>(null);
    /** A first load is under way or just done, so the next scroll to the top is the one it needs. */
    private static boolean startsOver;

    /** Injected at the start of every load of the list. Never throws. */
    public static void loading(boolean refreshing) {
        if (refreshing) return;
        startsOver = true;
        list = new WeakReference<>(null);
    }

    /**
     * Injected first thing where the screen comes back. True leaves the list as it is instead of
     * loading it again: the switch is on and the list is below its first row. Never throws.
     */
    public static boolean staysPut() {
        if (!Utils.settingsReady()) return false;
        try {
            if (!on() || firstRow(list.get()) <= 0) return false;
            HookStatus.counted(FAMILY, "list not loaded again");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "coming back", failure);
            return false;
        }
    }

    /**
     * Injected where the screen is about to scroll [shown], its list, to the top. True leaves it at
     * its row: the switch is on, the list is below its first row, and it didn't just load from
     * nothing. Notes the list with the switch off too, so turning it on works at once. Never throws.
     */
    public static boolean staysAt(@Nullable Object shown) {
        boolean fresh = startsOver;
        startsOver = false;
        if (!(shown instanceof HushScrollList)) return false;
        list = new WeakReference<>((HushScrollList) shown);
        if (!Utils.settingsReady()) return false;
        try {
            if (!on() || fresh || firstRow((HushScrollList) shown) <= 0) return false;
            HookStatus.counted(FAMILY, "list not scrolled up");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrolling up", failure);
            return false;
        }
    }

    private static boolean on() {
        if (!PatchFamily.Capability.ACTIVITY_PLACE.installed()) return false;
        HookStatus.invoked(FAMILY);
        return Settings.KEEP_ACTIVITY_PLACE.get();
    }

    private static int firstRow(@Nullable HushScrollList shown) {
        return shown == null ? 0 : shown.hushFirstRow();
    }

    static void forgetForTests() {
        startsOver = false;
        list = new WeakReference<>(null);
    }
}
