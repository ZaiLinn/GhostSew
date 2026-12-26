#!/usr/bin/env python3
"""Install the newest exact GhostSew APK, force-stop/relaunch a host app, and inspect logs.

Follows AGENTS.md on-device debugging rules:
- Uses an exact APK path (never wildcards).
- Force-stops the target package before relaunching so LSPosed loads the new APK.
- Enlarges the logcat ring buffer (-G 16M) before capturing startup logs.
- Collects filtered logcat + newest /data/adb/lspd/log/modules_*.log (if rooted).
- Optionally performs a second warm restart to verify cached fingerprint startup.
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import triage_apk


REPO_ROOT = Path(__file__).resolve().parent.parent
DIST_DIR = REPO_ROOT / "dist"
APK_NAME_RE = re.compile(r"^GhostSew-v(.+?)(-debug)?\.apk$")
SENSITIVE_RE = re.compile(
    r"(?i)(authorization|cookie|x-wmf-uuid|visitor[-_]?id|access[-_]?token|session[-_]?id)\s*[:=]\s*[^\s,;\"']+"
)


def resolve_package(target: str) -> str:
    lower = target.strip().lower()
    for spec in triage_apk.APP_SPECS:
        if lower in {spec.package_name.lower(), spec.alias.lower(), spec.display_name.lower()}:
            return spec.package_name
    if "." in target:
        return target.strip()
    known = ", ".join(spec.alias for spec in triage_apk.APP_SPECS)
    raise ValueError(f"Unknown app '{target}'. Pass a package name or alias ({known}).")


def find_latest_apk(dist_dir: Path = DIST_DIR, include_debug: bool = False) -> Path:
    if not dist_dir.is_dir():
        raise FileNotFoundError(f"dist directory not found: {dist_dir}")
    candidates: list[Path] = []
    for p in dist_dir.iterdir():
        if not p.is_file():
            continue
        match = APK_NAME_RE.match(p.name)
        if not match:
            continue
        is_debug = bool(match.group(2))
        if is_debug and not include_debug:
            continue
        candidates.append(p)
    if not candidates:
        raise FileNotFoundError(f"No matching GhostSew APK found in {dist_dir}")
    candidates.sort(key=lambda p: (p.stat().st_mtime, triage_apk.parse_version_tuple(p.name)), reverse=True)
    return candidates[0]


def parse_adb_devices(output: str) -> list[tuple[str, str]]:
    devices: list[tuple[str, str]] = []
    for line in output.splitlines():
        line = line.strip()
        if not line or line.startswith("List of devices") or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) >= 2:
            devices.append((parts[0], parts[1]))
    return devices


def parse_dumpsys_version(output: str) -> tuple[str | None, str | None]:
    ver_name = None
    ver_code = None
    m_name = re.search(r"versionName=([^\s]+)", output)
    if m_name:
        ver_name = m_name.group(1)
    m_code = re.search(r"versionCode=(\d+)", output)
    if m_code:
        ver_code = m_code.group(1)
    return ver_name, ver_code


def sanitize_log_line(line: str) -> str:
    return SENSITIVE_RE.sub(r"\1=<redacted>", line)


def filter_log_lines(text: str, package_name: str, pid: str | None = None) -> dict[str, list[str]]:
    relevant: list[str] = []
    errors: list[str] = []
    for raw in text.splitlines():
        line = sanitize_log_line(raw)
        lower = line.lower()
        is_hit = (
            "ghostsew" in lower
            or "nexalloy" in lower
            or "morphe" in lower
            or package_name.lower() in lower
            or (pid is not None and f" {pid} " in line)
        )
        is_err = (
            "fatal exception" in lower
            or "androidruntime" in lower
            or "exception" in lower
            or "failed" in lower
            or "error" in lower
        )
        if is_hit:
            relevant.append(line)
            if is_err:
                errors.append(line)
        elif "fatal exception" in lower or ("androidruntime" in lower and package_name.lower() in lower):
            errors.append(line)
    return {"relevant": relevant, "errors": errors}


def adb_cmd(serial: str | None, *args: str) -> list[str]:
    cmd = ["adb"]
    if serial:
        cmd.extend(["-s", serial])
    cmd.extend(args)
    return cmd


def run_adb(serial: str | None, *args: str, dry_run: bool = False) -> subprocess.CompletedProcess[str]:
    cmd = adb_cmd(serial, *args)
    if dry_run:
        print(f"[dry-run] {' '.join(cmd)}")
        return subprocess.CompletedProcess(cmd, 0, "", "")
    return subprocess.run(cmd, capture_output=True, text=True, check=False)


def select_serial(explicit_serial: str | None, dry_run: bool = False) -> str | None:
    if explicit_serial or dry_run:
        return explicit_serial
    proc = run_adb(None, "devices")
    if proc.returncode != 0:
        raise RuntimeError(f"adb devices failed: {proc.stderr.strip() or proc.stdout.strip()}")
    ready = [ser for ser, state in parse_adb_devices(proc.stdout) if state == "device"]
    if not ready:
        raise RuntimeError("No online ADB device found (check USB/wireless debugging).")
    if len(ready) > 1:
        raise RuntimeError(f"Multiple ADB devices connected ({', '.join(ready)}); pass --serial.")
    return ready[0]


def capture_launch_cycle(
    serial: str | None,
    package_name: str,
    wait_seconds: int,
    label: str,
    dry_run: bool = False,
) -> dict[str, object]:
    run_adb(serial, "shell", "am", "force-stop", package_name, dry_run=dry_run)
    run_adb(serial, "logcat", "-G", "16M", dry_run=dry_run)
    run_adb(serial, "logcat", "-c", dry_run=dry_run)
    launch = run_adb(
        serial,
        "shell",
        "monkey",
        "-p",
        package_name,
        "-c",
        "android.intent.category.LAUNCHER",
        "1",
        dry_run=dry_run,
    )
    if not dry_run:
        time.sleep(max(1, wait_seconds))
    pid_proc = run_adb(serial, "shell", "pidof", package_name, dry_run=dry_run)
    pid = pid_proc.stdout.strip().split()[0] if pid_proc.stdout.strip() else None
    logcat_proc = run_adb(serial, "logcat", "-d", dry_run=dry_run)
    filtered = filter_log_lines(logcat_proc.stdout, package_name, pid=pid)

    lspd_proc = run_adb(
        serial,
        "shell",
        "su",
        "-c",
        "ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1 | xargs -r tail -n 120",
        dry_run=dry_run,
    )
    lspd_filtered = (
        filter_log_lines(lspd_proc.stdout, package_name)
        if lspd_proc.returncode == 0 and lspd_proc.stdout.strip()
        else {"relevant": [], "errors": []}
    )

    return {
        "label": label,
        "launch_ok": launch.returncode == 0,
        "pid": pid,
        "logcat_relevant": filtered["relevant"][-40:],
        "logcat_errors": filtered["errors"][-20:],
        "lsposed_relevant": lspd_filtered["relevant"][-40:],
        "lsposed_errors": lspd_filtered["errors"][-20:],
        "lsposed_readable": lspd_proc.returncode == 0 and bool(lspd_proc.stdout.strip()),
    }


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", help="Target host package name or alias (e.g. wikipedia, org.wikipedia, facebook)")
    parser.add_argument("--apk", type=Path, help="Exact GhostSew APK path to install (defaults to newest Release in dist/)")
    parser.add_argument("--include-debug", action="store_true", help="Allow selecting a debug APK from dist/")
    parser.add_argument("--no-install", action="store_true", help="Skip adb install; only force-stop, launch, and read logs")
    parser.add_argument("--serial", help="ADB device serial (required when multiple devices are connected)")
    parser.add_argument("--wait", type=int, default=5, help="Seconds to wait after launching the host app (default: 5)")
    parser.add_argument("--warm-restart", action="store_true", help="Run a second force-stop + launch to check cached startup")
    parser.add_argument("--dry-run", action="store_true", help="Print the exact ADB commands without executing them")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)
    try:
        package_name = resolve_package(args.target)
        apk_path = args.apk if args.apk else (None if args.no_install else find_latest_apk(include_debug=args.include_debug))
        if apk_path and not apk_path.is_file():
            raise FileNotFoundError(f"APK not found: {apk_path}")
        serial = select_serial(args.serial, dry_run=args.dry_run)
    except (ValueError, FileNotFoundError, RuntimeError) as exc:
        print(f"verify_device: {exc}", file=sys.stderr)
        return 2

    print(f"=== GhostSew Device Verification: {package_name} ===")
    if apk_path:
        print(f"Module APK : {apk_path}")
    if serial:
        print(f"Device     : {serial}")

    host_ver = run_adb(serial, "shell", "dumpsys", "package", package_name, dry_run=args.dry_run)
    ver_name, ver_code = parse_dumpsys_version(host_ver.stdout)
    if ver_name or ver_code:
        print(f"Host ver   : {ver_name or '?'} (code {ver_code or '?'})")

    if apk_path and not args.no_install:
        inst = run_adb(serial, "install", "-r", str(apk_path), dry_run=args.dry_run)
        if inst.returncode != 0:
            print(f"verify_device: install failed: {inst.stderr.strip() or inst.stdout.strip()}", file=sys.stderr)
            return 1
        print("Install    : OK")

    cycles = [capture_launch_cycle(serial, package_name, args.wait, "cold-start", dry_run=args.dry_run)]
    if args.warm_restart:
        cycles.append(capture_launch_cycle(serial, package_name, args.wait, "warm-restart", dry_run=args.dry_run))

    has_errors = False
    for cyc in cycles:
        print(f"\n-- Cycle: {cyc['label']} (pid={cyc['pid'] or 'n/a'}, launch_ok={cyc['launch_ok']}) --")
        if cyc["logcat_errors"] or cyc["lsposed_errors"]:
            has_errors = True
        print(f"Logcat relevant lines : {len(cyc['logcat_relevant'])} (errors: {len(cyc['logcat_errors'])})")
        for line in cyc["logcat_relevant"]:
            print(f"  {line}")
        if cyc["lsposed_readable"]:
            print(
                f"LSPosed relevant lines: {len(cyc['lsposed_relevant'])} "
                f"(errors: {len(cyc['lsposed_errors'])})"
            )
            for line in cyc["lsposed_relevant"]:
                print(f"  {line}")
        elif not args.dry_run:
            print("LSPosed logs          : unavailable (non-root or no modules_*.log)")

    return 1 if has_errors else 0


if __name__ == "__main__":
    sys.exit(main())
