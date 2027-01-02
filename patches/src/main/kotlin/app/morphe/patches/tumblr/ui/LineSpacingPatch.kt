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
import app.morphe.patches.tumblr.lookup.appClassesWithString
import app.morphe.patches.tumblr.lookup.hasShape
import app.morphe.patches.tumblr.lookup.instructionList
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
import app.morphe.util.isJumpTarget
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val PATCH = "Line spacing"
private const val TYPEFACE = "Landroid/graphics/Typeface;"

internal const val LINE_HEIGHT_HOOK = "$EXTENSION_PACKAGE/ui/LineSpacing;->of(Ljava/lang/Object;F)F"

/** What draws a paragraph takes its line height last: room to add, then the multiple. */
internal const val DRAWN = "Landroid/widget/TextView;->setLineSpacing(FF)V"

/** What measures one takes its size, the multiple, the room to add, the typeface and the width. */
internal val MEASURED = listOf("Ljava/lang/CharSequence;", "F", "F", "F", TYPEFACE, "I", "Z")

/**
 * Where Tumblr has a paragraph's line height: the hook goes at [at], right after the paragraph's
 * [style] answers its [height]. [drawn] is whether it's the one a paragraph is drawn with, or else measured.
 */
internal class LineHeightSite(val method: MutableMethod, val at: Int, val style: Int, val height: Int, val drawn: Boolean)

/**
 * Puts more room between the lines of a post's text.
 *
 * The class that draws post text and measures it ahead of time (see `plainPostTextPatch`) asks a
 * paragraph's style for its line height in both places, with the text's length. One answer goes to
 * the paragraph's view and the other to the layout Tumblr measures it with, and both go through
 * `LineSpacing.of` first, so a post's height still fits its text. Nothing else asks for it but the
 * post editor, which keeps Tumblr's spacing.
 *
 * In Tumblr 47.7.0.108 the class is `zim`, `e` draws, `j` measures and the style is `kzm`, whose
 * `k` answers the line height (2027-01-01).
 */
@Suppress("unused")
val lineSpacingPatch = bytecodePatch(
    name = PATCH,
    description = "Adds room between the lines of text in posts: 125% or 150% of Tumblr's own spacing. Starts off." +
        " Turn it on and pick how much in Tumblr settings > HushTumblr > Interface.",
    default = true,
) {
    category("Appearance")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireStatusMethod("lineSpacing")
        requireStatusMethod("postLineSpacing")
        for (site in resolveLineHeights()) site.method.addInstructions(
            site.at,
            """
                invoke-static { v${site.style}, v${site.height} }, $LINE_HEIGHT_HOOK
                move-result v${site.height}
            """,
        )
        enableCapability("postLineSpacing")
        enableStatus("lineSpacing")
    }
}

/** Finds the line height a paragraph is drawn with and the one it's measured with, and checks both before any edit. */
internal fun BytecodePatchContext.resolveLineHeights(): List<LineHeightSite> {
    requireExtensionHook(PATCH, LINE_HEIGHT_HOOK)
    val formatter = appClassesWithString(COLOR_FAILURE).flatMap { it.methods }.filter { COLOR_FAILURE in it.strings() }
        .only(PATCH, "the method that puts formats on post text")
    val owner = classDefBy(formatter.definingClass)
    val sites = owner.methods.flatMap { method ->
        val steps = method.instructionList()
        steps.indices.filter { at ->
            val asked = steps[at].methodRef()
            steps[at].opcode == Opcode.INVOKE_VIRTUAL && asked != null && asked.hasShape(listOf("I"), "F") && !asked.definingClass.startsWith("Landroid/")
        }.map { ask ->
            val where = "${owner.type}->${method.name}"
            val landed = steps.getOrNull(ask + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction
            val style = steps[ask].namedRegisters()[0]
            requireShape(PATCH, landed != null && landed.registerA != style && landed.registerA < 16 && style < 16 &&
                !method.isJumpTarget(ask + 2), "$where doesn't keep the line height its paragraph's style answers")
            requireNames(PATCH, steps[ask].methodRef()!!.definingClass, CODE_STYLE)
            val height = landed!!.registerA
            val used = steps.drop(ask + 2).firstOrNull { height in it.namedRegisters() }
            val call = used?.methodRef()
            val drawn = call != null && "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}" == DRAWN
            requireShape(PATCH, used != null && used.namedRegisters().getOrNull(2) == height &&
                (drawn || used.opcode == Opcode.INVOKE_STATIC_RANGE && call?.hasShape(MEASURED, "I") == true),
                "$where doesn't draw or measure with the line height it asked for")
            LineHeightSite(mutableOf(method), ask + 2, style, height, drawn)
        }
    }
    requireShape(PATCH, sites.size == 2 && sites.count { it.drawn } == 1,
        "post text gets its line height in ${sites.size} places in this build instead of one to draw and one to measure")
    return sites
}
