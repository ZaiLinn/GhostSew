"""Compare the extended GhostSew scan against per-APK static targets."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

import method_drift

ROOT = Path("testing/fingerprint-baselines")


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def snapshot(apk, shape_version=None):
    app, version = apk["app"], apk["versionName"]
    if not re.fullmatch(r"[a-z0-9]+", app) or not version:
        raise ValueError("Invalid app or version")
    checks = {}
    for group in apk["groups"]:
        prefix = group["package_name"]
        if group.get("completed") is not True or group.get("error"):
            raise ValueError(f"{app} {version} incomplete group {prefix}")
        for result in group["results"]:
            key = prefix + "." + result["fingerprint"]
            if key in checks:
                raise ValueError(f"Duplicate fingerprint {key}")
            status = result["status"]
            matches = result.get("matches")
            if status == "matched" and matches and isinstance(matches, list):
                checks[key] = sorted(matches)
            elif status == "skipped" and result.get("reason") in {
                "version", "target_app", "optional_empty", "skip_test"
            }:
                checks[key] = {"skip": result["reason"]}
            else:
                raise ValueError(f"{app} {version} cannot validate {key} ({status})")
    if not any(isinstance(v, list) for v in checks.values()):
        raise ValueError(f"No matched fingerprints for {app} {version}")
    current = dict(schema=1, app=app, version=version, sha256=sha256(Path(apk["apk"])), checks=checks)
    # Optional method shapes. A scan without them stays a valid baseline.
    shapes = apk.get("methodShapes")
    if shape_version is not None and isinstance(shapes, dict) and shapes:
        current["methodShapeVersion"] = shape_version
        current["methodShapes"] = {key: shapes[key] for key in sorted(shapes)}
    return current


def compare(report, root, update=False, snapshots=None):
    if report.get("schema_version") != 1 or report.get("complete") is not True or not report["apks"]:
        raise ValueError("Expected a complete extended fingerprint scan")
    shape_version = report.get("method_shape_version")
    lines, writes = [], {}
    failed = False
    for apk in report["apks"]:
        current = snapshot(apk, shape_version)
        app, version = current["app"], current["version"]
        if snapshots is not None:
            snapshots[(app, version)] = current
        label = f"{app} {version}"
        slug = re.sub(r"[^A-Za-z0-9._-]", "_", version)
        path = root / app / (slug + ".json")
        if path in writes:
            raise ValueError(f"Duplicate APK identity for {label}")
        writes[path] = current
        checks = current["checks"]
        if not path.exists():
            lines.append(f"NEW {label} ({len(checks)} entries, no baseline)")
            continue
        old = json.loads(path.read_text())
        if any(old[k] != current[k] for k in ("schema", "app", "version")):
            raise ValueError(f"Invalid baseline identity in {path}")
        if old["sha256"] != current["sha256"]:
            lines.append(f"APK CHANGED {label} (same version, different SHA-256)")
            failed = True
        previous = old["checks"]
        added = checks.keys() - previous.keys()
        missing = previous.keys() - checks.keys()
        changed = [k for k in checks.keys() & previous.keys() if checks[k] != previous[k]]
        lines.append(f"{label}  unchanged={len(checks)-len(added)-len(changed)} "
                     f"added={len(added)} missing={len(missing)} changed={len(changed)}")
        lines.extend(f"  ADDED {key}" for key in sorted(added))
        lines.extend(f"  MISSING {key}" for key in sorted(missing))
        for key in sorted(changed):
            lines.append(f"  CHANGED {key}\n    - {previous[key]}\n    + {checks[key]}")
        if missing or changed:
            failed = True

    # Validate the entire selection before replacing even one snapshot.
    if update:
        for path, current in writes.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            payload = current
            if "methodShapes" not in payload and path.exists():
                # A scan run without shapes must not drop shapes that were already recorded.
                old = json.loads(path.read_text())
                if old.get("sha256") == payload["sha256"] and old.get("methodShapes"):
                    payload = dict(payload, methodShapeVersion=old.get("methodShapeVersion"),
                                   methodShapes=old["methodShapes"])
            content = json.dumps(payload, sort_keys=True, indent=2, ensure_ascii=False) + "\n"
            if not path.exists() or path.read_text() != content:
                temp = path.with_suffix(".tmp")
                temp.write_text(content)
                temp.replace(path)
        lines.append(f"Recorded {len(writes)} APKs. Review the Git diff.")
    return lines, failed and not update


def write_drift(report, root, snapshots, report_path, previous_version=None):
    """Run the cross-version drift analysis and write its reports.

    Returns the drift report, or None when it could not be produced. Drift never changes
    the baseline verdict; a failure here is reported, never swallowed.
    """
    drift = method_drift.analyze(report, root, snapshots, previous_version)
    method_drift.write_reports(
        drift,
        report_path.with_name("method-drift.json"),
        report_path.with_name("method-drift.txt"),
    )
    return drift


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["check", "update"])
    parser.add_argument("report", type=Path)
    parser.add_argument("--previous-version", default=None,
                        help="Compare against this baseline version instead of the newest older one")
    args = parser.parse_args()
    snapshots = {}
    try:
        report = json.loads(args.report.read_text())
        lines, failed = compare(report, ROOT, args.action == "update", snapshots)
    except (ValueError, KeyError, TypeError, OSError) as exc:
        lines, failed = [f"Invalid scan or baseline: {exc}"], True
        report = None
    output = "\n".join(lines) + "\n"
    args.report.with_name("baselines.txt").write_text(output)
    print(output, end="")
    if report is not None:
        try:
            drift = write_drift(report, ROOT, snapshots, args.report, args.previous_version)
        except Exception as exc:  # reported, never turned into a silent zero-risk result
            print(f"Method drift unavailable: {type(exc).__name__}: {exc}")
            return int(failed)
        for entry in drift["apks"]:
            print(method_drift.render_summary(entry).rstrip())
            print()
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
