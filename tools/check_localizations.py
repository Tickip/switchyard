#!/usr/bin/env python3
"""Check Android locale resource coverage and positional format/plural parity."""
from collections import Counter
from pathlib import Path
import argparse
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SOURCE_DIRS = (
    Path("android/app/src/main/res/values"),
    Path("android/app/src/github/res/values"),
)
RESOURCE_TYPES = {"string", "plurals", "string-array"}
FORMATS = re.compile(r"%(?:%|n|(?:[0-9]+\$)?[-#+ 0,(<]*[0-9]*(?:\.[0-9]+)?[tT]?[a-zA-Z])")
QUANTITIES = {"zero", "one", "two", "few", "many", "other"}


def arguments(node):
    return Counter(FORMATS.findall("".join(node.itertext())))


def catalog(root, label):
    result = {}
    for node in root:
        if node.tag not in RESOURCE_TYPES:
            continue
        name = node.get("name")
        if name in result:
            raise ValueError(f"{label}: duplicate resource {name}")
        result[name] = node
    return result


def plural_items(node, errors, label):
    result = {}
    for item in node:
        quantity = item.get("quantity")
        if item.tag != "item" or quantity not in QUANTITIES or quantity in result:
            errors.append(f"{label}: invalid/duplicate plural {quantity}")
        else:
            result[quantity] = item
    return result


def compare(default_root, translated_root, locale):
    errors = []
    default = catalog(default_root, "default")
    translated = catalog(translated_root, locale)
    expected = {name for name, node in default.items() if node.get("translatable") != "false"}
    for name in sorted(expected - translated.keys()):
        errors.append(f"missing {name}")
    for name in sorted(translated.keys() - expected):
        errors.append(f"unexpected/nontranslatable {name}")
    for name in sorted(expected & translated.keys()):
        base, text = default[name], translated[name]
        if base.tag != text.tag:
            errors.append(f"{name}: expected {base.tag}, found {text.tag}")
        elif base.tag == "string":
            if arguments(base) != arguments(text):
                errors.append(f"{name}: format arguments differ: {arguments(base)} != {arguments(text)}")
            if not "".join(text.itertext()).strip():
                errors.append(f"{name}: empty translation")
        elif base.tag == "string-array":
            source = list(base)
            target = list(text)
            if len(source) != len(target):
                errors.append(f"{name}: array length differs: {len(source)} != {len(target)}")
            for index, (original, item) in enumerate(zip(source, target)):
                if original.tag != "item" or item.tag != "item":
                    errors.append(f"{name}[{index}]: expected item")
                elif arguments(original) != arguments(item):
                    errors.append(f"{name}[{index}]: format arguments differ")
                else:
                    initial = "".join(original.itertext()).strip()
                    translated_value = "".join(item.itertext()).strip()
                    if not translated_value:
                        errors.append(f"{name}[{index}]: empty translation")
                    # Resource references frequently back stable enum/action order.
                    # Preserve the referenced identity, not a translated literal.
                    if initial.startswith("@") and initial != translated_value:
                        errors.append(f"{name}[{index}]: resource reference differs")
        else:
            source = plural_items(base, errors, name + " (default)")
            target = plural_items(text, errors, name + " (" + locale + ")")
            required = {"other", "one"} if locale == "es" else {"other"}
            if not required <= target.keys():
                errors.append(f"{name}: missing plural quantities {sorted(required - target.keys())}")
            for quantity, item in target.items():
                source_item = source.get(quantity, source.get("other"))
                if source_item is None or arguments(source_item) != arguments(item):
                    errors.append(f"{name}.{quantity}: format arguments differ")
                if not "".join(item.itertext()).strip():
                    errors.append(f"{name}.{quantity}: empty translation")
    return errors, len(expected)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--locale", default="es", help="Android qualifier suffix, e.g. es or b+pt+BR")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9+_-]+", args.locale):
        parser.error("invalid locale qualifier")
    count = 0
    failures = []
    # Android permits these resources in any values XML filename.
    # Keep corresponding source/translation filenames aligned for review.
    for directory in SOURCE_DIRS:
        for source in sorted((ROOT / directory).glob("*.xml")):
            target = source.parent.with_name("values-" + args.locale) / source.name
            try:
                base = ET.parse(source).getroot()
                if not any(node.tag in RESOURCE_TYPES and node.get("translatable") != "false" for node in base):
                    if not target.exists():
                        continue
                translated = ET.parse(target).getroot()
                errors, checked = compare(base, translated, args.locale)
                count += checked
                failures.extend(f"{target.relative_to(ROOT)}: {error}" for error in errors)
            except (OSError, ET.ParseError, ValueError) as error:
                failures.append(f"{target.relative_to(ROOT)}: {error}")
    if failures:
        print("\n".join(failures), file=sys.stderr)
        return 1
    print(f"{args.locale}: {count} translatable resources match keys, format arguments, arrays and plural requirements")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
