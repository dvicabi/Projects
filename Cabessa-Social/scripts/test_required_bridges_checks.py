"""Reject the missing and unchanged native stubs observed in old diagnostics."""
import unittest

from verify_required_bridges_dex import CONTRACTS, SOCIAL, STATUS, inspect_bridge, resolve_members
from verify_reel_navigation_dex import method


class Instruction:
    def __init__(self, name, reference=None):
        self.name, self.reference = name, reference

    def get_name(self):
        return self.name

    def get_operands(self):
        return [(0x100, 0, self.reference)] if self.reference else []


class Method:
    def __init__(self, name='acknowledged', descriptor='(Ljava/lang/Object;)Z', body=None, flags=9):
        self.name, self.descriptor, self.flags = name, descriptor, flags
        self.body = body if body is not None else [Instruction('instance-of'),
                                                   Instruction('invoke-virtual', STATUS), Instruction('return')]

    def get_name(self): return self.name
    def get_descriptor(self): return self.descriptor
    def get_access_flags(self): return self.flags
    def get_instructions(self): return iter(self.body)


class Class:
    def __init__(self, methods): self.methods = methods
    def get_name(self): return 'LX/05hR;'
    def get_methods(self): return self.methods
    def get_fields(self): return []


class NativeBridgeTests(unittest.TestCase):
    def test_complete_bound_method_has_executable_native_reference(self):
        self.assertEqual(inspect_bridge(Method(), CONTRACTS[SOCIAL]['acknowledged']), {STATUS})
        self.assertEqual(sum(len(items) for items in CONTRACTS.values()), 39)

    def test_null_false_empty_and_constant_success_stubs_cannot_pass(self):
        for body in ([], [Instruction('return-void')],
                     [Instruction('const/4'), Instruction('return-object')],
                     [Instruction('const/4'), Instruction('return')]):
            with self.subTest(body=body), self.assertRaisesRegex(ValueError, 'Unpatched'):
                inspect_bridge(Method(body=body), CONTRACTS[SOCIAL]['acknowledged'])

    def test_nominal_name_with_wrong_descriptor_or_access_cannot_pass(self):
        for target in (Method(descriptor='()Z'), Method(flags=1), Method(flags=10)):
            with self.subTest(target=target), self.assertRaises(ValueError):
                inspect_bridge(target, CONTRACTS[SOCIAL]['acknowledged'])

    def test_native_name_in_a_string_is_not_executable_native_binding(self):
        body = [Instruction('const-string', STATUS), Instruction('const/4'), Instruction('return')]
        with self.assertRaisesRegex(ValueError, 'no executable native'):
            inspect_bridge(Method(body=body), CONTRACTS[SOCIAL]['acknowledged'])

    def test_a_different_native_accessor_cannot_replace_the_reviewed_contract(self):
        body = [Instruction('instance-of'), Instruction('invoke-virtual', 'LX/05hR;->different()Z'), Instruction('return')]
        with self.assertRaisesRegex(ValueError, 'Reviewed native reference missing'):
            inspect_bridge(Method(body=body), CONTRACTS[SOCIAL]['acknowledged'])

    def test_missing_or_ambiguous_bridge_method_is_rejected(self):
        for cls in (Class([]), Class([Method(), Method()])):
            with self.subTest(cls=cls), self.assertRaisesRegex(ValueError, 'Missing/ambiguous'):
                method(cls, 'acknowledged', '(Ljava/lang/Object;)Z')

    def test_native_reference_requires_actual_member_definition(self):
        resolve_members({'LX/05hR;': Class([Method(name='EkW', descriptor='()Z')])}, {STATUS})
        with self.assertRaisesRegex(ValueError, 'not defined'):
            resolve_members({'LX/05hR;': Class([])}, {STATUS})


if __name__ == '__main__':
    unittest.main()
