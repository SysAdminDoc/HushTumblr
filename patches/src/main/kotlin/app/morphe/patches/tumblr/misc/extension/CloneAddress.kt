/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.misc.extension

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.isStatic
import app.morphe.patches.tumblr.lookup.mutableOf
import app.morphe.patches.tumblr.lookup.requireExtensionHook
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.namedRegisters
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method

private const val STRING = "Ljava/lang/String;"
internal const val CLONE_ADDRESS_HOOK = "$EXTENSION_PACKAGE/clone/CloneAddress;->provider($STRING)$STRING"

/** All the text in the method that builds the address of Tumblr's own database. */
internal const val DATABASE_ADDRESS_TEXT = "content://"

/**
 * Tumblr's application class builds its database's address from the package name, and the manifest
 * declares the database as exactly `com.tumblr`. Morphe's Clone app patch renames the package to
 * `com.tumblr.morphe` and the database to `com.tumblr.morphe_com.tumblr`, so a clone asks where
 * nothing answers and never gets its blogs, Activity or messages. The address goes through the
 * extension, which answers what the clone's manifest says. The package name itself stays: the
 * other providers start with it, and the clone renames those the way Tumblr asks for them.
 *
 * Found by reading Tumblr 47.7.0.108 (2027-01-01).
 */
internal fun BytecodePatchContext.databaseAddress(): Method? =
    superclassChain(TUMBLR_APPLICATION).mapNotNull { classDefByOrNull(it) }.flatMap { it.methods }.filter { method ->
        method.isStatic() && method.hasShape(emptyList(), STRING) && method.strings() == setOf(DATABASE_ADDRESS_TEXT) &&
            method.instructionList().count { it.opcode == Opcode.RETURN_OBJECT } == 1
    }.toList().singleOrNull()

/** Only a clone needs this, so a Tumblr without the method gets a warning and every other patch. */
internal fun BytecodePatchContext.followClonedDatabase() {
    val address = databaseAddress()
    if (address == null) {
        patchLog.warning("Tumblr no longer builds its database's address in one place, so a copy made with the Clone app " +
            "patch may not load your blogs or Activity. The patches go on without that fix.")
        return
    }
    requireExtensionHook("HushTumblr's extension", CLONE_ADDRESS_HOOK)
    val body = address.instructionList()
    val at = body.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }
    val value = body[at].namedRegisters().single()
    mutableOf(address).addInstructionsAtControlFlowLabel(
        at,
        """
            invoke-static/range { v$value .. v$value }, $CLONE_ADDRESS_HOOK
            move-result-object v$value
        """,
    )
}
