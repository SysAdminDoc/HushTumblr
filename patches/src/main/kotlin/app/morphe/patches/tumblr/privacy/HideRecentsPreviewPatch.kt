/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.privacy

import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tumblr.lookup.requireExtensionHook
import app.morphe.patches.tumblr.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.tumblr.misc.extension.enableCapability
import app.morphe.patches.tumblr.misc.extension.enableStatus
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.settingsPatch

private const val PATCH = "Hide recent apps preview"

/**
 * Turns on the extension's Hide recent apps preview. Android 13 lets an activity keep its picture out
 * of the recent apps screen, and the settings entry's activity callbacks, which the settings patch
 * already registers as Tumblr starts, ask for that on each screen as it's created, resumes and pauses
 * (`RecentsPreview`). Nothing in Tumblr's own code changes.
 */
@Suppress("unused")
val hideRecentsPreviewPatch = bytecodePatch(
    name = PATCH,
    description = "Keeps a picture of Tumblr's last screen off Android's recent apps screen, so your dashboard and" +
        " messages don't show there. Screenshots still work. Needs Android 13 or newer. Starts off. Turn it on in" +
        " Tumblr settings > HushTumblr > Privacy.",
    default = true,
) {
    category("Privacy")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireExtensionHook(PATCH, "$EXTENSION_PACKAGE/privacy/RecentsPreview;->screen(Landroid/app/Activity;)V")
        requireStatusMethod("hideRecentsPreview")
        requireStatusMethod("recentsPreview")
        enableCapability("recentsPreview")
        enableStatus("hideRecentsPreview")
    }
}
