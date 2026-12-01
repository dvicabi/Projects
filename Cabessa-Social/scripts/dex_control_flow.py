"""Bounded instruction-boundary checks for inspected emitted DEX methods.

These checks do not implement ART type verification, exception analysis or
semantic execution. A legal boundary can still be the wrong destination;
use require_branch_target for reviewed injected continuations.
"""


def offsets(instructions):
    result = []
    position = 0
    for instruction in instructions:
        length = instruction.get_length()
        if length <= 0 or length % 2:
            raise ValueError("Invalid DEX instruction length")
        result.append(position)
        position += length // 2
    return result


def destination(instructions, index, positions, label):
    deltas = [operand[1] for operand in instructions[index].get_operands() if operand[0] == 3]
    if len(deltas) != 1:
        raise ValueError("Expected one branch offset: " + label)
    return positions[index] + deltas[0]


def require_branch_target(instructions, branch, expected, label):
    positions = offsets(instructions)
    if not (0 <= branch < len(instructions) and 0 <= expected < len(instructions)):
        raise ValueError("Missing reviewed branch continuation: " + label)
    actual = destination(instructions, branch, positions, label)
    if actual != positions[expected]:
        raise ValueError(f"Wrong reviewed continuation in {label}: {positions[branch]} -> {actual}, "
                         f"expected {positions[expected]} code units")


def check_branch_targets(instructions, label):
    positions = offsets(instructions)
    by_offset = dict(zip(positions, instructions))
    count = 0
    cases = 0
    for index, instruction in enumerate(instructions):
        name = instruction.get_name()
        payload_name = {"packed-switch": "packed-switch-payload", "sparse-switch": "sparse-switch-payload",
                        "fill-array-data": "fill-array-data-payload"}.get(name)
        if not (name.startswith(("if-", "goto")) or payload_name):
            continue
        target = destination(instructions, index, positions, label)
        if target not in by_offset:
            raise ValueError(f"Branch misses an instruction boundary in {label}: {positions[index]} -> {target}")
        actual = by_offset[target]
        count += 1
        if payload_name:
            if actual.get_name() != payload_name or target % 2:
                raise ValueError("Invalid or unaligned DEX payload target: " + label)
            if name != "fill-array-data":
                for delta in actual.get_targets():
                    selected = positions[index] + delta
                    if selected not in by_offset or by_offset[selected].get_name().endswith("-payload"):
                        raise ValueError("Switch case misses executable instruction: " + label)
                    cases += 1
        elif actual.get_name().endswith("-payload"):
            raise ValueError("Ordinary branch targets a data payload: " + label)
    return {"instructions": len(instructions), "branch_targets": count, "switch_case_targets": cases}
