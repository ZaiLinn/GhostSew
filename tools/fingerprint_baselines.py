"""Compare the extended NexAlloy scan against per-APK static targets."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

ROOT = Path("testing/fingerprint-baselines")


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def snapshot(apk):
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
    return dict(schema=1, app=app, version=version, sha256=sha256(Path(apk["apk"])), checks=checks)


def compare(report, root, update=False):
    if report.get("schema_version") != 1 or report.get("complete") is not True or not report["apks"]:
        raise ValueError("Expected a complete extended fingerprint scan")
    lines, writes = [], {}
    failed = False
    for apk in report["apks"]:
        current = snapshot(apk)
        app, version = current["app"], current["version"]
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
            content = json.dumps(current, sort_keys=True, indent=2, ensure_ascii=False) + "\n"
            if not path.exists() or path.read_text() != content:
                temp = path.with_suffix(".tmp")
                temp.write_text(content)
                temp.replace(path)
        lines.append(f"Recorded {len(writes)} APKs. Review the Git diff.")
    return lines, failed and not update


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["check", "update"])
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    try:
        lines, failed = compare(json.loads(args.report.read_text()), ROOT, args.action == "update")
    except (ValueError, KeyError, TypeError, OSError) as exc:
        lines, failed = [f"Invalid scan or baseline: {exc}"], True
    output = "\n".join(lines) + "\n"
    args.report.with_name("baselines.txt").write_text(output)
    print(output, end="")
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
