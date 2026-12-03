#!/usr/bin/env python3
"""Verify the narrow automatic-permission changes in an emitted production APK.

Requires androguard 4.1.3. The reviewed Instagram 456.0.0.53.78 originals are
pinned by canonical method digests, including resolved references, branches,
registers and exception handlers. No original APK or device data is exported.
This is static bytecode evidence, not a claim that a signed-in session ran.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

from dex_control_flow import check_branch_targets, destination, offsets, require_branch_target
from verify_reel_navigation_dex import collect, method, normalize, refs, registers

CONTACT = 'LX/0VFn;'
QUEUE = 'LX/0Wc5;'
NODE = 'LX/0WeM;'
STEP = 'LX/0TMu;'
FRIEND_MAP = 'LX/0WYc;'
FRIEND_STATE = 'LX/0PC1;'
LOCATION = 'Lcom/instagram/location/impl/LocationPluginImpl;'
SESSION = 'Lcom/instagram/common/session/UserSession;'
ACTIVITY = 'Landroid/app/Activity;'
CONTACT_SIGNATURE = '(Landroid/content/Context;Landroidx/fragment/app/Fragment;LX/0M0b;' + SESSION + ')V'
BLOCKED_STEPS = (
    ('A04', 'CONTACT_INVITE'),
    ('A05', 'CONTACT_INVITE_NO_SKIP_BUTTON'),
    ('A06', 'CONTACT_INVITE_REDESIGN_C'),
    ('A07', 'CONTACT_INVITE_UPDATED_TEXT_NO_ILLUSTRATION'),
    ('A0H', 'LOCATION_SERVICES'),
    ('A0L', 'QUICK_PERMISSIONS'),
    ('A0N', 'SAC_QUICK_PERMISSIONS'),
    ('A0K', 'PUSH_OPT_IN'),
)
# Exactly these eight fields: no account security, login or other onboarding steps.
QUEUE_RETURN = 13 + 2 * len(BLOCKED_STEPS)
QUEUE_EXHAUSTED = QUEUE_RETURN + 1

# Actual primary DEX bytes were checked against this frozen XAPK. The merged
# container has the same native methods; its DEX file numbering can differ.
ORIGINAL_XAPK_SHA256 = '9258c4300623d8be1abf55e4f58061e9c622733ced66e162bd036a3a0302ee5c'
ORIGINAL_MERGED_SHA256 = '8c87eec48024d301baa3e8d7a4a7dbef123a5c81f9107bdb18d71b38fe8766a3'

# Protect both positive and negative permission results, explicit education,
# mixed notification/contact/location requests, and initial/next selection.
# The three automatic permission education screens are skipped by the queue;
# their underlying explicit request and result methods remain unchanged.
PROTECTED = {
    'LX/02wn;': (
        ('A00', '(' + ACTIVITY + 'Ljava/lang/String;)LX/04XB;'),
        ('A01', '(Ljava/util/Map;[Ljava/lang/String;)LX/04XB;'),
        ('A02', '(' + ACTIVITY + '[Ljava/lang/String;)Ljava/util/HashMap;'),
        ('A03', '(' + ACTIVITY + 'LX/0KU5;LX/0482;Ljava/lang/Runnable;Ljava/util/List;Ljava/util/Map;Z)V'),
        ('A04', '(' + ACTIVITY + 'LX/0KU5;[Ljava/lang/String;)Z'),
        ('A05', '(' + ACTIVITY + 'LX/0KU5;[Ljava/lang/String;Z)Z'),
        ('A06', '(' + ACTIVITY + 'Ljava/lang/String;)Z'),
        ('A07', '(Landroid/content/Context;)Z'),
        ('A08', '(Landroid/content/Context;Ljava/lang/String;)Z'),
        ('A09', '(Landroid/content/Context;[Ljava/lang/String;)Z'),
    ),
    'LX/06dT;': (('A00', '(Landroid/content/Context;' + SESSION + ')Z'),),
    'LX/0Wav;': (('A00', '(ZLjava/lang/String;Z)V'),),
    'LX/0Xby;': (('A08', '(Ljava/lang/Integer;ZZZ)V'),),
    LOCATION: (
        ('A03', '(' + SESSION + ACTIVITY + 'LX/0Put;LX/0mkv;LX/03ln;ZLX/0N6F;ZZ)V'),
        ('requestLocationPermission', '(' + ACTIVITY + SESSION + 'LX/0mkv;ZLX/03ln;LX/0N6F;)V'),
        ('requestLocationUpdates', '(' + SESSION + ACTIVITY + 'LX/0Put;LX/0mkv;LX/03ln;ZLX/0N6F;)V'),
    ),
    'LX/0di1;': (('A00', '(LX/0di1;Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function1;)V'),),
    'LX/0RL6;': (
        ('A02', '(' + ACTIVITY + 'LX/0RL6;LX/0SyT;[Ljava/lang/String;)V'),
        ('A03', '(LX/0RL6;Z)V'),
        ('onCreate', '(Landroid/os/Bundle;)V'),
        ('onResume', '()V'),
        ('onViewCreated', '(Landroid/view/View;Landroid/os/Bundle;)V'),
    ),
    'LX/0RL9;': (
        ('A02', '(' + ACTIVITY + 'LX/0RL9;LX/0SyT;LX/1Gyl;[Ljava/lang/String;Z)V'),
        ('A07', '(LX/0RL9;)Z'),
        ('A08', '(LX/0RL9;)Z'),
        ('A09', '(LX/0RL9;)Z'),
        ('onCreate', '(Landroid/os/Bundle;)V'),
        ('onResume', '()V'),
        ('onViewCreated', '(Landroid/view/View;Landroid/os/Bundle;)V'),
    ),
    'LX/0Yen;': (
        ('A03', '()V'), ('A05', '(' + QUEUE + 'Z)V'), ('F6J', '(I)V'),
    ),
    'LX/0SPx;': (('A05', '(' + QUEUE + 'Z)V'), ('A06', '(LX/0axu;)V')),
    'LX/0Wwb;': (('A00', '(LX/0Wwb;' + STEP + ')' + NODE),),
    STEP: (('<clinit>', '()V'),),
    'LX/0I3D;': (('onResume', '()V'),),
    'LX/0RR4;': (('onResume', '()V'),),
    'LX/0RSO;': (('onResume', '()V'),),
    FRIEND_MAP: (
        ('A07', '(LX/0YQg;' + FRIEND_MAP + ')V'),
        ('G0R', '(LX/0dcQ;)V'),
        ('onViewCreated', '(Landroid/view/View;Landroid/os/Bundle;)V'),
    ),
    FRIEND_STATE: (
        ('A08', '(' + FRIEND_STATE + ')V'),
        ('A0B', '(' + FRIEND_STATE + 'Ljava/lang/String;JZ)V'),
        ('A0C', '(' + FRIEND_STATE + ')Z'),
        ('A1b', '(ZZZZZZLjava/lang/String;)V'),
    ),
    'LX/0WgE;': (('invokeSuspend', '(Ljava/lang/Object;)Ljava/lang/Object;'),),
}

# Reviewed canonical SHA-256 values from the frozen original, not learned from
# the APK under test. Updated only after independent inspection of a new base.
ORIGINAL_DIGESTS = {'LX/02wn;->A00(Landroid/app/Activity;Ljava/lang/String;)LX/04XB;': '31366e2261a58f00901abc8ee9b2b08c422ddc8f02a88bc628a17760e5c7a889',
 'LX/02wn;->A01(Ljava/util/Map;[Ljava/lang/String;)LX/04XB;': 'de51a9fec650a3f910c4d9b519ba0401fd76997574b7b4c6e920d642a986ecbf',
 'LX/02wn;->A02(Landroid/app/Activity;[Ljava/lang/String;)Ljava/util/HashMap;': '22efb572f7cc5d8c541c041fdfffbed1f1e402ff17098672e39a6bb497c869c0',
 'LX/02wn;->A03(Landroid/app/Activity;LX/0KU5;LX/0482;Ljava/lang/Runnable;Ljava/util/List;Ljava/util/Map;Z)V': '4aa6c7b7ca4d1f036d466d6f4fab9883210241259c6127f8096bb101ed7897e2',
 'LX/02wn;->A04(Landroid/app/Activity;LX/0KU5;[Ljava/lang/String;)Z': '353ef3e4d1d1f876354b20d1f147d4abce307f4f4268d82151ae82bbabaea5a2',
 'LX/02wn;->A05(Landroid/app/Activity;LX/0KU5;[Ljava/lang/String;Z)Z': '33e90c994992b9e2f682b49c5c8bb9e391cbaa9e125e0a1d51328e4b1eba6cdb',
 'LX/02wn;->A06(Landroid/app/Activity;Ljava/lang/String;)Z': '01349b35b039f2f243679f84f92df5e399a2d5b327262ba256836918908afa96',
 'LX/02wn;->A07(Landroid/content/Context;)Z': '2c0e242fe51337f38be793dcc7b884936728b578c6ef1c010b6331d07eccb5f6',
 'LX/02wn;->A08(Landroid/content/Context;Ljava/lang/String;)Z': '619d01efb5a074dba5e70ebfe09d71aa7760f8206d98e4069c15d1e18f69af94',
 'LX/02wn;->A09(Landroid/content/Context;[Ljava/lang/String;)Z': '5e5a3d631a6c0665b99b006ad3644a690b921347200a66311bd02374d6aacce4',
 'LX/06dT;->A00(Landroid/content/Context;Lcom/instagram/common/session/UserSession;)Z': 'fcce3edc0e6ead04e2eb537a8285fdba6b8dc3fdeec79ee59bdd272849867fc2',
 'LX/0I3D;->onResume()V': '84943df9e98c2da567551881cdfaba37438035b92974d35c3713577540ef8b09',
 'LX/0PC1;->A08(LX/0PC1;)V': 'd0a7fb8ee8135312dc434cdd090c2b1ac772d830be74b447fe37b01560e4cb3b',
 'LX/0PC1;->A0B(LX/0PC1;Ljava/lang/String;JZ)V': '23b6c49c1d3385c62df901cfbd5b67720c05792d093ac4d2832341b53d426f11',
 'LX/0PC1;->A0C(LX/0PC1;)Z': 'f4992079f621986a5f51180bd52a3cc85936ca04f108d7440294673f1e20e9fa',
 'LX/0PC1;->A1b(ZZZZZZLjava/lang/String;)V': 'ab8fe445adf954ff88b29743f9880843ea1af41ef9738166c8694d1fd850a700',
 'LX/0RL6;->A02(Landroid/app/Activity;LX/0RL6;LX/0SyT;[Ljava/lang/String;)V': '1d89d9d32298a1b33ca1ae82f2f7a2c95750f08a348f4ee468ad55da2967a51e',
 'LX/0RL6;->A03(LX/0RL6;Z)V': '61dbb68932471100d0659c7225ba9ed783d828c5a40602b0ca61e253b301ed34',
 'LX/0RL6;->onCreate(Landroid/os/Bundle;)V': '74fa7129b0b6fc44a728b3afe626b9090fdeefa12da6311f1ad2e7b52720cbfa',
 'LX/0RL6;->onResume()V': 'de20ca7bc0186279b4b16098fad9035865aa9c7017a8f25828af094eea6bc198',
 'LX/0RL6;->onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V': '22b4fadea2f3b0ddecb7513798543d535253fc4127aa228e30093449744b0fb4',
 'LX/0RL9;->A02(Landroid/app/Activity;LX/0RL9;LX/0SyT;LX/1Gyl;[Ljava/lang/String;Z)V': '54cbcfbb2a587f1a33edf6d88fc72c81990ebe559502cb41ae740e6969ebba0f',
 'LX/0RL9;->A07(LX/0RL9;)Z': '091e9340c32b23563486d3a9cd07730134d48fa619616f548f1f786e1d8aa1b9',
 'LX/0RL9;->A08(LX/0RL9;)Z': 'ceba47e554c416b7e4dc030cb448206df47624800d69ca0a6fc2a0d25d37639a',
 'LX/0RL9;->A09(LX/0RL9;)Z': '18f5a280f20c2bd74f4858f88e31c6f6525d2cfb5974855a54bff22b3c2f28da',
 'LX/0RL9;->onCreate(Landroid/os/Bundle;)V': 'ad7a24496d4cff6dfc5925e150c9bf0639e933916a0c2ad1e9598e5a71f7a87a',
 'LX/0RL9;->onResume()V': '54c6342f61952d394f05be666fde1fe5bebb8eacf449ace6c9013fc1e8f43e96',
 'LX/0RL9;->onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V': '3099bc9ef1addfe4e1d3ad18f31fc28ef1ba9b71ff595082556ee8ef97b2d066',
 'LX/0RR4;->onResume()V': '3fdb8542f2a5f9e0fdd9853fb652ef2eefa1ff2bf4f68b8c0c7a6d6373bbbed3',
 'LX/0RSO;->onResume()V': '5dd7395c7e7ea27ee751ce9a6904edc9f11f39c2c51c02bfd357460857890cce',
 'LX/0SPx;->A05(LX/0Wc5;Z)V': '4baad0ef8bca75a95d97ee3071d9dc3acf3c5e4feab4135773988e17db718b9c',
 'LX/0SPx;->A06(LX/0axu;)V': '095b1fd98fb95649cfefd523b324dc978eab7b5de4f42fe857ff52a906a7e470',
 'LX/0TMu;-><clinit>()V': '466acbe66c164c0b22975b80fb00c06243a18a670460cf665b161dec4969b381',
 'LX/0VFn;->A00(Landroid/content/Context;Landroidx/fragment/app/Fragment;LX/0M0b;Lcom/instagram/common/session/UserSession;)V': 'dbbae3a4a1b8733c738dd69cd3589e1eaa2db18f63e9a5ffdae1d5d44df26afb',
 'LX/0WYc;->A04()V': '073446899884ec1b0217d386e58f01e869032c6e0c9241d1dc7a043935e15768',
 'LX/0WYc;->A07(LX/0YQg;LX/0WYc;)V': '70f87c7062e96b3d0f1a228581e93429c917ad892cb8d597676b951093c58a1b',
 'LX/0WYc;->G0R(LX/0dcQ;)V': '0981339fd8d215e341a603b262c4f0ba4e7dcee6841f9b4765d6c249b48c076b',
 'LX/0WYc;->onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V': '045d6693628c6f059a14b9a7fe8f09617c01401dfeb0b31cb1c9461e6988af12',
 'LX/0Wav;->A00(ZLjava/lang/String;Z)V': '54b96384e837673005c9d328b3fbe12dab08fc03f098a580d004e33ecb43256f',
 'LX/0Wc5;->A01()LX/0WeM;': 'ecb0c641c8d0719d9b63e1d63f2a3ca7bc1011e3a7cb65527992087eb284f7f4',
 'LX/0WgE;->invokeSuspend(Ljava/lang/Object;)Ljava/lang/Object;': '1f29f2ba897839c01aa0a3a429dcea18fb4118a5c0e72131d30b25f25e98e576',
 'LX/0Wwb;->A00(LX/0Wwb;LX/0TMu;)LX/0WeM;': '61c222e4b152ad761ce2de14906bb3e5791ebb22e1f5f022d4edfe09f1f74c50',
 'LX/0Xby;->A08(Ljava/lang/Integer;ZZZ)V': 'daa6bed1092e78b6f57c904c4b7e2fbff5c969b563d51980f9d244edb6b7e031',
 'LX/0Yen;->A03()V': 'ddfc48425a30f1c94a6c6ce838adab12194e0b062a9be9eddeeecc97e14ae29a',
 'LX/0Yen;->A05(LX/0Wc5;Z)V': 'e43e091ceb9825384de36a208252c7e31d7c7a9fabc5d99994ce415ac459e818',
 'LX/0Yen;->F6J(I)V': 'fdedeee7117f0b42f49bd6c0bd163f459eead0dd3f895a4cb201904d51c5d63c',
 'LX/0di1;->A00(LX/0di1;Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function1;)V': '663bd99b2ccc54fbcbffc61cdf5c265d607279f5fdf998f7984a1dbf09faeb60',
 'Lcom/instagram/location/impl/LocationPluginImpl;->A03(Lcom/instagram/common/session/UserSession;Landroid/app/Activity;LX/0Put;LX/0mkv;LX/03ln;ZLX/0N6F;ZZ)V': 'ffdc86acf6804f9c6725430a0064126add964cc50ced6b51e9e08a1fc926de1c',
 'Lcom/instagram/location/impl/LocationPluginImpl;->requestLocationPermission(Landroid/app/Activity;Lcom/instagram/common/session/UserSession;LX/0mkv;ZLX/03ln;LX/0N6F;)V': 'ebd9d164e41c3e5d3192205181c48652b9a84f60c704ba53ea1da5e823a158ca',
 'Lcom/instagram/location/impl/LocationPluginImpl;->requestLocationUpdates(Lcom/instagram/common/session/UserSession;Landroid/app/Activity;LX/0Put;LX/0mkv;LX/03ln;ZLX/0N6F;)V': 'e462b4f32df4cdff17c1d5c57ac8609abc3ddd0f64c5c30ed72dabbf544d5e52'}


def check(condition, message):
    if not condition:
        raise ValueError(message)


def key(owner, name, descriptor):
    return owner + '->' + name + descriptor


def canonical(target, removed=()):
    """Ignore DEX pool reordering while retaining all reviewed native behavior."""
    instructions = list(target.get_instructions())
    removed = set(removed)
    check(all(0 <= n < len(instructions) for n in removed), 'Invalid removed instruction range')
    kept = [n for n in range(len(instructions)) if n not in removed]
    remap = {n: index for index, n in enumerate(kept)}
    remap[len(instructions)] = len(kept)

    def index(value):
        check(value in remap, 'Native control flow enters an injected guard')
        return remap[value]

    normalized = []
    for n, (name, values) in enumerate(normalize(target)):
        if n in removed:
            continue
        if name in ('packed-switch-payload', 'sparse-switch-payload'):
            values = (values[0], tuple(index(value) for value in values[1]))
        else:
            values = tuple(('target', index(value[1])) if isinstance(value, tuple) and
                           value and value[0] == 'target' else value for value in values)
        normalized.append((name, values))

    code = target.get_code()
    if code is None:
        return {'name': target.get_name(), 'descriptor': target.get_descriptor().replace(' ', ''),
                'flags': target.get_access_flags(), 'code': None}
    positions = offsets(instructions)
    total = sum(i.get_length() // 2 for i in instructions)
    by_address = {address: n for n, address in enumerate(positions)}
    by_address[total] = len(instructions)

    def address(value):
        check(value in by_address, 'Exception range misses instruction boundary')
        return index(by_address[value])

    exceptions = []
    if code.get_tries_size():
        handler_list = code.get_handlers()
        handlers = {handler.get_off() - handler_list.get_off(): handler
                    for handler in handler_list.get_list()}
        for item in code.get_tries():
            check(item.get_handler_off() in handlers, 'Missing exception handler')
            handler = handlers[item.get_handler_off()]
            typed = [(handler.CM.get_type(pair.get_type_idx()), address(pair.get_addr()))
                     for pair in handler.get_handlers()]
            catch_all = address(handler.get_catch_all_addr()) if handler.get_size() <= 0 else None
            exceptions.append((address(item.get_start_addr()),
                               address(item.get_start_addr() + item.get_insn_count()), typed, catch_all))
    return {'name': target.get_name(), 'descriptor': target.get_descriptor().replace(' ', ''),
            'flags': target.get_access_flags(), 'registers': code.get_registers_size(),
            'ins': code.get_ins_size(), 'outs': code.get_outs_size(),
            'code': normalized, 'exceptions': exceptions}


def native_digest(target, removed=()):
    data = json.dumps(canonical(target, removed), sort_keys=True, separators=(',', ':'), ensure_ascii=True)
    return hashlib.sha256(data.encode()).hexdigest()


def require_original(owner, target, removed=()):
    label = key(owner, target.get_name(), target.get_descriptor().replace(' ', ''))
    expected = ORIGINAL_DIGESTS.get(label)
    check(isinstance(expected, str) and len(expected) == 64, 'No reviewed native fingerprint: ' + label)
    actual = native_digest(target, removed)
    check(actual == expected, 'Native behavior changed beyond the reviewed permission guard: ' + label)
    return actual


def expect(instructions, index, opcode, regs=(), reference=None, literal=None):
    check(index < len(instructions), 'Truncated automatic-permission guard')
    item = instructions[index]
    check(item.get_name() == opcode and registers(item) == list(regs) and
          refs(item) == ([] if reference is None else [reference]),
          'Unexpected permission instruction at ' + str(index) + ': ' + item.get_name())
    values = [value[1] for value in item.get_operands() if value[0] == 1]
    check(values == ([] if literal is None else [literal]),
          'Unexpected permission literal at ' + str(index))


def inspect_contacts(target):
    body = list(target.get_instructions())
    check(target.get_name() == 'A00' and target.get_descriptor().replace(' ', '') == CONTACT_SIGNATURE,
          'Wrong recurring contacts method')
    check(target.get_access_flags() == 0x19 and target.get_code().get_registers_size() == 22,
          'Recurring contacts access/register contract changed')
    expect(body, 0, 'return-void')
    check(len(body) > 1, 'Recurring contacts native suffix missing')
    flow = check_branch_targets(body, CONTACT)
    digest = require_original(CONTACT, target, (0,))
    return {'entry': 'unconditional return-void', 'retained_native_sha256': digest, **flow}


def inspect_queue(target):
    body = list(target.get_instructions())
    check(target.get_name() == 'A01' and target.get_descriptor().replace(' ', '') == '()' + NODE,
          'Wrong automatic onboarding queue method')
    check(target.get_access_flags() == 0x11 and target.get_code().get_registers_size() == 4,
          'Onboarding queue access/register contract changed')
    check(len(body) == QUEUE_RETURN + 3, 'Onboarding queue contains missing or extra filtering instructions')
    # Native index is incremented and stored before bounds/candidate filtering.
    expect(body, 0, 'iget', (0, 3), QUEUE + '->A00 I')
    expect(body, 1, 'add-int/lit8', (2, 0), literal=1)
    expect(body, 2, 'iput', (2, 3), QUEUE + '->A00 I')
    expect(body, 3, 'iget-object', (1, 3), QUEUE + '->A01 Ljava/util/List;')
    expect(body, 4, 'invoke-interface', (1,), 'Ljava/util/List;->size()I')
    expect(body, 5, 'move-result', (0,))
    expect(body, 6, 'if-ge', (2, 0))
    require_branch_target(body, 6, QUEUE_EXHAUSTED, 'queue exhausted returns null')
    expect(body, 7, 'iget', (0, 3), QUEUE + '->A00 I')
    expect(body, 8, 'invoke-interface', (1, 0), 'Ljava/util/List;->get(I)Ljava/lang/Object;')
    expect(body, 9, 'move-result-object', (0,))
    expect(body, 10, 'check-cast', (0,), NODE)
    expect(body, 11, 'if-eqz', (0,))
    require_branch_target(body, 11, QUEUE_RETURN, 'null candidate keeps native return')
    expect(body, 12, 'iget-object', (1, 0), NODE + '->A00 LX/0act;')
    for offset, (field, _) in enumerate(BLOCKED_STEPS):
        n = 13 + 2 * offset
        expect(body, n, 'sget-object', (2,), STEP + '->' + field + ' ' + STEP)
        expect(body, n + 1, 'if-eq', (1, 2))
        require_branch_target(body, n + 1, 0, 'skip advances native queue: ' + field)
    expect(body, QUEUE_RETURN, 'return-object', (0,))
    expect(body, QUEUE_EXHAUSTED, 'const/4', (0,), literal=0)
    expect(body, QUEUE_EXHAUSTED + 1, 'return-object', (0,))
    flow = check_branch_targets(body, QUEUE)
    digest = require_original(QUEUE, target, range(11, QUEUE_RETURN))
    return {'skipped_steps': [name for _, name in BLOCKED_STEPS],
            'null_candidate_preserved': True, 'loop_reloads_and_increments_index': True,
            'retained_native_sha256': digest, **flow}


def reachable_without_exceptions(instructions):
    """Traverse both sides of each native condition; reject unsupported CFGs."""
    positions = offsets(instructions)
    indices = {position: n for n, position in enumerate(positions)}
    pending, reached = [0], set()
    while pending:
        n = pending.pop()
        check(0 <= n < len(instructions), 'Friend Map control flow falls outside method')
        if n in reached:
            continue
        reached.add(n)
        name = instructions[n].get_name()
        check(name not in ('packed-switch', 'sparse-switch') and not name.endswith('-payload'),
              'Unexpected Friend Map switch or payload')
        if name.startswith('return') or name == 'throw':
            continue
        if name.startswith(('goto', 'if-')):
            address = destination(instructions, n, positions, 'Friend Map reachability')
            check(address in indices, 'Friend Map branch misses instruction boundary')
            pending.append(indices[address])
        if not name.startswith('goto'):
            pending.append(n + 1)
    return reached


def inspect_friend_map(target):
    body = list(target.get_instructions())
    check(target.get_name() == 'A04' and target.get_descriptor().replace(' ', '') == '()V',
          'Wrong automatic Friend Map preparation method')
    check(target.get_access_flags() == 0x12 and target.get_code().get_registers_size() == 8 and
          target.get_code().get_tries_size() == 0, 'Friend Map access/register/exception contract changed')
    check(len(body) == 95, 'Friend Map must retain 92 native instructions and exactly three jumps')
    jumps = {7: 9, 65: 77, 81: 93}
    for branch, continuation in jumps.items():
        # Source now requests one explicit width at every injection. The first
        # integration emitted mixed goto/goto16 widths, so accept neither a
        # compiler-dependent short form nor a conditional replacement here.
        expect(body, branch, 'goto/16')
        require_branch_target(body, branch, continuation, 'Friend Map automatic offer bypass')

    # Resolve old instruction indices after the three insertions. The retained
    # body is also pinned below; these anchors document the reviewed boundaries.
    def original(n):
        return n + sum(insertion <= n for insertion in (7, 64, 79))

    expect(body, original(7), 'invoke-static', (3,), FRIEND_STATE + '->A0C(' + FRIEND_STATE + ')Z')
    expect(body, original(10), 'invoke-static', (3, 2, 0, 1, 5),
           FRIEND_STATE + '->A0B(' + FRIEND_STATE + ' Ljava/lang/String; J Z)V')
    expect(body, original(64), 'sget-object', (1,), 'LX/0Yuh;->A03 LX/0Yuh;')
    expect(body, original(73), 'invoke-static', (3,), FRIEND_STATE + '->A06(' + FRIEND_STATE + ')V')
    expect(body, original(75), 'invoke-static', (3,), 'LX/00ne;->A00(LX/00gj;)LX/00qe;')
    expect(body, original(78), 'invoke-static', (3, 2, 1, 0),
           'LX/0PFP;->A19(Ljava/lang/Object; LX/0LaM; LX/0Z9v; I)V')
    expect(body, original(79), 'invoke-static', (3,), FRIEND_STATE + '->A0C(' + FRIEND_STATE + ')Z')
    expect(body, original(89), 'invoke-virtual', (0, 4, 2, 1, 5),
           'LX/0dc8;->A04(LX/0Z8A; LX/0YVB; Lkotlin/jvm/functions/Function0; Z)V')
    expect(body, original(90), 'invoke-static', (3,), FRIEND_STATE + '->A08(' + FRIEND_STATE + ')V')
    flow = check_branch_targets(body, FRIEND_MAP + '->A04')
    suppressed = {7} | set(range(64, 75)) | set(range(79, 90))
    expected = {original(n) for n in range(92) if n not in suppressed} | set(jumps)
    reachable = reachable_without_exceptions(body)
    check(reachable == expected,
          'Friend Map automatic permission remains reachable or required initialization became unreachable')
    digest = require_original(FRIEND_MAP, target, jumps)
    return {'injected_jump_count': 3, 'retained_native_sha256': digest,
            'automatic_weekly_intro_and_os_fallback_unreachable': True,
            'observers_data_load_and_map_state_reachable': True,
            'reachable_instructions': len(reachable),
            'jumps': [{'instruction': source, 'continuation': target} for source, target in jumps.items()],
            **flow}


def verify(apk: Path):
    wanted = set(PROTECTED) | {CONTACT, QUEUE, NODE}
    found = collect(apk, wanted)
    check(found[STEP].get_superclassname() == 'Ljava/lang/Enum;', 'NUX step enum identity changed')
    fields = {(field.get_name(), field.get_descriptor()): field.get_access_flags()
              for field in found[STEP].get_fields()}
    for field, _ in BLOCKED_STEPS:
        check(fields.get((field, STEP)) == 0x4019, 'NUX step enum field changed: ' + field)
    node_fields = [(field.get_name(), field.get_descriptor(), field.get_access_flags())
                   for field in found[NODE].get_fields()]
    check(('A00', 'LX/0act;', 1) in node_fields, 'NUX node kind field changed')
    contacts = inspect_contacts(method(found[CONTACT], 'A00', CONTACT_SIGNATURE))
    queue = inspect_queue(method(found[QUEUE], 'A01', '()' + NODE))
    friend_map = inspect_friend_map(method(found[FRIEND_MAP], 'A04', '()V'))
    protected = {}
    for owner, signatures in PROTECTED.items():
        for name, descriptor in signatures:
            target = method(found[owner], name, descriptor)
            protected[key(owner, name, descriptor)] = require_original(owner, target)
    with apk.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    return {'passed': True, 'apk_sha256': digest, 'original_xapk_sha256': ORIGINAL_XAPK_SHA256,
            'recurring_contacts_offer': contacts, 'automatic_onboarding_queue': queue,
            'automatic_friend_map_location_offers': friend_map,
            'unchanged_native_methods': protected,
            'automatic_mixed_and_push_opt_in_offers_skipped': True,
            'native_mixed_permission_request_and_result_methods_preserved': True,
            'permission_grants_and_manual_requests_preserved': True,
            'scope': 'Static emitted-bytecode checks; no signed-in runtime or device permission test.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    report = verify(args.apk)
    rendered = json.dumps(report, ensure_ascii=False, indent=2) + '\n'
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(rendered)
    print(rendered, end='')


if __name__ == '__main__':
    main()
