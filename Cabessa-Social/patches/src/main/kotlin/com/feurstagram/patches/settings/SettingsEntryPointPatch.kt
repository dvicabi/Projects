package com.feurstagram.patches.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val SETTINGS_CLASS = "Lcom/feurstagram/extension/Settings;"
private const val TAB_BAR_BINDER = "LX/01yZ;"
private const val TAB_BAR_ID = 0x7f0b40b8
private const val TAB_BAR_SHADOW_ID = 0x7f0b40ba

private fun binderField(instruction: Any?, name: String, type: String): Boolean =
    ((instruction as? ReferenceInstruction)?.reference as? FieldReference)?.let {
        it.definingClass == TAB_BAR_BINDER && it.name == name && it.type == type
    } == true

// The exact reviewed 456 binder resolves id/tab_bar and id/tab_bar_shadow from
// its root View. Four unrelated native holders also store View and ViewGroup
// fields; that broad shape cannot select the navigation bar. Keep its pinned
// descriptor and resource lookup anchors, then require the unique tab-bar store.
internal object TabBarBinderFingerprint : Fingerprint(
    name = "<init>",
    parameters = listOf("Landroid/view/View;"),
    returnType = "V",
    custom = { method, classDef ->
        classDef.type == TAB_BAR_BINDER &&
            method.accessFlags == (AccessFlags.PUBLIC.value or AccessFlags.CONSTRUCTOR.value) &&
            method.implementation?.registerCount == 4 &&
            method.implementation?.instructions?.toList()?.let { body ->
                fun findsView(id: Int) = body.withIndex().any { (index, instruction) ->
                    instruction.opcode == Opcode.CONST &&
                        (instruction as? NarrowLiteralInstruction)?.narrowLiteral == id &&
                        body.getOrNull(index + 1)?.let { lookup ->
                            val ref = (lookup as? ReferenceInstruction)?.reference as? MethodReference
                            lookup.opcode == Opcode.INVOKE_VIRTUAL && ref?.definingClass == "Landroid/view/View;" &&
                                ref.name == "findViewById" && ref.parameterTypes.map { it.toString() } == listOf("I") &&
                                ref.returnType == "Landroid/view/View;"
                        } == true
                }
                findsView(TAB_BAR_ID) && findsView(TAB_BAR_SHADOW_ID) &&
                    body.count { it.opcode == Opcode.IPUT_OBJECT && binderField(it, "A09", "Landroid/view/ViewGroup;") } == 1 &&
                    body.any { it.opcode == Opcode.IPUT_OBJECT && binderField(it, "A08", "Landroid/view/View;") } &&
                    body.any { it.opcode == Opcode.IPUT_OBJECT && binderField(it, "A07", "Landroid/view/View;") }
            } == true
    },
)

@Suppress("unused")
val settingsEntryPointPatch = bytecodePatch(
    name = "Settings entry point",
    description = "Opens display preferences on a long-press of the Following tab " +
        "and installs the fixed social surface policy.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        TabBarBinderFingerprint.method.apply {
            // The value stored into the ViewGroup field is the tab_bar root; it's
            // a stable handle into the window, from which the watcher attaches the
            // long-press settings listener to the Home tab and installs the hiders.
            val tabBarStore = instructions.singleOrNull {
                it.opcode == Opcode.IPUT_OBJECT && binderField(it, "A09", "Landroid/view/ViewGroup;")
            } ?: throw PatchException("Reviewed tab-bar root store changed")
            val tabBarRegister = (tabBarStore as TwoRegisterInstruction).registerA

            addInstructions(
                tabBarStore.location.index + 1,
                "invoke-static { v$tabBarRegister }, " +
                    "$SETTINGS_CLASS->installHomeTabWatcher(Landroid/view/ViewGroup;)V",
            )
        }
    }
}
