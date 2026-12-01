"""Reject both invalid boundaries and legal-but-wrong injected continuations."""
import unittest

from dex_control_flow import check_branch_targets, require_branch_target


class Instruction:
    def __init__(self, name, length=2, delta=None, targets=()):
        self.name, self.length, self.delta, self.targets = name, length, delta, targets
    def get_name(self): return self.name
    def get_length(self): return self.length
    def get_operands(self): return [(3, self.delta)] if self.delta is not None else []
    def get_targets(self): return self.targets


class DexControlFlowTests(unittest.TestCase):
    def test_guard_continuation_targets_its_own_nop(self):
        body = [Instruction('if-eqz', 4, 3), Instruction('return-void'), Instruction('nop'), Instruction('return-void')]
        require_branch_target(body, 0, 2, 'guard')
        self.assertEqual(check_branch_targets(body, 'guard')['branch_targets'], 1)

    def test_actual_middle_of_instruction_backward_target_is_rejected(self):
        # The observed A08 global guard at14 jumped to7, the second code unit
        # of the earlier route guard. A nominal successful FULL rebuild missed it.
        body = [Instruction('move-object/from16', 4), Instruction('invoke-static', 6), Instruction('move-result'),
                Instruction('if-eqz', 4, 3), Instruction('return-void'), Instruction('nop'),
                Instruction('invoke-static', 6), Instruction('move-result'), Instruction('if-eqz', 4, -7),
                Instruction('return-void'), Instruction('nop'), Instruction('return-void')]
        with self.assertRaisesRegex(ValueError, 'instruction boundary'):
            check_branch_targets(body, 'A08')
        with self.assertRaisesRegex(ValueError, 'Wrong reviewed continuation'):
            require_branch_target(body, 8, 10, 'A08 global guard')

    def test_an_aligned_wrong_native_continuation_is_still_rejected(self):
        body = [Instruction('nop'), Instruction('invoke-static', 6), Instruction('move-result'),
                Instruction('if-eqz', 4, -5), Instruction('return-void'), Instruction('nop')]
        # Alignment passes; semantic continuation must reject the backward jump.
        check_branch_targets(body, 'host')
        with self.assertRaisesRegex(ValueError, 'Wrong reviewed continuation'):
            require_branch_target(body, 3, 5, 'host own continuation')

    def test_out_of_method_and_data_payload_branches_are_rejected(self):
        for body in ([Instruction('goto', delta=20), Instruction('return-void')],
                     [Instruction('goto', delta=1), Instruction('fill-array-data-payload', 8)]):
            with self.subTest(body=body), self.assertRaises(ValueError):
                check_branch_targets(body, 'bad target')

    def test_switch_payload_and_cases_require_their_correct_boundaries(self):
        body = [Instruction('packed-switch', 6, 4), Instruction('return-void'),
                Instruction('packed-switch-payload', 12, targets=(3,))]
        self.assertEqual(check_branch_targets(body, 'switch')['switch_case_targets'], 1)
        body[2].targets = (2,)
        with self.assertRaisesRegex(ValueError, 'Switch case'):
            check_branch_targets(body, 'switch')
        body[2].targets = (3,)
        body[2].name = 'sparse-switch-payload'
        with self.assertRaisesRegex(ValueError, 'payload target'):
            check_branch_targets(body, 'switch')


if __name__ == '__main__':
    unittest.main()
