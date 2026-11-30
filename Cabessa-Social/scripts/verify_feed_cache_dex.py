#!/usr/bin/env python3
"""Verify actual emitted cached-feed guards and their native continuation paths.

Requires androguard 4.1.3. This is static DEX evidence, not ART, a signature or
device validation. The explicit isolated-diagnostic mode records omitted bridge
dependencies instead of claiming that an older patched APK is a full update.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import zipfile
from verify_following_dex import class_names

PREFIX='Lcom/feurstagram/extension/'
ACCESS=PREFIX+'FeedCacheAccess;'
BRIDGE=PREFIX+'FeedCacheNative;'
FOLLOWING=PREFIX+'FollowingNative;'
INFO=PREFIX+'NativePostInfo;'
BLOCK=PREFIX+'Block;'
ROW='LX/07qg;'
MEDIA='Lcom/instagram/feed/media/Media;'
SESSION='Lcom/instagram/common/session/UserSession;'
CACHE='Lcom/instagram/mainfeed/network/FeedMediaCache;'
SOURCE='Lcom/instagram/mainfeed/network/MainFeedCacheDataSource;'
EAGER='Lcom/instagram/mainfeed/network/FeedMediaCache$get$3;'
COLD='Lcom/instagram/mainfeed/network/MainFeedCacheDataSource$coldStartCacheLoad$2$1;'
OPTIMIZED='Lcom/instagram/mainfeed/delivery/MainFeedPoolOptimized;'
LAZY='Lcom/instagram/mainfeed/delivery/MainFeedPoolLazy;'
OBJECT='Ljava/lang/Object;'
LIST='Ljava/util/List;'
STRING='Ljava/lang/String;'
FILTER=ACCESS+'->filter('+OBJECT+LIST+')'+LIST
HIDE=ACCESS+'->hide('+OBJECT*2+')Z'


def verify(apk:Path,isolated_diagnostic:bool=False)->dict:
    from loguru import logger
    logger.remove()
    from androguard.core.dex import DEX
    wanted={ACCESS,BRIDGE,FOLLOWING,INFO,BLOCK,ROW,EAGER,COLD,OPTIMIZED,LAZY,'LX/0lt0;',CACHE}
    found={}
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.namelist():
            if not entry.endswith('.dex'):continue
            data=archive.read(entry);selected=wanted.intersection(class_names(data))
            if not selected:continue
            dex=DEX(data)
            for cls in dex.get_classes():
                name=cls.get_name()
                if name not in selected:continue
                if name in found:raise ValueError('Duplicate feed-cache class '+name)
                found[name]=cls
    def check(condition,message):
        if not condition:raise ValueError(message)
    check(set(found)==wanted,'Missing feed-cache classes: '+repr(wanted-set(found)))
    def method(cls,name):
        matches=[m for m in found[cls].get_methods() if m.get_name()==name]
        check(len(matches)==1,'Missing/ambiguous method '+cls+'->'+name)
        return matches[0]
    def code(cls,name):return list(method(cls,name).get_instructions())
    def refs(i):return [v[2].replace(' ','') for v in i.get_operands() if len(v)>2 and isinstance(v[2],str)]
    def regs(i):return [v[1] for v in i.get_operands() if v[0]==0]
    def at(instructions,ref):return [n for n,i in enumerate(instructions) if ref in refs(i)]
    def has(instructions,ref):return bool(at(instructions,ref))
    def exact(i,op,registers,ref=None):
        check(i.get_name()==op and regs(i)==registers and (ref is None or refs(i)==[ref]),
              'Unexpected emitted instruction: '+i.get_name()+' '+i.get_output())
    def positions(instructions):
        result=[];position=0
        for i in instructions:result.append(position);position+=i.get_length()//2
        return result
    def target(instructions,index):
        offsets=positions(instructions);destination=offsets[index]+instructions[index].get_ref_off()
        check(destination in offsets,'Branch does not land on an instruction')
        return offsets.index(destination)
    def valid_code(cls,name,register_count):
        m=method(cls,name);body=list(m.get_instructions())
        check(m.get_code().get_registers_size()==register_count,'Native registers changed: '+cls)
        for n,i in enumerate(body):
            check(all(0<=r<register_count for r in regs(i)),'Register outside method frame: '+cls)
            if i.get_name().startswith(('if-','goto')):target(body,n)
        return body

    bridge=valid_code(BRIDGE,'media',2)
    exact(bridge[0],'instance-of',[0,1],ROW)
    exact(bridge[2],'check-cast',[1],ROW)
    exact(bridge[3],'invoke-virtual',[1],ROW+'->A08()'+MEDIA)
    check(bridge[target(bridge,1)].get_name()=='const/4','Unknown row does not use null native result')

    eager=valid_code(EAGER,'invokeSuspend',37)
    locations=at(eager,FILTER);check(len(locations)==3,'All eager decoded-list returns must be guarded')
    return_registers=[]
    for n in locations:
        source=regs(eager[n-5])[1];return_registers.append(source)
        exact(eager[n-5],'move-object/from16',[1,source])
        exact(eager[n-4],'check-cast',[1],LIST)
        exact(eager[n-3],'move-object/from16',[0,35])
        exact(eager[n-2],'iget-object',[0,0],EAGER+'->A03'+CACHE)
        exact(eager[n-1],'iget-object',[0,0],CACHE+'->A01'+SESSION)
        exact(eager[n],'invoke-static',[0,1],FILTER)
        exact(eager[n+1],'move-result-object',[source])
        exact(eager[n+2],'return-object',[source])
    check(return_registers==[36,14,14],'Eager resumed/normal/fallback return mapping changed')
    check(sum(i.get_name()=='return-object' for i in eager)==3,'Unexpected unguarded eager return')

    cold=valid_code(COLD,'invokeSuspend',15)
    locations=at(cold,FILTER);check(len(locations)==2,'Both cold join input lists must be guarded')
    n=locations[0]
    exact(cold[n-2],'iget-object',[0,13],COLD+'->A05'+SOURCE)
    exact(cold[n-1],'iget-object',[0,0],SOURCE+'->A01'+SESSION)
    exact(cold[n],'invoke-static',[0,3],FILTER)
    exact(cold[n+1],'move-result-object',[3])
    exact(cold[n+2],'invoke-static',[0,14],FILTER)
    exact(cold[n+3],'move-result-object',[14])
    exact(cold[n+4],'invoke-static',[3,14,1,2],'LX/00uG;->A00('+LIST*2+'J)LX/00uE;')
    check(locations==[n,n+2],'Cold joins are no longer contiguous')
    returns=[regs(i) for i in cold if i.get_name()=='return-object']
    check(returns==[[0],[3],[3]],'Cold suspension return contract changed')

    optimized=valid_code(OPTIMIZED,'A01',22)
    locations=at(optimized,HIDE);check(len(locations)==1,'Optimized candidate guard missing or duplicated')
    n=locations[0]
    exact(optimized[n-1],'check-cast',[4],ROW)
    exact(optimized[n],'invoke-static',[8,4],HIDE)
    exact(optimized[n+1],'move-result',[0]);exact(optimized[n+2],'if-nez',[0])
    exact(optimized[target(optimized,n+2)],'invoke-interface/range',[16],'Ljava/util/Iterator;->hasNext()Z')
    exact(optimized[n+3],'invoke-virtual',[13],'Ljava/util/AbstractCollection;->size()I')
    check(any(i.get_name()=='iget-object' and regs(i)==[8,11] and refs(i)==[OPTIMIZED+'->A00'+SESSION]
              for i in optimized[:n]),'Optimized guard uses wrong account')

    lazy=valid_code(LAZY,'A00',18)
    locations=at(lazy,HIDE);check(len(locations)==1,'Lazy candidate guard missing or duplicated')
    n=locations[0]
    exact(lazy[n-2],'check-cast',[9],ROW)
    exact(lazy[n-1],'iget-object',[0,15],LAZY+'->A00'+SESSION)
    exact(lazy[n],'invoke-static',[0,9],HIDE)
    exact(lazy[n+1],'move-result',[0]);exact(lazy[n+2],'if-nez',[0])
    exact(lazy[n+3],'if-eqz',[9])
    reject=target(lazy,n+2)
    check(reject==target(lazy,n+3),'Hidden lazy row does not use native null/rejection path')
    exact(lazy[reject],'invoke-interface',[1],'LX/0ogd;->getId()'+STRING)
    exact(lazy[reject+1],'move-result-object',[0])
    exact(lazy[reject+2],'invoke-interface',[7,0],'Ljava/util/Set;->add('+OBJECT+')Z')
    check(lazy[reject+3].get_name().startswith('goto'),'Lazy rejection does not continue')
    exact(lazy[target(lazy,reject+3)],'invoke-interface',[3],'Ljava/util/Iterator;->hasNext()Z')
    continuation=code('LX/0lt0;','invokeSuspend')
    check(has(continuation,'LX/0lt0;->A0A'+LAZY) and
          has(continuation,LAZY+'->A00(LX/0ZVR;'+LAZY+LIST+'LX/0Yza;)'+OBJECT),
          'Resumed lazy pool does not preserve original owner')

    # The nominal getLazy List is deferred OneCacheItem metadata, not a decoded
    # feed list. Explicitly reject this ineffective substitute for the guards.
    check(not has(code(CACHE,'A05'),FILTER),'Unexpected nominal/deferred getLazy list filter')
    hidden=code(ACCESS,'hide')
    for ref in (BRIDGE+'->media('+OBJECT+')'+OBJECT,FOLLOWING+'->owner('+OBJECT+')'+STRING,
                INFO+'->authorId('+OBJECT+')'+STRING,INFO+'->mediaId('+OBJECT+')'+STRING,
                PREFIX+'ScopedContentMutes;->hidesFeed('+STRING*2+')Z',
                PREFIX+'FeedPostState;->hidesCached('+STRING*2+')Z',
                PREFIX+'FeedDeliveryLedger;->remember('+STRING*3+')V'):
        # owner() is a private helper, so inspect its own body for the native call.
        check(has(hidden,ref) or has(code(ACCESS,'owner'),ref),'Missing production cache policy '+ref)
    check(not any('FeedPostState;->mark(' in r for i in hidden for r in refs(i)),
          'Cache read must not mark posts viewed')

    owner=code(FOLLOWING,'owner')
    ready={
        'session_owner':has(owner,SESSION+'->hasEnded()Z') and has(owner,SESSION+'->getUserId()'+STRING),
        'media_id':has(code(INFO,'mediaId'),MEDIA+'->getId()'+STRING),
        'author_id':has(code(INFO,'authorId'),MEDIA+'->A3T()Lcom/instagram/user/model/User;'),
        'reel_kind':len(code(BLOCK,'isReelMedia'))>2,
    }
    if not isolated_diagnostic:check(all(ready.values()),'Required native dependency bridges missing: '+repr(ready))
    with apk.open('rb') as stream:digest=hashlib.file_digest(stream,'sha256').hexdigest()
    return {
        'apk_sha256':digest,'isolated_diagnostic':isolated_diagnostic,
        'eager_decoded_list_returns':3,'cold_join_lists':2,
        'optimized_candidate_guard':'skip to original iterator before the one-item selection limit',
        'lazy_candidate_guard':'native rejected-ID set then original iterator continuation',
        'owning_sessions':'final cache/datasource/pool fields, including coroutine resume',
        'native_row_bridge':'LX/07qg.A08 only; non-media rows retain native behavior',
        'branch_targets_and_register_frames_validated':4,
        'deferred_getLazy_filter_absent':True,'cache_reads_mark_viewed':False,
        'dependency_bridges_ready':ready,
        'scope':'Static emitted DEX only; no signature, ART, device, immediate mounted-view refresh or live-service assertion.',
    }


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--isolated-diagnostic',action='store_true')
    parser.add_argument('--output',type=Path)
    args=parser.parse_args();result=json.dumps(verify(args.apk,args.isolated_diagnostic),indent=2)+'\n'
    if args.output:args.output.write_text(result)
    print(result,end='')

if __name__=='__main__':main()
