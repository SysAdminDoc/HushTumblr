/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.ui

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.FixtureTests
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.SETTINGS_STATUS
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/** A paragraph's line height goes through the extension where it's drawn and where it's measured, and nothing else moves. */
@Category(FixtureTests::class)
class LineSpacingFixtureTest {
    /** The class that draws post text, its style and font enums, and the color format. */
    private fun slice(build: File): List<ClassDef> {
        val drawer = FixtureDex.classesWhere(build, { true }) { COLOR_FAILURE in it.strings() }.single()
        val fonts = drawer.methods.flatMap { it.instructionList() }.mapNotNull { it.methodRef() }
            .filter { it.returnType.startsWith("Lcom/tumblr/font/") }
        return listOf(drawer) + FixtureDex.classes(build, fonts.flatMap { listOf(it.definingClass, it.returnType) }.toSet() + COLOR_FORMAT).values
    }

    private fun context(build: File) = PatchContexts.of(ExtensionDex.classes() + slice(build))

    /** Every step but the hook's two, with a jump's width left out. */
    private fun own(method: Method): List<Opcode> {
        val steps = method.instructionList()
        val added = hooks(method).flatMap { listOf(it, it + 1) }
        return steps.indices.filter { it !in added }.map { steps[it].opcode }.filter { it != Opcode.NOP }
            .map { if (it == Opcode.GOTO_16 || it == Opcode.GOTO_32) Opcode.GOTO else it }
    }

    private fun hooks(method: Method): List<Int> = method.instructionList().let { steps ->
        steps.indices.filter { at -> steps[at].methodRef()?.let { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" } == LINE_HEIGHT_HOOK }
    }

    /** One hook in the method, right after the style's answer, which it takes with the style and puts back. */
    private fun assertHooked(where: String, method: Method) {
        val steps = method.instructionList()
        val at = hooks(method).single()
        assertTrue("$where: the style's line height comes first", steps[at - 2].methodRef()?.hasShape(listOf("I"), "F") == true)
        val height = (steps[at - 1] as OneRegisterInstruction).registerA
        assertEquals("$where: the hook takes the style and its height", listOf(steps[at - 2].namedRegisters()[0], height), steps[at].namedRegisters())
        assertEquals(Opcode.MOVE_RESULT, steps[at + 1].opcode)
        assertEquals("$where: its answer is the height", height, (steps[at + 1] as OneRegisterInstruction).registerA)
    }

    @Test fun `both line heights go through the extension, with or without plain post text`() {
        for (build in Fixtures.declaredBuilds()) {
            for (order in listOf(listOf(lineSpacingPatch), listOf(plainPostTextPatch, lineSpacingPatch), listOf(lineSpacingPatch, plainPostTextPatch))) {
                val context = context(build)
                val sites = context.resolveLineHeights()
                assertEquals("${build.name}: drawn once and measured once", listOf(false, true), sites.map { it.drawn }.sorted())
                val was = sites.map { own(it.method) }
                for (patch in order) patch.execute(context)
                sites.forEach { assertHooked("${build.name} ${it.method.name}", it.method) }
                if (order.size == 1) assertEquals("${build.name}: every step of their own stays", was, sites.map { own(it.method) })
                assertFlags(context, 1)
            }
        }
    }

    @Test fun `a line height that isn't kept refuses before any edit`() {
        for (build in Fixtures.declaredBuilds()) {
            val context = context(build)
            val sites = context.resolveLineHeights()
            sites.last().let { it.method.replaceInstruction(it.at - 1, "nop") }
            assertThrows(PatchException::class.java) { lineSpacingPatch.execute(context) }
            assertTrue("${build.name}: edited before the refusal", sites.all { hooks(it.method).isEmpty() })
            assertFlags(context, 0)
        }
    }

    private fun assertFlags(context: BytecodePatchContext, answer: Int) {
        val status = context.mutableClassDefBy(SETTINGS_STATUS)
        for (flag in listOf("lineSpacing", "postLineSpacing")) {
            val first = status.methods.single { it.name == flag }.instructionList().first()
            assertEquals("$flag answers $answer", answer, (first as NarrowLiteralInstruction).narrowLiteral)
        }
    }
}
