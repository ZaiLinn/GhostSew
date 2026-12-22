#!/usr/bin/env python3
"""Record an explicitly observed device result against testing/functional_cases.json.

python3 tools/record_functional_result.py --case music.background --status passed \
  --detail 'Playback remained active for 15 seconds after Home'

This records evidence, not an automated assertion that a feature works. Unrun
cases remain not_run. Use a new --report after installing a different module APK.
"""
import argparse
import datetime as dt
import json
from pathlib import Path
import re
import shlex

from benchmark_startup import APPS, Adb, REPO


def set_result(report, module_hash, case_id, result):
    if report["module_sha256"] != module_hash:
        raise ValueError("Installed module APK changed; create a new functional report")
    if case_id not in report["cases"]:
        raise ValueError("Unknown functional case: " + case_id)
    report["cases"][case_id] = result


def main():
    manifest = json.loads((REPO / "testing/functional_cases.json").read_text())
    cases = {case["id"]: case for case in manifest["cases"]}
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--case", required=True, choices=cases)
    parser.add_argument("--status", required=True, choices=manifest["result_statuses"])
    parser.add_argument("--detail", required=True)
    parser.add_argument("--serial")
    parser.add_argument("--settings-restored", action="store_const", const=True)
    parser.add_argument("--report", type=Path, default=REPO / "app/build/reports/functional/current/report.json")
    args = parser.parse_args()
    adb = Adb(args.serial)
    package = APPS[cases[args.case]["app"]][0]
    module_path = adb.shell("pm path io.github.zailinn.ghostsew").strip().splitlines()[0].removeprefix("package:")
    module_hash = adb.shell("sha256sum " + shlex.quote(module_path)).split()[0]
    if not re.fullmatch(r"[a-fA-F0-9]{64}", module_hash):
        raise RuntimeError("Unable to identify installed module APK")
    info = adb.shell("dumpsys package " + package)
    version = re.search(r"versionName=([^\s]+)", info)
    report = json.loads(args.report.read_text()) if args.report.exists() else {
        "schema": 1, "module_sha256": module_hash, "module_path": module_path,
        "device": adb.shell("getprop ro.product.model").strip(),
        "cases": {key: {"status": "not_run", "detail": "Not yet verified on this APK"} for key in cases}
    }
    if report["module_sha256"] != module_hash:
        raise ValueError("Installed module APK changed; select a new --report")
    timestamp = dt.datetime.now(dt.timezone.utc).isoformat()
    evidence = args.report.parent / (args.case + "-" + dt.datetime.now().strftime("%Y%m%d-%H%M%S"))
    evidence.mkdir(parents=True, exist_ok=True)
    (evidence / "screen.png").write_bytes(adb.run("exec-out", "screencap", "-p", binary=True).stdout)
    activity = adb.shell("dumpsys activity activities")
    foreground = [line.strip() for line in activity.splitlines() if "topResumedActivity=" in line]
    (evidence / "foreground.txt").write_text("\n".join(foreground))
    result = {"status": args.status, "detail": args.detail, "timestamp": timestamp,
              "host_version": version[1] if version else None,
              "evidence": str(evidence.relative_to(args.report.parent)),
              "settings_restored": args.settings_restored}
    set_result(report, module_hash, args.case, result)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2))
    print(json.dumps({"case": args.case, **result}, ensure_ascii=False))


if __name__ == "__main__":
    main()
