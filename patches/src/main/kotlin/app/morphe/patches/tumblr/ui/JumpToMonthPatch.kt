/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tumblr.lookup.appClassesWithString
import app.morphe.patches.tumblr.lookup.fieldRef
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.isStatic
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.mutableOf
import app.morphe.patches.tumblr.lookup.only
import app.morphe.patches.tumblr.lookup.requireExtensionHook
import app.morphe.patches.tumblr.lookup.requireShape
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.tumblr.misc.extension.enableCapability
import app.morphe.patches.tumblr.misc.extension.enableStatus
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.settingsPatch
import app.morphe.patches.tumblr.rootmute.FRAGMENT
import app.morphe.util.isJumpTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val PATCH = "Jump to a month"
private const val MONTH_JUMP = "$EXTENSION_PACKAGE/ui/MonthJump;"
internal const val MONTH_TAB_HOOK = "$MONTH_JUMP->resumed(Ljava/lang/Object;)V"
internal const val MONTH_SHEET_HOOK = "$MONTH_JUMP->opening(Ljava/lang/Object;)V"
internal const val MONTH_CHOICE_HOOK = "$MONTH_JUMP->withChoice(Landroid/view/View;)Landroid/view/View;"
internal const val MONTH_MENU_HOOK = "$MONTH_JUMP->menu(Landroid/view/Menu;)V"
internal const val MONTH_PAGES_HOOK = "$EXTENSION_PACKAGE/ui/MonthJumpPages;->install(Lokhttp3/OkHttpClient\$Builder;)V"
internal const val HUSH_BLOG_TAB = "$EXTENSION_PACKAGE/ui/HushBlogTab;"
internal const val HUSH_LIKES_TAB = "$EXTENSION_PACKAGE/ui/HushLikesTab;"
internal const val HUSH_BLOG_SHEET = "$EXTENSION_PACKAGE/ui/HushBlogSheet;"

/** A blog's Posts and Likes tabs, the tab class under every tab of a blog, and your own blog's older header. */
internal const val BLOG_POSTS_TAB = "Lcom/tumblr/ui/fragment/GraywaterBlogTabPostsFragment;"
internal const val BLOG_LIKES_TAB = "Lcom/tumblr/ui/fragment/GraywaterBlogTabLikesFragment;"
internal const val BLOG_TAB = "Lcom/tumblr/ui/fragment/GraywaterBlogTabTimelineFragment;"
internal const val OWN_BLOG_OLD_HEADER = "Lcom/tumblr/ui/fragment/UserBlogHeaderLegacyFragment;"
internal const val BOTTOM_SHEET = "Lcom/google/android/material/bottomsheet/b;"

/** What the header menus of other people's blogs and your own both say when nobody listens to them. */
internal const val BLOG_MENU_TEXT = "Parent fragment or context must implement BlogHeaderBottomSheetListener"
private const val BLOG_ARGUMENT = "com.tumblr.choose_blog"
private const val RELOAD = "USER_REFRESH"
private const val TEXT = "Ljava/lang/String;"
private const val VIEW = "Landroid/view/View;"
private val BUILDS_A_VIEW = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;")

/** One blog menu: its view builder, the step that hands the view back, that view's register, and the call that closes it. */
internal class BlogMenu(val builder: MutableMethod, val handsBack: Int, val content: Int, val close: String)

/** [blogName] and [reload] are methods of the tab class, each tab's own to call. */
internal class MonthJumpPlan(
    val resume: MutableMethod,
    val blogName: String,
    val reload: String,
    val reloadMode: String,
    val menus: List<BlogMenu>,
    val ownMenu: MutableMethod,
    val clientBuild: MutableMethod,
)

/**
 * Tumblr's API takes `before` on a blog's posts, and its next link carries on from there, so a
 * blog's Posts tab can start anywhere in the blog. This adds the way to ask. The menu in a blog's
 * header is a bottom sheet of one class for other people's blogs and another for your own, each
 * handed over as it starts building its view, and its view goes through the extension on the way out,
 * which puts one more choice under it. Your own blog's older header has an options menu instead,
 * and that's handed over as it's filled. The blog tab on screen hands itself over as it resumes, and
 * the Posts and Likes tabs learn to say their blog's name and to reload as pulling down does. The
 * extension's interceptor, in front of every OkHttp client the app builds, then adds `before` to that
 * one reload, or `sort` for a blog's posts from the first one on.
 */
@Suppress("unused")
val jumpToMonthPatch = bytecodePatch(
    name = PATCH,
    description = "Adds a choice to the menu in a blog's header that takes you to its posts or likes from any month and year," +
        " or shows its posts oldest first. Starts off. Turn it on in Tumblr settings > HushTumblr > Interface. Tumblr can see this one.",
    default = true,
) {
    category("Navigation")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())
    execute {
        requireStatusMethod("jumpToMonth")
        requireStatusMethod("monthJump")
        val plan = resolveMonthJump()
        teachTab(BLOG_POSTS_TAB, HUSH_BLOG_TAB, plan)
        teachTab(BLOG_LIKES_TAB, HUSH_LIKES_TAB, plan)
        plan.resume.addInstructions(0, "invoke-static { p0 }, $MONTH_TAB_HOOK")
        for (menu in plan.menus) {
            mutableClassDefBy(menu.builder.definingClass).apply {
                interfaces.add(HUSH_BLOG_SHEET)
                methods.add(bridge(type, "hushClose", "V", 1, "invoke-virtual { p0 }, ${menu.close}\nreturn-void"))
            }
            // The later insert first, so index 0 still points where it did.
            menu.builder.addInstructions(
                menu.handsBack,
                "invoke-static { v${menu.content} }, $MONTH_CHOICE_HOOK\nmove-result-object v${menu.content}",
            )
            menu.builder.addInstructions(0, "invoke-static { p0 }, $MONTH_SHEET_HOOK")
        }
        plan.ownMenu.addInstructions(0, "invoke-static { p1 }, $MONTH_MENU_HOOK")
        plan.clientBuild.addInstructions(0, "invoke-static { p0 }, $MONTH_PAGES_HOOK")
        enableCapability("monthJump")
        enableStatus("jumpToMonth")
    }
}

private fun bridge(type: String, name: String, result: String, registers: Int, steps: String): MutableMethod =
    ImmutableMethod(type, name, emptyList(), result, AccessFlags.PUBLIC.value, null, null, MutableMethodImplementation(registers))
        .toMutable().apply { addInstructions(0, steps) }

/** The blog tab [type] answers the extension's [face] with what Tumblr's own code calls. */
private fun BytecodePatchContext.teachTab(type: String, face: String, plan: MonthJumpPlan) {
    val tab = mutableClassDefBy(type)
    tab.interfaces.add(face)
    tab.methods.add(bridge(type, "hushBlog", TEXT, 2, "invoke-virtual { p0 }, $type->${plan.blogName}\nmove-result-object v0\nreturn-object v0"))
    tab.methods.add(bridge(type, "hushView", VIEW, 2, "invoke-virtual { p0 }, $FRAGMENT->getView()$VIEW\nmove-result-object v0\nreturn-object v0"))
    tab.methods.add(bridge(type, "hushReload", "V", 2,
        "sget-object v0, ${plan.reloadMode}\ninvoke-virtual { p0, v0 }, $type->${plan.reload}\nreturn-void"))
}

private fun Method.callsItsParent(): Boolean = instructionList().any { step ->
    step.opcode == Opcode.INVOKE_SUPER && step.methodRef()?.let { it.name == name && it.returnType == returnType } == true
}

/** Throws unless the extension declares [face] with exactly the no-argument methods in [declared]. */
private fun BytecodePatchContext.requireFace(face: String, vararg declared: Pair<String, String>) {
    val type = classDefByOrNull(face)
    val abstract = (type?.methods ?: emptyList()).filter { AccessFlags.ABSTRACT.isSet(it.accessFlags) }
    requireShape(PATCH, type != null && AccessFlags.INTERFACE.isSet(type.accessFlags) && AccessFlags.PUBLIC.isSet(type.accessFlags) &&
        abstract.all { it.parameterTypes.isEmpty() } && abstract.map { it.name to it.returnType }.toSet() == declared.toSet(),
        "the extension's $face changed")
}

private fun BytecodePatchContext.appClass(type: String, what: String): ClassDef {
    val found = classDefByOrNull(type)
    requireShape(PATCH, found != null, "this build has no $what ($type)")
    return found!!
}

private fun BytecodePatchContext.resolveMenu(owner: ClassDef): BlogMenu {
    requireShape(PATCH, owner.superclass == BOTTOM_SHEET, "the blog menu ${owner.type} isn't a bottom sheet")
    requireShape(PATCH, HUSH_BLOG_SHEET !in owner.interfaces && owner.methods.none { it.name == "hushClose" }, "${owner.type} already closes itself")
    val builder = mutableOf(owner.methods.filter {
        it.name == "onCreateView" && !it.isStatic() && it.implementation != null && it.hasShape(BUILDS_A_VIEW, VIEW)
    }.only(PATCH, "the blog menu ${owner.type}'s view builder"))
    val steps = builder.instructionList()
    val handsBack = steps.indices.filter { steps[it].opcode == Opcode.RETURN_OBJECT }.only(PATCH, "the blog menu ${owner.type}'s way out")
    val content = (steps[handsBack] as OneRegisterInstruction).registerA
    requireShape(PATCH, content < 16 && builder.implementation!!.registerCount <= 16, "the blog menu ${owner.type} keeps its view where the hook can't name it")
    requireShape(PATCH, !builder.isJumpTarget(0) && !builder.isJumpTarget(handsBack), "something jumps past the blog menu ${owner.type}'s view")
    // Each of the menu's choices closes it once its listener is told, the only call it makes on its parent.
    val close = owner.methods.flatMap { it.instructionList() }.mapNotNull { step ->
        step.methodRef()?.takeIf { step.opcode == Opcode.INVOKE_VIRTUAL && it.definingClass == BOTTOM_SHEET && it.hasShape(emptyList(), "V") }
    }.map { it.name }.distinct().only(PATCH, "the call that closes the blog menu ${owner.type}")
    val closes = appClass(BOTTOM_SHEET, "bottom sheet").methods.any {
        it.name == close && it.hasShape(emptyList(), "V") && !it.isStatic() && AccessFlags.PUBLIC.isSet(it.accessFlags) && it.callsItsParent()
    }
    requireShape(PATCH, closes, "$BOTTOM_SHEET->$close isn't the sheet's own way to close")
    return BlogMenu(builder, handsBack, content, "$BOTTOM_SHEET->$close()V")
}

internal fun BytecodePatchContext.resolveMonthJump(): MonthJumpPlan {
    for (hook in listOf(MONTH_TAB_HOOK, MONTH_SHEET_HOOK, MONTH_CHOICE_HOOK, MONTH_MENU_HOOK)) requireExtensionHook(PATCH, hook)
    requireFace(HUSH_BLOG_TAB, "hushBlog" to TEXT, "hushView" to VIEW, "hushReload" to "V")
    requireFace(HUSH_LIKES_TAB)
    requireShape(PATCH, classDefByOrNull(HUSH_LIKES_TAB)?.interfaces == listOf(HUSH_BLOG_TAB), "the extension's $HUSH_LIKES_TAB changed")
    requireFace(HUSH_BLOG_SHEET, "hushClose" to "V")

    val posts = appClass(BLOG_POSTS_TAB, "blog Posts tab")
    val tab = appClass(BLOG_TAB, "blog tab")
    for (each in listOf(posts, appClass(BLOG_LIKES_TAB, "blog Likes tab"))) {
        requireShape(PATCH, each.superclass == BLOG_TAB, "${each.type} isn't a blog tab anymore")
        requireShape(PATCH, HUSH_BLOG_TAB !in each.interfaces && HUSH_LIKES_TAB !in each.interfaces &&
            each.methods.none { it.name.startsWith("hush") || it.name == "onResume" },
            "${each.type} resumes by itself, or already answers the extension")
    }
    val resume = mutableOf(tab.methods.filter {
        it.name == "onResume" && it.hasShape(emptyList(), "V") && !it.isStatic() && it.implementation != null
    }.only(PATCH, "a blog tab's onResume"))
    requireShape(PATCH, !resume.isJumpTarget(0) && resume.implementation!!.registerCount <= 16, "a blog tab's onResume has no room at its start")
    val name = posts.methods.filter { !it.isStatic() && it.hasShape(emptyList(), TEXT) && BLOG_ARGUMENT in it.strings() && it.callsItsParent() }
        .only(PATCH, "the name of a Posts tab's blog")
    val view = appClass(FRAGMENT, "fragment").methods.any {
        it.name == "getView" && it.hasShape(emptyList(), VIEW) && !it.isStatic() && AccessFlags.PUBLIC.isSet(it.accessFlags)
    }
    requireShape(PATCH, view, "a fragment no longer hands out its view")
    // Pulling down reloads through the one override that looks for that reason and passes it on.
    val reload = posts.methods.filter { method ->
        val reason = method.parameterTypes.singleOrNull()?.toString()
        !method.isStatic() && method.returnType == "V" && reason != null && method.callsItsParent() &&
            method.instructionList().any { step -> step.opcode == Opcode.SGET_OBJECT && step.fieldRef()?.let { it.name == RELOAD && it.type == reason } == true }
    }.only(PATCH, "a Posts tab's reload")
    val reason = reload.parameterTypes.single().toString()
    // Both pass their call on to the class under every tab, so the Likes tab has them from there.
    for (own in listOf(name, reload)) requireShape(PATCH, tab.methods.any {
        it.name == own.name && it.hasShape(own.parameterTypes.map { type -> type.toString() }, own.returnType) &&
            !it.isStatic() && AccessFlags.PUBLIC.isSet(it.accessFlags)
    }, "a blog tab has no ${own.name} of its own")

    val sheets = appClassesWithString(BLOG_MENU_TEXT)
    requireShape(PATCH, sheets.size == 2, "a blog's header has ${sheets.size} menus in this build instead of two")
    val menus = sheets.sortedBy { it.type }.map { resolveMenu(it) }
    val ownMenu = mutableOf(appClass(OWN_BLOG_OLD_HEADER, "older header on your own blog").methods.filter {
        it.name == "onCreateOptionsMenu" && it.hasShape(listOf("Landroid/view/Menu;", "Landroid/view/MenuInflater;"), "V") && !it.isStatic()
    }.only(PATCH, "the older header's options menu"))
    requireShape(PATCH, ownMenu.implementation != null && ownMenu.implementation!!.registerCount <= 16 && !ownMenu.isJumpTarget(0),
        "the older header's options menu has no room at its start")
    val clientBuild = resolveClientBuild(PATCH, MONTH_PAGES_HOOK, "the month's page")
    return MonthJumpPlan(resume, "${name.name}()$TEXT", "${reload.name}($reason)V",
        "$reason->$RELOAD:$reason", menus, ownMenu, clientBuild)
}
