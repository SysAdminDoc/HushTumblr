/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.privacy

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.FixtureTests
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.sameAs
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.SETTINGS_STATUS
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/**
 * The method that puts a search on Tumblr's recent ones in each declared build, and the question
 * in front of its first instruction. The methods that remove a search and clear the list share its
 * class, and stay as they were.
 */
@Category(FixtureTests::class)
class RecentSearchesFixtureTest {
    @Test
    fun `each declared build leaves a search off the list when asked to and still removes them`() {
        for (build in Fixtures.declaredBuilds()) {
            val store = FixtureDex.classesWhere(build, { true }) { RECENT_SEARCHES_KEY in it.strings() }
            val screen = FixtureDex.classes(build, setOf(SEARCH_ACTIVITY)).values
            val context = PatchContexts.of(ExtensionDex.classes() + store + screen)
            val add = context.resolveRecentSearchAdd()
            val identity = "${build.name}: ${add.definingClass}->${add.name}"
            val before = add.instructionList().map { it.opcode }
            val others = store.single { it.type == add.definingClass }.methods.filter { !it.sameAs(add) }

            // Adding puts the new search first in a list of its own, which removing one never does.
            assertTrue("$identity adds a search", Opcode.FILLED_NEW_ARRAY in before)

            dontSaveRecentSearchesPatch.execute(context)

            val patched = context.mutableClassDefBy(add.definingClass).methods
            val body = patched.single { it.sameAs(add) }.instructionList()
            assertEquals("$identity: the extension is asked first", RECENT_SEARCHES_HOOK, body[0].methodRef()?.toString())
            assertEquals(
                "$identity: true returns at once",
                listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                body.take(4).map { it.opcode },
            )
            assertEquals("$identity: what follows is Tumblr's own code", before, body.drop(4).map { it.opcode })
            for (other in others) assertEquals(
                "${build.name}: ${other.name} is untouched",
                other.instructionList().map { it.opcode },
                patched.single { it.sameAs(other) }.instructionList().map { it.opcode },
            )
            for (flag in listOf("dontSaveRecentSearches", "recentSearches")) {
                val first = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == flag }.implementation!!.instructions.first()
                assertEquals("${build.name}: $flag", 1, (first as NarrowLiteralInstruction).narrowLiteral)
            }
        }
    }
}
