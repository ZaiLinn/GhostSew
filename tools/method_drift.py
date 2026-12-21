"""Compare fingerprint method shapes across host versions and report behaviour drift.

The fingerprint baseline proves that a hook target still exists with the same
signature. It cannot show that the target's body stopped doing the work the patch
depends on. This module pairs the same fingerprint key across two host versions and
compares the measured method shapes.

Everything reported here is a static risk signal. A changed body means the structure
changed, and a changed structure can mean the behaviour changed. Neither proves that a
patch stopped working.
"""

from __future__ import annotations

import json
import re
from pathlib import Path

# Bump when the feature set or the normalisation changes. Data from two different
# versions is never compared.
METHOD_SHAPE_VERSION = 1

HIGH, MEDIUM, INFO = 3, 2, 1
SEVERITY_NAMES = {HIGH: "HIGH", MEDIUM: "MEDIUM", INFO: "INFO"}

# Every threshold lives here so a report can be explained without reading the rules.
THRESHOLDS = {
    # A body only counts as real work when it was long enough and actually did something.
    "high_min_old_instructions": 8,
    "high_min_old_business_ops": 2,
    # Callers that dropped to zero are only HIGH when the body degraded as well.
    "high_callers_min_old": 3,
    "high_shrink_ratio": 0.7,
    # MEDIUM
    "medium_callers_min_old": 1,
    "medium_callers_min_old_for_ratio": 5,
    "medium_callers_drop_ratio": 0.8,
    "medium_callers_min_abs_drop": 4,
    "medium_shrink_min_old": 20,
    "medium_shrink_ratio": 0.7,
    "medium_shrink_min_abs_drop": 15,
    "medium_branches_min_old": 3,
    "medium_invokes_min_old": 3,
    "medium_forwarder_min_old_instructions": 8,
    "medium_forwarder_min_old_business_ops": 2,
    "medium_fields_min_old": 3,
}

_TOKEN = re.compile(r"\d+|[A-Za-z]+")
_SHA256 = re.compile(r"[0-9a-f]{64}")


# ---------------------------------------------------------------- version ordering

def version_tokens(version):
    return _TOKEN.findall(version or "")


def compare_versions(left, right):
    """Return -1/0/1, or None when the order cannot be decided without guessing.

    Numeric segments compare numerically, so 9.10 is newer than 9.9. A version that is a
    prefix of another, or that mixes a number with a word at the same position, is not
    ordered at all.
    """
    a, b = version_tokens(left), version_tokens(right)
    if not a or not b:
        return None
    for x, y in zip(a, b):
        xd, yd = x.isdigit(), y.isdigit()
        if xd != yd:
            return None
        if xd:
            xi, yi = int(x), int(y)
        else:
            if x.lower() != y.lower():
                return None  # e.g. different release channels have no lexical ordering
            continue
        if xi != yi:
            return -1 if xi < yi else 1
    if len(a) != len(b):
        return None
    return 0


# ---------------------------------------------------------------- baseline loading

def load_baseline(path):
    """Return (data, None) for a usable baseline, or (None, reason)."""
    try:
        data = json.loads(Path(path).read_text())
    except (OSError, json.JSONDecodeError):
        return None, "unreadable"
    if not isinstance(data, dict):
        return None, "not_an_object"
    if data.get("schema") != 1:
        return None, "unsupported_schema"
    if not all(isinstance(data.get(k), str) and data[k] for k in ("app", "version")):
        return None, "missing_identity"
    if not isinstance(data.get("checks"), dict) or not data["checks"]:
        return None, "missing_checks"
    if not isinstance(data.get("sha256"), str) or not _SHA256.fullmatch(data["sha256"]):
        return None, "missing_sha256"
    for key, targets in data["checks"].items():
        if isinstance(targets, dict) and targets.get("skip") in (
                "version", "target_app", "optional_empty", "skip_test"):
            continue
        if not key or not isinstance(targets, list) or not targets or not all(
                isinstance(d, str) and d for d in targets):
            return None, "invalid_checks"
    return data, None


def select_reference(app, current_version, root, explicit=None):
    """Pick the newest trusted baseline that is older than [current_version]."""
    result = {
        "version": None,
        "path": None,
        "reason": None,
        "downgrade": False,
        "skipped": [],
    }
    directory = Path(root) / app
    if not directory.is_dir():
        result["reason"] = "no_baseline_for_host"
        return result

    older, newer, unorderable = [], [], []
    for path in sorted(directory.glob("*.json")):
        data, error = load_baseline(path)
        if data is None:
            result["skipped"].append(f"{path.name}: {error}")
            continue
        if data["app"] != app:
            result["skipped"].append(f"{path.name}: host_mismatch")
            continue
        version = data["version"]
        if path.stem != re.sub(r"[^A-Za-z0-9._-]", "_", version):
            result["skipped"].append(f"{path.name}: version_mismatch")
            continue
        if version == current_version:
            # A version is never compared with itself.
            continue
        order = compare_versions(current_version, version)
        if order is None:
            unorderable.append(version)
            continue
        if order > 0:
            older.append((version, path))
        elif order < 0:
            newer.append(version)

    result["downgrade"] = bool(newer) and not older
    if unorderable and not older:
        result["reason"] = "version_order_unreliable"
        result["skipped"].extend(f"{v}: version_order_unreliable" for v in unorderable)
        return result

    if explicit is not None:
        chosen = next((item for item in older if item[0] == explicit), None)
        if chosen is None:
            result["reason"] = "explicit_reference_not_usable"
            return result
        result["version"], result["path"] = chosen
        return result

    best = None
    for candidate in older:
        if best is None:
            best = candidate
            continue
        order = compare_versions(candidate[0], best[0])
        if order is None:
            result["reason"] = "version_order_unreliable"
            return result
        if order > 0:
            best = candidate
    if best is None:
        result["reason"] = "no_older_baseline"
        return result
    result["version"], result["path"] = best
    return result


# ---------------------------------------------------------------- target pairing

def is_method_descriptor(descriptor):
    return "->" in descriptor and "(" in descriptor


# Class names may be obfuscated. Primitive types, array depth, and constructor
# semantics are stable. Reject malformed descriptors instead of guessing.
_TYPE = r"\[*(?:[ZBCSIJFD]|L[^;()]+;)"
_METHOD = re.compile(rf"L[^;()]+;->([^()]+)\((({_TYPE})*)\)(V|{_TYPE})")


def signature_compatible(old_descriptor, new_descriptor):
    def signature(descriptor):
        match = _METHOD.fullmatch(descriptor)
        if not match:
            return None
        name, params, _, result = match.groups()
        kind = name if name in ("<init>", "<clinit>") else "method"
        return kind, re.sub(r"L[^;]+;", "L;", f"({params}){result}")

    old = signature(old_descriptor)
    return old is not None and old == signature(new_descriptor)


def pair_targets(old_checks, new_checks):
    """Pair method targets of the same fingerprint key.

    Identical descriptors pair first. A renamed descriptor only pairs when the fingerprint
    resolved to a single method on both sides and both describe the same call shape.
    Anything else is reported as ambiguous or as not comparable.
    """
    pairs, ambiguous, incompatible = [], [], []
    for key in sorted(set(old_checks) & set(new_checks)):
        old_value, new_value = old_checks[key], new_checks[key]
        if not isinstance(old_value, list) or not isinstance(new_value, list):
            continue
        old_methods = sorted({d for d in old_value if is_method_descriptor(d)})
        new_methods = sorted({d for d in new_value if is_method_descriptor(d)})
        if not old_methods and not new_methods:
            continue
        if not old_methods or not new_methods:
            ambiguous.append({
                "fingerprint_keys": [key],
                "old_targets": old_methods,
                "new_targets": new_methods,
                "reason": "target_type_changed",
            })
            continue
        shared = sorted(set(old_methods) & set(new_methods))
        for descriptor in shared:
            pairs.append({
                "fingerprint_keys": [key],
                "old_descriptor": descriptor,
                "new_descriptor": descriptor,
                "pairing_method": "identical_descriptor",
            })
        old_rest = [d for d in old_methods if d not in set(shared)]
        new_rest = [d for d in new_methods if d not in set(shared)]
        if old_rest and new_rest:
            if len(old_methods) == 1 and len(new_methods) == 1:
                if signature_compatible(old_rest[0], new_rest[0]):
                    pairs.append({
                        "fingerprint_keys": [key],
                        "old_descriptor": old_rest[0],
                        "new_descriptor": new_rest[0],
                        "pairing_method": "unique_remaining",
                    })
                else:
                    incompatible.append({
                        "fingerprint_keys": [key],
                        "old_descriptor": old_rest[0],
                        "new_descriptor": new_rest[0],
                        "reason": "signature_changed",
                    })
            else:
                # A multi-target fingerprint with leftovers on both sides has no
                # reliable correspondence. Guessing would invent a comparison.
                ambiguous.append({
                    "fingerprint_keys": [key],
                    "old_targets": old_rest,
                    "new_targets": new_rest,
                    "reason": "no_unique_correspondence",
                })
    return pairs, ambiguous, incompatible


# ---------------------------------------------------------------- risk rules

def business_ops(shape):
    return (
        shape.get("conditionalBranchCount", 0)
        + shape.get("invokeCount", 0)
        + shape.get("fieldReadCount", 0)
        + shape.get("fieldWriteCount", 0)
    )


def _int_or_none(value):
    return value if type(value) is int and value >= 0 else None


def _degradation_eligible(shape):
    """Constructors and compiler-generated bodies change for reasons that say nothing
    about a patch, so they never raise a degradation risk."""
    return not (
        shape.get("isConstructor")
        or shape.get("isStaticInitializer")
        or shape.get("isBridge")
        or shape.get("isSynthetic")
    )


def _info_reasons(old, new):
    reasons = []
    if old.get("opcodeHash") != new.get("opcodeHash"):
        reasons.append("OPCODE_HASH_CHANGED")
    if old.get("instructionCount") != new.get("instructionCount"):
        reasons.append("INSTRUCTION_COUNT_CHANGED")
    old_callers = _int_or_none(old.get("directCallerCount"))
    new_callers = _int_or_none(new.get("directCallerCount"))
    if old_callers is not None and new_callers is not None and old_callers != new_callers:
        reasons.append("CALLERS_CHANGED")
    if old.get("bodyKind") != new.get("bodyKind"):
        reasons.append("BODY_KIND_CHANGED")
    if old.get("constantKind") != new.get("constantKind"):
        reasons.append("CONSTANT_KIND_CHANGED")
    return reasons


def evaluate(old, new, *, boolean_return=True):
    """Return (severity, reason_codes) for one paired method, or None when unchanged."""
    old_available = old.get("availability") == "AVAILABLE"
    new_available = new.get("availability") == "AVAILABLE"
    if not old_available or not new_available:
        return None

    reasons = []
    severity = 0

    def add(level, code):
        nonlocal severity
        reasons.append(code)
        severity = max(severity, level)

    old_kind, new_kind = old.get("bodyKind"), new.get("bodyKind")
    old_instructions = old.get("instructionCount", 0)
    new_instructions = new.get("instructionCount", 0)
    if not (_degradation_eligible(old) and _degradation_eligible(new)):
        reasons = _info_reasons(old, new)
        return (INFO, reasons) if reasons else None

    old_ops = business_ops(old)
    real_work = (
        old_kind == "NORMAL"
        and old_instructions >= THRESHOLDS["high_min_old_instructions"]
        and old_ops >= THRESHOLDS["high_min_old_business_ops"]
    )

    if real_work and new_kind == "EMPTY_RETURN":
        add(HIGH, "BODY_BECAME_EMPTY")
    if real_work and new_kind == "CONSTANT_RETURN":
        add(HIGH, "BODY_BECAME_CONSTANT")
    if real_work and new_kind == "THROW_ONLY":
        add(HIGH, "BODY_BECAME_THROW_ONLY")
    if boolean_return and old_kind == "CONSTANT_RETURN" and new_kind == "CONSTANT_RETURN":
        if {old.get("constantKind"), new.get("constantKind")} == {"ZERO", "ONE"}:
            add(HIGH, "CONSTANT_FLIPPED")

    old_callers = _int_or_none(old.get("directCallerCount"))
    new_callers = _int_or_none(new.get("directCallerCount"))
    shrink_ratio = (
        (old_instructions - new_instructions) / old_instructions if old_instructions else 0.0
    )
    branches_removed = (
        old.get("conditionalBranchCount", 0) > 0 and new.get("conditionalBranchCount", 0) == 0
    )
    invokes_removed = old.get("invokeCount", 0) > 0 and new.get("invokeCount", 0) == 0
    if old_callers is not None and new_callers is not None:
        if new_callers == 0 and old_callers >= THRESHOLDS["medium_callers_min_old"]:
            degraded = (
                (old_kind != new_kind and new_kind in ("EMPTY_RETURN", "CONSTANT_RETURN", "THROW_ONLY", "SIMPLE_FORWARDER"))
                or shrink_ratio >= THRESHOLDS["high_shrink_ratio"]
                or branches_removed
                or invokes_removed
            )
            if old_callers >= THRESHOLDS["high_callers_min_old"] and degraded:
                add(HIGH, "CALLERS_DROPPED_TO_ZERO_WITH_DEGRADATION")
            else:
                add(MEDIUM, "CALLERS_DROPPED_TO_ZERO")
        elif (
            old_callers >= THRESHOLDS["medium_callers_min_old_for_ratio"]
            and old_callers - new_callers >= THRESHOLDS["medium_callers_min_abs_drop"]
            and (old_callers - new_callers) / old_callers >= THRESHOLDS["medium_callers_drop_ratio"]
        ):
            add(MEDIUM, "CALLERS_DROPPED_SIGNIFICANTLY")

    if old_instructions >= THRESHOLDS["medium_shrink_min_old"]:
        drop = old_instructions - new_instructions
        if (
            drop >= THRESHOLDS["medium_shrink_min_abs_drop"]
            and drop / old_instructions >= THRESHOLDS["medium_shrink_ratio"]
        ):
            add(MEDIUM, "BODY_SHRANK")
    if (
        old.get("conditionalBranchCount", 0) >= THRESHOLDS["medium_branches_min_old"]
        and new.get("conditionalBranchCount", 0) == 0
    ):
        add(MEDIUM, "CONDITIONAL_BRANCHES_REMOVED")
    if (
        old.get("invokeCount", 0) >= THRESHOLDS["medium_invokes_min_old"]
        and new.get("invokeCount", 0) == 0
    ):
        add(MEDIUM, "INVOKES_REMOVED")
    if (
        old_kind == "NORMAL"
        and new_kind == "SIMPLE_FORWARDER"
        and old_instructions >= THRESHOLDS["medium_forwarder_min_old_instructions"]
        and old_ops >= THRESHOLDS["medium_forwarder_min_old_business_ops"]
    ):
        add(MEDIUM, "BODY_BECAME_FORWARDER")
    old_fields = old.get("fieldReadCount", 0) + old.get("fieldWriteCount", 0)
    new_fields = new.get("fieldReadCount", 0) + new.get("fieldWriteCount", 0)
    if (
        old_fields >= THRESHOLDS["medium_fields_min_old"]
        and new_fields == 0
        and (old.get("opcodeHash") != new.get("opcodeHash") or old_instructions != new_instructions)
    ):
        add(MEDIUM, "FIELD_ACCESS_REMOVED")

    if severity == 0:
        for code in _info_reasons(old, new):
            add(INFO, code)

    if not reasons:
        return None
    return severity, reasons


# ---------------------------------------------------------------- host analysis

def _shape_summary(shape):
    return {
        "availability": shape.get("availability"),
        "instructionCount": shape.get("instructionCount"),
        "opcodeHash": shape.get("opcodeHash"),
        "invokeCount": shape.get("invokeCount"),
        "conditionalBranchCount": shape.get("conditionalBranchCount"),
        "switchCount": shape.get("switchCount"),
        "fieldReadCount": shape.get("fieldReadCount"),
        "fieldWriteCount": shape.get("fieldWriteCount"),
        "returnCount": shape.get("returnCount"),
        "throwCount": shape.get("throwCount"),
        "directCallerCount": shape.get("directCallerCount"),
        "selfRecursive": shape.get("selfRecursive"),
        "bodyKind": shape.get("bodyKind"),
        "constantKind": shape.get("constantKind"),
    }


def analyze_host(
    app,
    current_version,
    current_sha256,
    new_checks,
    new_shapes,
    reference,
    old_checks,
    old_shapes,
    reference_source,
):
    """Compare one host against its reference version."""
    entry = {
        "host": app,
        "current_version": current_version,
        "current_sha256": current_sha256,
        "reference_version": reference.get("version"),
        "reference_source": reference_source,
        "method_shape_version": METHOD_SHAPE_VERSION,
        "status": "available",
        "reason": None,
        "unique_method_targets": len({
            d for value in new_checks.values() if isinstance(value, list)
            for d in value if is_method_descriptor(d)
        }),
        "comparable_methods": 0,
        "not_comparable": 0,
        "ambiguous": 0,
        "body_unavailable": sum(
            1 for s in new_shapes.values() if s.get("availability") != "AVAILABLE"
        ),
        "callers_unavailable": sum(
            1 for s in new_shapes.values() if _int_or_none(s.get("directCallerCount")) is None
        ),
        "high": 0,
        "medium": 0,
        "info": 0,
        "unchanged": 0,
        "risks": [],
        "not_comparable_details": [],
        "ambiguous_details": [],
    }

    if reference.get("version") is None:
        entry["status"] = "downgrade" if reference.get("downgrade") else "no_reference"
        entry["reason"] = reference.get("reason")
        return entry
    if not old_shapes:
        entry["status"] = "no_reference_data"
        entry["reason"] = reference.get("reason") or "reference_has_no_method_shapes"
        return entry

    pairs, ambiguous, incompatible = pair_targets(old_checks, new_checks)
    entry["ambiguous"] = len(ambiguous)
    entry["ambiguous_details"] = ambiguous
    entry["not_comparable"] = len(incompatible)
    entry["not_comparable_details"] = [
        {
            "fingerprint_keys": sorted(item["fingerprint_keys"]),
            "old_descriptor": item["old_descriptor"],
            "new_descriptor": item["new_descriptor"],
            "reason": item["reason"],
        }
        for item in incompatible
    ]

    merged = {}
    for pair in pairs:
        key = (pair["old_descriptor"], pair["new_descriptor"])
        bucket = merged.setdefault(key, {"pair": pair, "keys": []})
        for fingerprint_key in pair["fingerprint_keys"]:
            if fingerprint_key not in bucket["keys"]:
                bucket["keys"].append(fingerprint_key)

    targets = {d for value in new_checks.values() if isinstance(value, list)
               for d in value if is_method_descriptor(d)}
    entry["unpaired_targets"] = sorted(targets - {new for _, new in merged})
    entry["callers_not_comparable"] = 0
    for (old_descriptor, new_descriptor), bucket in merged.items():
        pair = bucket["pair"]
        old_shape = old_shapes.get(old_descriptor)
        new_shape = new_shapes.get(new_descriptor)
        reason = None
        if old_shape is None or new_shape is None:
            reason = "missing_shape"
        elif old_shape.get("availability") != "AVAILABLE" or new_shape.get("availability") != "AVAILABLE":
            reason = "body_unavailable"
        if reason is not None:
            entry["not_comparable"] += 1
            entry["not_comparable_details"].append({
                "fingerprint_keys": sorted(bucket["keys"]),
                "old_descriptor": old_descriptor,
                "new_descriptor": new_descriptor,
                "reason": reason,
            })
            continue

        entry["comparable_methods"] += 1
        if any(_int_or_none(s.get("directCallerCount")) is None for s in (old_shape, new_shape)):
            entry["callers_not_comparable"] += 1
        outcome = evaluate(old_shape, new_shape, boolean_return=new_descriptor.endswith(")Z"))
        if old_descriptor != new_descriptor:
            level, codes = outcome or (INFO, [])
            outcome = level, codes + ["DESCRIPTOR_CHANGED"]
        if outcome is None:
            entry["unchanged"] += 1
            continue
        severity, reasons = outcome
        if severity == HIGH:
            entry["high"] += 1
        elif severity == MEDIUM:
            entry["medium"] += 1
        else:
            entry["info"] += 1
        entry["risks"].append({
            "host": app,
            "old_version": reference["version"],
            "new_version": current_version,
            "fingerprint_keys": sorted(bucket["keys"]),
            "old_descriptor": old_descriptor,
            "new_descriptor": new_descriptor,
            "severity": SEVERITY_NAMES[severity],
            "reason_codes": reasons,
            "old_features": _shape_summary(old_shape),
            "new_features": _shape_summary(new_shape),
            "pairing_method": pair["pairing_method"],
        })

    entry["risks"].sort(key=lambda risk: (
        -{"HIGH": HIGH, "MEDIUM": MEDIUM, "INFO": INFO}[risk["severity"]],
        risk["fingerprint_keys"][0] if risk["fingerprint_keys"] else "",
        risk["old_descriptor"],
        risk["new_descriptor"],
    ))
    return entry


def shape_error(shapes):
    if not isinstance(shapes, dict):
        return "invalid_method_shapes"
    available = False
    for shape in shapes.values():
        if not isinstance(shape, dict) or "availability" not in shape:
            return "invalid_method_shape"
        if shape["availability"] != "AVAILABLE":
            continue
        available = True
        for key in ("instructionCount", "invokeCount", "conditionalBranchCount", "switchCount",
                    "fieldReadCount", "fieldWriteCount", "returnCount", "throwCount"):
            if _int_or_none(shape.get(key)) is None:
                return "invalid_method_metrics"
        if not shape["instructionCount"] or not shape.get("opcodeHash") or not shape.get("bodyKind"):
            return "invalid_method_body"
    return None if available else "no_available_bodies"


def analyze(report, root, snapshots=None, explicit=None):
    """Build one drift entry per scanned APK.

    [snapshots] maps (app, version) to the snapshot dict built by
    fingerprint_baselines.snapshot, so the APK is not hashed twice.
    """
    snapshots = snapshots or {}
    scanned = {}
    for apk in report.get("apks", []):
        key = (apk.get("app"), apk.get("versionName"))
        scanned[key] = apk

    version_mismatch = report.get("method_shape_version") != METHOD_SHAPE_VERSION

    entries = []
    for apk in report.get("apks", []):
        app, version = apk.get("app"), apk.get("versionName")
        if not app or not version:
            continue
        snapshot = snapshots.get((app, version))
        if snapshot is None:
            entries.append({
                "host": app,
                "current_version": version,
                "current_sha256": None,
                "status": "unavailable",
                "reason": "no_snapshot_for_apk",
                "method_shape_version": METHOD_SHAPE_VERSION,
                "risks": [],
            })
            continue
        new_shapes = apk.get("methodShapes") or {}
        error = shape_error(new_shapes)
        if version_mismatch or error:
            entries.append({
                "host": app,
                "current_version": version,
                "current_sha256": snapshot["sha256"],
                "status": "unavailable",
                "reason": (
                    "method_shape_version_mismatch" if version_mismatch
                    else error if new_shapes else "scan_has_no_method_shapes"
                ),
                "method_shape_version": METHOD_SHAPE_VERSION,
                "risks": [],
            })
            continue
        reference = select_reference(app, version, root, explicit)
        old_checks, old_shapes, source = None, None, None
        if reference["path"] is not None:
            baseline, _ = load_baseline(reference["path"])
            if baseline is not None:
                old_checks = baseline["checks"]
                shape_version = baseline.get("methodShapeVersion")
                if shape_version == METHOD_SHAPE_VERSION and baseline.get("methodShapes"):
                    old_shapes = baseline["methodShapes"]
                    source = "baseline"
                elif shape_version not in (None, METHOD_SHAPE_VERSION):
                    entries.append({
                        "host": app,
                        "current_version": version,
                        "current_sha256": snapshot["sha256"],
                        "reference_version": reference["version"],
                        "status": "no_reference_data",
                        "reason": "method_shape_version_mismatch",
                        "method_shape_version": METHOD_SHAPE_VERSION,
                        "risks": [],
                    })
                    continue
            if old_shapes is None:
                # Fall back to the live scan of the reference APK in this same report.
                reference_apk = scanned.get((app, reference["version"]))
                if reference_apk is not None:
                    reference_snapshot = snapshots.get((app, reference["version"]))
                    if (reference_snapshot and baseline
                            and reference_snapshot["sha256"] == baseline["sha256"]
                            and reference_snapshot["checks"] == baseline["checks"]):
                        old_shapes = reference_apk.get("methodShapes") or {}
                        source = "scan"
                    else:
                        reference["reason"] = "untrusted_reference_scan"
        if old_shapes and (error := shape_error(old_shapes)):
            reference["reason"] = "reference_" + error
            old_shapes = None
        entries.append(analyze_host(
            app=app,
            current_version=version,
            current_sha256=snapshot["sha256"],
            new_checks=snapshot["checks"],
            new_shapes=new_shapes,
            reference=reference,
            old_checks=old_checks or {},
            old_shapes=old_shapes or {},
            reference_source=source,
        ))
    return {
        "method_shape_version": METHOD_SHAPE_VERSION,
        "thresholds": THRESHOLDS,
        "apks": entries,
    }


# ---------------------------------------------------------------- reporting

def _format_risk(risk, index):
    old, new = risk["old_features"], risk["new_features"]
    lines = [f"[{risk['severity']}] {', '.join(risk['fingerprint_keys']) or '(no fingerprint key)'}"]
    lines.append(f"  Target: {risk['old_descriptor']} -> {risk['new_descriptor']}")
    if risk["pairing_method"] != "identical_descriptor":
        lines.append(f"  Pairing: {risk['pairing_method']} (descriptor changed)")
    lines.append(f"  Body: {old['bodyKind']} -> {new['bodyKind']}")
    lines.append(f"  Instructions: {old['instructionCount']} -> {new['instructionCount']}")
    lines.append(f"  Direct callers: {old['directCallerCount']} -> {new['directCallerCount']}")
    lines.append(
        f"  Branches: {old['conditionalBranchCount']} -> {new['conditionalBranchCount']}, "
        f"invokes: {old['invokeCount']} -> {new['invokeCount']}, "
        f"field reads: {old['fieldReadCount']} -> {new['fieldReadCount']}, "
        f"field writes: {old['fieldWriteCount']} -> {new['fieldWriteCount']}"
    )
    if old["constantKind"] != new["constantKind"]:
        lines.append(f"  Returned constant: {old['constantKind']} -> {new['constantKind']}")
    lines.append(f"  Reasons: {', '.join(risk['reason_codes'])}")
    return "\n".join(lines)


def render_summary(entry, limit=10):
    """Terminal summary: counts plus at most [limit] HIGH and MEDIUM risks."""
    lines = ["=== Method behavior risks ===", ""]
    lines.append(f"Host: {entry['host']}")
    if entry["status"] != "available":
        lines.append(f"Current: {entry['current_version']}")
        lines.append(f"Status: {entry['status']} ({entry.get('reason')})")
        lines.append("")
        lines.append("No comparison was made. This is not a statement that nothing changed.")
        return "\n".join(lines) + "\n"
    lines.append(f"Previous: {entry['reference_version']} ({entry['reference_source']})")
    lines.append(f"Current: {entry['current_version']}")
    lines.append("")
    lines.append(f"Unique method targets: {entry['unique_method_targets']}")
    lines.append(f"Comparable methods: {entry['comparable_methods']}")
    reasons: dict[str, int] = {}
    for item in entry.get("not_comparable_details", []):
        reasons[item["reason"]] = reasons.get(item["reason"], 0) + 1
    if reasons:
        breakdown = ", ".join(f"{name}={count}" for name, count in sorted(reasons.items()))
        lines.append(f"Not comparable: {entry['not_comparable']} ({breakdown})")
    else:
        lines.append(f"Not comparable: {entry['not_comparable']}")
    if "unpaired_targets" in entry:
        lines.append(f"Unpaired current methods: {len(entry['unpaired_targets'])}")
        lines.append(f"Caller comparisons unavailable: {entry['callers_not_comparable']}")
    lines.append(f"Ambiguous: {entry['ambiguous']}")
    lines.append(f"Body unavailable: {entry['body_unavailable']}")
    lines.append(f"Callers unavailable: {entry['callers_unavailable']}")
    lines.append("")
    lines.append(f"HIGH: {entry['high']}")
    lines.append(f"MEDIUM: {entry['medium']}")
    lines.append(f"INFO: {entry['info']}")
    shown = [r for r in entry["risks"] if r["severity"] in ("HIGH", "MEDIUM")][:limit]
    if shown:
        lines.append("")
        for index, risk in enumerate(shown, 1):
            lines.append(_format_risk(risk, index))
            lines.append("")
        remaining = entry["high"] + entry["medium"] - len(shown)
        if remaining > 0:
            lines.append(f"... {remaining} more HIGH/MEDIUM risks in the detail report")
    lines.append("")
    lines.append("Structure changes and behaviour risk only. None of this proves a patch failed.")
    return "\n".join(lines) + "\n"


def render_detail(report):
    """Full report: every risk, every not-comparable pair and every ambiguity."""
    lines = []
    for entry in report.get("apks", []):
        lines.append(f"### {entry['host']} {entry['current_version']}")
        lines.append("")
        lines.append(render_summary(entry, limit=0).rstrip())
        lines.append("")
        if entry["status"] != "available":
            continue
        if entry["risks"]:
            lines.append("-- All risks --")
            for index, risk in enumerate(entry["risks"], 1):
                lines.append(_format_risk(risk, index))
                lines.append("")
        if entry["not_comparable_details"]:
            lines.append("-- Not comparable --")
            for item in entry["not_comparable_details"]:
                lines.append(
                    f"  {', '.join(item['fingerprint_keys'])}: "
                    f"{item['old_descriptor']} -> {item['new_descriptor']} ({item['reason']})"
                )
            lines.append("")
        if entry["ambiguous_details"]:
            lines.append("-- Ambiguous pairings --")
            for item in entry["ambiguous_details"]:
                lines.append(
                    f"  {', '.join(item['fingerprint_keys'])}: {item['reason']} "
                    f"old={item['old_targets']} new={item['new_targets']}"
                )
            lines.append("")
    return "\n".join(lines) + "\n"


def write_reports(report, json_path, text_path):
    json_path = Path(json_path)
    text_path = Path(text_path)
    json_path.parent.mkdir(parents=True, exist_ok=True)
    json_path.write_text(json.dumps(report, indent=2, ensure_ascii=False, sort_keys=True) + "\n")
    text_path.write_text(render_detail(report))


def select_entry(report, host, version, sha256=None):
    """Return the entry produced for this exact host, version and APK, or None."""
    for entry in report.get("apks", []):
        if entry.get("host") != host or entry.get("current_version") != version:
            continue
        if sha256 is not None and entry.get("current_sha256") != sha256:
            continue
        return entry
    return None
