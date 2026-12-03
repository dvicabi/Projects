package com.feurstagram.patches.network

import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.quoicouview.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val BRIDGE="Lcom/feurstagram/extension/FollowingNative;"
private const val PAGE="Lcom/feurstagram/extension/FollowingPageNative;"
private const val STATUS="Lcom/feurstagram/extension/RelationshipStatusNative;"
private const val STATUS_CALLBACK="Lcom/feurstagram/extension/RelationshipStatusCallback;"
private const val UNFOLLOW="Lcom/feurstagram/extension/RelationshipUnfollowNative;"
private const val UNFOLLOW_CALLBACK="Lcom/feurstagram/extension/RelationshipUnfollowCallback;"
private const val NATIVE_ACTION="LX/0GlK;"
private const val ACTION_RESPONSE="LX/0GN1;"
private const val CONTEXT="Landroid/content/Context;"
private const val STATUS_FACTORY="LX/0Ghy;"
private const val STATUS_PARSER="LX/0GiJ;"
private const val STATUS_MODEL="LX/0GjS;"
private const val JSON_PARSER="LX/06o3;"
private const val JSON_TOKEN="LX/02cz;"
private const val CALLBACK="Lcom/feurstagram/extension/FollowingCallback;"
private const val NATIVE_CALLBACK="LX/06z8;"
private const val REQUEST="LX/03pB;"
private const val RESPONSE="LX/0HNp;"
private const val MODEL="LX/0HNo;"
private const val API="LX/0Xbk;"
private const val SESSION="Lcom/instagram/common/session/UserSession;"
private const val USER="Lcom/instagram/user/model/User;"
private const val ACTIVITY="Landroid/app/Activity;"
private const val NATIVE_ACTIVITY="Lcom/instagram/base/activity/IgFragmentActivity;"
private const val OBJECT="Ljava/lang/Object;"
private const val STRING="Ljava/lang/String;"
private const val BOOLEAN="Ljava/lang/Boolean;"
private const val LIST="Ljava/util/List;"

/** Unfiltered own following/follower requests and explicit nullable native page metadata. */
@Suppress("unused")
val followingPaginationPatch=bytecodePatch(
    name="Verified following directory pagination",
    description="Loads only the signed-in owner's unfiltered following directory and requires explicit native page/status metadata before reporting completion.",
    default=true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    extendWith(EXTENSION)
    execute {
        fun method(type:String,name:String,args:List<String>,result:String):MutableMethod=
            mutableClassDefBy(type).methods.singleOrNull {
                it.name==name && it.params==args && it.returnType==result && AccessFlags.PUBLIC.isSet(it.accessFlags)
            } ?: throw PatchException("Following native method changed: $type->$name")
        fun anchors(target:MutableMethod,vararg expected:String) {
            val found=target.instructions.mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }.toSet()
            if(!found.containsAll(expected.toList()))throw PatchException("Following wire anchors changed: ${target.definingClass}->${target.name}")
        }
        fun calls(target:MutableMethod,type:String,name:String,args:List<String>,result:String):Boolean=
            target.instructions.any {
                val ref=(it as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass==type && ref.name==name && ref.parameterTypes.map { it.toString() }==args && ref.returnType==result
            }
        method(SESSION,"getUserId",emptyList(),STRING);method(SESSION,"hasEnded",emptyList(),"Z")
        method(NATIVE_ACTIVITY,"A1v",emptyList(),"LX/01xj;")
        method(USER,"A7M",emptyList(),STRING);method(USER,"A8L",emptyList(),STRING)
        val apiArgs=listOf(SESSION,STRING,STRING,STRING,STRING)
        val nativeRequest=method(API,"A00",apiArgs,"LX/02DN;")
        val serialized=method(API,"A05",listOf(SESSION,STRING,STRING,STRING,STRING,STRING,STRING,"I","Z","Z","Z","Z"),REQUEST)
        anchors(serialized,"query","max_id","filter_dismissed_users")
        if(!calls(nativeRequest,API,"A05",serialized.params,REQUEST))throw PatchException("Following request factory changed")
        val route=method("Lcom/instagram/profile/notificationsettings/SubscriptionManagementRepository;","B6y",listOf(STRING,STRING),"LX/02DN;")
        anchors(route,"friendships/%s/following/","subscription_notification_management_page")
        if(!calls(route,API,"A00",apiArgs,"LX/02DN;"))throw PatchException("Following own-account route changed")
        // Both native list surfaces use the same request serializer. The follower
        // route is independently anchored in the frozen native APK. This is not
        // a guarantee of live server availability or a complete account snapshot.
        val followersRoute=mutableClassDefBy("LX/0INI;").methods.singleOrNull {
            it.name=="B6y" && it.params==listOf(STRING,STRING) && it.returnType=="LX/02DN;"
        } ?: throw PatchException("Native followers route changed")
        anchors(followersRoute,"friendships/%s/followers/","reel_viewer_settings_page")
        val followerFactory=method(API,"A04",listOf(SESSION,STRING,STRING,STRING),REQUEST)
        if(!calls(followersRoute,API,"A04",followerFactory.params,REQUEST)||
            !calls(followerFactory,API,"A05",serialized.params,REQUEST))throw PatchException("Native followers request factory changed")
        // Verify that the native wire writes query from A05 p2 and max_id from p4.
        fun serializedArgument(wire:String,parameterRegister:Int) {
            val code=serialized.instructions.toList()
            val at=code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==wire }
            val invoke=code.getOrNull(at+1) as? com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
            val ref=(code.getOrNull(at+1) as? ReferenceInstruction)?.reference as? MethodReference
            if(at<0||serialized.implementation!!.registerCount!=15||invoke==null||
                invoke.registerCount!=3||invoke.registerC!=3||invoke.registerD!=0||invoke.registerE!=parameterRegister||
                ref?.name!="A0K"||ref.definingClass!="LX/06t9;")
                throw PatchException("Following request argument changed: $wire")
        }
        serializedArgument("query",5);serializedArgument("max_id",7)

        val finish=method(REQUEST,"Flp",emptyList(),"V")
        anchors(finish,"onFinish","onFail","onSuccess")
        if(!calls(finish,NATIVE_CALLBACK,"A0C",listOf(OBJECT),"V")||
            !calls(finish,NATIVE_CALLBACK,"A0B",listOf("LX/05OB;"),"V"))throw PatchException("Following callback dispatch changed")
        method(REQUEST,"A0B",listOf(NATIVE_CALLBACK),"V");method(REQUEST,"cancel",emptyList(),"V")
        method("LX/02yg;","A04",listOf("LX/0lmd;","I"),"V")
        val nativeCallback=classDefBy(NATIVE_CALLBACK)
        if(!AccessFlags.PUBLIC.isSet(nativeCallback.accessFlags)||AccessFlags.FINAL.isSet(nativeCallback.accessFlags)||
            nativeCallback.superclass!=OBJECT||nativeCallback.methods.any { it.name=="<init>" })throw PatchException("Following callback construction changed")

        method(RESPONSE,"getItems",emptyList(),LIST);method(RESPONSE,"D1c",emptyList(),STRING)
        method(RESPONSE,"Hz7",emptyList(),OBJECT);method(RESPONSE,"EkW",emptyList(),"Z")
        anchors(method("LX/05hR;","EkW",emptyList(),"Z"),"ok")
        val parser=method("LX/0HNn;","unsafeParseFromJson",listOf("LX/06o3;"),OBJECT)
        anchors(parser,"users","has_more","next_max_id")
        val code=parser.instructions.toList()
        if(parser.implementation!!.registerCount!=62)throw PatchException("Following parser register layout changed")
        fun parserResult(wire:String,register:Int) {
            val at=code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==wire }
            val result=code.drop(at+1).take(10).singleOrNull { it.opcode==Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
            if(at<0||result?.registerA!=register)throw PatchException("Following nullable parser value changed: $wire")
        }
        parserResult("has_more",24);parserResult("next_max_id",49)
        val usersAt=code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string=="users" }
        if(usersAt<0||code.drop(usersAt+1).take(10).none { it.opcode==Opcode.NEW_INSTANCE&&(it as? OneRegisterInstruction)?.registerA==8 })
            throw PatchException("Following nullable users parser changed")
        val ctor=mutableClassDefBy(MODEL).methods.single { it.name=="<init>" }
        val constructorCall=code.singleOrNull {
            val ref=(it as? ReferenceInstruction)?.reference as? MethodReference
            ref?.definingClass==MODEL&&ref.name=="<init>"&&ref.parameterTypes.map { it.toString() }==ctor.params
        } as? RegisterRangeInstruction
        if(constructorCall?.startRegister!=13||constructorCall.registerCount!=47||ctor.implementation!!.registerCount!=49)
            throw PatchException("Following model constructor mapping changed")
        fun nullableGetter(name:String,field:String,result:String,valueRegister:Int) {
            val getter=method(MODEL,name,emptyList(),result)
            val getCode=getter.instructions.toList()
            if(getCode.size!=2||(getCode[0] as? ReferenceInstruction)?.reference.let { it as? FieldReference }?.let {
                    it.definingClass==MODEL&&it.name==field&&it.type==result
                }!=true)throw PatchException("Following nullable getter changed: $name")
            val constructorCode=ctor.instructions.toList()
            val at=constructorCode.indexOfFirst {
                val ref=(it as? ReferenceInstruction)?.reference as? FieldReference
                it.opcode==Opcode.IPUT_OBJECT&&ref?.definingClass==MODEL&&ref.name==field
            }
            val assign=constructorCode.getOrNull(at) as? TwoRegisterInstruction
            val move=constructorCode.getOrNull(at-1) as? TwoRegisterInstruction
            if(at<0||assign?.registerB!=2||(assign.registerA!=valueRegister&&
                !(assign.registerA==0&&constructorCode[at-1].opcode==Opcode.MOVE_OBJECT_FROM16&&move?.registerA==0&&move.registerB==valueRegister)))
                throw PatchException("Following nullable constructor field changed: $field")
        }
        nullableGetter("CTs","A0C",BOOLEAN,13)
        nullableGetter("D1c","A0b",STRING,38)
        nullableGetter("EA2","A0l",LIST,48)

        // The native profile relationship GET has a dedicated parser. Its
        // primitive following field alone is NOT reliable for missing JSON.
        val statusFactory=method(STATUS_FACTORY,"A03",listOf(SESSION,STRING,"Z"),REQUEST)
        anchors(statusFactory,"friendships/show/%s/","is_external_deeplink_profile_view")
        if(!AccessFlags.STATIC.isSet(statusFactory.accessFlags)||
            !calls(statusFactory,"LX/06t8;","A0P",emptyList(),REQUEST)||
            statusFactory.instructions.none {
                val ref=(it as? ReferenceInstruction)?.reference as? FieldReference
                ref?.definingClass==STATUS_PARSER&&ref.name=="A00"&&ref.type==STATUS_PARSER
            })throw PatchException("Native relationship request changed")
        val fields=method(STATUS_PARSER,"A00",listOf(JSON_PARSER,STATUS_MODEL,STRING),"V")
        anchors(fields,"following","followed_by")
        if(!AccessFlags.STATIC.isSet(fields.accessFlags)||fields.implementation!!.registerCount!=4||
            classDefBy(STATUS_MODEL).superclass!="LX/05hR;")throw PatchException("Relationship response model changed")
        val statusParse=method(STATUS_PARSER,"unsafeParseFromJson",listOf(JSON_PARSER),OBJECT)
        if(!calls(statusParse,STATUS_PARSER,"A00",fields.params,"V")||
            !calls(statusParse,"LX/02df;","A08",listOf(JSON_PARSER),STRING)||
            !calls(method("LX/02df;","A08",listOf(JSON_PARSER),STRING),JSON_PARSER,"A1K",emptyList(),JSON_TOKEN))
            throw PatchException("Relationship parser token contract changed")
        method(JSON_PARSER,"A1a",emptyList(),JSON_TOKEN)
        anchors(method(JSON_TOKEN,"<clinit>",emptyList(),"V"),"VALUE_TRUE","VALUE_FALSE","VALUE_NULL")
        // Read the exact current JSON token before the existing parser converts it.
        // The hook does not alter the native response or its parsing flow.
        fields.addInstructions(0,"""
            invoke-static { p1, p2, p0 }, $STATUS->observeParsed($OBJECT$STRING$OBJECT)V
        """)
        mutableClassDefBy(STATUS_CALLBACK).apply {
            setSuperClass(NATIVE_CALLBACK)
            addBridge("A0C",listOf(OBJECT),"V",2,"""
                invoke-virtual { p0, p1 }, $STATUS_CALLBACK->success($OBJECT)V
                return-void
            """)
            addBridge("A0B",listOf("LX/05OB;"),"V",2,"""
                invoke-virtual { p0, p1 }, $STATUS_CALLBACK->failure($OBJECT)V
                return-void
            """)
        }
        mutableClassDefBy(STATUS).apply {
            fun statusBridge(name:String,args:List<String>,result:String,registers:Int,body:String) {
                val stub=methods.single { it.name==name&&it.params==args&&it.returnType==result }
                methods.remove(stub);addBridge(name,args,result,registers,body,stub.accessFlags)
            }
            statusBridge("request",listOf(OBJECT,STRING,STRING,STATUS_CALLBACK),OBJECT,6,"""
                if-eqz p3, :missing
                invoke-static { p0 }, $BRIDGE->owner($OBJECT)$STRING
                move-result-object v0
                invoke-static { v0, p1, p2 }, $STATUS->allowed($STRING$STRING$STRING)Z
                move-result v0
                if-eqz v0, :missing
                check-cast p0, $SESSION
                const/4 v0, 0x0
                invoke-static { p0, p2, v0 }, $STATUS_FACTORY->A03($SESSION${STRING}Z)$REQUEST
                move-result-object v0
                if-eqz v0, :missing
                invoke-virtual { v0, p3 }, $REQUEST->A0B($NATIVE_CALLBACK)V
                const v1, 0x518fd50f
                invoke-static { v0, v1 }, LX/02yg;->A04(LX/0lmd;I)V
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            statusBridge("acknowledged",listOf(OBJECT),"Z",2,"""
                instance-of v0, p0, $STATUS_MODEL
                if-eqz v0, :missing
                check-cast p0, LX/05hR;
                invoke-virtual { p0 }, LX/05hR;->EkW()Z
                move-result v0
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            statusBridge("token",listOf(OBJECT),OBJECT,2,"""
                instance-of v0, p0, $JSON_PARSER
                if-eqz v0, :missing
                check-cast p0, $JSON_PARSER
                invoke-virtual { p0 }, $JSON_PARSER->A1a()$JSON_TOKEN
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
        }

        // Existing native user action factory, not a standalone HTTP request.
        // A01 accepts context/session, optional attribution, user ID, action and module.
        // Verify frozen mapping and action enum before adding the single-target bridge.
        val actionArgs=listOf(CONTEXT,SESSION,"LX/0024;","Lcom/instagram/search/common/analytics/SearchContext;","LX/0GMA;")+
            List(5){BOOLEAN}+listOf("Ljava/lang/Integer;","Ljava/lang/Long;")+List(17){STRING}+listOf("Lorg/json/JSONObject;")
        val actionFactory=method(STATUS_FACTORY,"A01",actionArgs,REQUEST)
        if(!AccessFlags.STATIC.isSet(actionFactory.accessFlags)||actionFactory.implementation!!.registerCount!=41||
            classDefBy(ACTION_RESPONSE).superclass!="LX/05hR;")throw PatchException("Native action factory/model changed")
        anchors(actionFactory,"user_id","container_module","radio_type","create")
        val format=method("LX/0BSC;","A00",listOf("I"),STRING)
        anchors(format,"friendships/%s/%s/")
        val enumInit=method(NATIVE_ACTION,"<clinit>",emptyList(),"V")
        anchors(enumInit,"UserActionUnfollow","destroy")
        val enumCode=enumInit.instructions.toList()
        val destroyAt=enumCode.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string=="destroy" }
        if(destroyAt<0||enumCode.drop(destroyAt+1).take(5).none {
            val field=(it as? ReferenceInstruction)?.reference as? FieldReference
            it.opcode==Opcode.SPUT_OBJECT&&field?.definingClass==NATIVE_ACTION&&field.name=="A09"&&field.type==NATIVE_ACTION
        })throw PatchException("Native unfollow enum changed")
        val actionCode=actionFactory.instructions.toList()
        fun actionArgument(wire:String,register:Int){
            val at=actionCode.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==wire }
            val call=actionCode.getOrNull(at+1) as? com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
            val ref=(actionCode.getOrNull(at+1) as? ReferenceInstruction)?.reference as? MethodReference
            if(at<0||call?.registerCount!=3||call.registerC!=4||call.registerD!=0||call.registerE!=register||
                ref?.definingClass!="LX/06t9;"||ref.name!="AQH")
                throw PatchException("Native action wire argument changed: $wire")
        }
        actionArgument("user_id",1);actionArgument("container_module",8)
        fun actionMove(dest:Int,source:Int){
            if(actionCode.none { it.opcode==Opcode.MOVE_OBJECT_FROM16&&(it as? TwoRegisterInstruction)?.registerA==dest&&it.registerB==source })
                throw PatchException("Native action argument mapping changed: $dest")
        }
        actionMove(1,23);actionMove(9,24);actionMove(8,25)
        if(!calls(actionFactory,"LX/0BSC;","A00",listOf("I"),STRING)||
            !calls(actionFactory,"LX/06t8;","A0P",emptyList(),REQUEST)||
            !calls(actionFactory,"LX/03oN;","A02",listOf("LX/0weE;","LX/0weE;",SESSION),"LX/03oV;"))
            throw PatchException("Native action serializer changed")
        val actionParser=method("LX/0GMJ;","unsafeParseFromJson",listOf(JSON_PARSER),OBJECT)
        anchors(actionParser,"previous_following","growth_friction_detail")
        mutableClassDefBy(UNFOLLOW_CALLBACK).apply {
            setSuperClass(NATIVE_CALLBACK)
            addBridge("A0C",listOf(OBJECT),"V",2,"""
                invoke-virtual { p0, p1 }, $UNFOLLOW_CALLBACK->success($OBJECT)V
                return-void
            """)
            addBridge("A0B",listOf("LX/05OB;"),"V",2,"""
                invoke-virtual { p0, p1 }, $UNFOLLOW_CALLBACK->failure($OBJECT)V
                return-void
            """)
        }
        mutableClassDefBy(UNFOLLOW).apply {
            fun actionBridge(name:String,args:List<String>,result:String,registers:Int,body:String) {
                val stub=methods.single { it.name==name&&it.params==args&&it.returnType==result }
                methods.remove(stub);addBridge(name,args,result,registers,body,stub.accessFlags)
            }
            val actionDescriptor=actionArgs.joinToString("")
            val emptyBefore=(3..11).joinToString("\n") { "move-object/from16 v$it, v2" }
            val emptyAfter=(15..29).joinToString("\n") { "move-object/from16 v$it, v2" }
            actionBridge("request",listOf(ACTIVITY,OBJECT,STRING,STRING,UNFOLLOW_CALLBACK),OBJECT,35,"""
                move-object/from16 v0, p4
                if-eqz v0, :missing
                invoke-static/range { p0 .. p3 }, $UNFOLLOW->allowed($ACTIVITY$OBJECT$STRING$STRING)Z
                move-result v0
                if-eqz v0, :missing
                move-object/from16 v0, p0
                move-object/from16 v1, p1
                check-cast v1, $SESSION
                const/4 v2, 0x0
                $emptyBefore
                move-object/from16 v12, p3
                sget-object v13, $NATIVE_ACTION->A09:$NATIVE_ACTION
                iget-object v13, v13, $NATIVE_ACTION->A00:$STRING
                const-string v15, "destroy"
                invoke-virtual { v15, v13 }, Ljava/lang/String;->equals($OBJECT)Z
                move-result v15
                if-eqz v15, :missing
                const-string v14, "cabessa_follower_management"
                $emptyAfter
                invoke-static/range { v0 .. v29 }, $STATUS_FACTORY->A01($actionDescriptor)$REQUEST
                move-result-object v0
                if-eqz v0, :missing
                move-object/from16 v1, p4
                invoke-virtual { v0, v1 }, $REQUEST->A0B($NATIVE_CALLBACK)V
                const v1, 0x518fd50f
                invoke-static { v0, v1 }, LX/02yg;->A04(LX/0lmd;I)V
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            actionBridge("acknowledged",listOf(OBJECT),"Z",2,"""
                instance-of v0, p0, $ACTION_RESPONSE
                if-eqz v0, :missing
                check-cast p0, $ACTION_RESPONSE
                iget-object v0, p0, $ACTION_RESPONSE->A00:LX/0S0y;
                if-nez v0, :missing
                invoke-virtual { p0 }, LX/05hR;->EkW()Z
                move-result v0
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
        }

        mutableClassDefBy(CALLBACK).apply {
            setSuperClass(NATIVE_CALLBACK)
            addBridge("A0C",listOf(OBJECT),"V",2,"""
                invoke-virtual { p0, p1 }, $CALLBACK->success($OBJECT)V
                return-void
            """)
            addBridge("A0B",listOf("LX/05OB;"),"V",2,"""
                invoke-virtual { p0, p1 }, $CALLBACK->failure($OBJECT)V
                return-void
            """)
        }
        mutableClassDefBy(BRIDGE).apply {
            fun bridge(name:String,args:List<String>,result:String,registers:Int,body:String) {
                val stub=methods.single { it.name==name&&it.params==args&&it.returnType==result }
                methods.remove(stub);addBridge(name,args,result,registers,body,stub.accessFlags)
            }
            bridge("session",listOf(ACTIVITY),OBJECT,2,"""
                instance-of v0, p0, $NATIVE_ACTIVITY
                if-eqz v0, :missing
                check-cast p0, $NATIVE_ACTIVITY
                invoke-virtual { p0 }, $NATIVE_ACTIVITY->A1v()LX/01xj;
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("owner",listOf(OBJECT),STRING,2,"""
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
            bridge("fetch",listOf(OBJECT,STRING,STRING,CALLBACK),OBJECT,9,"""
                if-eqz p3, :missing
                invoke-static { p0 }, $BRIDGE->owner($OBJECT)$STRING
                move-result-object v4
                invoke-static { v4, p1, p2 }, $PAGE->requestAllowed($STRING$STRING$STRING)Z
                move-result v0
                if-eqz v0, :missing
                invoke-static { v4, p1 }, $PAGE->requestModule($STRING$STRING)$STRING
                move-result-object v3
                if-eqz v3, :missing
                check-cast p0, $SESSION
                move-object v0, p0
                move-object v1, p1
                const/4 v2, 0x0
                move-object v4, p2
                invoke-static/range { v0 .. v4 }, $API->A00($SESSION$STRING$STRING$STRING$STRING)LX/02DN;
                move-result-object v0
                check-cast v0, $REQUEST
                invoke-virtual { v0, p3 }, $REQUEST->A0B($NATIVE_CALLBACK)V
                const v1, 0x518fd50f
                invoke-static { v0, v1 }, LX/02yg;->A04(LX/0lmd;I)V
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """)
            bridge("cancel",listOf(OBJECT),"V",2,"""
                instance-of v0, p0, $REQUEST
                if-eqz v0, :done
                check-cast p0, $REQUEST
                invoke-virtual { p0 }, $REQUEST->cancel()V
                :done
                return-void
            """)
            fun getter(name:String,type:String,native:String,result:String) {
                bridge(name,listOf(OBJECT),result,2,"""
                    instance-of v0, p0, $type
                    if-eqz v0, :missing
                    check-cast p0, $type
                    invoke-virtual { p0 }, $type->$native()$result
                    move-result-object v0
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            getter("users",RESPONSE,"getItems",LIST);getter("cursor",RESPONSE,"D1c",STRING)
            getter("id",USER,"A7M",STRING);getter("username",USER,"A8L",STRING)
        }
        mutableClassDefBy(PAGE).apply {
            fun bridge(name:String,result:String,registers:Int,body:String) {
                val stub=methods.single { it.name==name&&it.params==listOf(OBJECT)&&it.returnType==result }
                methods.remove(stub);addBridge(name,listOf(OBJECT),result,registers,body,stub.accessFlags)
            }
            bridge("acknowledged","Z",2,"""
                instance-of v0, p0, $RESPONSE
                if-eqz v0, :missing
                check-cast p0, $RESPONSE
                invoke-virtual { p0 }, $RESPONSE->EkW()Z
                move-result v0
                return v0
                :missing
                const/4 v0, 0x0
                return v0
            """)
            fun raw(name:String,native:String,result:String) {
                bridge(name,result,3,"""
                    instance-of v0, p0, $RESPONSE
                    if-eqz v0, :missing
                    check-cast p0, $RESPONSE
                    invoke-virtual { p0 }, $RESPONSE->Hz7()$OBJECT
                    move-result-object v0
                    instance-of v1, v0, $MODEL
                    if-eqz v1, :missing
                    check-cast v0, $MODEL
                    invoke-virtual { v0 }, $MODEL->$native()$result
                    move-result-object v0
                    return-object v0
                    :missing
                    const/4 v0, 0x0
                    return-object v0
                """)
            }
            raw("rawUsers","EA2",LIST);raw("hasMore","CTs",BOOLEAN)
        }
    }
}
