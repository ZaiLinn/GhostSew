"""Check Music preference declarations against the merged English resources after a build."""
import argparse
import re
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
MUSIC = ROOT / "app/src/main/java/io/github/nexalloy/morphe/music"
VALUES = ROOT / "morphe-patches/patches/src/main/resources/addresources/values"
PREFERENCE = re.compile(
    r'\b(Switch|Text|List)Preference\(\s*(?:key\s*=\s*)?"(morphe_\w+)"([^)]*)'
)


def resources(path):
    return {node.attrib["name"]: node for node in ElementTree.parse(path).getroot()
            if "name" in node.attrib}


def items(node):
    return [item.text for item in node.findall("item")]


def check(variant):
    generated = ROOT / f"app/build/generated/res/generateStrings{variant}/values"
    if not (generated / "arrays.xml").is_file():
        raise SystemExit(f"Generate resources with ./gradlew :app:assemble{variant} first")
    strings = resources(generated / "strings.xml")
    arrays = resources(generated / "arrays.xml")
    # Music may reuse shared choices, but never use the YouTube list as its source.
    expected = {}
    for folder in ("shared", "shared-youtube", "music"):
        path = VALUES / folder / "arrays.xml"
        if path.exists():
            expected.update(resources(path))

    seen = set()
    errors = []
    lists = 0
    for file in sorted(MUSIC.rglob("*.kt")):
        source = re.sub(r"(?m)^\s*//.*", "", file.read_text())
        for kind, key, args in PREFERENCE.findall(source):
            if key in seen:
                errors.append(f"{key}: duplicate preference")
            seen.add(key)
            overrides = dict(re.findall(r'(\w+Key)\s*=\s*"(\w+)"', args))
            title = overrides.get("titleKey", key + "_title")
            if title not in strings and "titleKey = null" not in args:
                errors.append(f"{key}: missing title {title}")
            summary = overrides.get("summaryKey")
            if summary is None and "summary = true" in args:
                summary = key + "_summary"
            if summary and summary not in strings:
                errors.append(f"{key}: missing summary {summary}")
            if kind != "List":
                continue
            lists += 1
            labels = overrides.get("entriesKey", key + "_entries")
            values = overrides.get("entryValuesKey", key + "_entry_values")
            for name in (labels, values):
                original = name.removesuffix("_music")
                if name not in arrays or original not in expected or items(arrays[name]) != items(expected[original]):
                    errors.append(f"{key}: missing or mismatched Music array {name}")
            if labels not in arrays or values not in arrays:
                continue
            choices = items(arrays[values])
            names = []
            for label in items(arrays[labels]):
                if label and label.startswith("@string/"):
                    resource = strings.get(label[8:])
                    label = resource.text if resource is not None else None
                if not label:
                    errors.append(f"{key}: empty or missing label")
                names.append(label)
            if not choices or len(names) != len(choices) or len(set(choices)) != len(choices):
                errors.append(f"{key}: mismatched labels or duplicate choices")
            if key == "morphe_change_start_page" and list(zip(names, choices)) != [
                ("Default", "DEFAULT"), ("Home", "HOME"), ("Library", "LIBRARY")
            ]:
                errors.append(f"{key}: unexpected start pages")
    for name, node in resources(VALUES / "music/strings.xml").items():
        if name.startswith(("morphe_music_export_download_", "morphe_music_download_",
                            "morphe_music_external_downloader_")):
            if name not in strings or strings[name].text != node.text:
                errors.append(f"{name}: missing or replaced Music download string")
    if "morphe_change_start_page" not in seen:
        errors.append("Missing Music start page preference")
    print(f"{variant}: {len(seen)} literal switch, text and list keys, {lists} lists")
    if errors:
        raise SystemExit("\n".join(errors))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--variant", choices=["Debug", "Release", "FastRelease"], default="Debug")
    check(parser.parse_args().variant)
