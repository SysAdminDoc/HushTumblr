/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.misc.extension

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.FixtureTests
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.tumblr.lookup.fieldRef
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.sameAs
import app.morphe.patches.tumblr.misc.settings.SettingsPatchHosts
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/** The address of Tumblr's database goes through the extension, which knows where a clone's really is. */
@Category(FixtureTests::class)
class CloneAddressFixtureTest {
    private val database = "Lcom/tumblr/content/TumblrProvider;"

    private fun slice(build: File) =
        FixtureDex.classes(build, setOf(TUMBLR_APPLICATION, SettingsPatchHosts.CORE_APP, database)).values.toList()

    @Test fun `the database's address is the extension's answer`() {
        for (build in Fixtures.declaredBuilds()) {
            val native = slice(build)
            val context = PatchContexts.of(ExtensionDex.classes() + native)
            val address = context.databaseAddress()!!
            val before = address.instructionList()
            // The database class itself takes its address from here, so the hook is on the right method.
            val start = native.single { it.type == database }.methods.single { it.name == "<clinit>" }.instructionList()
            val asked = start.indexOfFirst { it.methodRef()?.sameAs(address) == true }
            assertTrue(build.name, asked >= 0 && start.drop(asked).any { it.opcode == Opcode.SPUT_OBJECT && it.fieldRef()?.definingClass == database })

            context.followClonedDatabase()

            val after = context.mutableClassDefBy(address.definingClass).methods.single { it.sameAs(address) }.instructionList()
            val at = before.size - 1
            val value = before[at].namedRegisters()
            assertEquals(build.name, before.size + 2, after.size)
            assertEquals(before.dropLast(1).map { it.opcode }, after.take(at).map { it.opcode })
            assertEquals(CLONE_ADDRESS_HOOK, after[at].methodRef().toString())
            assertEquals(listOf(value, value, value), after.takeLast(3).map { it.namedRegisters().distinct() })
            assertEquals(listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), after.takeLast(2).map { it.opcode })
        }
    }

    @Test fun `a Tumblr without that method keeps every other patch`() {
        val context = PatchContexts.of(ExtensionDex.classes() + SettingsPatchHosts.appAndMainActivity())
        assertNull(context.databaseAddress())
        val log = PatchLogCapture.warnings { context.followClonedDatabase() }
        assertTrue(log.toString(), log.any { "Clone app" in it })
    }
}
