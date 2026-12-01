package com.feurstagram.patches.direct

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val NAVIGATION_GATE="Lcom/feurstagram/extension/ReelNavigationGate;"
private const val CLIPS_PLUGIN="LX/00qY;"
private const val VIEWER_CONFIG="Lcom/instagram/clips/intf/ClipsViewerConfig;"
private const val USER_SESSION="Lcom/instagram/common/session/UserSession;"
private const val FRAGMENT_ACTIVITY="Landroidx/fragment/app/FragmentActivity;"
private const val REEL_DEEPLINK="LX/0XcO;"
private const val BUNDLE="Landroid/os/Bundle;"

/**
 * The existing request/media guards prevent Reel delivery, but a cached native
 * viewer can still display a pageable shell. Consume the four inspected common
 * launch paths and the separate Reel URL fragment launcher before they construct
 * that viewer, including silent prefetch.
 *
 * A native viewer configuration is not an explicit single-media selection. Do
 * not convert it into an isolated-player request. The earlier Direct and CLIPS
 * Story-sticker hooks remain the only supported selected attachment entries.
 */
@Suppress("unused")
val reelNavigationGuardPatch=bytecodePatch(
    name="Block native Reel navigation",
    description="Blocks inspected native Clips viewer launch and prefetch paths while preserving the isolated selected-Reel player.",
    default=true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)
    extendWith(EXTENSION)
    execute {
        fun guard(name:String,args:List<String>,registers:Int,isStatic:Boolean,anchor:String,owner:String=CLIPS_PLUGIN) {
            val target=mutableClassDefBy(owner).methods.singleOrNull {
                it.name==name && it.parameterTypes.map { p->p.toString() }==args
                    && it.returnType=="V" && AccessFlags.PUBLIC.isSet(it.accessFlags)
                    && AccessFlags.STATIC.isSet(it.accessFlags)==isStatic
            } ?: throw PatchException("Native Clips entry descriptor changed: $name")
            val implementation=target.implementation
                ?: throw PatchException("Native Clips entry body missing: $name")
            // v0 is a real local register for all five pinned signatures. Never
            // increase registers or overwrite an argument in a changed binary.
            if(implementation.registerCount!=registers || registers<=args.size+(if(isStatic)0 else 1))
                throw PatchException("Native Clips entry registers changed: $name")
            if(target.instructions.none {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string==anchor
            }) throw PatchException("Native Clips entry anchor changed: $anchor")
            // Bind the continuation to this method, so another entry guard can
            // be prepended without leaving a label in the temporary smali body.
            target.addInstructionsWithLabels(0,"""
                invoke-static {}, $NAVIGATION_GATE->blocksNativeViewer()Z
                move-result v0
                if-eqz v0, :cabessa_original_native_viewer
                return-void
                :cabessa_original_native_viewer
                nop
            """.trimIndent())
        }
        guard("A08",listOf("Landroid/content/Context;",VIEWER_CONFIG,USER_SESSION),23,true,
            "ClipsPluginImpl.maybePrefetchClipsViewer")
        guard("A0D",listOf("Landroid/view/View;",FRAGMENT_ACTIVITY,VIEWER_CONFIG,USER_SESSION,"Z","Z","Z"),16,true,
            "launchClipsViewer")
        guard("A0E",listOf(FRAGMENT_ACTIVITY,VIEWER_CONFIG,USER_SESSION),11,true,"launchClipsViewerModal")
        guard("A0G",listOf("Landroidx/fragment/app/Fragment;",VIEWER_CONFIG,USER_SESSION,"I","Z"),15,false,
            "launchClipsViewerForResult")

        // The URL VIEWER destination can bypass ClipsPluginImpl: it asks a
        // Reel-only factory for a fragment and navigates it directly. Guard the
        // void launcher, not that factory's return value or a generic URL host.
        val args=listOf(BUNDLE,FRAGMENT_ACTIVITY,USER_SESSION)
        val deepLink=mutableClassDefBy(REEL_DEEPLINK).methods.singleOrNull {
            it.name=="A02" && it.parameterTypes.map { p->p.toString() }==args && it.returnType=="V"
        } ?: throw PatchException("Reel deep-link launcher changed")
        fun calls(type:String,name:String,parameters:List<String>,result:String)=deepLink.instructions.any {
            val ref=(it as? ReferenceInstruction)?.reference as? MethodReference
            ref?.definingClass==type && ref.name==name && ref.parameterTypes.map { p->p.toString() }==parameters
                && ref.returnType==result
        }
        if(!calls("LX/06ZS;","A04",listOf(BUNDLE,USER_SESSION),"LX/06y6;") ||
            !calls("LX/09Co;","A08",emptyList(),"V"))
            throw PatchException("Reel deep-link fragment/navigation contract changed")
        val factory=mutableClassDefBy("LX/06ZS;").methods.singleOrNull {
            it.name=="A04" && it.parameterTypes.map { p->p.toString() }==listOf(BUNDLE,USER_SESSION)
                && it.returnType=="LX/06y6;" && AccessFlags.PUBLIC.isSet(it.accessFlags)
                && !AccessFlags.STATIC.isSet(it.accessFlags)
        } ?: throw PatchException("Reel-only fragment factory changed")
        val anchors=factory.instructions.mapNotNull {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
        }.toSet()
        if(!anchors.containsAll(listOf("clips_viewer_","ClipsViewerLauncher.ARG_CLIPS_NO_PARENT_CLIPS_TAB")))
            throw PatchException("Reel-only fragment factory anchors changed")
        guard("A02",args,5,true,"InstagramUrlLaunchConstants.EXTRA_SHOULD_INCLUDE_BACK_STACK",REEL_DEEPLINK)
    }
}
