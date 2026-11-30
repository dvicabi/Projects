package com.feurstagram.patches.network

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
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.feurstagram.patches.direct.singleSharedReelPatch
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.quoicouview.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val ACCESS="Lcom/feurstagram/extension/FeedCacheAccess;"
private const val BRIDGE="Lcom/feurstagram/extension/FeedCacheNative;"
private const val ROW="LX/07qg;"
private const val MEDIA="Lcom/instagram/feed/media/Media;"
private const val SESSION="Lcom/instagram/common/session/UserSession;"
private const val CACHE="Lcom/instagram/mainfeed/network/FeedMediaCache;"
private const val SOURCE="Lcom/instagram/mainfeed/network/MainFeedCacheDataSource;"
private const val EAGER="Lcom/instagram/mainfeed/network/FeedMediaCache\$get\$3;"
private const val COLD="Lcom/instagram/mainfeed/network/MainFeedCacheDataSource\$coldStartCacheLoad\$2\$1;"
private const val OPTIMIZED="Lcom/instagram/mainfeed/delivery/MainFeedPoolOptimized;"
private const val LAZY="Lcom/instagram/mainfeed/delivery/MainFeedPoolLazy;"
private const val OBJECT="Ljava/lang/Object;"
private const val LIST="Ljava/util/List;"
private const val ITERATOR="Ljava/util/Iterator;"

/**
 * Exact 456.0.0.53.78 main-feed boundaries. The cache's getLazy method returns
 * deferred OneCacheItem metadata, so filtering that list would not inspect any
 * posts. Instead, guard decoded eager/cold lists and the two native delivery
 * loops. Hidden pool candidates take the original skip path before selection;
 * filtering a one-item result afterwards could repeatedly select a hidden head.
 */
@Suppress("unused")
val feedCachePolicyPatch=bytecodePatch(
    name="Account-scoped feed cache exclusions",
    description="Rechecks local feed and viewed choices on native cached feed delivery using the owning UserSession.",
    default=true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    dependsOn(singleSharedReelPatch)
    extendWith(EXTENSION)
    execute {
        fun changed(reason:String):Nothing=throw PatchException("Native feed cache contract changed: $reason")
        fun method(type:String,name:String,args:List<String>,ret:String):MutableMethod=
            mutableClassDefBy(type).methods.singleOrNull {
                it.name==name&&it.params==args&&it.returnType==ret
            }?:changed("$type->$name")
        fun field(type:String,name:String,ret:String) {
            if(classDefBy(type).fields.none {
                it.name==name&&it.type==ret&&AccessFlags.PUBLIC.isSet(it.accessFlags)&&AccessFlags.FINAL.isSet(it.accessFlags)
            })changed("$type->$name")
        }
        fun shape(m:MutableMethod,registers:Int,count:Int,static:Boolean) {
            if(m.implementation?.registerCount!=registers||m.instructions.size!=count||
                AccessFlags.STATIC.isSet(m.accessFlags)!=static)changed("${m.definingClass}->${m.name} shape")
        }
        fun call(m:MutableMethod,index:Int,type:String,name:String,registers:List<Int>) {
            val instruction=m.instructions[index]
            val ref=(instruction as? ReferenceInstruction)?.reference as? MethodReference
            val actual=when(instruction) {
                is FiveRegisterInstruction->listOf(instruction.registerC,instruction.registerD,instruction.registerE,
                    instruction.registerF,instruction.registerG).take(instruction.registerCount)
                is RegisterRangeInstruction->(instruction.startRegister until instruction.startRegister+instruction.registerCount).toList()
                else->emptyList()
            }
            if(ref?.definingClass!=type||ref.name!=name||actual!=registers)changed("${m.name} call $index")
        }
        fun cast(m:MutableMethod,index:Int,register:Int,type:String) {
            val i=m.instructions[index]
            if(i.opcode!=Opcode.CHECK_CAST||(i as? OneRegisterInstruction)?.registerA!=register||
                ((i as? ReferenceInstruction)?.reference as? TypeReference)?.type!=type)changed("${m.name} cast $index")
        }
        fun branch(m:MutableMethod,index:Int,target:Int,register:Int) {
            val all=m.instructions;val i=all[index]
            if(i.opcode!=Opcode.IF_EQZ||(i as? OneRegisterInstruction)?.registerA!=register||
                all.take(index).sumOf { it.codeUnits }+(i as OffsetInstruction).codeOffset!=all.take(target).sumOf { it.codeUnits })
                changed("${m.name} rejection branch")
        }
        fun calls(m:MutableMethod,type:String,name:String)=m.instructions.any {
            val r=(it as? ReferenceInstruction)?.reference as? MethodReference
            r?.definingClass==type&&r.name==name
        }

        field(CACHE,"A01",SESSION);field(SOURCE,"A01",SESSION)
        field(EAGER,"A03",CACHE);field(COLD,"A05",SOURCE)
        field(OPTIMIZED,"A00",SESSION);field(LAZY,"A00",SESSION)
        val media=method(ROW,"A08",emptyList(),MEDIA)
        if(!AccessFlags.PUBLIC.isSet(media.accessFlags)||AccessFlags.STATIC.isSet(media.accessFlags)||
            media.implementation!!.registerCount!=4||media.instructions.none {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string=="feedContent"
            })changed("main-feed row media accessor")
        mutableClassDefBy(BRIDGE).apply {
            val stub=methods.single { it.name=="media"&&it.params==listOf(OBJECT)&&it.returnType==OBJECT }
            methods.remove(stub)
            addBridge("media",listOf(OBJECT),OBJECT,2,"""
                instance-of v0, p0, $ROW
                if-eqz v0, :missing
                check-cast p0, $ROW
                invoke-virtual { p0 }, $ROW->A08()$MEDIA
                move-result-object v0
                return-object v0
                :missing
                const/4 v0, 0x0
                return-object v0
            """,stub.accessFlags)
        }

        // All eager returns are decoded Lists, including its resumed branch.
        // p0/v35 remains the final-field coroutine owner; v0/v1 are dead at return.
        val eager=method(EAGER,"invokeSuspend",listOf(OBJECT),OBJECT)
        shape(eager,37,413,false)
        if(!calls(eager,"LX/07Iy;","A07")||!calls(eager,"LX/04zm;","A01"))changed("eager decoding")
        val returns=eager.instructions.mapIndexedNotNull { index,i->
            if(i.opcode==Opcode.RETURN_OBJECT)index to (i as OneRegisterInstruction).registerA else null
        }
        if(returns!=listOf(7 to 36,407 to 14,412 to 14))changed("eager returns")
        for((index,register) in returns.asReversed())eager.addInstructions(index,"""
            move-object/from16 v1, v$register
            check-cast v1, $LIST
            move-object/from16 v0, p0
            iget-object v0, v0, $EAGER->A03:$CACHE
            iget-object v0, v0, $CACHE->A01:$SESSION
            invoke-static { v0, v1 }, $ACCESS->filter($OBJECT$LIST)$LIST
            move-result-object v$register
        """)

        // Both inputs are Lists at this join. Recheck after the secondary cold
        // loader completes; leave suspension returns and timestamp v1/v2 intact.
        val cold=method(COLD,"invokeSuspend",listOf(OBJECT),OBJECT)
        shape(cold,15,97,false)
        cast(cold,10,3,LIST);cast(cold,12,14,LIST)
        call(cold,13,"LX/00uG;","A00",listOf(3,14,1,2))
        cold.addInstructions(13,"""
            iget-object v0, p0, $COLD->A05:$SOURCE
            iget-object v0, v0, $SOURCE->A01:$SESSION
            invoke-static { v0, v3 }, $ACCESS->filter($OBJECT$LIST)$LIST
            move-result-object v3
            invoke-static { v0, v14 }, $ACCESS->filter($OBJECT$LIST)$LIST
            move-result-object v14
        """)

        val optimized=method(OPTIMIZED,"A01",listOf("LX/0ZVR;",LIST),LIST)
        shape(optimized,22,116,false)
        call(optimized,29,ITERATOR,"hasNext",listOf(16))
        call(optimized,32,ITERATOR,"next",listOf(16))
        cast(optimized,34,4,ROW)
        call(optimized,35,"Ljava/util/AbstractCollection;","size",listOf(13))
        if(optimized.instructions.none {
            val r=(it as? ReferenceInstruction)?.reference as? FieldReference
            val registers=it as? TwoRegisterInstruction
            it.opcode==Opcode.IGET_OBJECT&&r?.definingClass==OPTIMIZED&&r.name=="A00"&&
                registers?.registerA==8&&registers.registerB==11
        })changed("optimized owning session")
        optimized.addInstructionsWithLabels(35,"""
            invoke-static { v8, v4 }, $ACCESS->hide($OBJECT$OBJECT)Z
            move-result v0
            if-nez v0, :cabessa_next
        """,ExternalLabel("cabessa_next",optimized.instructions[29]))

        val lazy=method(LAZY,"A00",listOf("LX/0ZVR;",LAZY,LIST,"LX/0Yza;"),OBJECT)
        shape(lazy,18,183,true)
        cast(lazy,124,9,ROW);branch(lazy,125,151,9)
        call(lazy,126,ROW,"A08",listOf(9))
        call(lazy,151,"LX/0ogd;","getId",listOf(1))
        call(lazy,153,"Ljava/util/Set;","add",listOf(7,0))
        // On resume the continuation passes its final pool as p1 again. The
        // original body also reads p1/v15 after the join; v0 is scratch here.
        val resume=method("LX/0lt0;","invokeSuspend",listOf(OBJECT),OBJECT)
        if(!calls(resume,LAZY,"A00")||resume.instructions.none {
            val r=(it as? ReferenceInstruction)?.reference as? FieldReference
            r?.definingClass=="LX/0lt0;"&&r.name=="A0A"&&r.type==LAZY
        })changed("lazy coroutine owner")
        lazy.addInstructionsWithLabels(125,"""
            iget-object v0, p1, $LAZY->A00:$SESSION
            invoke-static { v0, v9 }, $ACCESS->hide($OBJECT$OBJECT)Z
            move-result v0
            if-nez v0, :cabessa_rejected
        """,ExternalLabel("cabessa_rejected",lazy.instructions[151]))
    }
}
