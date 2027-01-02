/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.notifications

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.FixtureTests
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.SETTINGS_STATUS
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/** Coming back, scrolling up and starting over each go past the extension first, and the rest of Activity runs as it did. */
@Category(FixtureTests::class)
class ActivityPlaceFixtureTest {
    /** Everything that names the screen's state, the steps those classes build and the classes those steps call. */
    private fun slice(build: File): List<ClassDef> {
        val state = FixtureDex.classesWhere(build, { true }) { ACTIVITY_STATE_TEXT in it.strings() }.single()
        val near = FixtureDex.classesWhere(build, { true }) { method ->
            method.parameterTypes.any { it.toString() == state.type } || method.instructionList().any { it.methodRef()?.definingClass == state.type }
        }
        val steps = FixtureDex.classes(build, near.flatMap { it.methods }.flatMap { it.instructionList() }.mapNotNull { it.built() }.toSet())
        val called = steps.values.flatMap { it.methods }.filter { it.name == "invokeSuspend" }.flatMap { it.instructionList() }
            .mapNotNull { it.methodRef()?.definingClass }.toSet()
        return (listOf(state) + near + steps.values + FixtureDex.classes(build, called).values).distinctBy { it.type }
    }

    private fun Instruction.built(): String? =
        ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type.takeIf { opcode == Opcode.NEW_INSTANCE }

    private fun Instruction.calls(): String? = methodRef()?.let { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }

    private fun opcodes(method: Method): List<Opcode> = method.instructionList().map { it.opcode }

    @Test fun `each step asks first and then runs as it did`() {
        for (build in Fixtures.declaredBuilds()) {
            val context = PatchContexts.of(ExtensionDex.classes() + slice(build))
            val plan = context.resolveActivityPlace()
            val back = opcodes(plan.back)
            val load = opcodes(plan.load)
            val scroll = opcodes(plan.scroll.method)
            keepActivityPlacePatch.execute(context)

            val returned = plan.back.instructionList()
            assertEquals("${build.name}: coming back", ACTIVITY_STAYS_PUT_HOOK, returned[0].calls())
            assertEquals(listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID) + back, opcodes(plan.back))

            val loads = plan.load.instructionList()
            assertEquals("${build.name}: a load", ACTIVITY_LOADING_HOOK, loads[0].calls())
            assertEquals("${build.name}: told whether it refreshes", listOf(plan.load.implementation!!.registerCount - 1), loads[0].namedRegisters())
            assertEquals(load, opcodes(plan.load).drop(1))

            val at = plan.scroll.read + 1
            val step = plan.scroll.method.instructionList()
            assertEquals("${build.name}: scrolling up", ACTIVITY_STAYS_AT_HOOK, step[at].calls())
            assertEquals("${build.name}: asked about the list it just read",
                listOf((step[at - 1] as OneRegisterInstruction).registerA), step[at].namedRegisters())
            assertEquals(scroll.take(at) + listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.SGET_OBJECT, Opcode.RETURN_OBJECT) +
                scroll.drop(at), opcodes(plan.scroll.method))

            val list = context.mutableClassDefBy(plan.scroll.list)
            assertTrue("${build.name}: the list answers the extension", HUSH_SCROLL_LIST in list.interfaces)
            assertEquals(plan.firstRow, list.methods.single { it.name == "hushFirstRow" }.instructionList().first().calls())
            assertFlags(context, 1)
        }
    }

    @Test fun `a build without the list's state refuses before any edit`() {
        for (build in Fixtures.declaredBuilds()) {
            val classes = ExtensionDex.classes() + slice(build)
            val plan = PatchContexts.of(classes).resolveActivityPlace()
            val context = PatchContexts.of(classes.filter { it.type != plan.scroll.list })
            assertThrows(Exception::class.java) { keepActivityPlacePatch.execute(context) }
            val back = context.mutableClassDefBy(plan.back.definingClass)
            assertTrue("${build.name}: edited before the refusal", back.methods.none { method ->
                method.instructionList().any { it.calls() in listOf(ACTIVITY_STAYS_PUT_HOOK, ACTIVITY_LOADING_HOOK) }
            })
            assertFlags(context, 0)
        }
    }

    @Test fun `a build without the activity state refuses`() {
        val context = PatchContexts.of(ExtensionDex.classes())
        assertThrows(PatchException::class.java) { keepActivityPlacePatch.execute(context) }
        assertFlags(context, 0)
    }

    private fun assertFlags(context: BytecodePatchContext, answer: Int) {
        val status = context.mutableClassDefBy(SETTINGS_STATUS)
        for (flag in listOf("keepActivityPlace", "activityPlace")) {
            val first = status.methods.single { it.name == flag }.instructionList().first()
            assertEquals("$flag answers $answer", answer, (first as NarrowLiteralInstruction).narrowLiteral)
        }
    }
}
