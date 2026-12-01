#!/usr/bin/env python3
"""Reject missing or unpatched player/social/comment bridges in the final APK.

Androguard 4.1.3; static emitted-DEX evidence only. This checks exact extension
signatures, reviewed native references, native member resolution, callback
delegation and reply-parser presence hooks. It does not execute ART, dispatch
requests, establish server acknowledgement or prove every control-flow path.
"""
from __future__ import annotations
import argparse
import json
from pathlib import Path

from release_checks import sha256
from dex_control_flow import check_branch_targets, require_branch_target
from verify_reel_navigation_dex import collect, method, refs, registers, check

PREFIX = 'Lcom/feurstagram/extension/'
OBJECT = 'Ljava/lang/Object;'
STRING = 'Ljava/lang/String;'
LIST = 'Ljava/util/List;'
BOOLEAN = 'Ljava/lang/Boolean;'
INTEGER = 'Ljava/lang/Integer;'
MEDIA = 'Lcom/instagram/feed/media/Media;'
SESSION = 'Lcom/instagram/common/session/UserSession;'
COMMENT = 'LX/05so;'
REPLIES = 'LX/0L5X;'
STATUS = 'LX/05hR;->EkW()Z'
BUILD = 'LX/06t8;->A0P()LX/03pB;'
SOCIAL = PREFIX + 'ReelSocialNative;'
COMMENTS = PREFIX + 'ReelCommentNative;'
LOADER = PREFIX + 'SharedReelLoader;'
NATIVE_CALLBACK = 'LX/06z8;'
ATTACH_CALLBACK = 'LX/03pB;->A0B('+NATIVE_CALLBACK+')V'
SCHEDULE_REQUEST = 'LX/02yg;->A04(LX/0lmd;I)V'
HOST = 'Lcom/instagram/urlhandlers/sharesheet/ShareSheetUrlHandlerActivity;'
STORY = 'LX/0Fvp;'
ROUTES = PREFIX+'ReelNativeRoutes;'
PRESENCE = {'cabessaHeadFlagPresent': ('A05', 'Z'),
            'cabessaTailFlagPresent': ('A06', 'Z'),
            'cabessaReplyItemsPresent': ('A04', LIST)}


def contract(arguments, result, native=(), strings=()):
    return {'descriptor': '(' + arguments + ')' + result,
            'native_references': set(native), 'strings': set(strings)}


# Native field operands use Androguard's owner->nameType rendering, without ':'.
CONTRACTS = {
    SOCIAL: {
        'liked': contract(OBJECT, BOOLEAN, [MEDIA+'->A41()'+BOOLEAN]),
        'saved': contract(OBJECT, BOOLEAN, [MEDIA+'->A4A()'+BOOLEAN]),
        'likes': contract(OBJECT, INTEGER, [MEDIA+'->A4G()'+BOOLEAN, MEDIA+'->A6L()'+INTEGER]),
        'comments': contract(OBJECT, INTEGER, [MEDIA+'->A66()'+INTEGER]),
        'caption': contract(OBJECT, STRING, [MEDIA+'->A39()LX/0Ch0;', 'LX/0Ch0;->DwL()'+STRING]),
        'likeRequest': contract(OBJECT*2+'Z', OBJECT,
                                ['LX/02pi;->A01('+SESSION+')LX/02pi;', 'LX/02pi;->A0L('+OBJECT+')LX/02DN;'], ['like','unlike']),
        'saveRequest': contract(OBJECT*2+'Z', OBJECT,
                                ['LX/0BUa;->A00(LX/0weE;'+SESSION+'LX/00l6;'+INTEGER+STRING*3+'Ljava/util/Map;)LX/03pB;',
                                 'LX/00l6;->A04LX/00l6;', 'LX/00l6;->A03LX/00l6;']),
        'commentsRequest': contract(OBJECT*2+STRING, OBJECT, [BUILD], ['media/%s/comments/', 'max_id']),
        'acknowledged': contract(OBJECT, 'Z', [STATUS]),
        'commentItems': contract(OBJECT, LIST, ['LX/06J1;->A0M'+LIST]),
        'commentCursor': contract(OBJECT, STRING, ['LX/06J1;->A0H'+STRING]),
        'commentId': contract(OBJECT, STRING, [COMMENT+'->A13'+STRING]),
        'commentText': contract(OBJECT, STRING, [COMMENT+'->DwL()'+STRING]),
        'commentAuthor': contract(OBJECT, STRING, [COMMENT+'->A0ELcom/instagram/user/model/User;',
                                                   'Lcom/instagram/user/model/User;->A8L()'+STRING]),
        'dispatch': contract(OBJECT+PREFIX+'ReelActionCallback;', 'Z', [ATTACH_CALLBACK, SCHEDULE_REQUEST]),
        'cancel': contract(OBJECT, 'V', ['LX/03pB;->cancel()V']),
    },
    COMMENTS: {
        'createRequest': contract(OBJECT*2+STRING*3+'JI', OBJECT,
                                   ['LX/0qxJ;->A00(JII)'+STRING, BUILD, 'LX/06t9;->A0VZ'],
                                   ['media/%s/comment/', 'comment_text', 'idempotence_token',
                                    'comment_creation_key', 'replied_to_comment_id', 'user_breadcrumb']),
        'likeRequest': contract(OBJECT*2+STRING+'Z', OBJECT, [BUILD, 'LX/06t9;->A0VZ'],
                                ['media/%s/comment_like/', 'media/%s/comment_unlike/']),
        'repliesRequest': contract(OBJECT*2+STRING*2, OBJECT, [BUILD],
                                   ['media/%s/comments/%s/inline_child_comments/', 'max_id']),
        'repliesTailRequest': contract(OBJECT*2+STRING*2, OBJECT, [BUILD],
                                       ['media/%s/comments/%s/inline_child_comments/', 'min_id']),
        'likeAcknowledged': contract(OBJECT, 'Z', [STATUS, 'LX/0ErY;->A00'+STRING]),
        'createdComment': contract(OBJECT, OBJECT, [STATUS, 'LX/0L5o;->A00'+COMMENT, 'LX/0L5o;->A07Z'] +
                                    ['LX/0L5o;->'+name+STRING for name in ('A02','A03','A04','A05')]),
        'createdToken': contract(OBJECT, STRING, ['LX/0L5o;->A01'+STRING]),
        'repliesPageValid': contract(OBJECT, 'Z', [STATUS] + [REPLIES+'->'+name+'Z' for name in PRESENCE]),
        'replyItems': contract(OBJECT, LIST, [REPLIES+'->A04'+LIST]),
        'replyCursor': contract(OBJECT, STRING, [REPLIES+'->A05Z', REPLIES+'->A02'+STRING]),
        'replyTailCursor': contract(OBJECT, STRING, [REPLIES+'->A06Z', REPLIES+'->A03'+STRING]),
        'liked': contract(OBJECT, BOOLEAN, [COMMENT+'->A0L'+BOOLEAN]),
        'likes': contract(OBJECT, INTEGER, [COMMENT+'->A0l'+INTEGER]),
        'replyCount': contract(OBJECT, INTEGER, [COMMENT+'->A0i'+INTEGER]),
        'parentId': contract(OBJECT, STRING, [COMMENT+'->A15'+STRING]),
        'authorId': contract(OBJECT, STRING, [COMMENT+'->A0ELcom/instagram/user/model/User;',
                                            'Lcom/instagram/user/model/User;->A7M()'+STRING]),
        'mediaId': contract(OBJECT, STRING, [COMMENT+'->A0z'+STRING]),
        'token': contract(OBJECT, STRING, [COMMENT+'->A0y'+STRING]),
    },
    LOADER: {
        'nativeFetch': contract(OBJECT+STRING*2+PREFIX+'NativeReelCallback;', OBJECT,
                                 [ATTACH_CALLBACK, SCHEDULE_REQUEST,
                                  'Lcom/instagram/clips/api/ClipsApiUtilHelper;->A03('+SESSION+'LX/03oZ;'+STRING*2+')LX/03pB;']),
        'nativeCancel': contract(OBJECT, 'V', ['LX/03pB;->cancel()V']),
        'nativeResponseMedia': contract(OBJECT, LIST, ['LX/08Fv;->EkW()Z', 'LX/08Fv;->Ctz()'+LIST, 'LX/08Fv;->Ctx()'+LIST]),
        'nativeMediaId': contract(OBJECT, STRING, [MEDIA+'->getId()'+STRING]),
        'nativeIdFromCode': contract(STRING, STRING, ['LX/01om;->A01(I)'+OBJECT, 'LX/0I8d;->A00('+STRING+')'+STRING]),
    },
}


def native_member_refs(instructions):
    return {ref.replace(' ', '') for instruction in instructions
            if instruction.get_name().startswith(('invoke-', 'iget', 'iput', 'sget', 'sput'))
            for ref in refs(instruction)
            if ref.startswith(('LX/', 'Lcom/instagram/')) and ';->' in ref}


def inspect_bridge(target, specification):
    check(target.get_descriptor().replace(' ', '') == specification['descriptor'],
          'Native bridge descriptor changed: '+target.get_name())
    check(target.get_access_flags() & 9 == 9, 'Native bridge is not public static: '+target.get_name())
    body = list(target.get_instructions())
    # The source extension deliberately contains null/false or empty stubs. A
    # class definition or nominal method name alone must never satisfy this gate.
    check(len(body) > 2, 'Unpatched null/false/empty bridge: '+target.get_name())
    native = native_member_refs(body)
    check(native, 'Bridge contains no executable native member reference: '+target.get_name())
    check(specification['native_references'] <= native, 'Reviewed native reference missing: '+target.get_name())
    strings = {value for instruction in body if instruction.get_name().startswith('const-string') for value in refs(instruction)}
    check(specification['strings'] <= strings, 'Native request/identity anchor missing: '+target.get_name())
    return native


def resolve_members(classes, references):
    unresolved = []
    for reference in references:
        owner, member = reference.split('->', 1)
        cls = classes[owner]
        if '(' in member:
            candidates = [m.get_name()+m.get_descriptor().replace(' ', '') for m in cls.get_methods()]
        else:
            candidates = [f.get_name()+f.get_descriptor().replace(' ', '') for f in cls.get_fields()]
        if member not in candidates:
            unresolved.append(reference)
    check(not unresolved, 'Referenced native members are not defined: '+repr(sorted(unresolved)))


def verify(apk: Path) -> dict:
    callbacks = {PREFIX+'NativeReelCallback;', PREFIX+'ReelActionCallback;'}
    found = collect(apk, set(CONTRACTS) | callbacks | {REPLIES, 'LX/0N3U;', HOST, STORY, 'LX/0DJq;'})
    inventory, referenced, flow = {}, set(), {}
    for owner, contracts in CONTRACTS.items():
        inventory[owner] = {}
        for name, specification in contracts.items():
            target = method(found[owner], name, specification['descriptor'])
            native = inspect_bridge(target, specification)
            inventory[owner][name] = {'descriptor': specification['descriptor'],
                                      'instruction_count': len(list(target.get_instructions())),
                                      'native_references': sorted(native)}
            referenced.update(native)
            flow[owner+'->'+name] = check_branch_targets(list(target.get_instructions()), owner+'->'+name)

    # Bind loader fetch and social dispatch to the same native request/callback
    # contract, and require an actual scheduler call for both.
    for owner, name in ((LOADER, 'nativeFetch'), (SOCIAL, 'dispatch')):
        native = set(inventory[owner][name]['native_references'])
        check(ATTACH_CALLBACK in native,
              'Request callback attachment missing: '+name)
        check(SCHEDULE_REQUEST in native, 'Native request scheduler missing: '+name)
    fetch_refs = set(inventory[LOADER]['nativeFetch']['native_references'])
    check(any(ref.startswith('Lcom/instagram/clips/api/ClipsApiUtilHelper;->') and ref.endswith(')LX/03pB;') for ref in fetch_refs),
          'Selected-Reel native request factory missing')

    for owner in callbacks:
        check(found[owner].get_superclassname() == NATIVE_CALLBACK, 'Native callback superclass missing: '+owner)
        for native_name, descriptor, delegate in (('A0C', '('+OBJECT+')V', 'success'),
                                                   ('A0B', '(LX/05OB;)V', 'failure')):
            body = list(method(found[owner], native_name, descriptor).get_instructions())
            check([i.get_name() for i in body] == ['invoke-virtual', 'return-void'] and
                  refs(body[0]) == [owner+'->'+delegate+'('+OBJECT+')V'] and registers(body[0]) == [0, 1],
                  'Native callback does not delegate the actual response: '+owner+'->'+native_name)
            flow[owner+'->'+native_name] = check_branch_targets(body, owner+'->'+native_name)

    fields = {field.get_name(): field for field in found[REPLIES].get_fields()}
    parser = method(found['LX/0N3U;'], 'unsafeParseFromJson', '(LX/06o3;)'+OBJECT)
    body = list(parser.get_instructions())
    flow['LX/0N3U;->unsafeParseFromJson'] = check_branch_targets(body, 'reply presence parser')
    check(parser.get_code().get_registers_size() == 6, 'Reply parser register frame changed')
    for name, (native_name, value_type) in PRESENCE.items():
        check(name in fields and fields[name].get_descriptor() == 'Z' and fields[name].get_access_flags() & 0x1001 == 0x1001,
              'Reply metadata presence field missing: '+name)
        positions = [index for index, instruction in enumerate(body)
                     if instruction.get_name() == 'iput-boolean' and REPLIES+'->'+name+' Z' in refs(instruction)]
        if not positions:
            positions = [index for index, instruction in enumerate(body)
                         if instruction.get_name() == 'iput-boolean' and
                         REPLIES+'->'+name+'Z' in [ref.replace(' ', '') for ref in refs(instruction)]]
        check(len(positions) == 1 and positions[0] >= 2, 'Reply parser presence assignment missing/duplicated: '+name)
        index = positions[0]
        check(registers(body[index]) == [0, 3] and body[index-1].get_name() == 'const/4' and
              registers(body[index-1]) == [0] and [operand[1] for operand in body[index-1].get_operands() if operand[0] == 1] == [1],
              'Reply parser does not record explicit presence: '+name)
        check(REPLIES+'->'+native_name+value_type in [ref.replace(' ', '') for ref in refs(body[index-2])],
              'Reply presence is detached from native field assignment: '+name)
        check(body[index-2].get_name() == ('iput-object' if native_name == 'A04' else 'iput-boolean') and
              registers(body[index-2]) == ([2, 3] if native_name == 'A04' else [0, 3]),
              'Reply presence follows the wrong native assignment: '+name)

    def unique_call(body, reference):
        indices = [index for index, instruction in enumerate(body)
                   if instruction.get_name().startswith('invoke-') and
                   reference in [ref.replace(' ', '') for ref in refs(instruction)]]
        check(len(indices) == 1, 'Missing/ambiguous reviewed injected call: '+reference)
        return indices[0]

    # These two nonzero insertion sites previously jumped to legal but wrong
    # instructions near the beginning of the method. Alignment alone misses it.
    host = list(method(found[HOST], 'onCreate', '(Landroid/os/Bundle;)V').get_instructions())
    at = unique_call(host, ROUTES+'->created(Landroid/app/Activity;)Z')
    check([i.get_name() for i in host[at:at+5]] ==
          ['invoke-static', 'move-result', 'if-eqz', 'return-void', 'nop'] and
          registers(host[at+1]) == registers(host[at+2]) == [0], 'Native host conditional continuation changed')
    require_branch_target(host, at+2, at+4, 'native sheet host after-super guard')
    flow[HOST+'->onCreate'] = check_branch_targets(host, 'native sheet host')

    story = list(method(found[STORY], 'A01', '(Landroid/view/View;LX/0LBa;Lcom/instagram/reels/interactive/Interactive;Z)V').get_instructions())
    at = unique_call(story, LOADER+'->openFromStory(Landroid/content/Context;'+OBJECT+STRING*2+')V')
    check(at >= 6 and [i.get_name() for i in story[at-6:at+3]] ==
          ['if-ne', 'move-object/from16', 'iget-object', 'move-object/from16', 'iget-object', 'iget-object',
           'invoke-static', 'return-void', 'nop'], 'Selected Story interception sequence changed')
    check(registers(story[at]) == [15, 1, 3, 2] and
          'Lcom/instagram/reels/interactive/Interactive;->A1k'+STRING in [ref.replace(' ', '') for ref in refs(story[at-2])] and
          'Lcom/instagram/reels/interactive/Interactive;->A1l'+STRING in [ref.replace(' ', '') for ref in refs(story[at-1])],
          'Selected Story media/Activity arguments changed')
    require_branch_target(story, at-6, at+2, 'non-CLIPS Story native continuation')
    flow[STORY+'->A01'] = check_branch_targets(story, 'selected Story native handler')

    actions = list(method(found['LX/0DJq;'], 'A02', '(LX/0DJq;'+OBJECT+')Ljava/util/ArrayList;').get_instructions())
    at = unique_call(actions, ROUTES+'->directOnly(Landroid/content/Context;)Z')
    check([i.get_name() for i in actions[at:at+7]] ==
          ['invoke-static', 'move-result', 'if-eqz', 'new-instance', 'invoke-direct', 'return-object', 'nop'],
          'Owned native Direct auxiliary action guard changed')
    require_branch_target(actions, at+2, at+6, 'native Direct auxiliary actions')
    flow['LX/0DJq;->A02'] = check_branch_targets(actions, 'native Direct auxiliary actions')

    native_classes = collect(apk, {reference.split('->', 1)[0] for reference in referenced})
    resolve_members(native_classes, referenced)
    return {'apk_sha256': sha256(apk), 'required_bridge_count': sum(len(items) for items in CONTRACTS.values()),
            'bridges': inventory, 'native_member_definitions_resolved': len(referenced),
            'native_callback_classes': sorted(callbacks), 'reply_parser_presence_hooks': sorted(PRESENCE),
            'reviewed_story_host_and_auxiliary_continuations': True, 'inspected_method_control_flow': flow,
            'scope': 'Structural emitted-DEX integration evidence only; no ART, request dispatch, server acknowledgement or live account assertion.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    report = json.dumps(verify(args.apk), indent=2)+'\n'
    if args.output:
        args.output.write_text(report)
    print(report, end='')


if __name__ == '__main__':
    main()
