package com.feurstagram.patches.direct

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.feurstagram.patches.network.feedItemFilterPatch
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import org.w3c.dom.Element

private const val LOADER = "Lcom/feurstagram/extension/SharedReelLoader;"
private const val CALLBACK = "Lcom/feurstagram/extension/NativeReelCallback;"
private const val SESSION = "Lcom/instagram/common/session/UserSession;"
private const val MEDIA = "Lcom/instagram/feed/media/Media;"
private const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"
private const val LIST = "Ljava/util/List;"
private const val CONTEXT = "Landroid/content/Context;"
private const val FRAGMENT = "Landroidx/fragment/app/Fragment;"
private const val PUBLIC_STATIC = 9
private const val STORY_HANDLER = "LX/0Fvp;"
private const val INTERACTIVE = "Lcom/instagram/reels/interactive/Interactive;"
private const val PRODUCT = "Lcom/instagram/model/mediatype/ProductType;"
private const val FRAGMENT_ACTIVITY = "Landroidx/fragment/app/FragmentActivity;"
private const val PLAYER_ACTIVITY = "com.feurstagram.extension.SingleReelActivity"

/** A real opaque screen makes the source Story receive Android's pause/stop lifecycle. */
private val singleReelActivityPatch = resourcePatch {
    execute {
        document("AndroidManifest.xml").use { document ->
            val application = document.documentElement.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("Manifest application is missing")
            val activities = application.getElementsByTagName("activity")
            val existing = (0 until activities.length).map { activities.item(it) as Element }
                .filter { it.getAttribute("android:name") == PLAYER_ACTIVITY }
            if (existing.size > 1) throw PatchException("Duplicate isolated player Activity")
            val activity = existing.singleOrNull() ?: document.createElement("activity").also {
                application.appendChild(it)
            }
            activity.setAttribute("android:name", PLAYER_ACTIVITY)
            activity.setAttribute("android:exported", "false")
            activity.setAttribute("android:theme", "@android:style/Theme.Material.NoActionBar")
            activity.setAttribute("android:hardwareAccelerated", "true")
            // Use the caller's existing task/back stack, with ordinary Activity
            // lifecycle. No translucent, floating, noHistory or separate task.
        }
    }
}

/** Story interactive-card click, not the story pager or global Clips launcher. */
private object StorySharedReelFingerprint : Fingerprint(
    definingClass = STORY_HANDLER,
    name = "A01",
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "LX/0LBa;", INTERACTIVE, "Z"),
)


/**
 * This is DirectClipsViewerNavigator.navigateToClipsViewer, not the global
 * Clips launcher. Its native branch writes the selected media ID and message
 * identity into the sparse Direct media viewer's arguments. Ordinary shared
 * attachment clicks, deferred XMA actions and Direct auto-open call this entry.
 */
private object DirectSelectedReelFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf(
        "sparse_media_viewer_media_id",
        "sparse_media_viewer_reply_message_id",
        "Must pass either mediaId or mediaCode",
    ),
    custom = { method, _ ->
        val p = method.parameterTypes.map { it.toString() }
        !AccessFlags.STATIC.isSet(method.accessFlags) && p.size == 23 &&
            p[0] == "Landroid/graphics/RectF;" && p[1] == "Landroid/view/View;" &&
            p[4] == "Lcom/instagram/model/direct/messageid/MessageIdentifier;" &&
            p[10] == STRING && p[11] == STRING && p.takeLast(4).all { it == "Z" }
    },
)

/** Native authenticated fetch of an explicit clips_media_ids JSON array. */
private object SelectedReelFetchFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/clips/api/ClipsApiUtilHelper;",
    strings = listOf("clips/items/", "clips_media_ids", "container_module"),
    custom = { method, _ ->
        val p = method.parameterTypes.map { it.toString() }
        AccessFlags.STATIC.isSet(method.accessFlags) && p.size == 4 &&
            p[0] == SESSION && p[1] != STRING && p[2] == STRING && p[3] == STRING
    },
)

/** A small existing caller provides the exact native request scheduler. */
private object SelectedReelScheduleFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("android_purge_26_q2_ClipsSuggestedCreatorsItemDefinition_getMediaFromServer"),
    custom = { method, _ ->
        val p = method.parameterTypes.map { it.toString() }
        p.size == 3 && p[1] == SESSION && p[2] == STRING
    },
)

private fun MethodReference.params() = parameterTypes.map { it.toString() }

/**
 * Supported only for the inspected 456.0.0.53.78 build. The request and callback
 * references are resolved from the real APK. Pinned model accessors below are
 * checked before patching, so a changed APK fails the build instead of silently
 * launching Instagram's pageable Reel viewer.
 */
@Suppress("unused")
val singleSharedReelPatch = bytecodePatch(
    name = "Single shared Reel player",
    description = "Intercepts selected Direct and Story-shared Reel attachments, fetches only that media " +
        "through the existing authenticated request stack, and opens an isolated video " +
        "player with no next item or native Reel navigation.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    dependsOn(feedItemFilterPatch, singleReelActivityPatch)
    extendWith(EXTENSION)

    execute {
        val direct = DirectSelectedReelFingerprint.method
        val navigator = DirectSelectedReelFingerprint.classDef
        val navigatorType = navigator.type
        val sessionField = navigator.fields.singleOrNull { it.type == SESSION }
            ?: throw PatchException("Direct Reel navigator has no unique session")
        val contextCallIndex = direct.instructions.indexOfFirst {
            val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
            ref?.definingClass == FRAGMENT && ref.name == "getContext" && ref.params().isEmpty()
        }
        if (contextCallIndex < 1) throw PatchException("Direct Reel navigator context access changed")
        val fragmentField = (direct.instructions[contextCallIndex - 1] as? ReferenceInstruction)
            ?.reference as? FieldReference
            ?: throw PatchException("Direct Reel navigator has no fragment field")
        if (fragmentField.definingClass != navigatorType) {
            throw PatchException("Direct Reel navigator context owner changed")
        }
        if (!AccessFlags.PUBLIC.isSet(sessionField.accessFlags) ||
            navigator.fields.none { it.name == fragmentField.name && AccessFlags.PUBLIC.isSet(it.accessFlags) }) {
            throw PatchException("Direct Reel navigator fields are no longer public")
        }

        // Verify the selected-ID/shortcode parameter layout against its actual
        // native first instruction. In the supported build p11 is first copied
        // as media ID, and p12 is converted only if p11 is absent.
        val localCount = direct.implementation!!.registerCount - 24
        val firstMove = direct.instructions.firstOrNull()
        val firstRegisters = firstMove as? com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
        if (firstMove?.opcode != Opcode.MOVE_OBJECT_FROM16 || firstRegisters?.registerB != localCount + 11) {
            throw PatchException("Direct Reel selected-ID argument changed")
        }

        val fetch = SelectedReelFetchFingerprint.method
        val requestType = fetch.returnType
        val requestClass = classDefBy(requestType)
        val finish = requestClass.methods.singleOrNull { method ->
            val strings = method.implementation?.instructions?.mapNotNull {
                ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)?.string
            } ?: emptyList()
            strings.containsAll(listOf("onFinish", "onFail", "onSuccess"))
        } ?: throw PatchException("Native Reel request callback dispatch changed")
        val finishRefs = finish.implementation!!.instructions.mapNotNull {
            (it as? ReferenceInstruction)?.reference as? MethodReference
        }
        val success = finish.implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_VIRTUAL }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }.distinct().singleOrNull {
            it.returnType == "V" && it.params() == listOf(OBJECT)
        } ?: throw PatchException("Native Reel success callback changed")
        val nativeCallback = success.definingClass
        val callbackClass = classDefBy(nativeCallback)
        if (!AccessFlags.PUBLIC.isSet(callbackClass.accessFlags) || AccessFlags.FINAL.isSet(callbackClass.accessFlags) ||
            callbackClass.superclass != OBJECT || callbackClass.methods.any { it.name == "<init>" }) {
            throw PatchException("Native Reel callback construction contract changed")
        }
        val failure = finishRefs.distinct().singleOrNull {
            it.definingClass == nativeCallback && it.returnType == "V" &&
                it.params().size == 1 && it.params()[0] != OBJECT
        } ?: throw PatchException("Native Reel failure callback changed")
        val attach = requestClass.methods.singleOrNull {
            it.parameterTypes.map { p -> p.toString() } == listOf(nativeCallback) && it.returnType == "V"
        } ?: throw PatchException("Native Reel callback attachment changed")
        if (requestClass.methods.none { it.name == "cancel" && it.parameterTypes.isEmpty() && it.returnType == "V" }) {
            throw PatchException("Native Reel request cannot be cancelled")
        }
        val scheduleRefs = SelectedReelScheduleFingerprint.method.instructions.mapNotNull {
            (it as? ReferenceInstruction)?.reference as? MethodReference
        }
        val scheduler = scheduleRefs.distinct().singleOrNull {
            it.returnType == "V" && it.params().size == 2 && it.params()[1] == "I"
        } ?: throw PatchException("Native Reel request scheduler changed")
        if (scheduleRefs.none { it.toString() == fetch.toString() }) {
            throw PatchException("Native Reel scheduler no longer schedules the resolved fetch")
        }

        // These exact response accessors were inspected in the supported APK:
        // Ctz maps raw ClipsItemDict.A02 Media objects; Ctx maps legacy items.
        val responseType = "LX/08Fv;"
        val responseClass = classDefBy(responseType)
        for (name in listOf("Ctz", "Ctx")) {
            val method = responseClass.methods.singleOrNull {
                it.name == name && it.parameterTypes.isEmpty() && it.returnType == LIST
            } ?: throw PatchException("Selected Reel response $name accessor changed")
            if (method.implementation?.instructions?.none {
                    ((it as? ReferenceInstruction)?.reference as? FieldReference)?.type == MEDIA
                } != false) throw PatchException("Selected Reel response accessor no longer extracts Media")
        }
        if (classDefBy(MEDIA).methods.none { it.name == "getId" && it.parameterTypes.isEmpty() && it.returnType == STRING }) {
            throw PatchException("Native Media ID accessor changed")
        }

        // Preserve Instagram's own shortcode -> decimal media ID conversion.
        val codeType = "LX/0I8d;"
        val locatorType = "LX/01om;"
        if (direct.instructions.none {
                val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == codeType && ref.name == "A00" && ref.params() == listOf(STRING) && ref.returnType == STRING
            } || classDefBy(locatorType).methods.none {
                it.name == "A01" && it.parameterTypes.map { p -> p.toString() } == listOf("I") && it.returnType == OBJECT
            }) throw PatchException("Native Reel shortcode conversion changed")

        mutableClassDefBy(LOADER).apply {
            fun bridge(name: String, params: List<String>, result: String, registers: Int, code: String) {
                val stub = methods.singleOrNull { it.name == name && it.parameterTypes.map { p -> p.toString() } == params }
                    ?: throw PatchException("Missing SharedReelLoader.$name bridge stub")
                methods.remove(stub)
                addBridge(name, params, result, registers, code, PUBLIC_STATIC)
            }

            addBridge("openFromDirect", listOf(OBJECT, STRING, STRING), "V", 7, """
                check-cast p0, $navigatorType
                iget-object v0, p0, $navigatorType->${fragmentField.name}:${fragmentField.type}
                invoke-virtual { v0 }, $FRAGMENT->getContext()$CONTEXT
                move-result-object v0
                iget-object v1, p0, $navigatorType->${sessionField.name}:$SESSION
                invoke-static { v0, v1, p1, p2 }, $LOADER->open($CONTEXT$OBJECT$STRING$STRING)V
                return-void
            """, PUBLIC_STATIC)

            bridge("nativeIdFromCode", listOf(STRING), STRING, 3, """
                const v0, 0x3c070
                invoke-static { v0 }, $locatorType->A01(I)$OBJECT
                move-result-object v0
                check-cast v0, $codeType
                invoke-virtual { v0, p0 }, $codeType->A00($STRING)$STRING
                move-result-object v0
                return-object v0
            """)

            bridge("nativeFetch", listOf(OBJECT, STRING, STRING, CALLBACK), OBJECT, 6, """
                check-cast p0, $SESSION
                const/4 v0, 0x0
                invoke-static { p0, v0, p1, p2 }, ${fetch.definingClass}->${fetch.name}($SESSION${fetch.parameterTypes[1]}$STRING$STRING)$requestType
                move-result-object v0
                invoke-virtual { v0, p3 }, $requestType->${attach.name}($nativeCallback)V
                const v1, 0x518fd50f
                invoke-static { v0, v1 }, ${scheduler.definingClass}->${scheduler.name}(${scheduler.params()[0]}I)V
                return-object v0
            """)

            bridge("nativeCancel", listOf(OBJECT), "V", 2, """
                instance-of v0, p0, $requestType
                if-eqz v0, :done
                check-cast p0, $requestType
                invoke-virtual { p0 }, $requestType->cancel()V
                :done
                return-void
            """)

            bridge("nativeResponseMedia", listOf(OBJECT), LIST, 3, """
                instance-of v0, p0, $responseType
                if-eqz v0, :missing
                check-cast p0, $responseType
                invoke-virtual { p0 }, $responseType->Ctz()$LIST
                move-result-object v0
                if-eqz v0, :legacy
                invoke-interface { v0 }, $LIST->isEmpty()Z
                move-result v1
                if-eqz v1, :result
                :legacy
                invoke-virtual { p0 }, $responseType->Ctx()$LIST
                move-result-object v0
                :result
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)

            bridge("nativeMediaId", listOf(OBJECT), STRING, 2, """
                instance-of v0, p0, $MEDIA
                if-eqz v0, :missing
                check-cast p0, $MEDIA
                invoke-virtual { p0 }, $MEDIA->getId()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
        }

        mutableClassDefBy(CALLBACK).apply {
            setSuperClass(nativeCallback)
            // The original native callback subclasses also invoke Object's
            // constructor directly: this no-constructor callback base is a
            // Redex output class. Preserve the compiled Java constructor.
            addBridge(success.name, listOf(OBJECT), "V", 2, """
                invoke-virtual { p0, p1 }, $CALLBACK->success($OBJECT)V
                return-void
            """)
            addBridge(failure.name, failure.params(), "V", 2, """
                invoke-virtual { p0, p1 }, $CALLBACK->failure($OBJECT)V
                return-void
            """)
        }

        // Native own-following directory: the exact request/parser path also used
        // by SubscriptionManagementRepository in the supported stock build.
        val followingBridge = "Lcom/feurstagram/extension/FollowingNative;"
        val followingCallback = "Lcom/feurstagram/extension/FollowingCallback;"
        val followingApi = "LX/0Xbk;"
        val followingResponse = "LX/0HNp;"
        val user = "Lcom/instagram/user/model/User;"
        val activity = "Landroid/app/Activity;"
        val nativeActivity = "Lcom/instagram/base/activity/IgFragmentActivity;"
        val repository = classDefBy("Lcom/instagram/profile/notificationsettings/SubscriptionManagementRepository;")
        val route = repository.methods.singleOrNull { it.name == "B6y" && it.parameterTypes.map { p -> p.toString() } == listOf(STRING, STRING) }
            ?: throw PatchException("Native following request anchor missing")
        val routeRefs = route.implementation?.instructions?.mapNotNull { (it as? ReferenceInstruction)?.reference } ?: emptyList()
        if (routeRefs.none { (it as? com.android.tools.smali.dexlib2.iface.reference.StringReference)?.string == "friendships/%s/following/" } ||
            routeRefs.none { (it as? MethodReference)?.let { m -> m.definingClass == followingApi && m.name == "A00" } == true })
            throw PatchException("Native own-following route changed")
        fun requireMethod(type: String, name: String, params: List<String>, result: String) {
            if (classDefBy(type).methods.none { it.name == name && it.parameterTypes.map { p -> p.toString() } == params && it.returnType == result && AccessFlags.PUBLIC.isSet(it.accessFlags) })
                throw PatchException("Following native contract changed: $type->$name")
        }
        requireMethod(followingApi, "A00", listOf(SESSION,STRING,STRING,STRING,STRING), "LX/02DN;")
        requireMethod(followingResponse, "getItems", emptyList(), LIST)
        requireMethod(followingResponse, "D1c", emptyList(), STRING)
        requireMethod(user, "A7M", emptyList(), STRING)
        requireMethod(user, "A8L", emptyList(), STRING)
        requireMethod(nativeActivity, "A1v", emptyList(), "LX/01xj;")
        requireMethod(SESSION, "getUserId", emptyList(), STRING)
        requireMethod(SESSION, "hasEnded", emptyList(), "Z")
        mutableClassDefBy(followingCallback).apply {
            setSuperClass(nativeCallback)
            addBridge(success.name, listOf(OBJECT), "V", 2, """
                invoke-virtual { p0, p1 }, $followingCallback->success($OBJECT)V
                return-void
            """)
            addBridge(failure.name, failure.params(), "V", 2, """
                invoke-virtual { p0, p1 }, $followingCallback->failure($OBJECT)V
                return-void
            """)
        }
        mutableClassDefBy(followingBridge).apply {
            fun bridge(name: String, parameters: List<String>, result: String, registers: Int, code: String) {
                val stub = methods.single { it.name == name && it.parameterTypes.map { p -> p.toString() } == parameters }
                methods.remove(stub)
                addBridge(name, parameters, result, registers, code, PUBLIC_STATIC)
            }
            bridge("session", listOf(activity), OBJECT, 2, """
                instance-of v0, p0, $nativeActivity
                if-eqz v0, :missing
                check-cast p0, $nativeActivity
                invoke-virtual { p0 }, $nativeActivity->A1v()LX/01xj;
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("owner", listOf(OBJECT), STRING, 2, """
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
            bridge("fetch", listOf(OBJECT,STRING,STRING,followingCallback), OBJECT, 9, """
                check-cast p0, $SESSION
                move-object v0, p0
                move-object v1, p1
                const-string v2, "subscription_notification_management_page"
                const/4 v3, 0x0
                move-object v4, p2
                invoke-static/range { v0 .. v4 }, $followingApi->A00($SESSION$STRING$STRING$STRING$STRING)LX/02DN;
                move-result-object v0
                check-cast v0, $requestType
                invoke-virtual { v0, p3 }, $requestType->${attach.name}($nativeCallback)V
                const v1, 0x518fd50f
                invoke-static { v0, v1 }, ${scheduler.definingClass}->${scheduler.name}(${scheduler.params()[0]}I)V
                return-object v0
            """)
            bridge("cancel", listOf(OBJECT), "V", 2, """
                instance-of v0, p0, $requestType
                if-eqz v0, :done
                check-cast p0, $requestType
                invoke-virtual { p0 }, $requestType->cancel()V
                :done
                return-void
            """)
            fun getter(name: String, type: String, nativeName: String, result: String) {
                bridge(name, listOf(OBJECT), result, 2, """
                    instance-of v0, p0, $type
                    if-eqz v0, :missing
                    check-cast p0, $type
                    invoke-virtual { p0 }, $type->$nativeName()$result
                    move-result-object v0
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            getter("users", followingResponse, "getItems", LIST)
            getter("cursor", followingResponse, "D1c", STRING)
            getter("id", user, "A7M", STRING)
            getter("username", user, "A8L", STRING)
        }

        // Native single-media interaction contracts inspected in 456.0.0.53.78:
        // like/unlike: LX/02pi;.A0R -> A0L, save/unsave: LX/0BUa;.A0F -> A00,
        // comments: CommentsFetcher.A00 -> native REST builder/parser LX/048G.
        // No Clips pager, new HTTP transport or credential extraction.
        val social="Lcom/feurstagram/extension/ReelSocialNative;"
        val actionCallback="Lcom/feurstagram/extension/ReelActionCallback;"
        val saveActionType="LX/00l6;"
        val mapType="Ljava/util/Map;"
        val bool="Ljava/lang/Boolean;"
        val intBox="Ljava/lang/Integer;"
        val captionType="LX/0Ch0;"
        val statusType="LX/05hR;"
        val commentsType="LX/06J1;"
        val commentType="LX/05so;"
        fun socialMethod(type:String,name:String,args:List<String>,ret:String,wire:String?=null) {
            val found=classDefBy(type).methods.singleOrNull {
                it.name==name&&it.parameterTypes.map { p->p.toString() }==args&&it.returnType==ret&&AccessFlags.PUBLIC.isSet(it.accessFlags)
            }?:throw PatchException("Reel social contract changed: $type->$name")
            if(wire!=null&&found.implementation?.instructions?.none {
                ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)?.string==wire
            }!=false)throw PatchException("Reel social wire anchor changed: $wire")
        }
        fun socialField(type:String,name:String,fieldType:String) {
            if(classDefBy(type).fields.none { it.name==name&&it.type==fieldType&&AccessFlags.PUBLIC.isSet(it.accessFlags) })
                throw PatchException("Reel social field changed: $type->$name")
        }
        socialMethod(MEDIA,"getId",emptyList(),STRING)
        socialMethod(MEDIA,"A41",emptyList(),bool,"has_liked")
        socialMethod(MEDIA,"A4A",emptyList(),bool,"has_viewer_saved")
        socialMethod(MEDIA,"A4G",emptyList(),bool,"like_and_view_counts_disabled")
        socialMethod(MEDIA,"A6L",emptyList(),intBox,"like_count")
        socialMethod(MEDIA,"A66",emptyList(),intBox,"comment_count")
        socialMethod(MEDIA,"A39",emptyList(),captionType,"caption")
        socialMethod(captionType,"DwL",emptyList(),STRING)
        socialMethod("LX/02pi;","A01",listOf(SESSION),"LX/02pi;")
        socialMethod("LX/02pi;","A0L",listOf(OBJECT),"LX/02DN;","media/%s/%s/")
        socialMethod("LX/09xu;","<init>",emptyList(),"V")
        for(field in listOf("A01","A04","A05","A09"))socialField("LX/09xu;",field,STRING)
        socialField("LX/09xu;","A0E",LIST)
        socialField("LX/03cs;","A00","LX/03ct;")
        socialMethod("LX/03ct;","A05",emptyList(),STRING)
        socialField("LX/00l6;","A04","LX/00l6;")
        socialField("LX/00l6;","A03","LX/00l6;")
        val saveEnumInit=classDefBy("LX/00l6;").methods.single { it.name=="<clinit>" }
        val enumStrings=saveEnumInit.implementation!!.instructions.mapNotNull {
            ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)?.string
        }
        if(!enumStrings.containsAll(listOf("save","unsave","SAVED","NOT_SAVED")))throw PatchException("Native save enum changed")
        socialMethod("LX/0BUa;","A00",listOf("LX/0weE;",SESSION,"LX/00l6;",intBox,STRING,STRING,STRING,"Ljava/util/Map;"),"LX/03pB;","module_name")
        socialMethod("LX/0PXc;","A01",listOf(intBox,STRING,STRING),STRING,"media/%s/%s/")
        socialField("LX/06kw;","A00","LX/06kw;")
        socialField("LX/0007;","A01",intBox)
        socialField("LX/0007;","A0N",intBox)
        socialField("LX/03oM;","A01","LX/03oN;")
        socialField("LX/048G;","A00","LX/048G;")
        socialMethod("LX/03oN;","A03",listOf("LX/0weE;",SESSION),"LX/03oV;")
        socialMethod("LX/06t9;","A0C",listOf(intBox),"V")
        socialMethod("LX/06t9;","A0N",listOf(STRING,"[Ljava/lang/Object;"),"V")
        socialMethod("LX/06t9;","AQH",listOf(STRING,STRING),"V")
        socialMethod("LX/06t9;","A0K",listOf(STRING,STRING),"V")
        socialMethod("LX/06t8;","A0P",emptyList(),"LX/03pB;")
        socialMethod(statusType,"EkW",emptyList(),"Z","ok")
        socialField(commentsType,"A0M",LIST)
        socialField(commentsType,"A0H",STRING)
        socialField(commentType,"A13",STRING)
        socialField(commentType,"A0E","Lcom/instagram/user/model/User;")
        socialMethod(commentType,"DwL",emptyList(),STRING)
        socialMethod("Lcom/instagram/user/model/User;","A8L",emptyList(),STRING)
        socialMethod("Lcom/instagram/comments/request/CommentsFetcher;","A00",
            listOf("LX/0YKV;","Lcom/instagram/comments/request/CommentsFetcher;","LX/043v;","LX/0Yza;","J","Z"),OBJECT,"media/%s/comments/")
        socialMethod("LX/048G;","unsafeParseFromJson",listOf("LX/06o3;"),OBJECT,"comments")
        socialMethod("LX/048G;","unsafeParseFromJson",listOf("LX/06o3;"),OBJECT,"next_max_id")
        if(requestType!="LX/03pB;"||nativeCallback!="LX/06z8;")throw PatchException("Social request callback contract changed")
        mutableClassDefBy(actionCallback).apply {
            setSuperClass(nativeCallback)
            addBridge(success.name,listOf(OBJECT),"V",2,"""
                invoke-virtual { p0, p1 }, $actionCallback->success($OBJECT)V
                return-void
            """)
            addBridge(failure.name,failure.params(),"V",2,"""
                invoke-virtual { p0, p1 }, $actionCallback->failure($OBJECT)V
                return-void
            """)
        }
        mutableClassDefBy(social).apply {
            fun bridge(name:String,args:List<String>,ret:String,registers:Int,code:String){
                val stub=methods.single { it.name==name&&it.parameterTypes.map { p->p.toString() }==args }
                methods.remove(stub);addBridge(name,args,ret,registers,code,stub.accessFlags)
            }
            fun mediaGetter(name:String,getter:String,ret:String) {
                bridge(name,listOf(OBJECT),ret,2,"""
                    instance-of v0, p0, $MEDIA
                    if-eqz v0, :missing
                    check-cast p0, $MEDIA
                    invoke-virtual { p0 }, $MEDIA->$getter()$ret
                    move-result-object v0
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            mediaGetter("liked","A41",bool)
            mediaGetter("saved","A4A",bool)
            mediaGetter("comments","A66",intBox)
            bridge("likes",listOf(OBJECT),intBox,3,"""
                instance-of v0, p0, $MEDIA
                if-eqz v0, :missing
                check-cast p0, $MEDIA
                invoke-virtual { p0 }, $MEDIA->A4G()$bool
                move-result-object v0
                sget-object v1, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
                invoke-virtual { v1, v0 }, Ljava/lang/Boolean;->equals(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :missing
                invoke-virtual { p0 }, $MEDIA->A6L()$intBox
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("caption",listOf(OBJECT),STRING,2,"""
                instance-of v0, p0, $MEDIA
                if-eqz v0, :missing
                check-cast p0, $MEDIA
                invoke-virtual { p0 }, $MEDIA->A39()$captionType
                move-result-object v0
                if-eqz v0, :missing
                invoke-interface { v0 }, $captionType->DwL()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("likeRequest",listOf(OBJECT,OBJECT,"Z"),OBJECT,6,"""
                check-cast p0, $SESSION
                check-cast p1, $MEDIA
                invoke-virtual { p1 }, $MEDIA->getId()$STRING
                move-result-object v2
                if-eqz v2, :missing
                invoke-static { p0 }, LX/02pi;->A01($SESSION)LX/02pi;
                move-result-object v0
                new-instance v1, LX/09xu;
                invoke-direct { v1 }, LX/09xu;-><init>()V
                iput-object v2, v1, LX/09xu;->A05:$STRING
                if-eqz p2, :unlike
                const-string v2, "like"
                goto :action
                :unlike
                const-string v2, "unlike"
                :action
                iput-object v2, v1, LX/09xu;->A04:$STRING
                const-string v2, "cabessa_single_reel"
                iput-object v2, v1, LX/09xu;->A01:$STRING
                invoke-static {}, Ljava/util/Collections;->emptyList()Ljava/util/List;
                move-result-object v2
                iput-object v2, v1, LX/09xu;->A0E:$LIST
                sget-object v2, LX/03cs;->A00:LX/03ct;
                invoke-virtual { v2 }, LX/03ct;->A05()$STRING
                move-result-object v2
                iput-object v2, v1, LX/09xu;->A09:$STRING
                invoke-virtual { v0, v1 }, LX/02pi;->A0L($OBJECT)LX/02DN;
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("saveRequest",listOf(OBJECT,OBJECT,"Z"),OBJECT,11,"""
                check-cast p0, $SESSION
                check-cast p1, $MEDIA
                invoke-virtual { p1 }, $MEDIA->getId()$STRING
                move-result-object v4
                if-eqz v4, :missing
                sget-object v0, LX/06kw;->A00:LX/06kw;
                move-object v1, p0
                if-eqz p2, :unsave
                sget-object v2, LX/00l6;->A04:LX/00l6;
                goto :action
                :unsave
                sget-object v2, LX/00l6;->A03:LX/00l6;
                :action
                sget-object v3, LX/0007;->A01:$intBox
                const-string v5, "cabessa_single_reel"
                const/4 v6, 0x0
                const-string v7, "media_id"
                invoke-static { v7, v4 }, Ljava/util/Collections;->singletonMap(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map;
                move-result-object v7
                invoke-static/range { v0 .. v7 }, LX/0BUa;->A00(LX/0weE;$SESSION$saveActionType$intBox$STRING$STRING$STRING$mapType)LX/03pB;
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("commentsRequest",listOf(OBJECT,OBJECT,STRING),OBJECT,8,"""
                check-cast p0, $SESSION
                check-cast p1, $MEDIA
                invoke-virtual { p1 }, $MEDIA->getId()$STRING
                move-result-object v2
                if-eqz v2, :missing
                sget-object v0, LX/03oM;->A01:LX/03oN;
                sget-object v1, LX/048G;->A00:LX/048G;
                invoke-virtual { v0, v1, p0 }, LX/03oN;->A03(LX/0weE;$SESSION)LX/03oV;
                move-result-object v0
                sget-object v1, LX/0007;->A0N:$intBox
                invoke-virtual { v0, v1 }, LX/06t9;->A0C($intBox)V
                filled-new-array { v2 }, [Ljava/lang/Object;
                move-result-object v2
                const-string v1, "media/%s/comments/"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->A0N(Ljava/lang/String;[Ljava/lang/Object;)V
                const-string v1, "can_support_threading"
                const-string v2, "true"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                const-string v1, "container_module"
                const-string v2, "cabessa_single_reel"
                invoke-virtual { v0, v1, v2 }, LX/06t9;->AQH($STRING$STRING)V
                if-eqz p2, :build
                const-string v1, "max_id"
                invoke-virtual { v0, v1, p2 }, LX/06t9;->A0K($STRING$STRING)V
                :build
                invoke-virtual { v0 }, LX/06t8;->A0P()LX/03pB;
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("acknowledged",listOf(OBJECT),"Z",2,"""
                instance-of v0, p0, $statusType
                if-eqz v0, :missing
                check-cast p0, $statusType
                invoke-virtual { p0 }, $statusType->EkW()Z
                move-result v0
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            fun readField(name:String,type:String,field:String,ret:String) {
                bridge(name,listOf(OBJECT),ret,2,"""
                    instance-of v0, p0, $type
                    if-eqz v0, :missing
                    check-cast p0, $type
                    iget-object v0, p0, $type->$field:$ret
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            readField("commentItems",commentsType,"A0M",LIST)
            readField("commentCursor",commentsType,"A0H",STRING)
            readField("commentId",commentType,"A13",STRING)
            bridge("commentText",listOf(OBJECT),STRING,2,"""
                instance-of v0, p0, $commentType
                if-eqz v0, :missing
                check-cast p0, $commentType
                invoke-virtual { p0 }, $commentType->DwL()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("commentAuthor",listOf(OBJECT),STRING,2,"""
                instance-of v0, p0, $commentType
                if-eqz v0, :missing
                check-cast p0, $commentType
                iget-object v0, p0, $commentType->A0E:Lcom/instagram/user/model/User;
                if-eqz v0, :missing
                invoke-virtual { v0 }, Lcom/instagram/user/model/User;->A8L()$STRING
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("dispatch",listOf(OBJECT,actionCallback),"Z",3,"""
                instance-of v0, p0, $requestType
                if-eqz v0, :missing
                check-cast p0, $requestType
                invoke-virtual { p0, p1 }, $requestType->${attach.name}($nativeCallback)V
                const v0, 0x518fd50f
                invoke-static { p0, v0 }, ${scheduler.definingClass}->${scheduler.name}(${scheduler.params()[0]}I)V
                const/4 v0, 0x1
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            bridge("cancel",listOf(OBJECT),"V",2,"""
                instance-of v0, p0, $requestType
                if-eqz v0, :done
                check-cast p0, $requestType
                invoke-virtual { p0 }, $requestType->cancel()V
                :done
                return-void
            """)
        }

        // Organic Reel reshare sticker in Stories. The pinned native route uses
        // ProductType.CLIPS (A07), then the sticker's A1k media identifier with
        // A1l as its null fallback, before invoking the native Clips launcher.
        // Do not intercept IGTV, regular feed posts, normal stories, or arbitrary
        // deep links. Inspect the exact branch and ID reads before injecting.
        val story = StorySharedReelFingerprint.method
        val storyClass = StorySharedReelFingerprint.classDef
        val storySession = storyClass.fields.singleOrNull { it.type == SESSION && it.name == "A00" }
            ?: throw PatchException("Story sticker session field changed")
        val interactiveClass = classDefBy(INTERACTIVE)
        for (field in listOf("A1k", "A1l")) {
            if (interactiveClass.fields.none { it.name == field && it.type == STRING && AccessFlags.PUBLIC.isSet(it.accessFlags) }) {
                throw PatchException("Story sticker media identifier $field changed")
            }
        }
        val productInit = classDefBy(PRODUCT).methods.singleOrNull { it.name == "<clinit>" }
            ?: throw PatchException("ProductType enum initializer missing")
        val productCode = productInit.implementation?.instructions?.toList()
            ?: throw PatchException("ProductType enum initializer missing code")
        val enumIndex = productCode.indexOfFirst {
            val f = (it as? ReferenceInstruction)?.reference as? FieldReference
            it.opcode == Opcode.SPUT_OBJECT && f?.definingClass == PRODUCT && f.name == "A07"
        }
        if (enumIndex < 0 || productCode.subList(maxOf(0, enumIndex - 12), enumIndex).none {
                ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)?.string == "CLIPS"
            }) throw PatchException("Story product discriminator is not CLIPS")

        val storyCode = story.instructions.toList()
        fun storyField(index: Int): FieldReference? =
            (storyCode.getOrNull(index) as? ReferenceInstruction)?.reference as? FieldReference
        val branches = storyCode.indices.filter { i ->
            val f = storyField(i)
            val next = storyField(i + 2)
            storyCode[i].opcode == Opcode.SGET_OBJECT && f?.definingClass == PRODUCT && f.name == "A07" &&
                storyCode.getOrNull(i - 1)?.opcode == Opcode.RETURN_VOID &&
                storyCode.getOrNull(i + 1)?.opcode == Opcode.IF_EQ &&
                next?.definingClass == PRODUCT && next.name == "A0A"
        }
        val branch = branches.singleOrNull()
            ?: throw PatchException("Organic Story Reel sticker branch changed")
        val enumRegister = (storyCode[branch] as OneRegisterInstruction).registerA
        val comparison = storyCode[branch + 1] as TwoRegisterInstruction
        if (comparison.registerB != enumRegister || comparison.registerA == enumRegister) {
            throw PatchException("Story Reel product comparison changed")
        }
        // Native click-handler obtains the current activity before reaching this branch.
        val activityIndex = storyCode.indices.firstOrNull { i ->
            val ref = (storyCode[i] as? ReferenceInstruction)?.reference as? MethodReference
            ref?.definingClass == FRAGMENT && ref.name == "getActivity" &&
                ref.params().isEmpty() && ref.returnType == FRAGMENT_ACTIVITY &&
                storyCode.getOrNull(i + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
        } ?: throw PatchException("Story sticker activity lookup changed")
        val activityRegister = (storyCode[activityIndex + 1] as OneRegisterInstruction).registerA
        // The target was inspected at register 15; fail the build on layout drift
        // rather than passing another object or overwriting the owner register.
        if (activityRegister != 15 || story.implementation!!.registerCount != 42 || activityIndex >= branch) {
            throw PatchException("Story sticker activity register layout changed")
        }
        // Validate the existing identifier precedence and launcher in the native
        // branch. These are identifiers of the shared post, not the story ID.
        val selected = storyCode.indices.filter { i ->
            val primary = storyField(i)
            val fallback = storyField(i + 2)
            primary?.definingClass == INTERACTIVE && primary.name == "A1k" &&
                storyCode[i].opcode == Opcode.IGET_OBJECT && storyCode.getOrNull(i + 1)?.opcode == Opcode.IF_NEZ &&
                fallback?.definingClass == INTERACTIVE && fallback.name == "A1l" &&
                storyCode.getOrNull(i + 2)?.opcode == Opcode.IGET_OBJECT
        }.singleOrNull { it > branch }
            ?: throw PatchException("Story Reel selected-ID precedence changed")
        if (storyCode.drop(selected).take(100).none {
                val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == "LX/0Lxx;" && ref.name == "A00" &&
                    ref.params().size == 10 && ref.returnType == "V"
            }) throw PatchException("Story Reel native launcher changed")
        // Non-CLIPS falls through untouched. CLIPS is always consumed, including
        // unavailable media, so the original recommendation pager never opens.
        story.addInstructions(branch + 1, """
            if-ne v${comparison.registerA}, v${comparison.registerB}, :cabessa_story_native
            move-object/from16 v0, p0
            iget-object v1, v0, $STORY_HANDLER->${storySession.name}:$SESSION
            move-object/from16 v2, p3
            iget-object v3, v2, $INTERACTIVE->A1k:$STRING
            iget-object v2, v2, $INTERACTIVE->A1l:$STRING
            invoke-static { v$activityRegister, v1, v3, v2 }, $LOADER->openFromStory($CONTEXT$OBJECT$STRING$STRING)V
            return-void
            :cabessa_story_native
            nop
        """.trimIndent())

        // No native launcher or pager is constructed, even for a missing,
        // deleted, private or unavailable item. The loader owns those errors.
        direct.addInstructions(0, """
            move-object/from16 v0, p0
            move-object/from16 v1, p11
            move-object/from16 v2, p12
            invoke-static { v0, v1, v2 }, $LOADER->openFromDirect($OBJECT$STRING$STRING)V
            return-void
        """.trimIndent())
    }
}
