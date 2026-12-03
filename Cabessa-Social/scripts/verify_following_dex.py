#!/usr/bin/env python3
"""Verify the emitted own-following request and nullable page contract in an APK.

Requires androguard 4.1.3. The input must already contain the new patch. This is
static DEX evidence, not an APK signature, Android runtime or live-service test.
No network requests, installation, account changes or signing are performed.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import struct
import zipfile

PREFIX='Lcom/feurstagram/extension/'
BRIDGE=PREFIX+'FollowingNative;'
PAGE=PREFIX+'FollowingPageNative;'
CALLBACK=PREFIX+'FollowingCallback;'
LOADER=PREFIX+'FollowingAccountLoader;'
RESPONSE='LX/0HNp;'
MODEL='LX/0HNo;'
API='LX/0Xbk;'
SESSION='Lcom/instagram/common/session/UserSession;'
OBJECT='Ljava/lang/Object;'
STRING='Ljava/lang/String;'
BOOLEAN='Ljava/lang/Boolean;'
LIST='Ljava/util/List;'


def class_names(data: bytes) -> set[str]:
    """Index definitions before asking Androguard to decode selected DEX files."""
    count,offset=struct.unpack_from('<II',data,56)
    strings=[]
    for position in range(count):
        start=struct.unpack_from('<I',data,offset+position*4)[0]
        while data[start]&128:start+=1
        start+=1
        strings.append(data[start:data.index(b'\0',start)].decode('utf-8','replace'))
    count,offset=struct.unpack_from('<II',data,64)
    types=[strings[struct.unpack_from('<I',data,offset+i*4)[0]] for i in range(count)]
    count,offset=struct.unpack_from('<II',data,96)
    return {types[struct.unpack_from('<I',data,offset+i*32)[0]] for i in range(count)}


def verify(apk: Path) -> dict:
    from loguru import logger
    logger.remove()
    from androguard.core.dex import DEX
    wanted={BRIDGE,PAGE,CALLBACK,LOADER,RESPONSE,MODEL,API,'LX/0HNn;','LX/0GiT;',
            'LX/06z8;','LX/03pB;','LX/05hR;','LX/078z;','LX/0INI;',
            PREFIX+'RelationshipStatusNative;',PREFIX+'RelationshipStatusCallback;',
            PREFIX+'RelationshipStatusEvidence;',PREFIX+'RelationshipStatusCheck;',
            PREFIX+'RelationshipUnfollowNative;',PREFIX+'RelationshipUnfollowCallback;',
            PREFIX+'RelationshipUnfollow;', 'LX/0GlK;','LX/0GN1;','LX/0GMJ;','LX/0BSC;',
            PREFIX+'FollowerManagement$Screen;', 'LX/0Ghy;','LX/0GiJ;','LX/0GjS;','LX/02cz;','LX/02df;',
            'Lcom/instagram/urlhandlers/viewprofile/ViewProfileUrlHandlerActivity;',
            'Lcom/instagram/profile/notificationsettings/SubscriptionManagementRepository;'}
    found={}
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.namelist():
            if not entry.endswith('.dex'):continue
            data=archive.read(entry)
            selected=wanted.intersection(class_names(data))
            if not selected:continue
            dex=DEX(data)
            for cls in dex.get_classes():
                name=cls.get_name()
                if name not in selected:continue
                if name in found:raise ValueError('Duplicate class '+name)
                found[name]=cls
    def check(condition: bool,message: str) -> None:
        if not condition:raise ValueError(message)
    check(set(found)==wanted,'Missing following classes: '+repr(wanted-set(found)))
    def method(cls: str,name: str,descriptor: str|None=None):
        matches=[m for m in found[cls].get_methods() if m.get_name()==name and
                 (descriptor is None or m.get_descriptor().replace(' ','')==descriptor)]
        check(len(matches)==1,'Ambiguous/missing native signature '+cls+'->'+name)
        return matches[0]
    def code(cls: str,name: str,descriptor: str|None=None):return list(method(cls,name,descriptor).get_instructions())
    def refs(instruction):return [v[2].replace(' ','') for v in instruction.get_operands() if len(v)>2 and isinstance(v[2],str)]
    def registers(instruction):return [v[1] for v in instruction.get_operands() if v[0]==0]
    def literal(instruction):return [v[1] for v in instruction.get_operands() if v[0]==1]
    def has_call(instructions,reference):return any(reference in refs(i) for i in instructions if i.get_name().startswith('invoke-'))
    def reference_index(instructions,reference):
        matches=[n for n,i in enumerate(instructions) if reference in refs(i)]
        check(len(matches)==1,'Missing or duplicate anchor '+reference)
        return matches[0]

    signatures={
        'session':'(Landroid/app/Activity;)'+OBJECT,
        'owner':'('+OBJECT+')'+STRING,
        'fetch':'('+OBJECT+STRING+STRING+CALLBACK+')'+OBJECT,
        'cancel':'('+OBJECT+')V',
        'users':'('+OBJECT+')'+LIST,
        'cursor':'('+OBJECT+')'+STRING,
        'id':'('+OBJECT+')'+STRING,
        'username':'('+OBJECT+')'+STRING,
    }
    for name,signature in signatures.items():method(BRIDGE,name,signature)
    fetch=code(BRIDGE,'fetch',signatures['fetch'])
    check(method(BRIDGE,'fetch').get_code().get_registers_size()==9,'Fetch register layout changed')
    request_ref=API+'->A00('+SESSION+STRING*4+')LX/02DN;'
    call_at=reference_index(fetch,request_ref)
    call=fetch[call_at]
    check(call.get_name()=='invoke-static/range' and registers(call)==list(range(5)),
          'Following factory argument range changed')
    prefix=fetch[call_at-4:call_at]
    check([i.get_name() for i in prefix]==['move-object','move-object','const/4','move-object'] and
          registers(prefix[0])==[0,5] and registers(prefix[1])==[1,6] and
          registers(prefix[2])==[2] and literal(prefix[2])==[0] and registers(prefix[3])==[4,7],
          'Expected factory(session,path,null query,module,cursor) arguments were not emitted')
    guard=PAGE+'->requestAllowed('+STRING*3+')Z'
    module_ref=PAGE+'->requestModule('+STRING*2+')'+STRING
    owner_at=reference_index(fetch,BRIDGE+'->owner('+OBJECT+')'+STRING)
    guard_at=reference_index(fetch,guard)
    module_at=reference_index(fetch,module_ref)
    check(owner_at==1 and guard_at==3 and module_at==6 and call_at==14 and
          registers(fetch[owner_at])==[5] and fetch[2].get_name()=='move-result-object' and registers(fetch[2])==[4] and
          registers(fetch[guard_at])==[4,6,7] and fetch[4].get_name()=='move-result' and registers(fetch[4])==[0] and
          fetch[5].get_name()=='if-eqz' and registers(fetch[5])==[0] and
          registers(fetch[module_at])==[4,6] and fetch[7].get_name()=='move-result-object' and registers(fetch[7])==[3] and
          fetch[8].get_name()=='if-eqz' and registers(fetch[8])==[3] and
          fetch[9].get_name()=='check-cast' and registers(fetch[9])==[5] and SESSION in refs(fetch[9]),
          'Own-account route, module and cursor gates are missing before request creation')
    check(fetch[0].get_name()=='if-eqz' and registers(fetch[0])==[8], 'Null callback is not guarded')
    # DEX branches use offsets in 16-bit code units. All three denial paths must
    # land on the same final null return, never on the scheduler or factory.
    offsets=[0]
    for instruction in fetch:offsets.append(offsets[-1]+instruction.get_length())
    for branch in (0,5,8):
        check(offsets[branch]+2*fetch[branch].get_ref_off()==offsets[-3],
              'Denied request does not branch to null return')
    check(fetch[-2].get_name()=='const/4' and registers(fetch[-2])==[0] and literal(fetch[-2])==[0] and
          fetch[-1].get_name()=='return-object' and registers(fetch[-1])==[0], 'Denied return is not null')
    module=code(PAGE,'requestModule','('+STRING*2+')'+STRING)
    reference_index(module,'subscription_notification_management_page')
    reference_index(module,'reel_viewer_settings_page')
    gate=code(PAGE,'requestAllowed','('+STRING*3+')Z')
    check(has_call(gate,module_ref) and has_call(gate,PAGE+'->validCursor('+STRING+')Z'),
          'Route/module or cursor policy missing from Java gate')
    check(has_call(fetch[call_at:],'LX/03pB;->A0B(LX/06z8;)V') and
          has_call(fetch[call_at:],'LX/02yg;->A04(LX/0lmd;I)V'), 'Real native callback/scheduler is missing')
    check(has_call(code(BRIDGE,'cancel'),'LX/03pB;->cancel()V'),'Native cancel bridge missing')
    check(has_call(code(BRIDGE,'owner'),SESSION+'->hasEnded()Z') and
          has_call(code(BRIDGE,'owner'),SESSION+'->getUserId()'+STRING),'Ended-session owner guard missing')

    serialized=code(API,'A05')
    check(method(API,'A05').get_code().get_registers_size()==15,'Native serializer register layout changed')
    for wire,register in [('query',5),('max_id',7)]:
        at=reference_index(serialized,wire)
        check(serialized[at+1].get_name()=='invoke-virtual' and registers(serialized[at+1])==[3,0,register] and
              refs(serialized[at+1])==['LX/06t9;->A0K('+STRING*2+')V'], 'Native wire argument changed: '+wire)
    route=code('Lcom/instagram/profile/notificationsettings/SubscriptionManagementRepository;','B6y')
    reference_index(route,'friendships/%s/following/');reference_index(route,'subscription_notification_management_page')
    check(has_call(route,request_ref),'Native same-owner request route changed')
    followers_route=code('LX/0INI;','B6y','('+STRING*2+')LX/02DN;')
    reference_index(followers_route,'friendships/%s/followers/')
    reference_index(followers_route,'reel_viewer_settings_page')
    follower_factory=API+'->A04('+SESSION+STRING*3+')LX/03pB;'
    check(has_call(followers_route,follower_factory),'Native follower factory changed')
    native_serializer=API+'->A05'+method(API,'A05').get_descriptor().replace(' ','')
    check(has_call(code(API,'A04','('+SESSION+STRING*3+')LX/03pB;'),native_serializer),
          'Follower factory no longer delegates to verified native serializer')

    check(found[CALLBACK].get_superclassname()=='LX/06z8;','Callback native superclass missing')
    check(found['LX/06z8;'].get_superclassname()==OBJECT and not any(m.get_name()=='<init>' for m in found['LX/06z8;'].get_methods()),
          'Native Redex callback construction contract changed')
    check(has_call(code(CALLBACK,'A0C','('+OBJECT+')V'),CALLBACK+'->success('+OBJECT+')V'), 'Native success override missing')
    check(has_call(code(CALLBACK,'A0B','(LX/05OB;)V'),CALLBACK+'->failure('+OBJECT+')V'), 'Native failure override missing')
    finish=code('LX/03pB;','Flp')
    for wire in ('onFinish','onFail','onSuccess'):reference_index(finish,wire)
    check(has_call(finish,'LX/06z8;->A0C('+OBJECT+')V') and has_call(finish,'LX/06z8;->A0B(LX/05OB;)V'),
          'Native callback dispatch changed')
    check(any(f.get_descriptor()=='Ljava/lang/ref/WeakReference;' for f in found[CALLBACK].get_fields()),
          'Native callback still retains screen loader strongly')

    check(has_call(code(PAGE,'acknowledged','('+OBJECT+')Z'),RESPONSE+'->EkW()Z'),'Native page status bridge missing')
    check(has_call(code(RESPONSE,'EkW'),'LX/0dfI;->EkW()Z'),'Native response status delegation changed')
    reference_index(code('LX/05hR;','EkW'),'ok')
    page_getters=[('rawUsers','EA2',LIST),('hasMore','CTs',BOOLEAN)]
    for bridge,getter,result in page_getters:
        body=code(PAGE,bridge,'('+OBJECT+')'+result)
        check(has_call(body,RESPONSE+'->Hz7()'+OBJECT) and has_call(body,MODEL+'->'+getter+'()'+result),
              'Raw nullable model bridge missing: '+bridge)
        check(not has_call(body,RESPONSE+'->EQT()Z') and not has_call(body,RESPONSE+'->getItems()'+LIST),
              'Page presence was replaced by a native default: '+bridge)
    valid=code(PAGE,'valid','('+OBJECT+')Z')
    for ref in (PAGE+'->acknowledged('+OBJECT+')Z',PAGE+'->rawUsers('+OBJECT+')'+LIST,
                PAGE+'->hasMore('+OBJECT+')'+BOOLEAN,PAGE+'->paginationValid('+BOOLEAN+STRING+')Z'):
        check(has_call(valid,ref),'Production page validator missing '+ref)
    loader_methods=[list(m.get_instructions()) for m in found[LOADER].get_methods()]
    check(sum(has_call(body,PAGE+'->valid('+OBJECT+')Z') for body in loader_methods)==1,
          'Loader does not gate page conversion with production validation')

    parser=code('LX/0HNn;','unsafeParseFromJson','(LX/06o3;)'+OBJECT)
    check(method('LX/0HNn;','unsafeParseFromJson').get_code().get_registers_size()==62,'Native parser register layout changed')
    for wire,register in [('has_more',24),('next_max_id',49)]:
        at=reference_index(parser,wire)
        results=[registers(i) for i in parser[at+1:at+11] if i.get_name()=='move-result-object']
        check(results==[[register]],'Native nullable parser result changed: '+wire)
    users_at=reference_index(parser,'users')
    check(any(i.get_name()=='new-instance' and registers(i)==[8] for i in parser[users_at+1:users_at+11]),
          'Native users parser result changed')
    # Missing wire values retain the parser's initial null, not false/empty defaults.
    for register in (24,49,8):
        check(any(i.get_name().startswith('move-object') and registers(i)==[register,11]
                  for i in parser[:users_at]),'Nullable parser initialization missing')
    ctor=method(MODEL,'<init>');ctor_ref=MODEL+'-><init>'+ctor.get_descriptor().replace(' ','')
    at=reference_index(parser,ctor_ref)
    check(parser[at].get_name()=='invoke-direct/range' and registers(parser[at])==list(range(13,60)) and
          ctor.get_code().get_registers_size()==49, 'Parser/model constructor mapping changed')
    check(any(i.get_name().startswith('move-object') and registers(i)==[59,8] for i in parser[at-16:at]),
          'Users list constructor argument changed')
    ctor_code=list(ctor.get_instructions())
    native_fields=[('CTs','A0C',BOOLEAN,13),('D1c','A0b',STRING,38),('EA2','A0l',LIST,48)]
    for getter,field,result,register in native_fields:
        getter_code=code(MODEL,getter,'()'+result)
        field_ref=MODEL+'->'+field+result
        check(len(getter_code)==2 and getter_code[0].get_name()=='iget-object' and refs(getter_code[0])==[field_ref] and
              getter_code[1].get_name()=='return-object','Nullable native getter changed: '+getter)
        index=reference_index(ctor_code,field_ref)
        assigned=registers(ctor_code[index])
        check(ctor_code[index].get_name()=='iput-object' and assigned==[register,2] or
              (ctor_code[index].get_name()=='iput-object' and assigned==[0,2] and
               ctor_code[index-1].get_name()=='move-object/from16' and registers(ctor_code[index-1])==[0,register]),
              'Nullable native constructor field changed: '+field)
    wrapper_parser=code('LX/0GiT;','unsafeParseFromJson','(LX/06o3;)'+OBJECT)
    reference_index(wrapper_parser,'LX/0HNn;->A00LX/0HNn;')
    check(has_call(wrapper_parser,'LX/078z;->parseFromJsonParser(LX/06o3;)'+OBJECT) and
          has_call(wrapper_parser,RESPONSE+'-><init>(LX/0Npx;)V'),'Native parser/wrapper linkage changed')
    model_parser=code('LX/0HNn;','parseFromJsonParser','(LX/06o3;)'+OBJECT)
    base_parser=code('LX/078z;','parseFromJsonParser','(LX/06o3;)'+OBJECT)
    check(found['LX/0HNn;'].get_superclassname()=='LX/078z;' and
          has_call(model_parser,'LX/078z;->parseFromJsonParser(LX/06o3;)'+OBJECT) and
          has_call(base_parser,'LX/078z;->unsafeParseFromJson(LX/06o3;)'+OBJECT),
          'Native parser virtual dispatch to nullable model parser changed')

    # Separate, read-only, per-target friendship status request.
    status=PREFIX+'RelationshipStatusNative;'
    status_cb=PREFIX+'RelationshipStatusCallback;'
    status_evidence=PREFIX+'RelationshipStatusEvidence;'
    status_model='LX/0GjS;'
    status_parser='LX/0GiJ;'
    json_parser='LX/06o3;'
    json_token='LX/02cz;'
    status_factory='LX/0Ghy;->A03('+SESSION+STRING+'Z)LX/03pB;'
    native_status=code('LX/0Ghy;','A03','('+SESSION+STRING+'Z)LX/03pB;')
    reference_index(native_status,'friendships/show/%s/')
    reference_index(native_status,'is_external_deeplink_profile_view')
    reference_index(native_status,status_parser+'->A00'+status_parser)
    check(has_call(native_status,'LX/06t8;->A0P()LX/03pB;'),
          'Relationship native request factory changed')
    status_req=code(status,'request','('+OBJECT+STRING*2+status_cb+')'+OBJECT)
    check(method(status,'request').get_code().get_registers_size()==6,'Status request register layout changed')
    status_at=reference_index(status_req,status_factory)
    owner_at=reference_index(status_req,BRIDGE+'->owner('+OBJECT+')'+STRING)
    allowed_at=reference_index(status_req,status+'->allowed('+STRING*3+')Z')
    check(owner_at==1 and allowed_at==3 and status_at==8 and
          registers(status_req[owner_at])==[2] and status_req[2].get_name()=='move-result-object' and registers(status_req[2])==[0] and
          registers(status_req[allowed_at])==[0,3,4] and status_req[4].get_name()=='move-result' and registers(status_req[4])==[0] and
          status_req[7].get_name()=='const/4' and registers(status_req[7])==[0] and literal(status_req[7])==[0] and
          registers(status_req[status_at])==[2,4,0] and
          has_call(status_req[status_at:],'LX/03pB;->A0B(LX/06z8;)V') and
          has_call(status_req[status_at:],'LX/02yg;->A04(LX/0lmd;I)V'),
          'Relationship request lost explicit owner, target, or native callback gate')
    status_offsets=[0]
    for instruction in status_req:status_offsets.append(status_offsets[-1]+instruction.get_length())
    for branch,reg in ((0,5),(5,0),(10,0)):
        check(status_req[branch].get_name()=='if-eqz' and registers(status_req[branch])==[reg] and
              status_offsets[branch]+2*status_req[branch].get_ref_off()==status_offsets[-3],
              'Denied relationship request did not branch to null return')
    check(status_req[-2].get_name()=='const/4' and literal(status_req[-2])==[0] and
          status_req[-1].get_name()=='return-object' and registers(status_req[-1])==[0],
          'Denied relationship request did not return null')
    check(found[status_cb].get_superclassname()=='LX/06z8;' and
          has_call(code(status_cb,'A0C','('+OBJECT+')V'),status_cb+'->success('+OBJECT+')V') and
          has_call(code(status_cb,'A0B','(LX/05OB;)V'),status_cb+'->failure('+OBJECT+')V'),
          'Relationship native callback overrides missing')
    check(found[status_model].get_superclassname()=='LX/05hR;' and
          has_call(code(status,'acknowledged','('+OBJECT+')Z'),'LX/05hR;->EkW()Z'),
          'Relationship response status is not checked')
    check(has_call(code(status,'token','('+OBJECT+')'+OBJECT),json_parser+'->A1a()'+json_token),
          'Actual JSON token bridge is absent')
    field_parser=code(status_parser,'A00','('+json_parser+status_model+STRING+')V')
    hook=status+'->observeParsed('+OBJECT+STRING+OBJECT+')V'
    check(reference_index(field_parser,hook)==0 and registers(field_parser[0])==[2,3,1],
          'Relationship field evidence is not recorded before parsing')
    observer=code(status,'observeParsed','('+OBJECT+STRING+OBJECT+')V')
    check(has_call(observer,status_evidence+'->interested('+STRING+')Z') and
          has_call(observer,status+'->token('+OBJECT+')'+OBJECT) and
          has_call(observer,status_evidence+'->observe('+OBJECT+STRING+OBJECT+')V'),
          'Parser observer does not record actual token evidence')
    controller=PREFIX+'RelationshipStatusCheck;'
    status_methods=[list(m.get_instructions()) for m in found[controller].get_methods()]
    result_type=PREFIX+'RelationshipStatusEvidence$Result;'
    check(any(has_call(body,status+'->acknowledged('+OBJECT+')Z') and
              has_call(body,status_evidence+'->take(J'+OBJECT+')'+result_type)
              for body in status_methods),'Status callback does not require acknowledged explicit evidence')
    reference_index(field_parser,'followed_by');reference_index(field_parser,'following')
    reference_index(field_parser,status_model+'->A02'+BOOLEAN)
    reference_index(field_parser,status_model+'->A0HZ')
    for token in ('VALUE_TRUE','VALUE_FALSE','VALUE_NULL'):reference_index(code(json_token,'<clinit>'),token)
    check(has_call(code('LX/02df;','A08','('+json_parser+')'+STRING),json_parser+'->A1K()'+json_token),
          'Native JSON field reader no longer advances to the value token')
    parser_code=code(status_parser,'unsafeParseFromJson','('+json_parser+')'+OBJECT)
    check(has_call(parser_code,'LX/02df;->A08('+json_parser+')'+STRING) and
          has_call(parser_code,status_parser+'->A00('+json_parser+status_model+STRING+')V'),
          'Native friendship parser linkage changed')

    # Native profile routing uses stable numeric IDs, with no external app fallback.
    profile_handler='Lcom/instagram/urlhandlers/viewprofile/ViewProfileUrlHandlerActivity;'
    profile_route=code(profile_handler,'A2k','(Landroid/os/Bundle;Landroid/os/Bundle;'+SESSION+')V')
    for anchor in ('id','id_type','igid'):reference_index(profile_route,anchor)
    check(has_call(profile_route,'LX/0BH3;->A03('+SESSION+STRING*3+')LX/0BH3;'),
          'Native profile route no longer builds the verified profile fragment')
    profile_open=code(PREFIX+'FollowerManagement$Screen;','openProfile')
    for anchor in ('instagram://user','id','id_type','igid'):reference_index(profile_open,anchor)
    check(has_call(profile_open,'Landroid/content/Intent;->setPackage('+STRING+')Landroid/content/Intent;') and
          not any('username' in refs(i) for i in profile_open),
          'Profile route is not restricted to this package and stable ID')

    # An independently checked, fixed single-target unfollow bridge.
    unfollow=PREFIX+'RelationshipUnfollowNative;'
    unfollow_cb=PREFIX+'RelationshipUnfollowCallback;'
    unfollow_controller=PREFIX+'RelationshipUnfollow;'
    activity='Landroid/app/Activity;'
    context='Landroid/content/Context;'
    action_enum='LX/0GlK;'
    action_args=(context+SESSION+'LX/0024;Lcom/instagram/search/common/analytics/SearchContext;LX/0GMA;'+
                 BOOLEAN*5+'Ljava/lang/Integer;Ljava/lang/Long;'+STRING*17+'Lorg/json/JSONObject;')
    action_factory='LX/0Ghy;->A01('+action_args+')LX/03pB;'
    write=code(unfollow,'request','('+activity+OBJECT+STRING*2+unfollow_cb+')'+OBJECT)
    call_at=reference_index(write,action_factory)
    check(method(unfollow,'request').get_code().get_registers_size()==35 and
          write[call_at].get_name()=='invoke-static/range' and registers(write[call_at])==list(range(30)),
          'Unfollow native factory register range changed')
    guard_at=reference_index(write,unfollow+'->allowed('+activity+OBJECT+STRING*2+')Z')
    enum_at=reference_index(write,action_enum+'->A09'+action_enum)
    action_at=reference_index(write,action_enum+'->A00'+STRING)
    destroy_at=reference_index(write,'destroy')
    module_at=reference_index(write,'cabessa_follower_management')
    check(guard_at==2 and registers(write[guard_at])==[30,31,32,33] and
          write[3].get_name()=='move-result' and registers(write[3])==[0] and
          write[4].get_name()=='if-eqz' and registers(write[4])==[0] and
          enum_at<action_at<destroy_at<module_at<call_at and
          registers(write[enum_at])==[13] and registers(write[action_at])==[13,13] and
          registers(write[destroy_at])==[15] and registers(write[module_at])==[14] and
          has_call(write[destroy_at:module_at],'Ljava/lang/String;->equals('+OBJECT+')Z'),
          'Unfollow target guard or fixed native action lost')
    def last_assignment(register):
        candidates=[i for i in write[:call_at] if registers(i) and registers(i)[0]==register and
                    i.get_name().startswith(('move-object','const/4','const-string','sget-object','iget-object'))]
        check(bool(candidates),'Missing native action argument register '+str(register))
        return candidates[-1]
    for dest,source in [(0,30),(1,31),(12,33)]+[(i,2) for i in list(range(3,12))+list(range(15,30))]:
        instruction=last_assignment(dest)
        check(instruction.get_name().startswith('move-object') and registers(instruction)==[dest,source],
              'Native action argument mapping changed: '+str(dest))
    zero=last_assignment(2)
    check(zero.get_name()=='const/4' and literal(zero)==[0],'Optional attribution is not null')
    offsets=[0]
    for instruction in write:offsets.append(offsets[-1]+instruction.get_length())
    denial=[n for n,i in enumerate(write) if i.get_name()=='if-eqz']
    check(len(denial)==4 and all(offsets[n]+2*write[n].get_ref_off()==offsets[-3] for n in denial),
          'Unfollow denial paths do not return null')
    check(write[-2].get_name()=='const/4' and literal(write[-2])==[0] and
          write[-1].get_name()=='return-object' and registers(write[-1])==[0],
          'Unfollow denied return is not null')
    check(has_call(write[call_at:],'LX/03pB;->A0B(LX/06z8;)V') and
          has_call(write[call_at:],'LX/02yg;->A04(LX/0lmd;I)V'),
          'Unfollow native callback or scheduler missing')
    action=code('LX/0Ghy;','A01','('+action_args+')LX/03pB;')
    check(method('LX/0Ghy;','A01','('+action_args+')LX/03pB;').get_code().get_registers_size()==41,
          'Native action factory layout changed')
    for wire,register in [('user_id',1),('container_module',8)]:
        at=reference_index(action,wire)
        check(registers(action[at+1])==[4,0,register] and
              refs(action[at+1])==['LX/06t9;->AQH('+STRING*2+')V'],
              'Native action wire mapping changed: '+wire)
    for dest,source in [(1,23),(9,24),(8,25)]:
        check(any(i.get_name()=='move-object/from16' and registers(i)==[dest,source] for i in action),
              'Native action argument changed')
    reference_index(code('LX/0BSC;','A00','(I)'+STRING),'friendships/%s/%s/')
    init=code(action_enum,'<clinit>','()V')
    enum_destroy=reference_index(init,'destroy')
    check(any(action_enum+'->A09'+action_enum in refs(i) for i in init[enum_destroy+1:enum_destroy+6]),
          'Native enum no longer denotes unfollow')
    check(found[unfollow_cb].get_superclassname()=='LX/06z8;' and
          has_call(code(unfollow_cb,'A0C','('+OBJECT+')V'),unfollow_cb+'->success('+OBJECT+')V') and
          has_call(code(unfollow_cb,'A0B','(LX/05OB;)V'),unfollow_cb+'->failure('+OBJECT+')V'),
          'Unfollow native callback overrides missing')
    ack=code(unfollow,'acknowledged','('+OBJECT+')Z')
    check(found['LX/0GN1;'].get_superclassname()=='LX/05hR;' and
          reference_index(ack,'LX/0GN1;->A00LX/0S0y;')>=0 and
          has_call(ack,'LX/05hR;->EkW()Z'),'Unfollow server status/friction gate missing')
    check(has_call(code(unfollow_controller,'beforeWrite'),unfollow+'->request('+activity+OBJECT+STRING*2+unfollow_cb+')'+OBJECT),
          'Unfollow controller does not use the fixed native bridge')

    with apk.open('rb') as stream:digest=hashlib.file_digest(stream,'sha256').hexdigest()
    return {
        'apk_sha256':digest,
        'request_bridges':list(signatures), 'request_bridge_count':8,
        'new_nullable_page_bridges':['acknowledged','rawUsers','hasMore'], 'new_page_bridge_count':3,
        'native_callback_overrides':['A0C(Object)','A0B(LX/05OB;)'],
        'factory_signature':request_ref,
        'factory_argument_order':['session','own directory path','null query','verified route-specific native module','continuation cursor'],
        'native_modules':{'following':'subscription_notification_management_page','followers':'reel_viewer_settings_page'},
        'wire_arguments':{'query':'A05 p2 (v5)','max_id':'A05 p4 (v7)'},
        'nullable_model_fields':{'users':'EA2/A0l','has_more':'CTs/A0C','next_max_id':'D1c/A0b'},
        'response_status_gated':True,'loader_validation_before_conversion':True,'callback_weak_reference':True,
        'exact_native_class_count':len(wanted),
        'individual_relationship_native_factory':status_factory,
        'individual_relationship_explicit_boolean_parser_hook':True,
        'profile_route_uses_stable_numeric_id':True,
        'single_target_unfollow_native_factory':action_factory,
        'unfollow_requires_fresh_read_and_readback_in_controller':True,
        'scope':'Static emitted-DEX verification only. No signature, ART, device or live Instagram behavior assertion.',
    }


def main() -> None:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--output',type=Path,help='Optional JSON report')
    args=parser.parse_args()
    result=json.dumps(verify(args.apk),indent=2)+'\n'
    if args.output:args.output.write_text(result)
    print(result,end='')

if __name__=='__main__':main()
