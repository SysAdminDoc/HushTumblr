/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tumblr.lookup.fieldRef
import app.morphe.patches.tumblr.lookup.instructionList
import app.morphe.patches.tumblr.lookup.isStatic
import app.morphe.patches.tumblr.lookup.methodRef
import app.morphe.patches.tumblr.lookup.mutableOf
import app.morphe.patches.tumblr.lookup.only
import app.morphe.patches.tumblr.lookup.requireExtensionHook
import app.morphe.patches.tumblr.lookup.requireShape
import app.morphe.patches.tumblr.lookup.stringRef
import app.morphe.patches.tumblr.lookup.strings
import app.morphe.patches.tumblr.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.tumblr.misc.extension.enableCapability
import app.morphe.patches.tumblr.misc.extension.enableStatus
import app.morphe.patches.tumblr.misc.extension.parameterRegister
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.EXTENSION_ROOT
import app.morphe.patches.tumblr.misc.settings.settingsPatch
import app.morphe.util.isBranchTarget
import app.morphe.util.isJumpTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val PATCH = "Quick tags"
private const val EDIT_TEXT = "Landroid/widget/EditText;"
private const val VIEW_GROUP = "Landroid/view/ViewGroup;"

internal const val QUICK_TAGS_HOOK =
    "$EXTENSION_PACKAGE/ui/QuickTags;->bind(${EDIT_TEXT}Landroid/view/View;$VIEW_GROUP)V"

internal const val QUICK_TAGS_POST_HOOK =
    "$EXTENSION_PACKAGE/ui/QuickTags;->post(Ljava/lang/Object;Ljava/lang/Object;)V"

internal const val QUICK_TAGS_REBLOG_HOOK =
    "$EXTENSION_PACKAGE/ui/QuickTags;->reblogging(Ljava/lang/Object;)V"

/** The post the tag screen is handed, and the kind a post being made or answered is. Both keep their names. */
internal const val POST_DATA = "Lcom/tumblr/model/PostData;"
internal const val CANVAS_POST = "Lcom/tumblr/model/CanvasPostData;"

/** Where an answer keeps its ask, and so its asker. Kept by name for its parcel, as `QuickTags.ASK` reads it. */
internal const val ASK = "Lcom/tumblr/posts/postform/blocks/AskWrapper;"

/** What Tumblr logs as it starts a reblog's draft, with the post's id after it. */
internal const val REBLOG_LOG = "Reblogging post id: "

/** The views Tumblr hands the class that runs a tag screen: the box, the suggestions, the tags, the error line and the drop area. */
private val TAG_VIEWS = listOf(EDIT_TEXT, "Landroidx/recyclerview/widget/RecyclerView;", VIEW_GROUP, "Landroid/widget/TextView;", VIEW_GROUP)

/** The gap between Tumblr's suggestions, which only that class asks for. A resource, so its name is kept. */
internal const val TAG_GAP = "advanced_post_options_tag_pill_space"

/**
 * Puts a row of the person's own tag sets on the screen that tags a post.
 *
 * One class runs both of Tumblr's tag screens, the full page and the sheet. Its setup takes the
 * [TAG_VIEWS] and spaces the suggestions by [TAG_GAP], and hands the first three of those views to
 * `QuickTags.bind` before anything else, while each is still in its own register.
 *
 * The same class has one method that takes the [POST_DATA] being tagged, and it hands itself and
 * that post to `QuickTags.post` first thing, so an answer's asker can be offered. The extension
 * reads the asker by shape: the one [ASK] field of a [CANVAS_POST] and that class's one public
 * method that answers a String, the asker's blog name. Both are checked here.
 *
 * In Tumblr 47.7.0.108 those are `k9m.e` and `k9m.c`, `CanvasPostData.M` and `AskWrapper.k`
 * (2026-12-25).
 *
 * A reblog's draft keeps the id of the post it's of and none of its tags. The [CANVAS_POST]
 * constructor that logs [REBLOG_LOG] has that post in hand, so it goes to `QuickTags.reblogging`,
 * which keeps its tags by its id until the tag screen gets the draft. The post is `hj1` there, its
 * tags a List of [TAG_MODEL] (2027-01-01).
 */
@Suppress("unused")
val quickTagsPatch = bytecodePatch(
    name = PATCH,
    description = "Adds a row of your own tag sets to the screen where you tag a post or reblog, so one tap puts a" +
        " whole set on it. It can also offer the asker's blog name when you answer an ask, and a post's own tags when you" +
        " reblog it. Starts off. Turn it on in Tumblr settings > HushTumblr > Posts.",
    default = true,
) {
    category("Posts")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireStatusMethod("quickTags")
        requireStatusMethod("quickTagRow")
        val setup = resolveTagScreen()
        val post = resolveTaggedPost(setup)
        val reblog = resolveReblogStart()
        setup.addInstructions(
            0,
            "invoke-static/range { ${setup.parameterRegister(0)} .. ${setup.parameterRegister(2)} }, $QUICK_TAGS_HOOK",
        )
        post.addInstructions(0, "invoke-static/range { p0 .. ${post.parameterRegister(0)} }, $QUICK_TAGS_POST_HOOK")
        reblog.method.addInstructions(reblog.at, "invoke-static { v${reblog.post} }, $QUICK_TAGS_REBLOG_HOOK")
        enableCapability("quickTagRow")
        enableStatus("quickTags")
    }
}

/** Whether the method sets up a tag screen: an instance method that starts with [TAG_VIEWS] and reads [TAG_GAP]. */
internal fun Method.setsUpTagScreen(): Boolean = !isStatic() && returnType == "V" &&
    parameterTypes.take(TAG_VIEWS.size).map(CharSequence::toString) == TAG_VIEWS &&
    instructionList().any { it.fieldRef()?.name == TAG_GAP }

/** Finds that setup and checks it before any edit. */
internal fun BytecodePatchContext.resolveTagScreen(): MutableMethod {
    requireExtensionHook(PATCH, QUICK_TAGS_HOOK)
    val found = mutableListOf<Method>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(EXTENSION_ROOT)) found += owner.methods.filter { it.setsUpTagScreen() }
    }
    val setup = found.only(PATCH, "the method that sets up the tag screen")
    requireShape(PATCH, !setup.isJumpTarget(0), "the tag screen's setup jumps back to its start")
    return mutableOf(setup)
}

/** Whether the method takes the post the tag screen is tagging: an instance method of one [POST_DATA]. */
internal fun Method.takesTaggedPost(): Boolean = !isStatic() && returnType == "V" &&
    parameterTypes.map(CharSequence::toString) == listOf(POST_DATA) && implementation != null

/** Finds the method of [setup]'s class that takes the post, and checks the asker can be read by its shape. */
internal fun BytecodePatchContext.resolveTaggedPost(setup: MutableMethod): MutableMethod {
    requireExtensionHook(PATCH, QUICK_TAGS_POST_HOOK)
    val post = mutableClassDefBy(setup.definingClass).methods.filter { it.takesTaggedPost() }
        .only(PATCH, "the tag screen's method that takes its post")
    requireShape(PATCH, !post.isJumpTarget(0), "the tag screen's post method jumps back to its start")
    requireShape(PATCH, mutableClassDefBy(setup.definingClass).fields.count { !it.isStaticField() && it.type == EDIT_TEXT } == 1,
        "the tag screen doesn't keep exactly one box")
    val canvas = classDefByOrNull(CANVAS_POST)
    requireShape(PATCH, canvas != null && canvas.fields.count { !it.isStaticField() && it.type == ASK } == 1,
        "a post being made doesn't keep exactly one ask")
    val ask = classDefByOrNull(ASK)
    requireShape(PATCH, ask != null && ask.methods.count { it.answersOneName() } == 1, "an ask doesn't answer exactly one name")
    return post
}

/** Where a reblog's draft starts: in front of instruction [at] of [method], with the post it's of in v[post]. */
internal class ReblogStart(val method: MutableMethod, val at: Int, val post: Int)

/** Finds the constructor a reblog's draft is made in, and checks the post's id and tags can be read by their shapes. */
internal fun BytecodePatchContext.resolveReblogStart(): ReblogStart {
    requireExtensionHook(PATCH, QUICK_TAGS_REBLOG_HOOK)
    val start = classDefByOrNull(CANVAS_POST)?.methods?.filter { REBLOG_LOG in it.strings() }.orEmpty()
        .only(PATCH, "the method that starts a reblog's draft")
    val body = start.instructionList()
    val cast = body.indices.take(body.indexOfFirst { it.stringRef() == REBLOG_LOG })
        .filter { body[it].opcode == Opcode.CHECK_CAST }
        .only(PATCH, "the post a reblog's draft is made from")
    val register = (body[cast] as OneRegisterInstruction).registerA
    requireShape(PATCH, register <= 15, "the reblogged post is in v$register, past what the added call can name")
    requireShape(PATCH, !start.isBranchTarget(cast + 1), "something in the reblog's draft jumps past its post")
    val post = classDefByOrNull(body[cast].typeRef()!!)
    requireShape(PATCH, post != null && post.methods.any {
        it.name == "getId" && !it.isStatic() && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/String;"
    }, "the reblogged post doesn't answer its id")
    requireShape(PATCH, post!!.fields.any { !it.isStaticField() && it.type == "Ljava/util/List;" } && post.methods.any { method ->
        method.name == "<init>" && method.instructionList().any { it.methodRef()?.definingClass?.startsWith(TAG_MODEL.dropLast(1)) == true }
    }, "the reblogged post doesn't keep its tags")
    val tag = classDefByOrNull(TAG_MODEL)
    requireShape(PATCH, tag != null && tag.methods.count { it.answersOneName() } == 1, "a tag doesn't answer exactly one name")
    return ReblogStart(mutableOf(start), cast + 1, register)
}

private fun Instruction.typeRef(): String? = ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type

/** A public instance method that takes nothing and answers a String, other than `toString`, as `QuickTags.name` looks for. */
private fun Method.answersOneName(): Boolean = !isStatic() && AccessFlags.PUBLIC.isSet(accessFlags) && parameterTypes.isEmpty() &&
    returnType == "Ljava/lang/String;" && name != "toString"

private fun Field.isStaticField(): Boolean = AccessFlags.STATIC.isSet(accessFlags)
