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
