package com.feurstagram.patches.direct

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val ROUTES="Lcom/feurstagram/extension/ReelNativeRoutes;"
private const val BRIDGE="Lcom/feurstagram/extension/ReelRouteNative;"
private const val HOST="Lcom/instagram/urlhandlers/sharesheet/ShareSheetUrlHandlerActivity;"
private const val BASE="Lcom/instagram/base/activity/BaseFragmentActivity;"
private const val SESSION="Lcom/instagram/common/session/UserSession;"
private const val MEDIA="Lcom/instagram/feed/media/Media;"
private const val USER="Lcom/instagram/user/model/User;"
private const val OBJECT="Ljava/lang/Object;"
private const val STRING="Ljava/lang/String;"
private const val ACTIVITY="Landroid/app/Activity;"
private const val CONTEXT="Landroid/content/Context;"
private const val BUNDLE="Landroid/os/Bundle;"
private const val FRAGMENT="Landroidx/fragment/app/Fragment;"
private const val FRAGMENT_ACTIVITY="Landroidx/fragment/app/FragmentActivity;"
private const val CONFIG="Lcom/instagram/clips/intf/ClipsViewerConfig;"

/**
 * Exact-base native sheets for a single selected Reel. These are recipient/report
 * interfaces, never a native media viewer. Failure is unavailable, with no URL or
 * generic viewer fallback. No message/report request is constructed by Cabessa.
 */
@Suppress("unused")
val reelNativeRoutesPatch=bytecodePatch(
    name="Isolated Reel native social sheets",
    description="Offers the selected Reel to native Direct recipients and native report reasons with one-use session ownership and no native Reel navigation.",
    default=true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    dependsOn(singleSharedReelPatch)
    extendWith(EXTENSION)
    execute {
        fun method(type:String,name:String,args:List<String>,ret:String,wire:String?=null):MutableMethod {
            val found=mutableClassDefBy(type).methods.singleOrNull {
                it.name==name && it.parameterTypes.map { p->p.toString() }==args && it.returnType==ret
                    && AccessFlags.PUBLIC.isSet(it.accessFlags)
            } ?: throw PatchException("Native Reel route contract changed: $type->$name")
            if (wire!=null && found.instructions.none {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==wire
            }) throw PatchException("Native Reel route anchor changed: $wire")
            return found
        }
        fun field(type:String,name:String,ret:String) {
            if (classDefBy(type).fields.none { it.name==name && it.type==ret && AccessFlags.PUBLIC.isSet(it.accessFlags) })
                throw PatchException("Native Reel route field changed: $type->$name")
        }
        fun calls(method:MutableMethod,type:String,name:String):Boolean=method.instructions.any {
            val r=(it as? ReferenceInstruction)?.reference as? MethodReference
            r?.definingClass==type && r.name==name
        }
        fun enumAnchor(type:String,wire:String) {
            val init=mutableClassDefBy(type).methods.single { it.name=="<clinit>" }
            if (init.instructions.none { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==wire })
                throw PatchException("Native Reel route enum changed: $wire")
        }
        method("LX/01yB;","A03",listOf(BUNDLE,"LX/01xj;"),"V","IgSessionManager.SESSION_TOKEN_KEY")
        method("Lcom/instagram/feed/media/MediaCache;","A01",listOf(SESSION),"Lcom/instagram/feed/media/MediaCache;")
        method("Lcom/instagram/feed/media/MediaCache;","A07",listOf(STRING),MEDIA)
        method(MEDIA,"A3T",emptyList(),USER,"user")
        method(USER,"A7b",emptyList(),STRING,"full_name")
        method(USER,"A7E",emptyList(),STRING,"biography")
        method(USER,"A1q",emptyList(),"Lcom/instagram/common/typedurl/ImageUrl;","profile_pic_url")
        method("Lcom/instagram/common/typedurl/ImageUrl;","getUrl",emptyList(),STRING)

        // Native CLIPS_SHARE sends a Reel card, not text containing a URL.
        field("LX/0DCt;","A00","LX/0DCt;")
        method("LX/0DCt;","A06",listOf(SESSION,"LX/03VY;",STRING),"LX/0DCv;")
        field("LX/03VY;","A0V","LX/03VY;");enumAnchor("LX/03VY;","CLIPS_SHARE");enumAnchor("LX/03VY;","clip")
        field("LX/0DCv;","A03",MEDIA)
        method("LX/0DCv;","A00",emptyList(),"Linstagram/features/direct/fragment/sharesheet/DirectShareSheetFragment;")
        method("LX/0DCv;","A01",emptyList(),"V","DirectShareSheetConstants.disable_group_creation")
        method("LX/0DCv;","A02",emptyList(),"V","DirectShareSheetConstants.is_created_from_bottom_sheet_navigator")
        method("LX/0DCv;","A09",listOf(STRING),"V","DirectShareSheetConstants.content_id")
        method("LX/0250;","A0Q",listOf("LX/01xj;","Z"),"LX/0Cpu;")
        method("LX/0Cpu;","A01",emptyList(),"LX/0Cpx;")
        field("LX/0Cpu;","A02","F");field("LX/0Cpu;","A1q","Z");field("LX/0Cpu;","A0Y","LX/0Qfd;")
        method("LX/0Cpx;","A03",listOf(ACTIVITY,FRAGMENT),"LX/0Cpx;")
        method("LX/0Gf7;","<init>",listOf(OBJECT,"I"),"V")
        if (!calls(method("LX/0Gf7;","FND",emptyList(),"V"),ACTIVITY,"finish"))
            throw PatchException("Native Direct sheet dismissal changed")
        val directModel=method("LX/0DFq;","B4d",listOf(BUNDLE,SESSION),"LX/0JPw;","DirectShareSheetConstants.content_id")
        if (!calls(directModel,"Lcom/instagram/feed/media/MediaCache;","A07"))
            throw PatchException("Native Direct selected media lookup changed")

        // Native report builder preserves server-provided reasons and confirmation.
        // The URL handler is deliberately not used: it opens a ClipsViewer first.
        method("LX/0XKn;","A01",listOf(ACTIVITY,"LX/0M0b;",SESSION,"LX/09ks;","LX/09kq;",STRING),"LX/0XQK;")
        field("LX/09ks;","A0D","LX/09ks;");enumAnchor("LX/09ks;","CLIPS_POST")
        field("LX/09kq;","A0V","LX/09kq;");enumAnchor("LX/09kq;","MEDIA")
        method("LX/0220;","A0P",listOf(STRING),"LX/03kq;")
        field("LX/0XQK;","A03","LX/0awm;")
        method("LX/0XQK;","A05",emptyList(),"V")
        method("LX/0XQK;","A00",listOf("LX/0Cpx;","LX/0XQK;"),"LX/02yI;","com.bloks.www.ig.ixt.triggers.bottom_sheet.ig_content")
        method("LX/0bdX;","<init>",listOf(OBJECT,OBJECT,"I"),"V")
        if (!calls(method("LX/0jil;","FNC",listOf("Z"),"V"),ACTIVITY,"finish") ||
            !calls(method("LX/0jil;","GLY",emptyList(),"V","report sheet failed to load"),ACTIVITY,"finish"))
            throw PatchException("Native reporting dismissal/failure callback changed")

        mutableClassDefBy(BRIDGE).apply {
            fun bridge(name:String,args:List<String>,ret:String,registers:Int,code:String) {
                val stub=methods.single { it.name==name && it.parameterTypes.map { p->p.toString() }==args }
                methods.remove(stub);addBridge(name,args,ret,registers,code,stub.accessFlags)
            }
            bridge("ready",emptyList(),"Z",1,"""
                const/4 v0, 0x1
                return v0
            """)
            bridge("sessionBundle",listOf(OBJECT),BUNDLE,2,"""
                instance-of v0, p0, $SESSION
                if-eqz v0, :missing
                check-cast p0, $SESSION
                new-instance v0, $BUNDLE
                invoke-direct { v0 }, $BUNDLE-><init>()V
                invoke-static { v0, p0 }, LX/01yB;->A03(${BUNDLE}LX/01xj;)V
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("cachedMedia",listOf(OBJECT,STRING),OBJECT,3,"""
                instance-of v0, p0, $SESSION
                if-eqz v0, :missing
                check-cast p0, $SESSION
                invoke-static { p0 }, Lcom/instagram/feed/media/MediaCache;->A01($SESSION)Lcom/instagram/feed/media/MediaCache;
                move-result-object v0
                invoke-virtual { v0, p1 }, Lcom/instagram/feed/media/MediaCache;->A07($STRING)$MEDIA
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("showDirect",listOf(ACTIVITY,OBJECT,OBJECT,STRING),"Z",12,"""
                check-cast p0, $HOST
                check-cast p1, $SESSION
                check-cast p2, $MEDIA
                sget-object v0, LX/0DCt;->A00:LX/0DCt;
                sget-object v1, LX/03VY;->A0V:LX/03VY;
                const-string v2, "cabessa_single_reel"
                invoke-virtual { v0, p1, v1, v2 }, LX/0DCt;->A06(${SESSION}LX/03VY;$STRING)LX/0DCv;
                move-result-object v3
                iput-object p2, v3, LX/0DCv;->A03:$MEDIA
                invoke-virtual { v3, p3 }, LX/0DCv;->A09($STRING)V
                invoke-virtual { v3 }, LX/0DCv;->A01()V
                invoke-virtual { v3 }, LX/0DCv;->A02()V
                const/4 v0, 0x1
                invoke-static { p1, v0 }, LX/0250;->A0Q(LX/01xj;Z)LX/0Cpu;
                move-result-object v4
                iput-boolean v0, v4, LX/0Cpu;->A1q:Z
                const/high16 v0, 0x3f400000
                iput v0, v4, LX/0Cpu;->A02:F
                new-instance v0, LX/0Gf7;
                const/4 v1, 0x2
                invoke-direct { v0, p0, v1 }, LX/0Gf7;-><init>(${OBJECT}I)V
                iput-object v0, v4, LX/0Cpu;->A0Y:LX/0Qfd;
                invoke-virtual { v4 }, LX/0Cpu;->A01()LX/0Cpx;
                move-result-object v5
                invoke-virtual { v3 }, LX/0DCv;->A00()Linstagram/features/direct/fragment/sharesheet/DirectShareSheetFragment;
                move-result-object v6
                invoke-virtual { v5, p0, v6 }, LX/0Cpx;->A03($ACTIVITY$FRAGMENT)LX/0Cpx;
                move-result-object v0
                if-eqz v0, :missing
                const/4 v0, 0x1
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            bridge("showReport",listOf(ACTIVITY,OBJECT,STRING),"Z",12,"""
                check-cast p0, $HOST
                check-cast p1, $SESSION
                move-object v0, p0
                const-string v1, "cabessa_single_reel"
                invoke-static { v1 }, LX/0220;->A0P($STRING)LX/03kq;
                move-result-object v1
                move-object v2, p1
                sget-object v3, LX/09ks;->A0D:LX/09ks;
                sget-object v4, LX/09kq;->A0V:LX/09kq;
                move-object v5, p2
                invoke-static/range { v0 .. v5 }, LX/0XKn;->A01(${ACTIVITY}LX/0M0b;${SESSION}LX/09ks;LX/09kq;$STRING)LX/0XQK;
                move-result-object v6
                new-instance v0, LX/0bdX;
                const/4 v1, 0x4
                invoke-direct { v0, p1, p0, v1 }, LX/0bdX;-><init>($OBJECT${OBJECT}I)V
                iput-object v0, v6, LX/0XQK;->A03:LX/0awm;
                invoke-virtual { v6 }, LX/0XQK;->A05()V
                const/4 v0, 0x1
                return v0
            """)
            fun creator(name:String,getter:String,result:String,extra:String="") {
                bridge(name,listOf(OBJECT),STRING,2,"""
                    instance-of v0, p0, $MEDIA
                    if-eqz v0, :missing
                    check-cast p0, $MEDIA
                    invoke-virtual { p0 }, $MEDIA->A3T()$USER
                    move-result-object v0
                    if-eqz v0, :missing
                    invoke-virtual { v0 }, $USER->$getter()$result
                    move-result-object v0
                    $extra
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            creator("creatorName","A7b",STRING)
            creator("creatorBio","A7E",STRING)
            creator("creatorAvatar","A1q","Lcom/instagram/common/typedurl/ImageUrl;","""
                if-eqz v0, :missing
                invoke-interface { v0 }, Lcom/instagram/common/typedurl/ImageUrl;->getUrl()$STRING
                move-result-object v0
            """.trimIndent())
        }

        // Existing non-exported purpose-specific FragmentActivity; ordinary native
        // uses are untouched because created() returns false without our nonce.
        if (classDefBy(HOST).superclass!=BASE) throw PatchException("Native sheet Activity hierarchy changed")
        val create=method(HOST,"onCreate",listOf(BUNDLE),"V","text")
        if (create.implementation!!.registerCount!=10) throw PatchException("Native sheet Activity registers changed")
        create.addInstructions(0,"""
            invoke-static { p0, p1 }, $ROUTES->prepareHost($ACTIVITY$BUNDLE)$BUNDLE
            move-result-object p1
        """.trimIndent())
        val superIndex=create.instructions.indexOfFirst {
            val r=(it as? ReferenceInstruction)?.reference as? MethodReference
            r?.definingClass==BASE && r.name=="onCreate"
        }
        if (superIndex<0) throw PatchException("Native sheet Activity lifecycle changed")
        // This block starts after native setup; rebind its local continuation
        // instead of retaining the temporary snippet's absolute label address.
        create.addInstructionsWithLabels(superIndex+1,"""
            invoke-static { p0 }, $ROUTES->created($ACTIVITY)Z
            move-result v0
            if-eqz v0, :cabessa_original_share_activity
            return-void
            :cabessa_original_share_activity
            nop
        """.trimIndent())

        // This builder creates auxiliary Share-to-Story / external rows, not
        // Direct recipients. Keep it empty only in our owned Direct sheet.
        field("LX/0DJq;","A0G",FRAGMENT_ACTIVITY)
        val actions=method("LX/0DJq;","A02",listOf("LX/0DJq;",OBJECT),"Ljava/util/ArrayList;")
        if (actions.implementation!!.registerCount!=49 || !AccessFlags.STATIC.isSet(actions.accessFlags))
            throw PatchException("Native auxiliary share row changed")
        actions.addInstructions(0,"""
            move-object/from16 v0, p0
            iget-object v0, v0, LX/0DJq;->A0G:$FRAGMENT_ACTIVITY
            invoke-static { v0 }, $ROUTES->directOnly($CONTEXT)Z
            move-result v0
            if-eqz v0, :cabessa_original_share_actions
            new-instance v0, Ljava/util/ArrayList;
            invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
            return-object v0
            :cabessa_original_share_actions
            nop
        """.trimIndent())

        // Deny every inspected common viewer path while it belongs to this
        // route's Activity, including modal, for-result, and prefetch paths.
        val common="LX/00qY;"
        fun guard(name:String,args:List<String>,registers:Int,context:String,anchor:String) {
            val target=method(common,name,args,"V",anchor)
            if (target.implementation!!.registerCount!=registers) throw PatchException("Native Clips route registers changed: $name")
            // The global navigation guard also prepends here. Keep this label
            // attached to the destination method across either insertion order.
            target.addInstructionsWithLabels(0,"""
                $context
                invoke-static { v0 }, $ROUTES->blocksReelViewer($CONTEXT)Z
                move-result v0
                if-eqz v0, :cabessa_original_clips_route
                return-void
                :cabessa_original_clips_route
                nop
            """.trimIndent())
        }
        guard("A08",listOf(CONTEXT,CONFIG,SESSION),23,"move-object/from16 v0, p0","ClipsPluginImpl.maybePrefetchClipsViewer")
        guard("A0D",listOf("Landroid/view/View;",FRAGMENT_ACTIVITY,CONFIG,SESSION,"Z","Z","Z"),16,
            "move-object/from16 v0, p1","launchClipsViewer")
        guard("A0E",listOf(FRAGMENT_ACTIVITY,CONFIG,SESSION),11,"move-object/from16 v0, p0","launchClipsViewerModal")
        guard("A0G",listOf(FRAGMENT,CONFIG,SESSION,"I","Z"),15,"""
            invoke-virtual { p1 }, $FRAGMENT->getContext()$CONTEXT
            move-result-object v0
        """.trimIndent(),"launchClipsViewerForResult")
    }
}
