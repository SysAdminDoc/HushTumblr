/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.privacy

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tumblr.lookup.appClassesWithString
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.isStatic
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.mutableOf
import app.morphe.patches.tumblr.lookup.only
import app.morphe.patches.tumblr.lookup.requireExtensionHook
import app.morphe.patches.tumblr.lookup.sameAs
import app.morphe.patches.tumblr.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.tumblr.misc.extension.enableCapability
import app.morphe.patches.tumblr.misc.extension.enableStatus
import app.morphe.patches.tumblr.misc.extension.requireLocals
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.returnEarlyWhen
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.settingsPatch

private const val PATCH = "Don't save recent searches"
internal const val RECENT_SEARCHES_HOOK = "$EXTENSION_PACKAGE/privacy/RecentSearches;->skip()Z"

/** The preference Tumblr keeps your last searches under. */
internal const val RECENT_SEARCHES_KEY = "recent_searches"

/** The screen a search opens in. An activity, so R8 keeps its name. */
internal const val SEARCH_ACTIVITY = "Lcom/tumblr/ui/activity/SearchActivity;"

/**
 * Puts `RecentSearches.skip` first in the method that adds a search to Tumblr's recent ones, and
 * returns from it at once while the switch is on, so nothing is written and the list on screen
 * stays as it was. The switch is read each time, so it works without a restart.
 *
 * The class that names [RECENT_SEARCHES_KEY] has two static methods taking one search, one that
 * adds it and one that removes it. The one [SEARCH_ACTIVITY] calls is the one that adds; the
 * suggestions under the search box call the other. Found by reading Tumblr 47.7.0.108 (2026-12-31).
 */
@Suppress("unused")
val dontSaveRecentSearchesPatch = bytecodePatch(
    name = PATCH,
    description = "Keeps what you search for out of the recent searches Tumblr lists under its search box." +
        " Searches already there stay until you remove them. Starts off. Turn it on in Tumblr settings >" +
        " HushTumblr > Privacy.",
    default = true,
) {
    category("Privacy")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireStatusMethod("dontSaveRecentSearches")
        requireStatusMethod("recentSearches")
        // Found and checked before the edit, so a refusal leaves the APK as it was.
        val add = resolveRecentSearchAdd()
        add.returnEarlyWhen(PATCH, RECENT_SEARCHES_HOOK, "return-void")
        enableCapability("recentSearches")
        enableStatus("dontSaveRecentSearches")
    }
}

/** The method that adds a search to the recent ones, throwing when this build has none or several. */
internal fun BytecodePatchContext.resolveRecentSearchAdd(): MutableMethod {
    requireExtensionHook(PATCH, RECENT_SEARCHES_HOOK)
    val screen = classDefByOrNull(SEARCH_ACTIVITY) ?: throw PatchException("$PATCH: Tumblr's search screen wasn't found")
    val called = screen.methods.flatMap { method -> method.instructionList().mapNotNull { it.methodRef() } }
    val add = appClassesWithString(RECENT_SEARCHES_KEY)
        .flatMap { it.methods }
        .filter { method ->
            method.isStatic() && method.hasShape(listOf("Ljava/lang/String;"), "V") && called.any { it.sameAs(method) }
        }
        .only(PATCH, "the method that adds a recent search")
    return mutableOf(add).also { it.requireLocals(PATCH, 1) }
}
