/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.ui

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.FixtureTests
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.SETTINGS_STATUS
import app.morphe.patches.tumblr.misc.extension.parameterRegisterNumber
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/**
 * The one method Tumblr's editor sends a post with asks the extension first, with the post menu's
 * choice, the post's own parts and a Runnable that sends it again. Tumblr's own steps stay as they were.
 */
@Category(FixtureTests::class)
class RemindImageDescriptionsFixtureTest {
    @Test fun `each declared build asks before its editor sends a post`() {
        for (build in Fixtures.declaredBuilds()) {
            val context = PatchContexts.of(ExtensionDex.classes() + editorClasses(build))
            val editor = context.resolveEditorSend()
            val before = editor.send.instructionList().map { it.opcode }
            val self = editor.send.parameterRegisterNumber(0) - 1

            remindImageDescriptionsPatch.execute(context)

            val body = editor.send.instructionList()
            assertEquals("${build.name}: Tumblr's own code follows", before, body.drop(14).map { it.opcode })
            assertEquals("${build.name}: the same step sends it again", editor.again, body[1].methodRef()?.toString())
            assertEquals("${build.name}: the menu's choice", editor.choice, body[3].methodRef()?.toString())
            assertEquals("${build.name}: the post's own parts", editor.list, body[7].methodRef()?.toString())
            assertEquals("${build.name}: a picture's description", listOf(editor.description), editor.send.strings().take(1))
            assertEquals(PICTURE_REMINDER_HOOK, body[10].methodRef()?.toString())
            val call = body[10] as FiveRegisterInstruction
            assertEquals("${build.name}: the editor comes first", self, call.registerC)
            assertEquals(5, call.registerCount)
            assertEquals("${build.name}: true returns with nothing sent",
                listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID), body.subList(11, 14).map { it.opcode })
            for (status in listOf("remindImageDescriptions", "pictureReminder")) {
                val answer = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == status }.instructionList().first()
                assertTrue("${build.name}: $status is on", answer.opcode == Opcode.CONST_4 && (answer as NarrowLiteralInstruction).narrowLiteral == 1)
            }
        }
    }

    @Test fun `a build whose pictures answer no description is refused`() {
        val context = PatchContexts.of(ExtensionDex.classes() +
            editorClasses(Fixtures.declaredBuilds().first()).filter { owner -> owner.methods.all { it.describedBy().isEmpty() } })
        val refusal = assertThrows(PatchException::class.java) { context.resolveEditorSend() }
        assertTrue(refusal.message, "answers its description with has 0 matches" in refusal.message!!)
    }

    /** The editor, its post and the post's parts, the step that sends it again, and the view that asks for a description. */
    private fun editorClasses(build: File): List<ClassDef> {
        val found = FixtureDex.classesWhere(build, { true }) { SEND_LOG in it.strings() || it.describedBy().isNotEmpty() }
        val named = FixtureDex.classes(build, setOf(POST_DATA, CANVAS_POST, EDITOR_BLOCKS)).values
        val again = found.single { it.type == EDITOR }.methods.single { SEND_LOG in it.strings() }.instructionList()
            .mapNotNull { it.methodRef() }.filter { it.name == "<init>" && it.hasShape(listOf(EDITOR, "Z"), "V") }.map { it.definingClass }
        val lists = named.single { it.type == EDITOR_BLOCKS }.methods.filter { it.parameterTypes.isEmpty() }.map { it.returnType }
            .filter { it.startsWith("L") && !it.startsWith("Ljava/") }
        return (found + named + FixtureDex.classes(build, (again + lists).toSet()).values).distinctBy { it.type }
    }
}
