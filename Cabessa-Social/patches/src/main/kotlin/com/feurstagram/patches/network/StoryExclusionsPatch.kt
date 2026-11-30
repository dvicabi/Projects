package com.feurstagram.patches.network

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.quoicouview.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val ACCESS = "Lcom/feurstagram/extension/StoryAccess;"
private const val MODEL = "LX/04nc;"
private const val WRAPPER = "LX/05nl;"
private const val KIND = "LX/04nh;"
private const val ITEM = "Lcom/instagram/model/reels/ReelItem;"
private const val USER = "Lcom/instagram/user/model/User;"
private const val SESSION = "Lcom/instagram/common/session/UserSession;"
private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val LIST = "Ljava/util/List;"
private const val INTEGER = "Ljava/lang/Integer;"

/**
 * Contracts inspected in Instagram 456.0.0.53.78 (the signed 0.1.6 base).
 * A0c supplies both fresh and cached native Story items. Its caller supplies the
 * actual UserSession, unlike a global parser hook or the most recent Activity.
 * Also guard unchecked indexed item accessors: returning an empty list alone
 * would let an already-created pager call List.get(0) and crash.
 */
@Suppress("unused")
val storyExclusionsPatch = bytecodePatch(
    name = "Account-scoped Story exclusions",
    description = "Applies local account-specific Story exclusions to cached native Story item access, including authored highlights.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    extendWith(EXTENSION)

    execute {
        fun method(type: String, name: String, parameters: List<String>, result: String): MutableMethod =
            mutableClassDefBy(type).methods.singleOrNull {
                it.name == name && it.params == parameters && it.returnType == result &&
                    AccessFlags.PUBLIC.isSet(it.accessFlags)
            } ?: throw PatchException("Story exclusion contract changed: $type->$name")
        fun field(type: String, name: String, result: String) {
            if (classDefBy(type).fields.none {
                    it.name == name && it.type == result && AccessFlags.PUBLIC.isSet(it.accessFlags)
                }) throw PatchException("Story exclusion field changed: $type->$name")
        }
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

        field(MODEL, "A0X", KIND)
        field(KIND, "A00", STRING)
        field(MODEL, "A2J", STRING)
        field(MODEL, "A1J", LIST)
        field(WRAPPER, "A0b", MODEL)
        field(WRAPPER, "A0c", ITEM)
        field("LX/0007;", "A0N", INTEGER)
        method(USER, "A7M", emptyList(), STRING)
        method(SESSION, "getUserId", emptyList(), STRING)
        method(SESSION, "hasEnded", emptyList(), "Z")
        val author = method(MODEL, "A0P", emptyList(), USER)
        if (!author.reads(MODEL, "A0j") || !author.calls("LX/0Noa;", "E9B"))
            throw PatchException("Native Story author getter changed")
        method(ITEM, "<init>", listOf(USER, INTEGER, STRING, STRING), "V")

        val kindStrings = classDefBy(KIND).methods.single { it.name == "<clinit>" }
            .implementation!!.instructions.mapNotNull {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
            }.toSet()
        if (!kindStrings.containsAll(listOf("user_reel", "private_story", "fan_club_story",
                "expiring_story_reel", "highlight_reel", "highlight_rewind_reel")))
            throw PatchException("Supported Story types changed")

        val items = method(MODEL, "A0c", listOf(SESSION), LIST)
        if (AccessFlags.STATIC.isSet(items.accessFlags) || items.implementation!!.registerCount != 29 ||
            !items.reads(MODEL, "A1J") || !items.calls(ITEM, "<init>"))
            throw PatchException("Native cached Story list accessor changed")
        val wrapperItems = method(WRAPPER, "A03", listOf(SESSION, WRAPPER), LIST)
        if (!AccessFlags.STATIC.isSet(wrapperItems.accessFlags) || !wrapperItems.calls(MODEL, "A0c"))
            throw PatchException("Story viewer no longer reads guarded items")
        val placeholderInit = classDefBy(WRAPPER).methods.singleOrNull {
            it.name == "<init>" && it.parameterTypes.map { parameter -> parameter.toString() } ==
                listOf(SESSION, MODEL, "Ljava/lang/Boolean;", STRING, STRING, "Ljava/util/Set;", "I", "J", "Z")
        } ?: throw PatchException("Native Story placeholder constructor changed")
        val placeholderRefs = placeholderInit.implementation!!.instructions.mapNotNull {
            (it as? ReferenceInstruction)?.reference
        }
        if (placeholderRefs.none { (it as? StringReference)?.string == "-PLACEHOLDER" } ||
            placeholderRefs.none { (it as? FieldReference)?.let { ref ->
                ref.definingClass == "LX/0007;" && ref.name == "A0N"
            } == true }) throw PatchException("Native unavailable Story item changed")

        mutableClassDefBy(ACCESS).apply {
            fun bridge(name: String, result: String, registers: Int, code: String) {
                val stub = methods.single { it.name == name && it.params == listOf(OBJECT) }
                methods.remove(stub)
                addBridge(name, listOf(OBJECT), result, registers, code,
                    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value)
            }
            bridge("nativeType", STRING, 2, """
                instance-of v0, p0, $MODEL
                if-eqz v0, :missing
                check-cast p0, $MODEL
                iget-object v0, p0, $MODEL->A0X:$KIND
                if-eqz v0, :missing
                iget-object v0, v0, $KIND->A00:$STRING
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("nativeAuthorId", STRING, 2, """
                instance-of v0, p0, $MODEL
                if-eqz v0, :missing
                check-cast p0, $MODEL
                invoke-virtual { p0 }, $MODEL->A0P()$USER
                move-result-object v0
                if-eqz v0, :missing
                invoke-virtual { v0 }, $USER->A7M()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("nativeOwner", STRING, 2, """
                instance-of v0, p0, $SESSION
                if-eqz v0, :missing
                check-cast p0, $SESSION
                invoke-virtual { p0 }, $SESSION->hasEnded()Z
                move-result v0
                if-nez v0, :missing
                invoke-virtual { p0 }, $SESSION->getUserId()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("nativeModel", OBJECT, 2, """
                instance-of v0, p0, $WRAPPER
                if-eqz v0, :missing
                check-cast p0, $WRAPPER
                iget-object v0, p0, $WRAPPER->A0b:$MODEL
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("nativePlaceholder", OBJECT, 7, """
                check-cast p0, $MODEL
                invoke-virtual { p0 }, $MODEL->A0P()$USER
                move-result-object v0
                sget-object v1, LX/0007;->A0N:$INTEGER
                iget-object v2, p0, $MODEL->A2J:$STRING
                new-instance v4, Ljava/lang/StringBuilder;
                invoke-direct { v4 }, Ljava/lang/StringBuilder;-><init>()V
                invoke-virtual { v4, v2 }, Ljava/lang/StringBuilder;->append($STRING)Ljava/lang/StringBuilder;
                const-string v3, "-PLACEHOLDER"
                invoke-virtual { v4, v3 }, Ljava/lang/StringBuilder;->append($STRING)Ljava/lang/StringBuilder;
                invoke-virtual { v4 }, Ljava/lang/StringBuilder;->toString()$STRING
                move-result-object v3
                new-instance v5, $ITEM
                invoke-direct { v5, v0, v1, v2, v3 }, $ITEM-><init>($USER$INTEGER$STRING$STRING)V
                return-object v5
            """)
        }

        fun guard(method: MutableMethod, predicate: String, hidden: String) {
            if (AccessFlags.STATIC.isSet(method.accessFlags) || method.implementation!!.registerCount <= method.params.size + 1)
                throw PatchException("Story guard has no scratch register")
            method.addInstructionsWithLabels(0, """
                invoke-static/range { p0 .. p1 }, $ACCESS->$predicate($OBJECT$OBJECT)Z
                move-result v0
                if-eqz v0, :cabessa_native
                $hidden
            """, ExternalLabel("cabessa_native", method.instructions.first()))
        }
        guard(items, "hides", """
            invoke-static { }, Ljava/util/Collections;->emptyList()$LIST
            move-result-object v0
            return-object v0
        """)
        // Native A0K allows null for no available media, including its pending-item edge.
        val first = method(MODEL, "A0K", listOf(SESSION), ITEM)
        if (!first.calls(MODEL, "A0c") || !first.reads(MODEL, "A1b"))
            throw PatchException("Native first Story accessor changed")
        guard(first, "hides", "const/4 v0, 0x0\nreturn-object v0")
        val indexed = method(MODEL, "A0L", listOf(SESSION, "I"), ITEM)
        if (!indexed.calls(MODEL, "A0c") || !indexed.calls(LIST, "get"))
            throw PatchException("Native indexed Story accessor changed")
        guard(indexed, "hides", """
            invoke-static/range { p0 .. p0 }, $ACCESS->nativePlaceholder($OBJECT)$OBJECT
            move-result-object v0
            check-cast v0, $ITEM
            return-object v0
        """)
        // This nullable metadata getter bypasses A0c and reads A1J directly.
        val metadata = method(MODEL, "DmK", listOf(SESSION), STRING)
        if (!metadata.reads(MODEL, "A1J"))
            throw PatchException("Cached Story metadata accessor changed")
        guard(metadata, "hides", "const/4 v0, 0x0\nreturn-object v0")
        for (name in listOf("A0D", "A0E", "A0F")) {
            val parameters = if (name == "A0F") listOf(SESSION, "I") else listOf(SESSION)
            val selected = method(WRAPPER, name, parameters, ITEM)
            if (!selected.calls(WRAPPER, "A03") || !selected.calls(LIST, "get"))
                throw PatchException("Story viewer indexed accessor changed: $name")
            guard(selected, "hidesWrapper", "iget-object v0, p0, $WRAPPER->A0c:$ITEM\nreturn-object v0")
        }
    }
}
