#!/usr/bin/env python3
"""Targeted old-vs-new APK diff and R8 relocation finder for GhostSew upgrades.

Instead of dumping an entire 250 MB APK's DEX files, this script pre-filters DEX
entries by raw bytes and inspects only the relevant classes, methods, strings, or
resources across two APK/APKS/APKM releases.
"""

from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass, field
import difflib
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import zipfile

# Reuse aapt2 discovery and split-bundle helpers from triage_apk.
sys.path.insert(0, str(Path(__file__).resolve().parent))
import triage_apk


@dataclass
class MethodSignature:
    owner: str
    name: str
    descriptor: str
    access: str
    strings: list[str] = field(default_factory=list)
    invokes: list[str] = field(default_factory=list)
    fields: list[str] = field(default_factory=list)
    instructions: list[str] = field(default_factory=list)

    @property
    def full_descriptor(self) -> str:
        return f"{self.owner}->{self.name}{self.descriptor}"


@dataclass
class ClassSummary:
    descriptor: str
    superclass: str
    interfaces: list[str]
    fields: list[str]
    methods: dict[str, MethodSignature]


def to_dex_descriptor(class_name: str) -> str:
    text = class_name.strip()
    if text.startswith("L") and text.endswith(";"):
        return text
    return "L" + text.replace(".", "/") + ";"


def open_apk_zip(path: Path) -> tuple[zipfile.ZipFile, Path | None]:
    """Open an APK zip, extracting base.apk from split bundles if necessary."""
    if not triage_apk.is_split_bundle(path):
        return zipfile.ZipFile(path, "r"), None
    tmp = tempfile.NamedTemporaryFile(prefix="ghostsew-diff-", suffix=".apk", delete=False)
    tmp_path = Path(tmp.name)
    tmp.close()
    try:
        triage_apk.extract_base_apk_to(path, tmp_path)
        return zipfile.ZipFile(tmp_path, "r"), tmp_path
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def load_androguard_dex():
    try:
        from loguru import logger  # type: ignore
        logger.remove()
    except Exception:
        pass
    try:
        from androguard.core.dex import DEX  # type: ignore
    except ImportError as exc:
        raise RuntimeError(
            "androguard is required for DEX inspection (install with: pip install androguard)"
        ) from exc
    return DEX


STRING_INSTR_RE = re.compile(r'"((?:[^"\\]|\\.)*)"')
MEMBER_REF_RE = re.compile(r"(L[^;,\s]+;->[^\s,]+)")


def extract_method_signature(cls_name: str, method, capture_instructions: bool = False) -> MethodSignature:
    strings: list[str] = []
    invokes: list[str] = []
    fields: list[str] = []
    instructions: list[str] = []
    seen_s: set[str] = set()
    seen_i: set[str] = set()
    seen_f: set[str] = set()

    for ins in method.get_instructions():
        op = ins.get_name()
        out = ins.get_output()
        if capture_instructions:
            instructions.append(f"{op} {out}")
        if op.startswith("const-string"):
            m = STRING_INSTR_RE.search(out)
            if m:
                val = m.group(1)
                if val not in seen_s:
                    seen_s.add(val)
                    strings.append(val)
        elif op.startswith("invoke-"):
            m = MEMBER_REF_RE.search(out)
            if m:
                ref = m.group(1)
                if ref not in seen_i:
                    seen_i.add(ref)
                    invokes.append(ref)
        elif op.startswith(("iget", "iput", "sget", "sput")):
            m = MEMBER_REF_RE.search(out)
            if m:
                ref = m.group(1)
                if ref not in seen_f:
                    seen_f.add(ref)
                    fields.append(ref)

    return MethodSignature(
        owner=cls_name,
        name=method.get_name(),
        descriptor=method.get_descriptor(),
        access=method.get_access_flags_string(),
        strings=strings,
        invokes=invokes,
        fields=fields,
        instructions=instructions,
    )


def read_dex_string(raw: bytes, string_ids_off: int, idx: int) -> bytes:
    """Read raw MUTF-8 bytes for string_ids[idx] from a DEX image."""
    str_data_off = struct.unpack_from("<I", raw, string_ids_off + idx * 4)[0]
    pos = str_data_off
    # Skip ULEB128 UTF-16 code-unit length
    while raw[pos] & 0x80:
        pos += 1
    pos += 1
    end = raw.index(0, pos)
    return raw[pos:end]


def dex_defines_class(raw: bytes, class_desc: str) -> bool:
    """Fast pure-Python check whether a DEX file defines class_desc in class_defs."""
    target = class_desc.encode("utf-8")
    if (target + b"\x00") not in raw or len(raw) < 112 or not raw.startswith(b"dex\n"):
        return False
    str_size, str_off, type_size, type_off = struct.unpack_from("<4I", raw, 56)
    cls_size, cls_off = struct.unpack_from("<2I", raw, 96)

    # Binary search sorted string_ids table for target descriptor.
    lo, hi = 0, str_size - 1
    target_str_idx = -1
    while lo <= hi:
        mid = (lo + hi) // 2
        val = read_dex_string(raw, str_off, mid)
        if val == target:
            target_str_idx = mid
            break
        if val < target:
            lo = mid + 1
        else:
            hi = mid - 1
    if target_str_idx < 0:
        return False

    # Binary search sorted type_ids table for target_str_idx.
    lo, hi = 0, type_size - 1
    target_type_idx = -1
    while lo <= hi:
        mid = (lo + hi) // 2
        sidx = struct.unpack_from("<I", raw, type_off + mid * 4)[0]
        if sidx == target_str_idx:
            target_type_idx = mid
            break
        if sidx < target_str_idx:
            lo = mid + 1
        else:
            hi = mid - 1
    if target_type_idx < 0:
        return False

    # Scan class_defs (32 bytes per entry, class_idx is first uint32).
    for i in range(cls_size):
        if struct.unpack_from("<I", raw, cls_off + i * 32)[0] == target_type_idx:
            return True
    return False


class ApkDexIndex:
    """Lazy, cached access to DEX entries in an APK zip."""

    def __init__(self, apk_zip: zipfile.ZipFile):
        self.apk_zip = apk_zip
        self.dex_entries = sorted(n for n in apk_zip.namelist() if n.endswith(".dex"))
        self._raw: dict[str, bytes] = {}
        self._parsed: dict[str, object] = {}

    def raw(self, entry: str) -> bytes:
        data = self._raw.get(entry)
        if data is None:
            data = self.apk_zip.read(entry)
            self._raw[entry] = data
        return data

    def dex(self, entry: str):
        parsed = self._parsed.get(entry)
        if parsed is None:
            DEX = load_androguard_dex()
            parsed = DEX(self.raw(entry))
            self._parsed[entry] = parsed
        return parsed


def find_class_in_apk(
    apk_index: ApkDexIndex,
    class_desc: str,
    capture_instructions: bool = False,
) -> ClassSummary | None:
    for entry in apk_index.dex_entries:
        raw = apk_index.raw(entry)
        if not dex_defines_class(raw, class_desc):
            continue
        dex = apk_index.dex(entry)
        for cls in dex.get_classes():
            if cls.get_name() != class_desc:
                continue
            fields = sorted(f"{f.get_name()}:{f.get_descriptor()}" for f in cls.get_fields())
            methods: dict[str, MethodSignature] = {}
            for m in cls.get_methods():
                sig = extract_method_signature(class_desc, m, capture_instructions=capture_instructions)
                methods[f"{sig.name}{sig.descriptor}"] = sig
            return ClassSummary(
                descriptor=class_desc,
                superclass=cls.get_superclassname() or "",
                interfaces=list(cls.get_interfaces() or []),
                fields=fields,
                methods=methods,
            )
    return None


def find_methods_by_strings(
    apk_index: ApkDexIndex,
    needles: list[str],
    require_all: bool = False,
    exact_string: bool = False,
    capture_instructions: bool = False,
) -> list[MethodSignature]:
    encoded = [
        (s.encode("utf-8") + b"\x00") if exact_string else s.encode("utf-8")
        for s in needles
        if s
    ]
    if not encoded:
        return []
    matches: list[MethodSignature] = []
    for entry in apk_index.dex_entries:
        raw = apk_index.raw(entry)
        if require_all:
            if not all(b in raw for b in encoded):
                continue
        elif not any(b in raw for b in encoded):
            continue
        dex = apk_index.dex(entry)
        dex_strings = dex.get_strings()
        needle_patterns: list[list[bytes]] = []
        for needle in needles:
            pats = [
                struct.pack("<H", sid) if sid <= 0xFFFF else struct.pack("<I", sid)
                for sid, text in enumerate(dex_strings)
                if (text == needle if exact_string else needle in text)
            ]
            needle_patterns.append(pats)
        if require_all and any(not pats for pats in needle_patterns):
            continue
        all_pats = [pat for pats in needle_patterns for pat in pats]
        if not all_pats:
            continue
        pat_regex = re.compile(b"|".join(re.escape(p) for p in all_pats))

        for cls in dex.get_classes():
            cls_name = cls.get_name()
            for m in cls.get_methods():
                code = m.get_code()
                if code is None:
                    continue
                raw_bc = code.get_bc().get_raw()
                if pat_regex.search(raw_bc) is None:
                    continue
                found_strings: set[str] = set()
                for ins in m.get_instructions():
                    if ins.get_name().startswith("const-string"):
                        out = ins.get_output()
                        for needle in needles:
                            if needle in out:
                                found_strings.add(needle)
                hit = (len(found_strings) == len(needles)) if require_all else bool(found_strings)
                if hit:
                    matches.append(
                        extract_method_signature(cls_name, m, capture_instructions=capture_instructions)
                    )
    return matches


def score_candidate(old_method: MethodSignature, candidate: MethodSignature) -> tuple[float, list[str], list[str]]:
    """Score similarity between a missing old method and a candidate in the new APK."""
    old_strings = {s for s in old_method.strings if len(s) >= 3}
    cand_strings = {s for s in candidate.strings if len(s) >= 3}
    shared_strings = sorted(old_strings & cand_strings)

    # Filter out ultra-common Java/Kotlin runtime calls so domain invokes weigh more.
    boring_prefixes = ("Ljava/lang/Object;", "Ljava/lang/StringBuilder;", "Lkotlin/jvm/internal/Intrinsics;")
    old_invokes = {i for i in old_method.invokes if not i.startswith(boring_prefixes)}
    cand_invokes = {i for i in candidate.invokes if not i.startswith(boring_prefixes)}
    shared_invokes = sorted(old_invokes & cand_invokes)

    string_score = (
        len(shared_strings) / max(1, len(old_strings | cand_strings)) if old_strings else 0.0
    )
    invoke_score = (
        len(shared_invokes) / max(1, len(old_invokes | cand_invokes)) if old_invokes else 0.0
    )
    desc_bonus = 0.2 if old_method.descriptor == candidate.descriptor else 0.0
    name_bonus = 0.1 if old_method.name == candidate.name else 0.0
    score = 0.5 * string_score + 0.35 * invoke_score + desc_bonus + name_bonus
    return round(score, 4), shared_strings, shared_invokes


def select_rare_anchors(strings: list[str], apk_index: ApkDexIndex, limit: int = 3) -> list[str]:
    """Pick the rarest exact string anchors across the target APK's DEX files."""
    candidates = sorted({s for s in strings if len(s) >= 4}, key=len, reverse=True)
    ranked: list[tuple[int, int, str]] = []
    for s in candidates:
        token = s.encode("utf-8") + b"\x00"
        dex_hits = sum(1 for entry in apk_index.dex_entries if token in apk_index.raw(entry))
        if dex_hits > 0:
            ranked.append((dex_hits, -len(s), s))
    ranked.sort()
    if not ranked:
        return []
    # Avoid letting a common string pull dozens of unrelated DEX files into androguard
    # when we already have a selective anchor.
    min_hits = ranked[0][0]
    cap = max(min_hits + 2, 4)
    selective = [s for hits, _, s in ranked if hits <= cap]
    return (selective or [ranked[0][2]])[:limit]


def find_relocation_candidates(
    old_method: MethodSignature,
    new_apk_index: ApkDexIndex,
    limit: int = 5,
) -> list[dict[str, object]]:
    """Locate probable renamed/inlined counterparts in new_apk using rarest string anchors."""
    anchors = select_rare_anchors(old_method.strings, new_apk_index, limit=3)
    if not anchors:
        return []
    candidates = find_methods_by_strings(new_apk_index, anchors, require_all=False, exact_string=True)
    scored: list[dict[str, object]] = []
    for cand in candidates:
        score, shared_s, shared_i = score_candidate(old_method, cand)
        if score <= 0:
            continue
        scored.append(
            {
                "score": score,
                "descriptor": cand.full_descriptor,
                "access": cand.access,
                "shared_strings": shared_s[:6],
                "shared_invokes": shared_i[:6],
            }
        )
    scored.sort(key=lambda item: item["score"], reverse=True)
    return scored[:limit]


RESOURCE_LINE_RE = re.compile(r"resource\s+(0x[0-9a-fA-F]+)\s+([^\s]+)")


def parse_aapt2_resources(output: str) -> dict[str, str]:
    """Return mapping of resource name (e.g. id/main_drawer_donate_container) -> hex ID."""
    mapping: dict[str, str] = {}
    for match in RESOURCE_LINE_RE.finditer(output):
        res_id, res_name = match.group(1), match.group(2)
        mapping[res_name] = res_id
    return mapping


def diff_resources(
    old_path: Path,
    new_path: Path,
    patterns: list[str],
    aapt2_path: Path,
) -> list[dict[str, object]]:
    def dump(apk: Path) -> dict[str, str]:
        apk_zip, tmp = open_apk_zip(apk)
        apk_zip.close()
        target = tmp if tmp else apk
        try:
            proc = subprocess.run(
                [str(aapt2_path), "dump", "resources", str(target)],
                capture_output=True,
                text=True,
                check=False,
            )
            if proc.returncode != 0:
                raise RuntimeError(f"aapt2 dump resources failed on {apk}: {proc.stderr.strip()}")
            return parse_aapt2_resources(proc.stdout)
        finally:
            if tmp:
                tmp.unlink(missing_ok=True)

    old_res = dump(old_path)
    new_res = dump(new_path)
    old_by_id = {v.lower(): k for k, v in old_res.items()}
    new_by_id = {v.lower(): k for k, v in new_res.items()}

    results: list[dict[str, object]] = []
    for pat in patterns:
        lower = pat.lower()
        if lower.startswith("0x"):
            results.append(
                {
                    "query": pat,
                    "old_name": old_by_id.get(lower),
                    "new_name": new_by_id.get(lower),
                    "status": "same" if old_by_id.get(lower) == new_by_id.get(lower) else "drifted",
                }
            )
        else:
            matched_names = sorted({k for k in (old_res.keys() | new_res.keys()) if lower in k.lower()})
            for name in matched_names:
                oid = old_res.get(name)
                nid = new_res.get(name)
                if oid == nid:
                    status = "unchanged"
                elif oid is None:
                    status = "added"
                elif nid is None:
                    status = "removed"
                else:
                    status = "id_changed"
                results.append(
                    {"query": pat, "name": name, "old_id": oid, "new_id": nid, "status": status}
                )
    return results


def summarize_class_diff(
    old_cls: ClassSummary | None,
    new_cls: ClassSummary | None,
    method_filters: list[str],
    new_apk_index: ApkDexIndex,
    disasm: bool = False,
    limit: int = 5,
    max_diff_lines: int = 60,
) -> dict[str, object]:
    out: dict[str, object] = {
        "old_found": old_cls is not None,
        "new_found": new_cls is not None,
        "class": (old_cls or new_cls).descriptor if (old_cls or new_cls) else "",
    }
    if old_cls is None:
        return out
    if new_cls is None:
        out["status"] = "class_missing_in_new"
        candidates: dict[str, list[dict[str, object]]] = {}
        for key, method in old_cls.methods.items():
            if method_filters and method.name not in method_filters:
                continue
            found = find_relocation_candidates(method, new_apk_index, limit=limit)
            if found:
                candidates[key] = found
        out["relocation_candidates"] = candidates
        return out

    old_fields, new_fields = set(old_cls.fields), set(new_cls.fields)
    out["superclass_changed"] = old_cls.superclass != new_cls.superclass
    out["old_superclass"] = old_cls.superclass
    out["new_superclass"] = new_cls.superclass
    out["removed_fields"] = sorted(old_fields - new_fields)
    out["added_fields"] = sorted(new_fields - old_fields)

    method_reports: list[dict[str, object]] = []
    all_keys = sorted(old_cls.methods.keys() | new_cls.methods.keys())
    for key in all_keys:
        om = old_cls.methods.get(key)
        nm = new_cls.methods.get(key)
        mname = (om or nm).name  # type: ignore[union-attr]
        if method_filters and mname not in method_filters:
            continue
        if om and nm:
            old_s, new_s = set(om.strings), set(nm.strings)
            old_i, new_i = set(om.invokes), set(nm.invokes)
            entry: dict[str, object] = {
                "method": key,
                "status": "unchanged" if (old_s == new_s and old_i == new_i) else "modified",
                "removed_strings": sorted(old_s - new_s),
                "added_strings": sorted(new_s - old_s),
                "removed_invokes": sorted(old_i - new_i),
                "added_invokes": sorted(new_i - old_i),
            }
            if disasm and om.instructions != nm.instructions:
                diff = list(
                    difflib.unified_diff(
                        om.instructions,
                        nm.instructions,
                        fromfile="old",
                        tofile="new",
                        lineterm="",
                        n=2,
                    )
                )
                entry["disasm_diff"] = diff[:max_diff_lines]
            method_reports.append(entry)
        elif om and not nm:
            same_name_new = [k for k, m in new_cls.methods.items() if m.name == om.name]
            method_reports.append(
                {
                    "method": key,
                    "status": "removed_or_signature_changed",
                    "same_name_in_new": same_name_new,
                    "relocation_candidates": find_relocation_candidates(om, new_apk_index, limit=limit),
                }
            )
        elif nm and not om:
            method_reports.append({"method": key, "status": "added"})

    out["methods"] = method_reports
    return out


def format_diff_output(payload: dict[str, object]) -> str:
    lines: list[str] = []
    lines.append(f"=== APK Target Diff ===")
    lines.append(f"Old: {payload['old_apk']}")
    lines.append(f"New: {payload['new_apk']}")

    for cls_rep in payload.get("classes", []):  # type: ignore[union-attr]
        lines.append("")
        lines.append(f"-- Class {cls_rep.get('class') or cls_rep.get('query')} --")
        if not cls_rep.get("old_found"):
            lines.append("  Not found in old APK.")
            continue
        if not cls_rep.get("new_found"):
            lines.append("  MISSING in new APK. Relocation candidates:")
            relocs = cls_rep.get("relocation_candidates") or {}
            if not relocs:
                lines.append("    (no string-anchor candidates found)")
            for mkey, cands in relocs.items():
                lines.append(f"  Old method: {mkey}")
                for c in cands:
                    lines.append(
                        f"    [{c['score']:.2f}] {c['descriptor']} "
                        f"(strings={len(c['shared_strings'])}, invokes={len(c['shared_invokes'])})"
                    )
            continue
        if cls_rep.get("superclass_changed"):
            lines.append(
                f"  Superclass: {cls_rep['old_superclass']} -> {cls_rep['new_superclass']}"
            )
        if cls_rep.get("removed_fields"):
            lines.append(f"  Removed fields: {', '.join(cls_rep['removed_fields'])}")
        if cls_rep.get("added_fields"):
            lines.append(f"  Added fields  : {', '.join(cls_rep['added_fields'])}")
        for m in cls_rep.get("methods", []):
            lines.append(f"  [{m['status']}] {m['method']}")
            if m.get("same_name_in_new"):
                lines.append(f"    same-name in new: {', '.join(m['same_name_in_new'])}")
            if m.get("removed_strings"):
                lines.append(f"    -strings: {m['removed_strings'][:5]}")
            if m.get("added_strings"):
                lines.append(f"    +strings: {m['added_strings'][:5]}")
            if m.get("removed_invokes"):
                lines.append(f"    -invokes: {m['removed_invokes'][:6]}")
            if m.get("added_invokes"):
                lines.append(f"    +invokes: {m['added_invokes'][:6]}")
            for c in m.get("relocation_candidates") or []:
                lines.append(f"    candidate [{c['score']:.2f}]: {c['descriptor']}")
            if m.get("disasm_diff"):
                for dl in m["disasm_diff"]:
                    lines.append(f"      {dl}")

    for s_rep in payload.get("strings", []):  # type: ignore[union-attr]
        lines.append("")
        lines.append(f'-- String "{s_rep["needle"]}" --')
        lines.append(f"  Old matches ({len(s_rep['old'])}):")
        for desc in s_rep["old"]:
            lines.append(f"    - {desc}")
        lines.append(f"  New matches ({len(s_rep['new'])}):")
        for desc in s_rep["new"]:
            lines.append(f"    + {desc}")

    res_list = payload.get("resources") or []
    if res_list:
        lines.append("")
        lines.append("-- Resources --")
        for r in res_list:
            if "name" in r:
                lines.append(f"  [{r['status']}] {r['name']}: {r['old_id']} -> {r['new_id']}")
            else:
                lines.append(f"  [{r['status']}] {r['query']}: {r['old_name']} -> {r['new_name']}")

    return "\n".join(lines) + "\n"


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("old_apk", type=Path, help="Previous APK / APKS / APKM")
    parser.add_argument("new_apk", type=Path, help="New APK / APKS / APKM")
    parser.add_argument("--class", dest="classes", action="append", default=[], help="Class name or L...; descriptor")
    parser.add_argument("--method", dest="methods", action="append", default=[], help="Filter method name(s) within --class")
    parser.add_argument("--string", dest="strings", action="append", default=[], help="Compare methods referencing this string")
    parser.add_argument("--resource", dest="resources", action="append", default=[], help="Compare resource name substring or 0x... ID")
    parser.add_argument("--disasm", action="store_true", help="Include unified instruction diff for modified methods")
    parser.add_argument("--limit", type=int, default=5, help="Max relocation candidates per missing method")
    parser.add_argument("--json", type=Path, dest="json_out", help="Write JSON report to this path")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)
    if not (args.classes or args.strings or args.resources):
        print("diff_apk_targets: specify at least one of --class, --string, or --resource", file=sys.stderr)
        return 2
    for path in (args.old_apk, args.new_apk):
        if not path.is_file():
            print(f"diff_apk_targets: file not found: {path}", file=sys.stderr)
            return 2

    payload: dict[str, object] = {
        "old_apk": str(args.old_apk),
        "new_apk": str(args.new_apk),
        "classes": [],
        "strings": [],
        "resources": [],
    }

    if args.classes or args.strings:
        old_zip, old_tmp = open_apk_zip(args.old_apk)
        new_zip, new_tmp = open_apk_zip(args.new_apk)
        try:
            old_index = ApkDexIndex(old_zip)
            new_index = ApkDexIndex(new_zip)
            for cls_query in args.classes:
                desc = to_dex_descriptor(cls_query)
                old_cls = find_class_in_apk(old_index, desc, capture_instructions=args.disasm)
                new_cls = find_class_in_apk(new_index, desc, capture_instructions=args.disasm)
                rep = summarize_class_diff(
                    old_cls,
                    new_cls,
                    args.methods,
                    new_index,
                    disasm=args.disasm,
                    limit=args.limit,
                )
                rep["query"] = cls_query
                payload["classes"].append(rep)  # type: ignore[union-attr]

            for needle in args.strings:
                old_hits = sorted(m.full_descriptor for m in find_methods_by_strings(old_index, [needle]))
                new_hits = sorted(m.full_descriptor for m in find_methods_by_strings(new_index, [needle]))
                payload["strings"].append({"needle": needle, "old": old_hits, "new": new_hits})  # type: ignore[union-attr]
        finally:
            old_zip.close()
            new_zip.close()
            if old_tmp:
                old_tmp.unlink(missing_ok=True)
            if new_tmp:
                new_tmp.unlink(missing_ok=True)

    if args.resources:
        aapt2 = triage_apk.find_sdk_tool("aapt2")
        if aapt2 is None:
            print("diff_apk_targets: aapt2 not found for --resource diff", file=sys.stderr)
            return 2
        payload["resources"] = diff_resources(args.old_apk, args.new_apk, args.resources, aapt2)

    print(format_diff_output(payload), end="")
    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
