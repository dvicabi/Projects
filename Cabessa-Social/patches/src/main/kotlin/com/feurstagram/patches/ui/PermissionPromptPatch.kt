package com.feurstagram.patches.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.feurstagram.patches.quoicouview.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM

private const val SESSION = "Lcom/instagram/common/session/UserSession;"
private const val CONTEXT = "Landroid/content/Context;"
private const val FRAGMENT = "Landroidx/fragment/app/Fragment;"
private const val CONTACT_UPSELL = "LX/0VFn;"
private const val QUEUE = "LX/0Wc5;"
private const val NODE = "LX/0WeM;"
private const val NODE_KIND = "LX/0act;"
private const val STEP = "LX/0TMu;"
private const val MAP_FRAGMENT = "LX/0WYc;"
private const val MAP_MODEL = "LX/0PC1;"

/**
 * Automatic permission education in the inspected Instagram 456.0.0.53.78 base.
 * This patch changes offer eligibility, never Android permission grants or the
 * native request/result broker. Explicit contact import and location actions
 * retain their ordinary permission checks and denial callbacks.
 */
@Suppress("unused")
val permissionPromptPatch = bytecodePatch(
    name = "Quiet automatic permission prompts",
    description = "Stops recurring automatic contacts, location, mixed permissions and push opt-in offers while preserving explicit permission requests.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    execute {
        fun method(type: String, name: String, parameters: List<String>, result: String): MutableMethod =
            mutableClassDefBy(type).methods.singleOrNull {
                it.name == name && it.params == parameters && it.returnType == result
            } ?: throw PatchException("Permission offer contract changed: $type->$name")

        fun MutableMethod.calls(type: String, name: String) = instructions.any {
            ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let { ref ->
                ref.definingClass == type && ref.name == name
            } == true
        }
        fun MutableMethod.reads(type: String, name: String) = instructions.any {
            ((it as? ReferenceInstruction)?.reference as? FieldReference)?.let { ref ->
                ref.definingClass == type && ref.name == name
            } == true
        }
        fun MutableMethod.literal(value: Long) = instructions.any {
            (it as? WideLiteralInstruction)?.wideLiteral == value
        }

        // The complete routine is an automatic daily offer, called only by the
        // three inspected discovery/friending Fragment onResume methods. It
        // checks inactive sync, increments an offer counter (< 6), and opens an
        // upsell. Returning before those effects does not accept/reject consent
        // or falsely record that the user has seen or accepted the offer.
        val contacts = method(CONTACT_UPSELL, "A00",
            listOf(CONTEXT, FRAGMENT, "LX/0M0b;", SESSION), "V")
        if (!AccessFlags.PUBLIC.isSet(contacts.accessFlags) ||
            !AccessFlags.STATIC.isSet(contacts.accessFlags) ||
            !AccessFlags.FINAL.isSet(contacts.accessFlags) ||
            contacts.implementation?.registerCount != 22 ||
            contacts.instructions.firstOrNull()?.opcode != Opcode.CONST_4 ||
            !contacts.calls("LX/06dT;", "A00") ||
            !contacts.calls("LX/0Xby;", "A08") ||
            !contacts.calls("LX/062m;", "A03") ||
            !contacts.reads("LX/0ikB;", "A01") ||
            !contacts.reads("LX/0pdM;", "A00") ||
            !contacts.literal(6L) || !contacts.literal(86_400_000L)) {
            throw PatchException("Native recurring contacts offer changed")
        }
        for (type in listOf("LX/0I3D;", "LX/0RR4;", "LX/0RSO;")) {
            if (!method(type, "onResume", emptyList(), "V").calls(CONTACT_UPSELL, "A00"))
                throw PatchException("Automatic contacts offer caller changed: $type")
        }

        // The common onboarding queue also supplies its initial step, unlike
        // the node eligibility predicate, which some initial launches bypass.
        // Skip the reviewed automatic permission education steps only. Both
        // mixed permission screens and the notification offer are optional;
        // the user can choose permissions in Android settings or an explicit
        // native action. Never change login, security, or permission results.
        val blockedSteps = linkedMapOf(
            "A04" to "CONTACT_INVITE",
            "A05" to "CONTACT_INVITE_NO_SKIP_BUTTON",
            "A06" to "CONTACT_INVITE_REDESIGN_C",
            "A07" to "CONTACT_INVITE_UPDATED_TEXT_NO_ILLUSTRATION",
            "A0H" to "LOCATION_SERVICES",
            "A0L" to "QUICK_PERMISSIONS",
            "A0N" to "SAC_QUICK_PERMISSIONS",
            "A0K" to "PUSH_OPT_IN",
        )
        val stepClass = classDefBy(STEP)
        if (stepClass.superclass != "Ljava/lang/Enum;" || blockedSteps.keys.any { name ->
                stepClass.fields.none {
                    it.name == name && it.type == STEP && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                        AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.FINAL.isSet(it.accessFlags) &&
                        AccessFlags.ENUM.isSet(it.accessFlags)
                }
            }) throw PatchException("Permission offer enum fields changed")
        val enumInit = stepClass.methods.singleOrNull { it.name == "<clinit>" }
            ?.implementation?.instructions ?: throw PatchException("Permission offer enum has no initializer")
        val verifiedNames = mutableSetOf<String>()
        var latestName: String? = null
        for (instruction in enumInit) {
            val reference = (instruction as? ReferenceInstruction)?.reference
            if (reference is StringReference) latestName = reference.string
            if (instruction.opcode == Opcode.SPUT_OBJECT && reference is FieldReference &&
                reference.definingClass == STEP && reference.name in blockedSteps) {
                if (reference.type != STEP || latestName != blockedSteps[reference.name])
                    throw PatchException("Permission offer enum identity changed: ${reference.name}")
                verifiedNames.add(reference.name)
            }
        }
        if (verifiedNames != blockedSteps.keys || classDefBy(NODE).fields.none {
                it.name == "A00" && it.type == NODE_KIND && AccessFlags.PUBLIC.isSet(it.accessFlags)
            }) throw PatchException("Permission offer node contract changed")

        val queue = method(QUEUE, "A01", emptyList(), NODE)
        val original = queue.instructions.toList()
        val expectedOpcodes = listOf(
            Opcode.IGET, Opcode.ADD_INT_LIT8, Opcode.IPUT, Opcode.IGET_OBJECT,
            Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.IF_GE, Opcode.IGET,
            Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST,
            Opcode.RETURN_OBJECT, Opcode.CONST_4, Opcode.RETURN_OBJECT,
        )
        if (!AccessFlags.PUBLIC.isSet(queue.accessFlags) || !AccessFlags.FINAL.isSet(queue.accessFlags) ||
            AccessFlags.STATIC.isSet(queue.accessFlags) || queue.implementation?.registerCount != 4 ||
            original.map { it.opcode } != expectedOpcodes)
            throw PatchException("Native onboarding queue changed")
        fun pair(index: Int, a: Int, b: Int) = (original[index] as? TwoRegisterInstruction)?.let {
            it.registerA == a && it.registerB == b
        } == true
        fun single(index: Int, a: Int) = (original[index] as? OneRegisterInstruction)?.registerA == a
        fun queueField(index: Int, name: String, type: String) =
            (((original[index] as? ReferenceInstruction)?.reference) as? FieldReference)?.let {
                it.definingClass == QUEUE && it.name == name && it.type == type
            } == true
        fun listCall(index: Int, name: String, parameters: List<String>, result: String) =
            (((original[index] as? ReferenceInstruction)?.reference) as? MethodReference)?.let {
                it.definingClass == "Ljava/util/List;" && it.name == name &&
                    it.parameterTypes.map { parameter -> parameter.toString() } == parameters && it.returnType == result
            } == true
        if (!pair(0, 0, 3) || !queueField(0, "A00", "I") || !pair(1, 2, 0) ||
            (original[1] as? NarrowLiteralInstruction)?.narrowLiteral != 1 ||
            !pair(2, 2, 3) || !queueField(2, "A00", "I") ||
            !pair(3, 1, 3) || !queueField(3, "A01", "Ljava/util/List;") ||
            !listCall(4, "size", emptyList(), "I") || !single(5, 0) || !pair(6, 2, 0) ||
            (original[6] as? OffsetInstruction)?.codeOffset != 11 ||
            !pair(7, 0, 3) || !queueField(7, "A00", "I") ||
            !listCall(8, "get", listOf("I"), "Ljava/lang/Object;") || !single(9, 0) || !single(10, 0) ||
            (((original[10] as? ReferenceInstruction)?.reference) as? TypeReference)?.type != NODE ||
            !single(11, 0) || !single(12, 0) || (original[12] as? NarrowLiteralInstruction)?.narrowLiteral != 0 ||
            !single(13, 0)) throw PatchException("Native onboarding queue registers or bounds changed")
        for ((name, parameters) in listOf("A03" to emptyList(), "F6J" to listOf("I"))) {
            if (!method("LX/0Yen;", name, parameters, "V").calls(QUEUE, "A01"))
                throw PatchException("Native onboarding progression changed: $name")
        }
        if (!method("LX/0Yen;", "A05", listOf(QUEUE, "Z"), "V").calls(QUEUE, "A01"))
            throw PatchException("Native initial onboarding selection changed")

        // Map readiness automatically offers a weekly location reminder, an
        // introductory permission sheet, or a platform-request fallback. Only
        // this private readiness routine is changed. The manual map-toggle
        // handler A07 and the shared reminder/request methods stay intact.
        val mapReady = method(MAP_FRAGMENT, "A04", emptyList(), "V")
        val mapOriginal = mapReady.instructions.toList()
        if (!AccessFlags.PRIVATE.isSet(mapReady.accessFlags) ||
            !AccessFlags.FINAL.isSet(mapReady.accessFlags) || AccessFlags.STATIC.isSet(mapReady.accessFlags) ||
            mapReady.implementation?.registerCount != 8 || mapOriginal.size != 92 ||
            mapReady.implementation!!.tryBlocks.isNotEmpty())
            throw PatchException("Native automatic map-location offer routine changed")
        fun mapCall(index: Int, type: String, name: String, parameters: List<String>, result: String) =
            (((mapOriginal[index] as? ReferenceInstruction)?.reference) as? MethodReference)?.let {
                it.definingClass == type && it.name == name &&
                    it.parameterTypes.map { parameter -> parameter.toString() } == parameters && it.returnType == result
            } == true
        fun mapField(index: Int, type: String, name: String, result: String) =
            (((mapOriginal[index] as? ReferenceInstruction)?.reference) as? FieldReference)?.let {
                it.definingClass == type && it.name == name && it.type == result
            } == true
        fun mapSingleCall(index: Int) = (mapOriginal[index] as? FiveRegisterInstruction)?.let {
            it.registerCount == 1 && it.registerC == 3
        } == true
        fun mapConstant(index: Int, register: Int, value: Int) =
            (mapOriginal[index] as? OneRegisterInstruction)?.registerA == register &&
                (mapOriginal[index] as? NarrowLiteralInstruction)?.narrowLiteral == value
        val expectedMapOpcodes = mapOf(
            7 to Opcode.INVOKE_STATIC, 8 to Opcode.CONST_4, 10 to Opcode.INVOKE_STATIC,
            11 to Opcode.CONST_4, 12 to Opcode.CONST_4, 55 to Opcode.RETURN_VOID,
            62 to Opcode.SGET_OBJECT, 63 to Opcode.INVOKE_STATIC, 64 to Opcode.SGET_OBJECT,
            65 to Opcode.IGET_OBJECT, 66 to Opcode.INVOKE_VIRTUAL, 73 to Opcode.INVOKE_STATIC,
            74 to Opcode.GOTO_16, 75 to Opcode.INVOKE_STATIC, 76 to Opcode.MOVE_RESULT_OBJECT,
            77 to Opcode.CONST_16, 78 to Opcode.INVOKE_STATIC, 79 to Opcode.INVOKE_STATIC,
            80 to Opcode.MOVE_RESULT, 81 to Opcode.IF_NEZ, 89 to Opcode.INVOKE_VIRTUAL,
            90 to Opcode.INVOKE_STATIC, 91 to Opcode.GOTO_16,
        )
        if (expectedMapOpcodes.any { (index, opcode) -> mapOriginal[index].opcode != opcode } ||
            !mapCall(7, MAP_MODEL, "A0C", listOf(MAP_MODEL), "Z") || !mapSingleCall(7) ||
            !mapConstant(8, 2, 0) || !mapConstant(11, 6, 0) || !mapConstant(12, 1, 1) ||
            !mapCall(10, MAP_MODEL, "A0B", listOf(MAP_MODEL, "Ljava/lang/String;", "J", "Z"), "V") ||
            !mapField(62, "LX/01sc;", "A00", "LX/01sc;") ||
            !mapCall(63, "LX/02aj;", "A05", listOf("LX/0LaM;", "LX/1Gyl;", "LX/0Z9v;"), "V") ||
            !mapField(64, "LX/0Yuh;", "A03", "LX/0Yuh;") ||
            !mapField(65, MAP_MODEL, "A00", SESSION) ||
            !mapCall(66, "LX/0Yuh;", "A01", listOf(SESSION), "Z") ||
            !mapCall(73, MAP_MODEL, "A06", listOf(MAP_MODEL), "V") ||
            !mapCall(75, "LX/00ne;", "A00", listOf("LX/00gj;"), "LX/00qe;") || !mapSingleCall(75) ||
            !mapConstant(77, 0, 44) ||
            !mapCall(78, "LX/0PFP;", "A19", listOf("Ljava/lang/Object;", "LX/0LaM;", "LX/0Z9v;", "I"), "V") ||
            !mapCall(79, MAP_MODEL, "A0C", listOf(MAP_MODEL), "Z") || !mapSingleCall(79) ||
            !mapCall(89, "LX/0dc8;", "A04", listOf("LX/0Z8A;", "LX/0YVB;", "Lkotlin/jvm/functions/Function0;", "Z"), "V") ||
            !mapCall(90, MAP_MODEL, "A08", listOf(MAP_MODEL), "V") || !mapSingleCall(90))
            throw PatchException("Native map-location offer continuation changed")
        if (!method(MAP_FRAGMENT, "G0R", listOf("LX/0dcQ;"), "V").calls(MAP_FRAGMENT, "A04") ||
            !method(MAP_FRAGMENT, "onViewCreated", listOf("Landroid/view/View;", "Landroid/os/Bundle;"), "V")
                .calls(MAP_FRAGMENT, "A04") ||
            !method(MAP_FRAGMENT, "A07", listOf("LX/0YQg;", MAP_FRAGMENT), "V").calls(MAP_MODEL, "A0C"))
            throw PatchException("Automatic or explicit map-location caller changed")

        contacts.addInstructions(0, "return-void")
        queue.addInstructionsWithLabels(11, buildString {
            // Preserve the native nullable result contract, including a null
            // list entry, without dereferencing a value the original returned.
            append("if-eqz v0, :cabessa_return\n")
            append("iget-object v1, v0, $NODE->A00:$NODE_KIND\n")
            for (field in blockedSteps.keys) {
                append("sget-object v2, $STEP->$field:$STEP\n")
                append("if-eq v1, v2, :cabessa_next\n")
            }
        }, ExternalLabel("cabessa_return", original[11]), ExternalLabel("cabessa_next", original[0]))

        // Insert from the end so every anchor remains an original instruction.
        // The first reminder's result is unused. The other jumps preserve the
        // native data coroutine (75-78), state/tooltips (90), and common map
        // observer initialization (11-55), without claiming permission granted
        // or recording acceptance, refusal, or a shown-prompt counter.
        for ((from, to) in listOf(79 to 90, 64 to 75, 7 to 8)) {
            mapReady.addInstructionsWithLabels(from, "goto/16 :cabessa_map_continue",
                ExternalLabel("cabessa_map_continue", mapOriginal[to]))
        }
    }
}
