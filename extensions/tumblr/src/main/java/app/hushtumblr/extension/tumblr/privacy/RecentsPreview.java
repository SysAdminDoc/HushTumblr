/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

import android.app.Activity;
import android.os.Build;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;

/**
 * Whether Android's recent apps screen may show a picture of Tumblr.
 *
 * <p>Android keeps a picture of each app's last screen for that list, messages included. Android 13
 * added a call that leaves one activity's picture out and draws the theme's plain background in its
 * place. It isn't FLAG_SECURE, so screenshots keep working. Tumblr 47.7.0.108 never makes the call,
 * so nothing of its own undoes it (DEX read 2026-12-31).
 *
 * <p>The settings entry's activity callbacks hand over each of Tumblr's screens as it's created, as
 * it resumes and as it pauses, the moment before Android takes the picture. So a switch flipped in
 * the settings counts from the next time you leave Tumblr. A screen is only told something when its
 * picture is to go, or to come back.
 */
public final class RecentsPreview {
    /** Screens asked to keep their picture out, so turning the switch off or pausing puts it back. */
    private static final Set<Activity> LEFT_OUT = Collections.newSetFromMap(new WeakHashMap<>());

    private RecentsPreview() {}

    /** Whether this Android has the call. The row is greyed out and says why where it doesn't. */
    public static boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /**
     * True while the switch is on. False with the switch off, paused, or before HushTumblr has its
     * settings. Never throws.
     */
    public static boolean hidden() {
        if (!Utils.settingsReady()) return false;
        try {
            if (!PatchFamily.Capability.RECENTS_PREVIEW.installed()) return false;
            HookStatus.invoked(FamilyNames.HIDE_RECENTS_PREVIEW);
            return Settings.HIDE_RECENTS_PREVIEW.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.HIDE_RECENTS_PREVIEW, "switch read", failure);
            return false;
        }
    }

    /** Called with each of Tumblr's screens as it's created, resumes and pauses, on the main thread. */
    public static void screen(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        try {
            if (hidden()) {
                activity.setRecentsScreenshotEnabled(false);
                if (LEFT_OUT.add(activity)) HookStatus.counted(FamilyNames.HIDE_RECENTS_PREVIEW, "screen left out");
            } else if (LEFT_OUT.remove(activity)) {
                activity.setRecentsScreenshotEnabled(true);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.HIDE_RECENTS_PREVIEW, "recent apps picture", failure);
        }
    }
}
