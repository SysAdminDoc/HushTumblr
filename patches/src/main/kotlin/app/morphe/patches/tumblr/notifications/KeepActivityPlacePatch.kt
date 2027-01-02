/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.morphe.patches.tumblr.notifications

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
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
import app.morphe.patches.tumblr.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.tumblr.misc.extension.enableCapability
import app.morphe.patches.tumblr.misc.extension.enableStatus
import app.morphe.patches.tumblr.misc.extension.freeLocalsAt
import app.morphe.patches.tumblr.misc.extension.parameterRegisterNumber
import app.morphe.patches.tumblr.misc.extension.requireLocals
import app.morphe.patches.tumblr.misc.extension.requireStatusMethod
import app.morphe.patches.tumblr.misc.extension.returnEarlyWhen
import app.morphe.patches.tumblr.misc.extension.tumblrExtensionPatch
import app.morphe.patches.tumblr.misc.settings.EXTENSION_ROOT
import app.morphe.patches.tumblr.misc.settings.settingsPatch
import app.morphe.util.isJumpTarget
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val PATCH = "Keep your place in Activity"
private const val ACTIVITY_PLACE = "$EXTENSION_PACKAGE/notifications/ActivityPlace;"
internal const val ACTIVITY_STAYS_PUT_HOOK = "$ACTIVITY_PLACE->staysPut()Z"
internal const val ACTIVITY_STAYS_AT_HOOK = "$ACTIVITY_PLACE->staysAt(Ljava/lang/Object;)Z"
internal const val ACTIVITY_LOADING_HOOK = "$ACTIVITY_PLACE->loading(Z)V"
internal const val HUSH_SCROLL_LIST = "$EXTENSION_PACKAGE/notifications/HushScrollList;"

private const val OBJECT = "Ljava/lang/Object;"
private const val STEP = "invokeSuspend"
private val LOADS = listOf("Lcom/tumblr/bloginfo/BlogInfo;", "Lcom/tumblr/activity/filters/model/ActivityFilterType;", "Ljava/util/Map;", "Z")

/** The step that scrolls the list up: it has the list in register [held] once instruction [read] has run, and ends by handing back [unit]. */
internal class ScrollStep(val method: MutableMethod, val read: Int, val held: Int, val list: String, val unit: String)

internal class ActivityPlacePlan(val back: MutableMethod, val load: MutableMethod, val scroll: ScrollStep, val firstRow: String)

/**
 * Tumblr's activity screen asks for the whole list again whenever it comes back with a different
 * unread count than it left with, and the answer replaces every row loaded so far. Each time the
 * screen is drawn afresh, and after each first load, it also scrolls its list to the top. This asks
 * the extension before both, and tells it when a list starts over, since that one does belong at the
 * top. The list's own state learns to say which row it starts at.
 */
@Suppress("unused")
val keepActivityPlacePatch = bytecodePatch(
    name = PATCH,
    description = "Coming back to Activity keeps you at the row you were reading when something new has arrived," +
        " instead of loading the list over from the top. Pull down at the top to load what's new." +
        " Starts off. Turn it on in Tumblr settings > HushTumblr > Notifications.",
    default = true,
) {
    category("Notifications")
    dependsOn(settingsPatch, tumblrExtensionPatch)
    compatibleWith(*AppCompatibilities.tumblr())

    execute {
        requireStatusMethod("keepActivityPlace")
        requireStatusMethod("activityPlace")
        val plan = resolveActivityPlace()
        plan.back.returnEarlyWhen(PATCH, ACTIVITY_STAYS_PUT_HOOK, "return-void")
        plan.load.addInstructions(0, "invoke-static { v${plan.load.parameterRegisterNumber(LOADS.lastIndex)} }, $ACTIVITY_LOADING_HOOK")
        keepScroll(plan.scroll)
        val list = mutableClassDefBy(plan.scroll.list)
        list.interfaces.add(HUSH_SCROLL_LIST)
        list.methods.add(
            ImmutableMethod(list.type, "hushFirstRow", emptyList(), "I", AccessFlags.PUBLIC.value, null, null, MutableMethodImplementation(2))
                .toMutable().apply { addInstructions(0, "invoke-virtual { p0 }, ${plan.firstRow}\nmove-result v0\nreturn v0") },
        )
        enableCapability("activityPlace")
        enableStatus("keepActivityPlace")
    }
}

/** Ends the step where it would scroll when the extension says the list stays at its row. */
private fun keepScroll(step: ScrollStep) {
    val at = step.read + 1
    val spare = step.method.freeLocalsAt(PATCH, at, 1, reads = listOf(step.held)).single()
    step.method.addInstructions(
        at,
        """
            invoke-static { v${step.held} }, $ACTIVITY_STAYS_AT_HOOK
            move-result v$spare
            if-eqz v$spare, :hush_scroll
            sget-object v$spare, ${step.unit}
            return-object v$spare
        """,
        ExternalLabel("hush_scroll", step.method.getInstruction(at)),
    )
}

private fun MethodReference.takes(): List<String> = parameterTypes.map(CharSequence::toString)

private fun Instruction.builtType(): String? =
    ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type.takeIf { opcode == Opcode.NEW_INSTANCE }

/** The call that animates a list to a row: a static helper of the list's own that takes it, the row, the offset and who waits. */
private fun Instruction.scrolledList(): String? = methodRef()?.takeIf { call ->
    (opcode == Opcode.INVOKE_STATIC || opcode == Opcode.INVOKE_STATIC_RANGE) && call.returnType == OBJECT && call.takes().let {
        it.size == 6 && it[0] == call.definingClass && it[1] == "I" && it[2] == "I" && it[4] == "I" && it[5] == OBJECT
    }
}?.definingClass

private fun resolveScroll(method: MutableMethod): ScrollStep {
    val steps = method.instructionList()
    val call = steps.indices.filter { steps[it].scrolledList() != null }.only(PATCH, "the step that scrolls Activity to the top")
    val list = steps[call].scrolledList()!!
    val held = steps[call].namedRegisters().first()
    val read = steps.indices.filter { at ->
        at < call && steps[at].opcode == Opcode.IGET_OBJECT && steps[at].fieldRef()?.type == list
    }.only(PATCH, "where that step reads its list")
    requireShape(PATCH, (steps[read] as OneRegisterInstruction).registerA == held && held < 16, "the step that scrolls Activity keeps its list elsewhere")
    requireShape(PATCH, (read + 1..call).none { method.isJumpTarget(it) }, "something jumps past the list in the step that scrolls Activity")
    val last = steps.last()
    val unit = steps[steps.size - 2].takeIf { it.opcode == Opcode.SGET_OBJECT }
    requireShape(PATCH, last.opcode == Opcode.RETURN_OBJECT && unit != null &&
        (unit as OneRegisterInstruction).registerA == (last as OneRegisterInstruction).registerA,
        "the step that scrolls Activity doesn't end the way a step does")
    val field = unit!!.fieldRef()!!
    return ScrollStep(method, read, held, list, "${field.definingClass}->${field.name}:${field.type}")
}

/** Every shape check happens before anything changes. */
internal fun BytecodePatchContext.resolveActivityPlace(): ActivityPlacePlan {
    for (hook in listOf(ACTIVITY_STAYS_PUT_HOOK, ACTIVITY_STAYS_AT_HOOK, ACTIVITY_LOADING_HOOK)) requireExtensionHook(PATCH, hook)
    val face = classDefByOrNull(HUSH_SCROLL_LIST)
    requireShape(PATCH, face != null && AccessFlags.INTERFACE.isSet(face.accessFlags) && AccessFlags.PUBLIC.isSet(face.accessFlags) &&
        face.methods.singleOrNull()?.let { it.name == "hushFirstRow" && it.hasShape(emptyList(), "I") } == true,
        "the extension's $HUSH_SCROLL_LIST changed")

    val state = appClassesWithString(ACTIVITY_STATE_TEXT).only(PATCH, "the activity screen's state").type
    fun Instruction.asks(result: String) = opcode == Opcode.INVOKE_VIRTUAL &&
        methodRef()?.let { it.definingClass == state && it.hasShape(emptyList(), result) } == true
    val backs = mutableListOf<Method>()
    val effects = mutableListOf<Method>()
    val screens = mutableListOf<ClassDef>()
    classDefForEach { owner ->
        if (owner.type.startsWith(EXTENSION_ROOT)) return@classDefForEach
        // Coming back: the blog's unread count, asked by its name, against the one the state was loaded with.
        backs += owner.methods.filter { method ->
            !method.isStatic() && method.hasShape(emptyList(), "V") && method.instructionList().let { steps ->
                steps.any { it.asks("I") } && steps.any {
                    it.opcode == Opcode.INVOKE_STATIC && it.methodRef()?.hasShape(listOf("Ljava/lang/String;"), "I") == true
                }
            }
        }
        if (owner.fields.any { it.type == state }) {
            effects += owner.methods.filter { method ->
                method.name == STEP && !method.isStatic() && method.instructionList().any { it.asks("Z") }
            }
        }
        if (owner.methods.any { it.isStatic() && state in it.takes() }) screens += owner
    }
    val back = mutableOf(backs.only(PATCH, "where Activity comes back"))
    back.requireLocals(PATCH, 1)
    val load = mutableOf(mutableClassDefBy(back.definingClass).methods.filter {
        it.name != "<init>" && !it.isStatic() && it.hasShape(LOADS, "V") && it.implementation != null
    }.only(PATCH, "where Activity loads its list"))
    requireShape(PATCH, load.parameterRegisterNumber(LOADS.lastIndex) < 16 && !load.isJumpTarget(0), "Activity's load has no room at its start")

    val scroll = resolveScroll(mutableOf(effects.flatMap { it.instructionList() }.mapNotNull { it.builtType() }.distinct()
        .mapNotNull { classDefByOrNull(it) }.flatMap { it.methods }
        .filter { method -> method.name == STEP && method.instructionList().any { it.scrolledList() != null } }
        .only(PATCH, "the step that scrolls Activity to the top")))
    // The screen asks the same list which row it starts at to tell when to load the next page.
    val firstRow = screens.filter { screen -> screen.methods.any { it.isStatic() && it.takes().containsAll(listOf(state, scroll.list)) } }
        .flatMap { it.methods }.filter { it.isStatic() && it.hasShape(listOf(scroll.list), "Z") }
        .flatMap { it.instructionList() }.mapNotNull { step ->
            step.methodRef()?.takeIf { step.opcode == Opcode.INVOKE_VIRTUAL && it.definingClass == scroll.list && it.hasShape(emptyList(), "I") }
        }.map { it.name }.distinct().only(PATCH, "the first row of Activity's list")
    val list = mutableClassDefBy(scroll.list)
    requireShape(PATCH, list.methods.any { it.name == firstRow && it.hasShape(emptyList(), "I") && !it.isStatic() && AccessFlags.PUBLIC.isSet(it.accessFlags) } &&
        HUSH_SCROLL_LIST !in list.interfaces && list.methods.none { it.name == "hushFirstRow" },
        "Activity's list doesn't say its first row, or already answers the extension")
    return ActivityPlacePlan(back, load, scroll, "${scroll.list}->$firstRow()I")
}
