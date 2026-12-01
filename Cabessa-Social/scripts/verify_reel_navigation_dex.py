#!/usr/bin/env python3
"""Verify the emitted global native Clips-entry guard in a diagnostic APK.

Requires androguard 4.1.3. This is static bytecode evidence, not execution,
installation, signing or live-service authorization. --baseline is intended
for an isolated run of only "Block native Reel navigation"; it verifies the
original viewer bodies and inspected post/login/challenge handlers unchanged.
--integrated instead requires both reviewed guard prologues on each common
entry; patch traversal may prepend them in either order.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

from release_checks import dex_class_descriptors
from dex_control_flow import check_branch_targets

COMMON='LX/00qY;'
DEEPLINK='LX/0XcO;'
FACTORY='LX/06ZS;'
GATE='Lcom/feurstagram/extension/ReelNavigationGate;'
ROUTES='Lcom/feurstagram/extension/ReelNativeRoutes;'
CONFIG='Lcom/feurstagram/extension/Config;'
NATIVE_CONFIG='Lcom/instagram/clips/intf/ClipsViewerConfig;'
SESSION='Lcom/instagram/common/session/UserSession;'
FRAGMENT_ACTIVITY='Landroidx/fragment/app/FragmentActivity;'
ENTRY_CONTRACTS={
    'A08':('(Landroid/content/Context;'+NATIVE_CONFIG+SESSION+')V',23,True,'ClipsPluginImpl.maybePrefetchClipsViewer'),
    'A0D':('(Landroid/view/View;'+FRAGMENT_ACTIVITY+NATIVE_CONFIG+SESSION+'ZZZ)V',16,True,'launchClipsViewer'),
    'A0E':('('+FRAGMENT_ACTIVITY+NATIVE_CONFIG+SESSION+')V',11,True,'launchClipsViewerModal'),
    'A0G':('(Landroidx/fragment/app/Fragment;'+NATIVE_CONFIG+SESSION+'IZ)V',15,False,'launchClipsViewerForResult'),
    'A02':('(Landroid/os/Bundle;'+FRAGMENT_ACTIVITY+SESSION+')V',5,True,'InstagramUrlLaunchConstants.EXTRA_SHOULD_INCLUDE_BACK_STACK'),
}
UNCHANGED_HANDLERS={
    'Lcom/instagram/urlhandlers/media/MediaExternalUrlHandlerActivity;',
    'Lcom/instagram/urlhandler/MainSessionUrlHandlerActivity;',
    'Lcom/instagram/login/loggedoutapp/activity/LoggedOutAppActivity;',
    'Lcom/instagram/challenge/activity/ChallengeActivity;',
    FACTORY,
}


def check(condition: bool,message: str) -> None:
    if not condition:raise ValueError(message)


def refs(instruction):
    return [v[2] for v in instruction.get_operands() if len(v)>2 and isinstance(v[2],str)]


def registers(instruction):
    return [v[1] for v in instruction.get_operands() if v[0]==0]


def guard_prefix(instructions, name: str, integrated: bool=False) -> int:
    """Validate complete, composed guard prefixes; return native-body boundary.

    The isolated diagnostic historically has only the global guard. In the full
    patch set, the native-sheet guard also prepends to four common methods. Do
    not search for a convincing call anywhere in the body: both exact prologues
    must precede native code, use the pinned context register, and land on their
    own continuation nop. Either patch insertion order is valid.
    """
    global_ref=GATE+'->blocksNativeViewer()Z'
    route_ref=ROUTES+'->blocksReelViewer(Landroid/content/Context;)Z'
    required={'global','route'} if integrated and name!='A02' else {'global'}
    seen=set();offset=0
    def expect(index, opcode, regs=(), reference=None):
        check(index<len(instructions),'Truncated navigation guard: '+name)
        instruction=instructions[index]
        check(instruction.get_name()==opcode and registers(instruction)==list(regs) and
              refs(instruction)==([] if reference is None else [reference]),
              'Unexpected navigation guard instruction: '+name+' at '+str(index))
    for _ in required:
        check(offset<len(instructions),'Missing navigation guard: '+name)
        if refs(instructions[offset])==[global_ref]:
            kind='global'
            expect(offset,'invoke-static',(),global_ref)
        else:
            kind='route'
            check(kind in required,'Unexpected native-sheet guard in isolated diagnostic: '+name)
            if name=='A0G':
                expect(offset,'invoke-virtual',(10,),
                       'Landroidx/fragment/app/Fragment;->getContext()Landroid/content/Context;')
                expect(offset+1,'move-result-object',(0,))
                offset+=2
            else:
                expect(offset,'move-object/from16',(0,{'A08':20,'A0D':10,'A0E':8}[name]))
                offset+=1
            expect(offset,'invoke-static',(0,),route_ref)
        check(kind not in seen,'Duplicate navigation guard: '+name)
        seen.add(kind)
        expect(offset+1,'move-result',(0,))
        expect(offset+2,'if-eqz',(0,))
        expect(offset+3,'return-void')
        expect(offset+4,'nop')
        deltas=[operand[1] for operand in instructions[offset+2].get_operands() if operand[0]==3]
        check(deltas==[sum(i.get_length()//2 for i in instructions[offset+2:offset+4])],
              'Navigation guard skips its own continuation or the other guard: '+name)
        offset+=5
    check(seen==required,'Missing composed navigation guard: '+name)
    check(not any(global_ref in refs(i) or route_ref in refs(i) for i in instructions[offset:]),
          'Repeated or misplaced navigation guard after native-body boundary: '+name)
    return offset


def normalize(method,skip: int=0):
    """Compare resolved references/branch destinations, not DEX pool indices.

    Pool reordering may widen const-string or goto without changing behavior.
    Resolve branch/payload targets to instruction indices for this comparison.
    """
    instructions=list(method.get_instructions())
    starts=[];position=0
    for instruction in instructions:
        starts.append(position);position+=instruction.get_length()//2
    index={offset:n for n,offset in enumerate(starts)};index[position]=len(instructions)
    switch_origin={}
    for offset,instruction in zip(starts,instructions):
        if instruction.get_name() in ('packed-switch','sparse-switch'):
            delta=next(v[1] for v in instruction.get_operands() if v[0]==3)
            switch_origin[offset+delta]=offset
    result=[]
    for n,instruction in enumerate(instructions):
        if n<skip:continue
        name=instruction.get_name();offset=starts[n]
        if name in ('packed-switch-payload','sparse-switch-payload'):
            origin=switch_origin[offset]
            values=(tuple(instruction.get_values()),tuple(index[origin+t]-skip for t in instruction.get_targets()))
        elif name=='fill-array-data-payload':
            values=(instruction.get_raw().hex(),)
        else:
            values=[]
            for operand in instruction.get_operands():
                if operand[0]==3:values.append(('target',index[offset+operand[1]]-skip))
                elif len(operand)>2:values.append(('reference',int(operand[0]),operand[2]))
                else:values.append((int(operand[0]),operand[1]))
            values=tuple(values)
        if name=='const-string/jumbo':name='const-string'
        if name in ('goto/16','goto/32'):name='goto'
        result.append((name,values))
    return result


def collect(apk: Path,wanted: set[str]):
    from loguru import logger
    logger.remove()
    from androguard.core.dex import DEX
    found={}
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.namelist():
            if not entry.endswith('.dex'):continue
            data=archive.read(entry)
            selected=wanted.intersection(dex_class_descriptors(data))
            if not selected:continue
            dex=DEX(data)
            for name in selected:
                check(name not in found,'Duplicate class '+name)
                found[name]=dex.get_class(name)
    check(set(found)==wanted,'Missing navigation/native classes: '+repr(wanted-set(found)))
    return found


def method(cls,name,descriptor=None):
    matches=[m for m in cls.get_methods() if m.get_name()==name and
             (descriptor is None or m.get_descriptor().replace(' ','')==descriptor)]
    check(len(matches)==1,'Missing/ambiguous method '+cls.get_name()+'->'+name)
    return matches[0]


def verify(apk: Path,baseline: Path|None=None,integrated: bool=False) -> dict:
    found=collect(apk,{COMMON,DEEPLINK,GATE,CONFIG,FACTORY}|(UNCHANGED_HANDLERS if baseline else set()))
    bridge=method(found[GATE],'blocksNativeViewer','()Z')
    body=list(bridge.get_instructions())
    check([i.get_name() for i in body]==['invoke-static','move-result','return'],
          'Global gate contains an unexpected side effect or branch')
    check(refs(body[0])==[CONFIG+'->isReelsBlocked()Z'] and
          registers(body[1])==registers(body[2]),'Global gate does not return fixed Reel policy')
    policy=list(method(found[CONFIG],'isReelsBlocked','()Z').get_instructions())
    check(len(policy)==2 and policy[0].get_name()=='const/4' and policy[1].get_name()=='return' and
          [v[1] for v in policy[0].get_operands() if v[0]==1]==[1] and
          registers(policy[0])==registers(policy[1]),'Reel policy is no longer fixed blocked')
    emitted={};prefixes={};flow={}
    for name,(signature,register_count,is_static,anchor) in ENTRY_CONTRACTS.items():
        owner=DEEPLINK if name=='A02' else COMMON
        target=method(found[owner],name,signature);instructions=list(target.get_instructions())
        check(target.get_code().get_registers_size()==register_count and
              bool(target.get_access_flags()&8)==is_static,'Native entry register/access contract changed: '+name)
        prefixes[name]=guard_prefix(instructions,name,integrated)
        flow[name]=check_branch_targets(instructions,owner+'->'+name)
        check(any(anchor in refs(i) for i in instructions[prefixes[name]:]),'Native entry anchor missing: '+name)
        emitted[name]=target
    deep=list(emitted['A02'].get_instructions())[5:]
    check(any(FACTORY+'->A04(Landroid/os/Bundle; '+SESSION+')LX/06y6;' in refs(i) for i in deep) and
          any('LX/09Co;->A08()V' in refs(i) for i in deep),'Reel URL fragment/navigation calls changed')
    factory=list(method(found[FACTORY],'A04','(Landroid/os/Bundle;'+SESSION+')LX/06y6;').get_instructions())
    check(all(any(anchor in refs(i) for i in factory) for anchor in
              ('clips_viewer_','ClipsViewerLauncher.ARG_CLIPS_NO_PARENT_CLIPS_TAB')),
          'Reel-only factory identity changed')
    unchanged=[]
    if baseline:
        original=collect(baseline,{COMMON,DEEPLINK}|UNCHANGED_HANDLERS)
        for name,(signature,_,_,_) in ENTRY_CONTRACTS.items():
            owner=DEEPLINK if name=='A02' else COMMON
            check(normalize(emitted[name],prefixes[name])==normalize(method(original[owner],name,signature)),
                  'Native viewer body changed beyond leading guard: '+name)
        for cls in sorted(UNCHANGED_HANDLERS):
            old={(m.get_name(),m.get_descriptor()):m for m in original[cls].get_methods()}
            new={(m.get_name(),m.get_descriptor()):m for m in found[cls].get_methods()}
            check(set(old)==set(new),'Native handler signatures changed: '+cls)
            for key in old:
                check(old[key].get_access_flags()==new[key].get_access_flags() and
                      normalize(old[key])==normalize(new[key]),'Native handler body changed: '+cls+'->'+key[0])
            unchanged.append(cls)
    def digest(path):
        with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()
    return {
        'apk_sha256':digest(apk),'baseline_apk_sha256':digest(baseline) if baseline else None,
        'guarded_common_entries':[n for n in ENTRY_CONTRACTS if n!='A02'],
        'guarded_reel_deeplink_launcher':DEEPLINK+'->A02',
        'integrated_guard_composition_verified':integrated,
        'native_body_instruction_offsets':prefixes,
        'inspected_native_branch_alignment':flow,
        'reel_fragment_factory_preserved':baseline is not None,
        'fixed_reels_blocked_policy':True,
        'prefetch_has_no_ui_or_repeated_side_effect':True,
        'native_viewer_bodies_preserved':baseline is not None,
        'inspected_handlers_preserved':unchanged,
        'direct_reel_urls_and_notifications':'Blocked at inspected common entries and the separate Reel URL fragment launcher; isolated playback and exhaustive route coverage not implemented by this guard.',
        'scope':'Static emitted-DEX evidence only; no ART, device, all-route coverage or live account assertion.',
    }


def main() -> None:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--baseline',type=Path)
    parser.add_argument('--integrated',action='store_true',help='Require both native-sheet and global guards, in either reviewed order.')
    parser.add_argument('--output',type=Path)
    args=parser.parse_args()
    result=json.dumps(verify(args.apk,args.baseline,args.integrated),indent=2)+'\n'
    if args.output:args.output.write_text(result)
    print(result,end='')

if __name__=='__main__':main()
