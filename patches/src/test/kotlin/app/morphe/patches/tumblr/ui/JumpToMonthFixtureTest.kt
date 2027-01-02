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
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.tumblr.lookup.fieldRef
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.SETTINGS_STATUS
import app.morphe.patches.tumblr.rootmute.FRAGMENT
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File

/** D#40: a blog's old posts were only reachable by scrolling through everything newer. */
@Category(FixtureTests::class)
class JumpToMonthFixtureTest {
    private val kept = setOf(BLOG_POSTS_TAB, BLOG_LIKES_TAB, BLOG_TAB, OWN_BLOG_OLD_HEADER, BOTTOM_SHEET, FRAGMENT)

    private fun buildsTheViewer(method: Method): Boolean = method.instructionList().any { step ->
        step.opcode == Opcode.INVOKE_DIRECT_RANGE && step.methodRef()?.let {
            it.name == "<init>" && (it.definingClass == VIDEO_HUB_PARAMS || it.definingClass == IMAGE_HUB_PARAMS)
        } == true
    }

    /** The blog screens, their menus and Tumblr's OkHttp, and with [viewer] the full-screen viewer's openers too. */
    private fun context(build: File, viewer: Boolean = false) =
        PatchContexts.of(ExtensionDex.classes() + FixtureDex.classesWhere(build, { true }) { method ->
            method.definingClass in kept || method.definingClass.startsWith("Lokhttp3/") || BLOG_MENU_TEXT in method.strings() ||
                viewer && buildsTheViewer(method)
        })

    private fun clientBuild(context: BytecodePatchContext): Method =
        context.mutableClassDefBy(CLIENT_BUILDER).methods.single { it.name == "build" && it.parameterTypes.isEmpty() }

    private fun opcodes(steps: List<Instruction>): List<Opcode> = steps.map { it.opcode }.filter { it != Opcode.NOP }

    private fun handsOver(name: String, method: Method, hook: String, parameter: Int) {
        val first = method.instructionList().first()
        assertEquals("$name starts with its hook", hook, first.methodRef().toString())
        val self = method.implementation!!.registerCount - 1 - method.parameterTypes.size
        assertEquals("$name hands over the right thing", listOf(self + parameter), first.namedRegisters())
    }

    @Test fun `the tab, both menus, the older menu and the client each hand themselves over`() {
        for (build in Fixtures.declaredBuilds()) {
            val context = context(build)
            val plan = context.resolveMonthJump()
            assertEquals("${build.name}: one menu for other blogs, one for yours", 2, plan.menus.map { it.builder.definingClass }.toSet().size)
            val resume = opcodes(plan.resume.instructionList())
            val own = opcodes(plan.ownMenu.instructionList())
            val client = opcodes(clientBuild(context).instructionList())
            val builders = plan.menus.map { opcodes(it.builder.instructionList()) }

            jumpToMonthPatch.execute(context)

            handsOver("${build.name}: a blog tab's onResume", plan.resume, MONTH_TAB_HOOK, 0)
            assertEquals(build.name, resume, opcodes(plan.resume.instructionList()).drop(1))
            handsOver("${build.name}: the older menu", plan.ownMenu, MONTH_MENU_HOOK, 1)
            assertEquals(build.name, own, opcodes(plan.ownMenu.instructionList()).drop(1))
            handsOver("${build.name}: OkHttpClient.Builder.build()", clientBuild(context), MONTH_PAGES_HOOK, 0)
            assertEquals(build.name, client, opcodes(clientBuild(context).instructionList()).drop(1))
            for ((k, menu) in plan.menus.withIndex()) {
                val name = "${build.name}: ${menu.builder.definingClass}"
                val steps = menu.builder.instructionList()
                handsOver(name, menu.builder, MONTH_SHEET_HOOK, 0)
                val at = menu.handsBack + 1
                assertEquals("$name: its view goes through the extension", MONTH_CHOICE_HOOK, steps[at].methodRef().toString())
                assertEquals(name, listOf(menu.content), steps[at].namedRegisters())
                assertEquals(name, menu.content, (steps[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: and what comes back is what it shows", Opcode.RETURN_OBJECT, steps[at + 2].opcode)
                assertEquals(name, menu.content, (steps[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name keeps every step of its own", builders[k],
                    opcodes(steps.filterIndexed { i, _ -> i != 0 && i != at && i != at + 1 }))
                val sheet = context.mutableClassDefBy(menu.builder.definingClass)
                assertEquals(name, 1, sheet.interfaces.count { it == HUSH_BLOG_SHEET })
                assertEquals("$name closes as its own choices do", menu.close,
                    sheet.methods.single { it.name == "hushClose" }.instructionList().first().methodRef().toString())
            }
            assertFlags(context)
        }
    }

    @Test fun `the Posts and Likes tabs say their blog's name and reload as pulling down does`() {
        for (build in Fixtures.declaredBuilds()) {
            val context = context(build)
            val plan = context.resolveMonthJump()
            jumpToMonthPatch.execute(context)
            for ((type, face) in listOf(BLOG_POSTS_TAB to HUSH_BLOG_TAB, BLOG_LIKES_TAB to HUSH_LIKES_TAB)) {
                val name = "${build.name}: $type"
                val tab = context.mutableClassDefBy(type)
                assertEquals(name, listOf(face), tab.interfaces.filter { it == HUSH_BLOG_TAB || it == HUSH_LIKES_TAB })
                fun steps(method: String) = tab.methods.single { it.name == method }.instructionList()
                assertEquals(name, "$type->${plan.blogName}", steps("hushBlog").first().methodRef().toString())
                assertEquals(name, "$FRAGMENT->getView()Landroid/view/View;", steps("hushView").first().methodRef().toString())
                assertEquals(name, "USER_REFRESH", steps("hushReload")[0].fieldRef()!!.name)
                assertEquals(name, "$type->${plan.reload}", steps("hushReload")[1].methodRef().toString())
            }
        }
    }

    @Test fun `with Full screen stays on the blog too, the client builder hands itself to both`() {
        for (build in Fixtures.declaredBuilds()) for (first in listOf(jumpToMonthPatch, fullScreenStaysOnBlogPatch)) {
            val context = context(build, viewer = true)
            val client = opcodes(clientBuild(context).instructionList())
            first.execute(context)
            (if (first === jumpToMonthPatch) fullScreenStaysOnBlogPatch else jumpToMonthPatch).execute(context)
            val steps = clientBuild(context).instructionList()
            assertEquals(build.name, setOf(BLOG_VIEWER_PAGES_HOOK, MONTH_PAGES_HOOK), steps.take(2).map { it.methodRef().toString() }.toSet())
            assertEquals(build.name, client, opcodes(steps).drop(2))
        }
    }

    private fun assertFlags(context: BytecodePatchContext) {
        for (flag in listOf("jumpToMonth", "monthJump")) assertEquals(flag, 1, (context.mutableClassDefBy(SETTINGS_STATUS).methods.single {
            it.name == flag }.instructionList().first() as NarrowLiteralInstruction).narrowLiteral)
    }
}
