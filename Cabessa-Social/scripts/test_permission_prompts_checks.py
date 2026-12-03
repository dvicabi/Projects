"""Negative gates for selective automatic permission offers and native grants."""
import copy
import unittest
from unittest.mock import patch

import verify_permission_prompts_dex as gate
from dex_control_flow import offsets


class Instruction:
    def __init__(self, name, regs=(), reference=None, literal=None, length=2, delta=None):
        self.name, self.regs, self.reference = name, list(regs), reference
        self.literal, self.length, self.delta = literal, length, delta

    def get_name(self): return self.name
    def get_length(self): return self.length

    def get_operands(self):
        result = [(0, register) for register in self.regs]
        if self.reference is not None: result.append((0x100, 0, self.reference))
        if self.literal is not None: result.append((1, self.literal))
        if self.delta is not None: result.append((3, self.delta))
        return result


class Code:
    def __init__(self, registers, ins=1, outs=2):
        self.registers, self.ins, self.outs = registers, ins, outs

    def get_registers_size(self): return self.registers
    def get_ins_size(self): return self.ins
    def get_outs_size(self): return self.outs
    def get_tries_size(self): return 0


class Method:
    def __init__(self, name, descriptor, body, flags=0x11, registers=4):
        self.name, self.descriptor, self.body, self.flags = name, descriptor, body, flags
        self.code = Code(registers)

    def get_name(self): return self.name
    def get_descriptor(self): return self.descriptor
    def get_access_flags(self): return self.flags
    def get_instructions(self): return iter(self.body)
    def get_code(self): return self.code


def set_target(body, branch, target):
    positions = offsets(body)
    body[branch].delta = positions[target] - positions[branch]


def queue():
    def ins(name, regs=(), ref=None, literal=None, length=4, delta=None):
        return Instruction(name, regs, ref, literal, length, delta)
    body = [
        ins('iget', (0, 3), gate.QUEUE + '->A00 I'),
        ins('add-int/lit8', (2, 0), literal=1),
        ins('iput', (2, 3), gate.QUEUE + '->A00 I'),
        ins('iget-object', (1, 3), gate.QUEUE + '->A01 Ljava/util/List;'),
        ins('invoke-interface', (1,), 'Ljava/util/List;->size()I', length=6),
        ins('move-result', (0,), length=2),
        ins('if-ge', (2, 0), delta=0),
        ins('iget', (0, 3), gate.QUEUE + '->A00 I'),
        ins('invoke-interface', (1, 0), 'Ljava/util/List;->get(I)Ljava/lang/Object;', length=6),
        ins('move-result-object', (0,), length=2),
        ins('check-cast', (0,), gate.NODE),
        ins('if-eqz', (0,), delta=0),
        ins('iget-object', (1, 0), gate.NODE + '->A00 LX/0act;'),
    ]
    for field, _ in gate.BLOCKED_STEPS:
        body += [ins('sget-object', (2,), gate.STEP + '->' + field + ' ' + gate.STEP),
                 ins('if-eq', (1, 2), delta=0)]
    body += [ins('return-object', (0,), length=2),
             ins('const/4', (0,), literal=0, length=2),
             ins('return-object', (0,), length=2)]
    set_target(body, 6, gate.QUEUE_EXHAUSTED)
    set_target(body, 11, gate.QUEUE_RETURN)
    for branch in range(14, gate.QUEUE_RETURN, 2): set_target(body, branch, 0)
    return Method('A01', '()' + gate.NODE, body)


def contacts():
    return Method('A00', gate.CONTACT_SIGNATURE,
                  [Instruction('return-void'), Instruction('const/4', (0,), literal=0),
                   Instruction('return-void')], flags=0x19, registers=22)


def friend_map():
    original = [Instruction('nop') for _ in range(92)]
    original[6] = Instruction('if-eqz', (0,), length=4, delta=0)
    original[7] = Instruction('invoke-static', (3,), gate.FRIEND_STATE + '->A0C(' + gate.FRIEND_STATE + ')Z', length=6)
    original[10] = Instruction('invoke-static', (3, 2, 0, 1, 5),
                               gate.FRIEND_STATE + '->A0B(' + gate.FRIEND_STATE + ' Ljava/lang/String; J Z)V', length=6)
    original[55] = Instruction('return-void')
    original[64] = Instruction('sget-object', (1,), 'LX/0Yuh;->A03 LX/0Yuh;', length=4)
    original[72] = Instruction('if-nez', (0,), length=4, delta=0)
    original[73] = Instruction('invoke-static', (3,), gate.FRIEND_STATE + '->A06(' + gate.FRIEND_STATE + ')V', length=6)
    original[74] = Instruction('goto/16', length=4, delta=0)
    original[75] = Instruction('invoke-static', (3,), 'LX/00ne;->A00(LX/00gj;)LX/00qe;', length=6)
    original[78] = Instruction('invoke-static', (3, 2, 1, 0),
                               'LX/0PFP;->A19(Ljava/lang/Object; LX/0LaM; LX/0Z9v; I)V', length=6)
    original[79] = Instruction('invoke-static', (3,), gate.FRIEND_STATE + '->A0C(' + gate.FRIEND_STATE + ')Z', length=6)
    original[81] = Instruction('if-nez', (0,), length=4, delta=0)
    original[87] = Instruction('if-nez', (0,), length=4, delta=0)
    original[89] = Instruction('invoke-virtual', (0, 4, 2, 1, 5),
                               'LX/0dc8;->A04(LX/0Z8A; LX/0YVB; Lkotlin/jvm/functions/Function0; Z)V', length=6)
    original[90] = Instruction('invoke-static', (3,), gate.FRIEND_STATE + '->A08(' + gate.FRIEND_STATE + ')V', length=6)
    original[91] = Instruction('goto/16', length=4, delta=0)
    body = []
    mapping = {}
    for n, instruction in enumerate(original):
        if n in (7, 64, 79): body.append(Instruction('goto/16', length=4, delta=0))
        mapping[n] = len(body)
        body.append(instruction)
    for source, target in ((6, 56), (72, 11), (74, 11), (81, 90), (87, 90), (91, 11)):
        set_target(body, mapping[source], mapping[target])
    for source, target in ((7, 9), (65, 77), (81, 93)): set_target(body, source, target)
    return Method('A04', '()V', body, flags=0x12, registers=8)


class PermissionPromptTests(unittest.TestCase):
    def inspect_queue(self, target):
        with patch.object(gate, 'require_original', return_value='a' * 64):
            return gate.inspect_queue(target)

    def inspect_contacts(self, target):
        with patch.object(gate, 'require_original', return_value='a' * 64):
            return gate.inspect_contacts(target)

    def inspect_friend_map(self, target):
        with patch.object(gate, 'require_original', return_value='a' * 64):
            return gate.inspect_friend_map(target)

    def test_exact_queue_filter_keeps_nullable_return_and_native_increment(self):
        result = self.inspect_queue(queue())
        self.assertEqual(result['skipped_steps'], [
            'CONTACT_INVITE', 'CONTACT_INVITE_NO_SKIP_BUTTON',
            'CONTACT_INVITE_REDESIGN_C', 'CONTACT_INVITE_UPDATED_TEXT_NO_ILLUSTRATION',
            'LOCATION_SERVICES', 'QUICK_PERMISSIONS', 'SAC_QUICK_PERMISSIONS', 'PUSH_OPT_IN',
        ])
        self.assertTrue(result['null_candidate_preserved'])
        self.assertTrue(result['loop_reloads_and_increments_index'])
        self.assertEqual(result['branch_targets'], 10)

    def test_unrelated_account_and_profile_steps_cannot_be_added_to_blocked_steps(self):
        for field in ('A02', 'A0D', 'A0R'):
            target = queue()
            target.body[13].reference = gate.STEP + '->' + field + ' ' + gate.STEP
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.inspect_queue(target)

    def test_extra_filter_and_missing_filter_cannot_pass(self):
        for change in ('extra', 'missing'):
            target = queue()
            if change == 'extra': target.body.insert(13, Instruction('return-object', (0,)))
            else: del target.body[13:15]
            with self.subTest(change=change), self.assertRaisesRegex(ValueError, 'missing or extra'):
                self.inspect_queue(target)

    def test_loopback_must_reload_then_increment_instead_of_spinning_on_same_candidate(self):
        for destination in (1, 2, 3, 7, 11, 12, gate.QUEUE_RETURN, gate.QUEUE_EXHAUSTED):
            target = queue()
            set_target(target.body, 14, destination)
            with self.subTest(destination=destination), self.assertRaisesRegex(ValueError, 'continuation'):
                self.inspect_queue(target)

    def test_every_skipped_enum_has_the_reviewed_loop_destination(self):
        for branch in range(14, gate.QUEUE_RETURN, 2):
            target = queue()
            set_target(target.body, branch, gate.QUEUE_RETURN)
            with self.subTest(branch=branch), self.assertRaises(ValueError):
                self.inspect_queue(target)

    def test_null_candidate_returns_null_instead_of_dereferencing_or_advancing(self):
        for destination in (0, 12, gate.QUEUE_EXHAUSTED):
            target = queue()
            set_target(target.body, 11, destination)
            with self.subTest(destination=destination), self.assertRaises(ValueError):
                self.inspect_queue(target)

    def test_exhausted_queue_keeps_native_null_result(self):
        target = queue()
        set_target(target.body, 6, gate.QUEUE_RETURN)
        with self.assertRaises(ValueError): self.inspect_queue(target)

    def test_inverse_filter_and_wrong_register_cannot_block_unrelated_nodes(self):
        for mutate in (lambda t: setattr(t.body[14], 'name', 'if-ne'),
                       lambda t: setattr(t.body[14], 'regs', [0, 2]),
                       lambda t: setattr(t.body[12], 'regs', [1, 3])):
            target = queue()
            mutate(target)
            with self.assertRaises(ValueError): self.inspect_queue(target)

    def test_index_must_increase_and_be_stored_before_filter(self):
        for mutate in (lambda t: setattr(t.body[1], 'literal', 0),
                       lambda t: setattr(t.body[1], 'literal', -1),
                       lambda t: setattr(t.body[2], 'name', 'iget')):
            target = queue()
            mutate(target)
            with self.assertRaises(ValueError): self.inspect_queue(target)

    def test_contacts_has_no_invocation_or_preference_side_effect_before_return(self):
        self.assertEqual(self.inspect_contacts(contacts())['entry'], 'unconditional return-void')
        for prefix in (Instruction('invoke-static', reference='LX/02wn;->fakeGrant()V', length=6),
                       Instruction('const/4', (0,), literal=1),
                       Instruction('sput-boolean', (0,), reference='LX/Prefs;->seen Z', length=4)):
            target = contacts()
            target.body.insert(0, prefix)
            with self.assertRaises(ValueError): self.inspect_contacts(target)

    def test_contacts_native_suffix_is_required(self):
        target = contacts()
        target.body = target.body[:1]
        with self.assertRaisesRegex(ValueError, 'suffix missing'): self.inspect_contacts(target)

    def test_access_and_register_contract_cannot_change(self):
        for target in (queue(), contacts()):
            for attr, value in (('flags', 9), ('registers', 99)):
                broken = copy.deepcopy(target)
                if attr == 'registers': broken.code.registers = value
                else: broken.flags = value
                with self.subTest(target=target.name, attr=attr), self.assertRaises(ValueError):
                    (self.inspect_queue if target.name == 'A01' else self.inspect_contacts)(broken)

    def test_reviewed_original_digest_rejects_manual_permission_grant_spoof(self):
        target = Method('A08', '(Landroid/content/Context;Ljava/lang/String;)Z',
                        [Instruction('const/4', (0,), literal=0), Instruction('return', (0,))], flags=0x19)
        label = gate.key('LX/02wn;', target.name, target.descriptor)
        reviewed = gate.native_digest(target)
        with patch.dict(gate.ORIGINAL_DIGESTS, {label: reviewed}):
            self.assertEqual(gate.require_original('LX/02wn;', target), reviewed)
            target.body[0].literal = 1
            with self.assertRaisesRegex(ValueError, 'Native behavior changed'):
                gate.require_original('LX/02wn;', target)

    def test_reviewed_original_digest_rejects_missing_permission_result_callback(self):
        target = Method('A05', '()V',
                        [Instruction('invoke-interface', (1, 2), 'LX/0KU5;->GBS(Ljava/util/Map;)V', length=6),
                         Instruction('return-void')])
        label = gate.key('LX/02wn;', target.name, target.descriptor)
        with patch.dict(gate.ORIGINAL_DIGESTS, {label: gate.native_digest(target)}):
            target.body = [Instruction('return-void')]
            with self.assertRaisesRegex(ValueError, 'Native behavior changed'):
                gate.require_original('LX/02wn;', target)

    def test_missing_original_fingerprint_fails_closed(self):
        with patch.dict(gate.ORIGINAL_DIGESTS, {}, clear=True):
            with self.assertRaisesRegex(ValueError, 'No reviewed native fingerprint'):
                gate.require_original(gate.QUEUE, queue())

    def test_native_branch_cannot_enter_removed_guard_when_comparing_retained_body(self):
        target = queue()
        set_target(target.body, 6, 12)
        with self.assertRaisesRegex(ValueError, 'enters an injected guard'):
            gate.canonical(target, range(11, gate.QUEUE_RETURN))

    def test_canonical_native_suffix_detects_original_logic_changes(self):
        target = contacts()
        original = Method(target.name, target.descriptor, copy.deepcopy(target.body[1:]), target.flags, 22)
        self.assertEqual(gate.native_digest(target, (0,)), gate.native_digest(original))
        target.body[1].literal = 1
        self.assertNotEqual(gate.native_digest(target, (0,)), gate.native_digest(original))

    def test_friend_map_only_three_jumps_keep_observers_data_and_state_reachable(self):
        result = self.inspect_friend_map(friend_map())
        self.assertEqual(result['injected_jump_count'], 3)
        self.assertTrue(result['automatic_weekly_intro_and_os_fallback_unreachable'])
        self.assertTrue(result['observers_data_load_and_map_state_reachable'])
        self.assertEqual(result['reachable_instructions'], 72)

    def test_friend_map_requires_explicit_16_bit_jumps_at_all_three_sites(self):
        for source in (7, 65, 81):
            for opcode, length, regs in (('goto', 2, []), ('goto/32', 6, []), ('if-eqz', 4, [0])):
                target = friend_map()
                positions = offsets(target.body)
                indices = {position: n for n, position in enumerate(positions)}
                destinations = [(n, indices[positions[n] + instruction.delta])
                                for n, instruction in enumerate(target.body) if instruction.delta is not None]
                target.body[source].name = opcode
                target.body[source].length = length
                target.body[source].regs = regs
                # Keep every destination correct; rejection must come from the
                # explicit opcode contract, not incidental shifted offsets.
                for branch, destination in destinations: set_target(target.body, branch, destination)
                with self.subTest(source=source, opcode=opcode), self.assertRaisesRegex(ValueError, 'Unexpected permission instruction'):
                    self.inspect_friend_map(target)

    def test_friend_map_jumps_cannot_fall_into_weekly_dialog_or_os_fallback(self):
        for source, destination in ((7, 8), (65, 66), (81, 82), (81, 85), (81, 92)):
            target = friend_map()
            set_target(target.body, source, destination)
            with self.subTest(source=source, destination=destination), self.assertRaisesRegex(ValueError, 'continuation'):
                self.inspect_friend_map(target)

    def test_friend_map_cannot_jump_to_continuation_without_its_local_initialization(self):
        # 80 is the retained coroutine call: jumping there skips its scope and
        # argument setup. 94 skips A08's map-state synchronization.
        for source, destination in ((65, 78), (65, 80), (81, 94), (7, 12)):
            target = friend_map()
            set_target(target.body, source, destination)
            with self.subTest(source=source, destination=destination), self.assertRaises(ValueError):
                self.inspect_friend_map(target)

    def test_friend_map_early_return_cannot_replace_initialization(self):
        for index in (7, 12, 50):
            target = friend_map()
            target.body[index] = Instruction('return-void', length=target.body[index].get_length())
            with self.subTest(index=index), self.assertRaises(ValueError):
                self.inspect_friend_map(target)

    def test_friend_map_native_branch_cannot_bypass_new_prompt_guard(self):
        target = friend_map()
        set_target(target.body, 6, 82)
        with self.assertRaisesRegex(ValueError, 'remains reachable|became unreachable'):
            self.inspect_friend_map(target)

    def test_friend_map_cannot_add_a_fourth_jump_or_delete_original_instructions(self):
        for action in ('add', 'remove'):
            target = friend_map()
            if action == 'add': target.body.insert(0, Instruction('goto', delta=1))
            else: del target.body[8]
            with self.subTest(action=action), self.assertRaisesRegex(ValueError, 'exactly three jumps'):
                self.inspect_friend_map(target)

    def test_friend_map_reachability_is_conservative_over_both_condition_sides(self):
        target = friend_map()
        reached = gate.reachable_without_exceptions(target.body)
        self.assertIn(7, reached)
        self.assertIn(57, reached)
        self.assertIn(65, reached)
        self.assertIn(81, reached)
        self.assertNotIn(8, reached)
        self.assertNotIn(82, reached)
        self.assertNotIn(92, reached)

    def test_friend_map_generic_manual_weekly_dialog_method_cannot_be_blanket_disabled(self):
        target = Method('A0C', '(' + gate.FRIEND_STATE + ')Z',
                        [Instruction('const/4', (0,), literal=1), Instruction('return', (0,))], flags=0x19)
        label = gate.key(gate.FRIEND_STATE, target.name, target.descriptor)
        with patch.dict(gate.ORIGINAL_DIGESTS, {label: gate.native_digest(target)}):
            target.body[0].literal = 0
            with self.assertRaisesRegex(ValueError, 'Native behavior changed'):
                gate.require_original(gate.FRIEND_STATE, target)


if __name__ == '__main__':
    unittest.main()
