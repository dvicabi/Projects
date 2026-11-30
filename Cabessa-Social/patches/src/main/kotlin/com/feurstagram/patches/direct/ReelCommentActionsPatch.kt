package com.feurstagram.patches.direct

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.quoicouview.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val COMMENT_BRIDGE = "Lcom/feurstagram/extension/ReelCommentNative;"
private const val COMMENT = "LX/05so;"
private const val COMMENT_CREATE = "LX/0L5o;"
private const val COMMENT_LIKE = "LX/0ErY;"
private const val COMMENT_REPLIES = "LX/0L5X;"
private const val SESSION = "Lcom/instagram/common/session/UserSession;"
private const val MEDIA = "Lcom/instagram/feed/media/Media;"
private const val USER = "Lcom/instagram/user/model/User;"
private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val LIST = "Ljava/util/List;"
private const val INTEGER = "Ljava/lang/Integer;"
private const val BOOLEAN = "Ljava/lang/Boolean;"
private const val STATUS = "LX/05hR;"
private const val HEAD_PRESENT = "cabessaHeadFlagPresent"
private const val TAIL_PRESENT = "cabessaTailFlagPresent"
private const val ITEMS_PRESENT = "cabessaReplyItemsPresent"

/**
 * Inspected against 456.0.0.53.78. Uses the installed client's session, request
 * builders, parsers and breadcrumb method. Never constructs a transport,
 * extracts credentials, retries a post or opens a comment/Reel Activity.
 */
@Suppress("unused")
val reelCommentActionsPatch = bytecodePatch(
    name = "Isolated Reel comment actions",
    description = "Native comment creation, replies and comment likes for the selected Reel, with explicit independent reply pagination.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    extendWith(EXTENSION)

    execute {
        fun method(type: String, name: String, args: List<String>, result: String): MutableMethod =
            mutableClassDefBy(type).methods.singleOrNull {
                it.name == name && it.params == args && it.returnType == result &&
                    AccessFlags.PUBLIC.isSet(it.accessFlags)
            } ?: throw PatchException("Native comment method changed: $type->$name")
        fun field(type: String, name: String, result: String) {
            if (classDefBy(type).fields.none {
                    it.name == name && it.type == result && AccessFlags.PUBLIC.isSet(it.accessFlags)
                }) throw PatchException("Native comment field changed: $type->$name")
        }
        fun anchors(target: MutableMethod, vararg expected: String) {
            val strings = target.instructions.mapNotNull {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
            }.toSet()
            if (!strings.containsAll(expected.toList()))
                throw PatchException("Native comment wire anchors changed: ${target.definingClass}->${target.name}")
        }

        method(SESSION, "hasEnded", emptyList(), "Z")
        method(MEDIA, "getId", emptyList(), STRING)
        method(MEDIA, "A7m", emptyList(), STRING)
        method(MEDIA, "A7u", emptyList(), STRING)
        method(USER, "A7M", emptyList(), STRING)
        anchors(method(STATUS, "EkW", emptyList(), "Z"), "ok")
        field("LX/03oM;", "A01", "LX/03oN;")
        field("LX/0007;", "A01", INTEGER)
        field("LX/0007;", "A0N", INTEGER)
        method("LX/03oN;", "A02", listOf("LX/0weE;", "LX/0weE;", SESSION), "LX/03oV;")
        method("LX/03oN;", "A03", listOf("LX/0weE;", SESSION), "LX/03oV;")
        method("LX/06t9;", "A0C", listOf(INTEGER), "V")
        method("LX/06t9;", "A0N", listOf(STRING, "[Ljava/lang/Object;"), "V")
        method("LX/06t9;", "AQH", listOf(STRING, STRING), "V")
        method("LX/06t9;", "A0K", listOf(STRING, STRING), "V")
        field("LX/06t9;", "A0V", "Z")
        anchors(method("LX/06t9;", "A05", emptyList(), "LX/03qz;"), "_uid", "SIGNATURE.%s", "signed_body")
        method("LX/06t8;", "A0P", emptyList(), "LX/03pB;")
        method("LX/023W;", "A0E", listOf("LX/03oN;", "LX/0weE;", SESSION), "LX/03oV;")
        method("LX/0222;", "A1Q", listOf("LX/06t9;", STRING, "[Ljava/lang/Object;"), "V")
        method("LX/0220;", "A0o", emptyList(), STRING)
        field("LX/03ti;", "A01", "LX/03ti;")
        method("LX/03ti;", "A0I", emptyList(), STRING)
        field("LX/0qxJ;", "A00", "LX/0qxJ;")
        method("LX/0qxJ;", "A00", listOf("J", "I", "I"), STRING)
        for (parser in listOf("LX/0N3o;", "LX/0ErS;", "LX/0N3U;")) field(parser, "A00", parser)
        val createParser = method("LX/0N3o;", "unsafeParseFromJson", listOf("LX/06o3;"), OBJECT)
        anchors(createParser, "comment", "comment_creation_key", "comment_post_error", "mitigation", "cause")
        anchors(method("LX/0ErS;", "unsafeParseFromJson", listOf("LX/06o3;"), OBJECT),
            "comment_like_error_key", "comment_unlike_error_key")
        val replyParser = method("LX/0N3U;", "unsafeParseFromJson", listOf("LX/06o3;"), OBJECT)
        anchors(replyParser, "child_comments", "has_more_head_child_comments", "has_more_tail_child_comments",
            "next_min_child_cursor", "next_max_child_cursor")
        anchors(method("Lcom/instagram/comments/mvvm/data/network/MediaChildCommentNetworkFetcherKt;", "A00",
            listOf("LX/0IVX;", SESSION, STRING, "Ljava/util/Set;", "LX/0Yza;", "Z", "Z", "Z"), OBJECT),
            "media/%s/comments/%s/inline_child_comments/", "max_id", "min_id")
        val postArgs = listOf("Lcom/instagram/api/schemas/CommentGiphyMediaInfo;", "LX/0CvW;", "LX/0J8b;",
            SESSION, MEDIA, "LX/0J8K;", "LX/0NBm;", STRING, STRING, STRING, STRING)
        val posting = "Lcom/instagram/comments/mvvm/data/network/CommentPostingRequestExtensionsKt;"
        anchors(method(posting, "A00", postArgs + "LX/0Yza;", OBJECT), "media/%s/comment/")
        anchors(method(posting, "A01", postArgs, "Ljava/util/LinkedHashMap;"),
            "comment_text", "idempotence_token", "comment_creation_key", "user_breadcrumb", "radio_type")
        anchors(method("LX/054i;", "FV8", listOf(MEDIA, "LX/0024;", "LX/08z9;"), "V"),
            "media/%s/comment_like/", "media/%s/comment_unlike/")

        field(COMMENT, "A0E", USER)
        for (name in listOf("A0y", "A0z", "A13", "A15")) field(COMMENT, name, STRING)
        field(COMMENT, "A0L", BOOLEAN)
        field(COMMENT, "A0l", INTEGER)
        field(COMMENT, "A0i", INTEGER)
        val serializer = method("LX/05na;", "A00", listOf("LX/06o1;", COMMENT), "V")
        // Check wire-to-field proximity, not just the existence of obfuscated fields.
        fun serializedField(name: String, wire: String) {
            val code = serializer.instructions.toList()
            val index = code.indexOfFirst {
                ((it as? ReferenceInstruction)?.reference as? FieldReference)?.let { ref ->
                    ref.definingClass == COMMENT && ref.name == name
                } == true
            }
            if (index < 0 || code.drop(index + 1).take(8).none {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == wire
                }) throw PatchException("Native comment metadata changed: $name/$wire")
        }
        serializedField("A0y", "idempotence_token")
        serializedField("A0z", "media_id")
        serializedField("A15", "replied_to_comment_id")
        serializedField("A0L", "has_liked_comment")
        serializedField("A0l", "comment_like_count")
        serializedField("A0i", "child_comment_count")
        field(COMMENT_CREATE, "A00", COMMENT)
        for (name in listOf("A01", "A02", "A03", "A04", "A05")) field(COMMENT_CREATE, name, STRING)
        field(COMMENT_CREATE, "A07", "Z")
        field(COMMENT_LIKE, "A00", STRING)
        field(COMMENT_REPLIES, "A04", LIST)
        for (name in listOf("A02", "A03")) field(COMMENT_REPLIES, name, STRING)
        for (name in listOf("A05", "A06")) field(COMMENT_REPLIES, name, "Z")

        // Native flags default to false and the list defaults to empty. Record
        // presence so an incomplete response cannot silently end pagination.
        val response = mutableClassDefBy(COMMENT_REPLIES)
        for (name in listOf(HEAD_PRESENT, TAIL_PRESENT, ITEMS_PRESENT)) {
            if (response.fields.any { it.name == name }) throw PatchException("Duplicate reply presence field")
            response.fields.add(MutableField(ImmutableField(COMMENT_REPLIES, name, "Z",
                AccessFlags.PUBLIC.value or AccessFlags.SYNTHETIC.value, null, emptyList(), emptySet())))
        }
        val presenceHooks = mapOf("A05" to HEAD_PRESENT, "A06" to TAIL_PRESENT, "A04" to ITEMS_PRESENT).map { (native, present) ->
            val code = replyParser.instructions.toList()
            val expectedOpcode = if (native == "A04") Opcode.IPUT_OBJECT else Opcode.IPUT_BOOLEAN
            val matches = code.indices.filter { index ->
                val ref = (code[index] as? ReferenceInstruction)?.reference as? FieldReference
                code[index].opcode == expectedOpcode && ref?.definingClass == COMMENT_REPLIES && ref.name == native
            }
            val index = matches.singleOrNull() ?: throw PatchException("Reply flag parser changed: $native")
            val assignment = code[index] as TwoRegisterInstruction
            val expectedValueRegister = if (native == "A04") 2 else 0
            if (replyParser.implementation!!.registerCount != 6 || assignment.registerA != expectedValueRegister || assignment.registerB != 3 ||
                code.getOrNull(index + 1)?.opcode !in listOf(Opcode.GOTO, Opcode.GOTO_16))
                throw PatchException("Reply flag parser registers changed: $native")
            index to present
        }
        for ((index, present) in presenceHooks.sortedByDescending { it.first }) replyParser.addInstructions(index + 1, """
            const/4 v0, 0x1
            iput-boolean v0, v3, $COMMENT_REPLIES->$present:Z
        """)

        mutableClassDefBy(COMMENT_BRIDGE).apply {
            fun bridge(name: String, args: List<String>, result: String, registers: Int, code: String) {
                val stub = methods.single { it.name == name && it.params == args && it.returnType == result }
                methods.remove(stub)
                addBridge(name, args, result, registers, code, stub.accessFlags)
            }
            val guard = """
                instance-of v0, p0, $SESSION
                if-eqz v0, :missing
                instance-of v0, p1, $MEDIA
                if-eqz v0, :missing
                check-cast p0, $SESSION
                check-cast p1, $MEDIA
                invoke-virtual { p0 }, $SESSION->hasEnded()Z
                move-result v0
                if-nez v0, :missing
            """
            val missing = """
                :missing
                const/4 v0, 0x0
                return-object v0
            """
            bridge("createRequest", listOf(OBJECT, OBJECT, STRING, STRING, STRING, "J", "I"), OBJECT, 14, """
                $guard
                if-eqz p2, :missing
                if-eqz p4, :missing
                if-ltz p7, :missing
                const-wide/16 v0, 0x0
                cmp-long v0, p5, v0
                if-ltz v0, :missing
                sget-object v0, LX/0qxJ;->A00:LX/0qxJ;
                move-wide v1, p5
                invoke-virtual { p2 }, Ljava/lang/String;->length()I
                move-result v3
                if-eqz v3, :missing
                move v4, p7
                invoke-virtual { v0, v1, v2, v3, v4 }, LX/0qxJ;->A00(JII)$STRING
                move-result-object v5
                if-eqz v5, :missing
                invoke-virtual { p1 }, $MEDIA->getId()$STRING
                move-result-object v2
                if-eqz v2, :missing
                sget-object v0, LX/03oM;->A01:LX/03oN;
                sget-object v1, LX/0N3o;->A00:LX/0N3o;
                invoke-static { v0, v1, p0 }, LX/023W;->A0E(LX/03oN;LX/0weE;$SESSION)LX/03oV;
                move-result-object v0
                filled-new-array { v2 }, [Ljava/lang/Object;
                move-result-object v2
                const-string v1, "media/%s/comment/"
                invoke-static { v0, v1, v2 }, LX/0222;->A1Q(LX/06t9;$STRING[Ljava/lang/Object;)V
                const-string v1, "comment_text"
                invoke-virtual { v0, v1, p2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "idempotence_token"
                invoke-virtual { v0, v1, p4 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "comment_creation_key"
                invoke-virtual { v0, v1, p4 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "user_breadcrumb"
                invoke-virtual { v0, v1, v5 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "replied_to_comment_id"
                invoke-virtual { v0, v1, p3 }, LX/06t9;->A0K($STRING$STRING)V
                const-string v1, "container_module"
                const-string v2, "cabessa_single_reel"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                sget-object v1, LX/03ti;->A01:LX/03ti;
                invoke-virtual { v1 }, LX/03ti;->A0I()$STRING
                move-result-object v2
                const-string v1, "radio_type"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v2, "false"
                const-string v1, "include_carousel_child_mentions"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "is_from_carousel_child_thread"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "is_carousel_bumped_post"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "is_text_app_xpost_attempt"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                invoke-virtual { p1 }, $MEDIA->A7m()$STRING
                move-result-object v2
                const-string v1, "inventory_source"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0K($STRING$STRING)V
                invoke-virtual { p1 }, $MEDIA->A7u()$STRING
                move-result-object v2
                const-string v1, "logging_info_token"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0K($STRING$STRING)V
                invoke-static {}, LX/0220;->A0o()$STRING
                move-result-object v2
                const-string v1, "nav_chain"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0K($STRING$STRING)V
                const/4 v1, 0x1
                iput-boolean v1, v0, LX/06t9;->A0V:Z
                invoke-virtual { v0 }, LX/06t8;->A0P()LX/03pB;
                move-result-object v0
                return-object v0
                $missing
            """)
            bridge("likeRequest", listOf(OBJECT, OBJECT, STRING, "Z"), OBJECT, 8, """
                $guard
                if-eqz p2, :missing
                sget-object v0, LX/03oM;->A01:LX/03oN;
                sget-object v1, LX/0ErS;->A00:LX/0ErS;
                invoke-virtual { v0, v1, v1, p0 }, LX/03oN;->A02(LX/0weE;LX/0weE;$SESSION)LX/03oV;
                move-result-object v0
                sget-object v1, LX/0007;->A01:$INTEGER
                invoke-virtual { v0, v1 }, LX/06t9;->A0C($INTEGER)V
                filled-new-array { p2 }, [Ljava/lang/Object;
                move-result-object v2
                if-eqz p3, :unlike
                const-string v1, "media/%s/comment_like/"
                goto :path
                :unlike
                const-string v1, "media/%s/comment_unlike/"
                :path
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0N($STRING[Ljava/lang/Object;)V
                const-string v1, "container_module"
                const-string v2, "cabessa_single_reel"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v2, "false"
                const-string v1, "is_feed_preview_comment"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "is_reply_highlight"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                invoke-virtual { p1 }, $MEDIA->A7m()$STRING
                move-result-object v2
                const-string v1, "inventory_source"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0K($STRING$STRING)V
                const/4 v1, 0x1
                iput-boolean v1, v0, LX/06t9;->A0V:Z
                invoke-virtual { v0 }, LX/06t8;->A0P()LX/03pB;
                move-result-object v0
                return-object v0
                $missing
            """)
            fun repliesRequest(name: String, cursorKey: String) {
                bridge(name, listOf(OBJECT, OBJECT, STRING, STRING), OBJECT, 8, """
                    $guard
                    if-eqz p2, :missing
                    if-eqz p3, :cursor_valid
                    invoke-static { p3 }, $COMMENT_BRIDGE->validCursor($STRING)Z
                    move-result v0
                    if-eqz v0, :missing
                    :cursor_valid
                    invoke-virtual { p1 }, $MEDIA->getId()$STRING
                    move-result-object v2
                    if-eqz v2, :missing
                    sget-object v0, LX/03oM;->A01:LX/03oN;
                    sget-object v1, LX/0N3U;->A00:LX/0N3U;
                    invoke-virtual { v0, v1, p0 }, LX/03oN;->A03(LX/0weE;$SESSION)LX/03oV;
                    move-result-object v0
                    sget-object v1, LX/0007;->A0N:$INTEGER
                    invoke-virtual { v0, v1 }, LX/06t9;->A0C($INTEGER)V
                    filled-new-array { v2, p2 }, [Ljava/lang/Object;
                    move-result-object v2
                    const-string v1, "media/%s/comments/%s/inline_child_comments/"
                    invoke-virtual { v0, v1, v2 }, LX/06t9;->A0N($STRING[Ljava/lang/Object;)V
                    const-string v1, "$cursorKey"
                    invoke-virtual { v0, v1, p3 }, LX/06t9;->A0K($STRING$STRING)V
                    invoke-virtual { v0 }, LX/06t8;->A0P()LX/03pB;
                    move-result-object v0
                    return-object v0
                    $missing
                """)
            }
            repliesRequest("repliesRequest", "max_id")
            repliesRequest("repliesTailRequest", "min_id")
            fun readField(name: String, type: String, native: String, result: String) {
                bridge(name, listOf(OBJECT), result, 2, """
                    instance-of v0, p0, $type
                    if-eqz v0, :missing
                    check-cast p0, $type
                    iget-object v0, p0, $type->$native:$result
                    return-object v0
                    $missing
                """)
            }
            readField("liked", COMMENT, "A0L", BOOLEAN)
            readField("likes", COMMENT, "A0l", INTEGER)
            readField("replyCount", COMMENT, "A0i", INTEGER)
            readField("parentId", COMMENT, "A15", STRING)
            readField("mediaId", COMMENT, "A0z", STRING)
            readField("token", COMMENT, "A0y", STRING)
            readField("createdToken", COMMENT_CREATE, "A01", STRING)
            readField("replyItems", COMMENT_REPLIES, "A04", LIST)
            bridge("authorId", listOf(OBJECT), STRING, 2, """
                instance-of v0, p0, $COMMENT
                if-eqz v0, :missing
                check-cast p0, $COMMENT
                iget-object v0, p0, $COMMENT->A0E:$USER
                if-eqz v0, :missing
                invoke-virtual { v0 }, $USER->A7M()$STRING
                move-result-object v0
                return-object v0
                $missing
            """)
            bridge("likeAcknowledged", listOf(OBJECT), "Z", 2, """
                instance-of v0, p0, $COMMENT_LIKE
                if-eqz v0, :missing
                check-cast p0, $COMMENT_LIKE
                invoke-virtual { p0 }, $STATUS->EkW()Z
                move-result v0
                if-eqz v0, :missing
                iget-object v0, p0, $COMMENT_LIKE->A00:$STRING
                invoke-static { v0 }, $COMMENT_BRIDGE->hasError($STRING)Z
                move-result v0
                if-nez v0, :missing
                const/4 v0, 0x1
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            val errorFields = listOf("A02", "A03", "A04", "A05").joinToString("\n") { name -> """
                iget-object v0, p0, $COMMENT_CREATE->$name:$STRING
                invoke-static { v0 }, $COMMENT_BRIDGE->hasError($STRING)Z
                move-result v0
                if-nez v0, :missing
            """ }
            bridge("createdComment", listOf(OBJECT), OBJECT, 2, """
                instance-of v0, p0, $COMMENT_CREATE
                if-eqz v0, :missing
                check-cast p0, $COMMENT_CREATE
                invoke-virtual { p0 }, $STATUS->EkW()Z
                move-result v0
                if-eqz v0, :missing
                iget-boolean v0, p0, $COMMENT_CREATE->A07:Z
                if-nez v0, :missing
                $errorFields
                iget-object v0, p0, $COMMENT_CREATE->A00:$COMMENT
                return-object v0
                $missing
            """)
            bridge("repliesPageValid", listOf(OBJECT), "Z", 4, """
                instance-of v0, p0, $COMMENT_REPLIES
                if-eqz v0, :missing
                check-cast p0, $COMMENT_REPLIES
                invoke-virtual { p0 }, $STATUS->EkW()Z
                move-result v0
                if-eqz v0, :missing
                iget-boolean v0, p0, $COMMENT_REPLIES->$ITEMS_PRESENT:Z
                if-eqz v0, :missing
                iget-object v0, p0, $COMMENT_REPLIES->A04:$LIST
                if-eqz v0, :missing
                iget-boolean v0, p0, $COMMENT_REPLIES->$HEAD_PRESENT:Z
                iget-boolean v1, p0, $COMMENT_REPLIES->A05:Z
                iget-object v2, p0, $COMMENT_REPLIES->A02:$STRING
                invoke-static { v0, v1, v2 }, $COMMENT_BRIDGE->cursorStateValid(ZZ$STRING)Z
                move-result v0
                if-eqz v0, :missing
                iget-boolean v0, p0, $COMMENT_REPLIES->$TAIL_PRESENT:Z
                iget-boolean v1, p0, $COMMENT_REPLIES->A06:Z
                iget-object v2, p0, $COMMENT_REPLIES->A03:$STRING
                invoke-static { v0, v1, v2 }, $COMMENT_BRIDGE->cursorStateValid(ZZ$STRING)Z
                move-result v0
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            fun replyCursor(name: String, hasMore: String, cursor: String) {
                bridge(name, listOf(OBJECT), STRING, 2, """
                    invoke-static { p0 }, $COMMENT_BRIDGE->repliesPageValid($OBJECT)Z
                    move-result v0
                    if-eqz v0, :missing
                    check-cast p0, $COMMENT_REPLIES
                    iget-boolean v0, p0, $COMMENT_REPLIES->$hasMore:Z
                    if-eqz v0, :missing
                    iget-object v0, p0, $COMMENT_REPLIES->$cursor:$STRING
                    return-object v0
                    $missing
                """)
            }
            replyCursor("replyCursor", "A05", "A02")
            replyCursor("replyTailCursor", "A06", "A03")
        }
    }
}
