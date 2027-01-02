/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.compat.AppCompatibilities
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
import app.morphe.patches.tumblr.misc.extension.requireLocals
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.EXTENSION_ROOT
import app.morphe.patches.tumblr.misc.settings.settingsPatch
import app.morphe.util.isJumpTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method

private const val PATCH = "Remind me about image descriptions"
private const val STRING = "Ljava/lang/String;"

internal const val PICTURE_REMINDER_HOOK = "$EXTENSION_PACKAGE/ui/PictureReminder;->holds(Landroid/app/Activity;" +
    "Ljava/lang/Enum;Ljava/util/List;${STRING}Ljava/lang/Runnable;)Z"

/** Tumblr's post editor, the parts of a post it keeps, and its picture. All keep their names. */
internal const val EDITOR = "Lcom/tumblr/posts/postform/CanvasActivity;"
internal const val EDITOR_BLOCKS = "Lcom/tumblr/posts/postform/CanvasBlocksData;"
internal const val EDITOR_PICTURE = "Lcom/tumblr/posts/postform/blocks/ImageBlock;"

/** What the editor logs as it sends a post. */
internal const val SEND_LOG = "Posted/S/Q/Drafted a post"

/** The hint in the box a picture's description is typed in. A resource, so its name is kept. */
internal const val DESCRIPTION_HINT = "alt_text_hint_2"

/** The post menu's choice that keeps a post as a draft. An enum's constant, so its name is kept. */
private const val DRAFT_CHOICE = "SAVE_AS_DRAFT"

/**
 * Asks `PictureReminder.holds` before the editor sends a post, and returns without sending while it
 * answers true.
 *
 * Every way of posting from the editor runs the one [EDITOR] method that logs [SEND_LOG]: the post
 * button, whichever of Post, Queue, Schedule, draft or private its menu is set to, and the step after
 * Tumblr's own reminder about tags. Leaving the editor and keeping a draft is another method, so that's
 * never asked about. The hook gets the editor, the menu's choice, the post's own parts, the name of the
 * method a picture answers its description with, and Tumblr's own Runnable that sends the post, which
 * Post anyway runs. What the post reblogs is kept apart from those parts, so it's never counted.
 *
 * In Tumblr 47.7.0.108 those are `CanvasActivity.O8`, `PostData.G`, `CanvasBlocksData.f`, `ImageBlock.h`
 * and `kp3` (2027-01-01).
 */
@Suppress("unused")
val remindImageDescriptionsPatch = bytecodePatch(
    name = PATCH,
    description = "Asks before you post, queue or schedule a picture that has no description, and takes you to the picture so" +
        " you can add one. Posting anyway is one tap. Drafts and private posts go through. Starts off. Turn it on in Tumblr" +
        " settings > HushTumblr > Posts.",
    default = true,
) {
    category("Posts")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireStatusMethod("remindImageDescriptions")
        requireStatusMethod("pictureReminder")
        // Found and checked before the edit, so a refusal leaves the APK as it was.
        val editor = resolveEditorSend()
        val first = editor.send.getInstruction(0)
        editor.send.addInstructionsWithLabels(
            0,
            """
                new-instance v0, ${editor.again.substringBefore("->")}
                invoke-direct { v0, p0, p1 }, ${editor.again}
                iget-object v1, p0, ${editor.draft}
                invoke-virtual { v1 }, ${editor.choice}
                move-result-object v2
                invoke-virtual { v1 }, ${editor.parts}
                move-result-object v1
                invoke-virtual { v1 }, ${editor.list}
                move-result-object v1
                const-string v3, "${editor.description}"
                invoke-static { p0, v2, v1, v3, v0 }, $PICTURE_REMINDER_HOOK
                move-result v0
                if-eqz v0, :hush_send
                return-void
            """,
            ExternalLabel("hush_send", first),
        )
        enableCapability("pictureReminder")
        enableStatus("remindImageDescriptions")
    }
}

/**
 * The editor's [send] method and the members the hook's answer is made from: the constructor of the
 * Runnable that sends [again], the field the editor keeps its [draft] in, the draft's post menu
 * [choice] and its [parts], those as a [list], and the name of a picture's [description] method.
 */
internal class EditorSend(
    val send: MutableMethod,
    val again: String,
    val draft: String,
    val choice: String,
    val parts: String,
    val list: String,
    val description: String,
)

/** Finds them all, throwing when this build has none or several of one. */
internal fun BytecodePatchContext.resolveEditorSend(): EditorSend {
    requireExtensionHook(PATCH, PICTURE_REMINDER_HOOK)
    fun kept(type: String) = classDefByOrNull(type) ?: throw PatchException("$PATCH: $type wasn't found")
    val editor = kept(EDITOR)
    val send = editor.methods.filter { SEND_LOG in it.strings() }.only(PATCH, "the method that sends the editor's post")
    requireShape(PATCH, !send.isStatic() && send.hasShape(listOf("Z"), "V"), "the editor's send method takes something else now")
    requireShape(PATCH, !send.isJumpTarget(0), "the editor's send method jumps back to its start")
    val body = send.instructionList()
    val again = body.mapNotNull { it.methodRef() }.filter { it.name == "<init>" && it.hasShape(listOf(EDITOR, "Z"), "V") }
        .distinctBy { it.toString() }.only(PATCH, "the step that sends a post again")
    requireShape(PATCH, "Ljava/lang/Runnable;" in kept(again.definingClass).interfaces, "the step that sends a post again isn't a Runnable")
    val draft = editor.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == CANVAS_POST }
        .only(PATCH, "the editor's draft")
    val choices = body.mapNotNull { it.fieldRef() }.filter { it.name == DRAFT_CHOICE }.map { it.type }.distinct()
        .only(PATCH, "the post menu's choices")
    val choice = kept(POST_DATA).methods.filter { it.answers { type -> type == choices } }.only(PATCH, "the post menu's choice")
    val parts = kept(CANVAS_POST).methods.filter { it.answers { type -> type == EDITOR_BLOCKS } }.only(PATCH, "the draft's parts")
    val list = kept(EDITOR_BLOCKS).methods.filter { method ->
        method.answers { type -> classDefByOrNull(type)?.superclass == "Ljava/util/ArrayList;" }
    }.only(PATCH, "the list of the draft's parts")
    val description = mutableListOf<String>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(EXTENSION_ROOT)) owner.methods.forEach { description += it.describedBy() }
    }
    val target = mutableOf(send).also { it.requireLocals(PATCH, 4) }
    return EditorSend(target, again.toString(), draft.toString(), choice.toString(), parts.toString(), list.toString(),
        description.distinct().only(PATCH, "the method a picture answers its description with"))
}

/** The names of the methods this one reads a picture's description with, when it's the one that asks for it. */
internal fun Method.describedBy(): List<String> {
    val body = instructionList()
    if (body.none { it.fieldRef()?.name == DESCRIPTION_HINT }) return emptyList()
    return body.mapNotNull { it.methodRef() }
        .filter { it.definingClass == EDITOR_PICTURE && it.hasShape(emptyList(), STRING) }.map { it.name }
}

/** An instance method that takes nothing and answers a type [wanted] accepts. */
private fun Method.answers(wanted: (String) -> Boolean): Boolean =
    !isStatic() && parameterTypes.isEmpty() && wanted(returnType)
