#!/usr/bin/env python3
"""Verify the emitted Cabessa launcher references and compiled vector geometry.

This inspects the APK's resource table and binary XML through SDK aapt2. It does
not infer success from source files and does not install, sign or export an APK.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass, field
from decimal import Decimal, InvalidOperation
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
from typing import Callable
import zipfile


BACKGROUND = "color/cabessa_social_background"
FOREGROUND = "drawable/cabessa_social_foreground"
LAUNCHER = "mipmap/cabessa_social_launcher"
NAMES = {BACKGROUND, FOREGROUND, LAUNCHER}
BLUE = "#ff4a5df9"
FOREGROUND_PATH = "M66.276,67.164 A18,18 0,1 1,66.276 40.836"
LEGACY_BACKGROUND_PATH = "M12,0 H28 A12,12 0,0 1,40 12 V28 A12,12 0,0 1,28 40 H12 A12,12 0,0 1,0 28 V12 A12,12 0,0 1,12 0 Z"
LEGACY_MARK_PATH = "M26.979,27.314 A9.5,10 0,1 1,26.979 12.686"
ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android:"


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


@dataclass
class Node:
    name: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list["Node"] = field(default_factory=list)


def xml_tree(dump: str) -> Node:
    """Parse indentation from aapt2 XML output, preserving actual parentage."""
    roots: list[Node] = []
    stack: list[tuple[int, Node]] = []
    for line in dump.splitlines():
        element = re.match(r"^(\s*)E: ([^\s]+)(?:\s.*)?$", line)
        if element:
            indent = len(element[1])
            while stack and stack[-1][0] >= indent:
                stack.pop()
            node = Node(element[2])
            (stack[-1][1].children if stack else roots).append(node)
            stack.append((indent, node))
            continue
        attribute = re.match(r"^(\s*)A: ([^=]+)=(.*)$", line)
        if not attribute:
            require(not line.lstrip().startswith(("E:", "A:")), "Unrecognized compiled XML entry")
            continue
        require(bool(stack) and len(attribute[1]) > stack[-1][0], "Orphan compiled XML attribute")
        name = re.sub(r"\(0x[0-9a-fA-F]+\)$", "", attribute[2])
        if name.startswith(ANDROID_NAMESPACE):
            name = "android:" + name[len(ANDROID_NAMESPACE):]
        attrs = stack[-1][1].attrs
        require(name not in attrs, "Duplicate compiled XML attribute: " + name)
        attrs[name] = attribute[3]
    require(len(roots) == 1, "Compiled XML must contain exactly one root")
    return roots[0]


def string(value: str | None) -> str:
    require(isinstance(value, str) and value.startswith('"'), "Expected a literal compiled string")
    try:
        parsed, end = json.JSONDecoder().raw_decode(value)
    except (TypeError, ValueError) as error:
        raise ValueError("Malformed compiled string") from error
    require(isinstance(parsed, str) and (not value[end:].strip() or value[end:].strip().startswith("(Raw: ")),
            "Unexpected compiled string suffix")
    return parsed


def integer(value: str | None) -> int:
    require(isinstance(value, str) and re.fullmatch(r"[0-9]+|0x[0-9a-fA-F]+", value) is not None,
            "Expected a literal compiled integer")
    return int(value, 16 if value.startswith("0x") else 10)


def number(value: str | None, expected: str, unit: str = "") -> None:
    require(isinstance(value, str) and (not unit or value.endswith(unit)), "Missing vector dimension or value")
    raw = value[:-len(unit)] if unit else value
    try:
        actual = Decimal(raw)
    except InvalidOperation as error:
        raise ValueError("Invalid compiled vector number") from error
    require(actual.is_finite() and actual == Decimal(expected), "Changed compiled vector dimension or stroke")


def geometry(value: str | None, expected: str) -> None:
    pattern = r"[A-Za-z]|[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?"

    def tokens(text: str) -> list[str | Decimal]:
        require(re.sub(pattern, "", text).strip(" \t\r\n,") == "", "Malformed vector path")
        return [item if item.isalpha() else Decimal(item) for item in re.findall(pattern, text)]

    require(tokens(string(value)) == tokens(expected), "Changed compiled Cabessa C geometry")


def resource_table(dump: str) -> dict[str, dict]:
    found: dict[str, dict] = {}
    all_ids: dict[str, list[str]] = {}
    current = None
    for line in dump.splitlines():
        header = re.match(r"^\s*resource (0x[0-9a-fA-F]{8}) ([a-z]+/[^\s]+)(?:\s.*)?$", line)
        if header:
            identifier, name = header[1].lower(), header[2]
            all_ids.setdefault(identifier, []).append(name)
            current = None
            if name in NAMES:
                require(name not in found, "Duplicate Cabessa resource name: " + name)
                found[name] = current = {"id": identifier, "configs": {}}
            continue
        if current is not None:
            config = re.match(r"^\s+\(([^)]*)\)\s+(.+)$", line)
            if config:
                require(config[1] not in current["configs"], "Duplicate Cabessa resource configuration")
                current["configs"][config[1]] = config[2]
            elif re.match(r"^\s*(?:type |Package )", line):
                current = None
    require(set(found) == NAMES, "Missing Cabessa launcher resources")
    for value in found.values():
        require(len(all_ids[value["id"]]) == 1, "Duplicate or aliased Cabessa resource ID")
        require(value["id"].startswith("0x7f"), "Cabessa resource is outside the application package")
        require(bool(value["configs"]), "Cabessa resource has no configuration")
    require(len({value["id"] for value in found.values()}) == 3, "Cabessa resource IDs are not distinct")
    return found


def reference(value: str | None, identifier: str) -> None:
    require(value is not None and value.lower() == "@" + identifier, "Incorrect compiled Cabessa resource reference")


def file_value(value: str) -> str:
    match = re.fullmatch(r"\(file\) (res/[^\s]+\.xml) type=XML", value)
    require(match is not None, "Cabessa drawable is not a compiled XML file")
    path = match[1]
    require(".." not in PurePosixPath(path).parts and "\\" not in path, "Unsafe compiled resource path")
    return path


def vector(root: Node, legacy: bool, background_id: str) -> None:
    require(root.name == "vector", "Expected Cabessa vector drawable")
    require(set(root.attrs) == {"android:width", "android:height", "android:viewportWidth", "android:viewportHeight"},
            "Unexpected vector transformations, tint or attributes")
    dimension, viewport = ("48", "40") if legacy else ("108", "108")
    for key in ("width", "height"):
        number(root.attrs.get("android:" + key), dimension, "dp")
    for key in ("viewportWidth", "viewportHeight"):
        number(root.attrs.get("android:" + key), viewport)
    require(len(root.children) == (2 if legacy else 1), "Unexpected Cabessa vector path count")
    if legacy:
        background = root.children[0]
        require(background.name == "path" and not background.children
                and set(background.attrs) == {"android:fillColor", "android:pathData"}, "Changed legacy icon background")
        reference(background.attrs.get("android:fillColor"), background_id)
        geometry(background.attrs.get("android:pathData"), LEGACY_BACKGROUND_PATH)
    mark = root.children[-1]
    require(mark.name == "path" and not mark.children and set(mark.attrs) == {
        "android:fillColor", "android:pathData", "android:strokeColor", "android:strokeWidth", "android:strokeLineCap"
    }, "Unexpected Cabessa C path attributes")
    require(mark.attrs.get("android:fillColor", "").lower() == "#00000000"
            and mark.attrs.get("android:strokeColor", "").lower() == "#ffffffff", "Changed Cabessa C colors")
    require(integer(mark.attrs.get("android:strokeLineCap")) == 1, "Cabessa C stroke cap is not round")
    number(mark.attrs.get("android:strokeWidth"), "3.5" if legacy else "6.3")
    geometry(mark.attrs.get("android:pathData"), LEGACY_MARK_PATH if legacy else FOREGROUND_PATH)


def adaptive(root: Node, monochrome: bool, background_id: str, foreground_id: str) -> None:
    require(root.name == "adaptive-icon" and not root.attrs, "Changed Cabessa adaptive icon root")
    expected = ["background", "foreground"] + (["monochrome"] if monochrome else [])
    require([child.name for child in root.children] == expected, "Missing, duplicate or reordered adaptive icon layers")
    for child in root.children:
        require(not child.children and set(child.attrs) == {"android:drawable"}, "Changed adaptive icon layer")
        reference(child.attrs.get("android:drawable"), background_id if child.name == "background" else foreground_id)


def check_branding(resources: str, manifest: str, read_xml: Callable[[str], str]) -> dict:
    table = resource_table(resources)
    background_id, foreground_id, launcher_id = (table[name]["id"] for name in (BACKGROUND, FOREGROUND, LAUNCHER))
    require(table[BACKGROUND]["configs"] == {"": BLUE}, "Changed or configuration-dependent Cabessa blue")
    require(set(table[FOREGROUND]["configs"]) == {""}, "Unexpected Cabessa foreground configuration")
    foreground_path = file_value(table[FOREGROUND]["configs"][""])
    vector(xml_tree(read_xml(foreground_path)), False, background_id)

    tree = xml_tree(manifest)
    require(tree.name == "manifest" and string(tree.attrs.get("package")) == "com.dvircab.social", "Unexpected APK package")
    applications = [node for node in tree.children if node.name == "application"]
    require(len(applications) == 1, "Missing or duplicate manifest application")
    sdk = [node for node in tree.children if node.name == "uses-sdk"]
    require(len(sdk) <= 1, "Duplicate SDK declarations")
    min_sdk = integer(sdk[0].attrs.get("android:minSdkVersion")) if sdk else 1
    app = applications[0]
    component_labels = []

    def component(node: Node, name: str) -> None:
        reference(node.attrs.get("android:icon"), launcher_id)
        reference(node.attrs.get("android:roundIcon"), launcher_id)
        label = string(node.attrs.get("android:label"))
        require(label == "Cabessa Social", "Launcher label is not Cabessa Social")
        component_labels.append({"type": node.name, "name": name, "label": label})

    component(app, "application")
    launcher_names: set[str] = set()
    for node in app.children:
        if node.name not in {"activity", "activity-alias"}:
            continue
        filters = [child for child in node.children if child.name == "intent-filter"]
        launchable = any(string(child.attrs.get("android:name")) == "android.intent.category.LAUNCHER"
                         for intent_filter in filters for child in intent_filter.children if child.name == "category")
        if launchable:
            name = string(node.attrs.get("android:name"))
            require(bool(name) and name not in launcher_names, "Duplicate or empty launcher component")
            launcher_names.add(name)
            component(node, name)
    require(bool(launcher_names), "No launcher component was verified")

    configs = table[LAUNCHER]["configs"]
    require("anydpi-v33" in configs, "Missing Android 13 monochrome launcher variant")
    require(set(configs) <= {"anydpi", "anydpi-v21", "anydpi-v26", "anydpi-v33"},
            "Unexpected launcher qualifier can override the Cabessa icon")
    require(not ({"anydpi", "anydpi-v21"} <= set(configs)), "Duplicate baseline launcher variants")
    legacy = False
    adaptive_baseline = False
    emitted_files = [foreground_path]
    for config, value in configs.items():
        path = file_value(value)
        require(path not in emitted_files, "Different launcher variants alias the same compiled XML")
        emitted_files.append(path)
        root = xml_tree(read_xml(path))
        if config == "anydpi-v33":
            adaptive(root, True, background_id, foreground_id)
        elif config == "anydpi-v26":
            adaptive(root, False, background_id, foreground_id)
            adaptive_baseline = True
        elif root.name == "vector":
            vector(root, True, background_id)
            legacy = True
        else:
            require(config == "anydpi" and min_sdk >= 26 and "anydpi-v26" not in configs,
                    "Adaptive baseline is invalid for the supported minimum SDK")
            adaptive(root, False, background_id, foreground_id)
            adaptive_baseline = True
    require(adaptive_baseline, "Missing the Android 8 adaptive icon")
    require(legacy or min_sdk >= 26, "Missing legacy fallback below Android 8")
    require(len(configs) == (3 if legacy else 2), "Incomplete or redundant launcher configuration set")
    return {
        "passed": True,
        "scope": "Actual compiled launcher resources and manifest; no installation or launcher rendering",
        "resource_ids": {name: table[name]["id"] for name in sorted(table)},
        "configurations": {name: table[name]["configs"] for name in sorted(table)},
        "min_sdk": min_sdk,
        "legacy_fallback_emitted": legacy,
        "launcher_component_count": len(launcher_names),
        "components": component_labels,
        "compiled_xml_files": emitted_files,
    }


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def verify(apk: Path, aapt2: Path) -> dict:
    require(apk.is_file(), "APK is missing")
    require(aapt2.is_file() and os.access(aapt2, os.X_OK), "SDK aapt2 is unavailable")
    before = sha256(apk)
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)), "APK has duplicate ZIP entries")
        require("resources.arsc" in names and "AndroidManifest.xml" in names, "APK lacks compiled resources")

        def dump(*arguments: str) -> str:
            result = subprocess.run([str(aapt2), "dump", *arguments], capture_output=True, text=True, timeout=60)
            require(result.returncode == 0, "aapt2 could not read emitted resources: " + result.stderr[-1000:])
            require(len(result.stdout) <= 64 * 1024 * 1024, "Resource dump exceeds the verification bound")
            return result.stdout

        def read_xml(path: str) -> str:
            require(path in names, "Referenced compiled icon file is absent: " + path)
            return dump("xmltree", str(apk), "--file", path)

        receipt = check_branding(dump("resources", str(apk)), read_xml("AndroidManifest.xml"), read_xml)
        receipt["compiled_xml_sha256"] = {
            path: hashlib.sha256(archive.read(path)).hexdigest() for path in receipt["compiled_xml_files"]
        }
    require(sha256(apk) == before, "APK changed during launcher verification")
    receipt["apk_sha256"] = before
    return receipt


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--aapt2", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.output:
        require(args.output.resolve() != args.apk.resolve(), "Receipt output cannot overwrite the APK")
        args.output.unlink(missing_ok=True)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    aapt2 = args.aapt2 or (Path(sdk) / "build-tools" / os.environ.get("CABESSA_BUILD_TOOLS_VERSION", "35.0.0") / "aapt2" if sdk else None)
    require(aapt2 is not None, "Pass --aapt2 or set ANDROID_HOME/ANDROID_SDK_ROOT")
    report = json.dumps(verify(args.apk, aapt2), indent=2) + "\n"
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(report)
    print(report, end="")


if __name__ == "__main__":
    main()
