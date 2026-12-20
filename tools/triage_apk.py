#!/usr/bin/env python3
"""One-command triage for a new host APK or split bundle (.apks/.apkm/.xapk).

Extracts base.apk when needed, reads package/version metadata via aapt2, places the
base APK under app/binaries/<package>_<version>.apk, checks supportedVersions gates,
runs fingerprint baselines, ReflectionNameAuditTest, and app-specific unit tests,
and prints a compact failure/change checklist.
"""

from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass, field
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
import zipfile

import method_drift


REPO_ROOT = Path(__file__).resolve().parent.parent
BINARIES_DIR = REPO_ROOT / "app" / "binaries"
REPORTS_DIR = REPO_ROOT / "app" / "build" / "reports" / "fingerprints"
TEST_RESULTS_DIR = REPO_ROOT / "app" / "build" / "test-results" / "testDebugUnitTest"


@dataclass(frozen=True)
class AppSpec:
    package_name: str
    alias: str
    display_name: str
    source_dirs: tuple[str, ...]
    test_patterns: tuple[str, ...] = ()
    supports_baselines: bool = True
    supports_reflection_audit: bool = True


APP_SPECS: tuple[AppSpec, ...] = (
    AppSpec(
        "com.google.android.youtube",
        "youtube",
        "YouTube",
        ("app/src/main/java/io/github/nexalloy/morphe/youtube",),
        ("io.github.nexalloy.morphe.youtube.*", "io.github.nexalloy.YouTube*"),
    ),
    AppSpec(
        "com.google.android.apps.youtube.music",
        "music",
        "YT Music",
        ("app/src/main/java/io/github/nexalloy/morphe/music",),
        ("io.github.nexalloy.morphe.music.*", "io.github.nexalloy.Music*"),
    ),
    AppSpec(
        "com.reddit.frontpage",
        "reddit",
        "Reddit",
        ("app/src/main/java/io/github/nexalloy/morphe/reddit",),
        ("io.github.nexalloy.morphe.reddit.*", "io.github.nexalloy.Reddit*"),
    ),
    AppSpec(
        "com.twitter.android",
        "twitter",
        "X",
        ("app/src/main/java/io/github/nexalloy/revanced/twitter",),
        ("io.github.nexalloy.revanced.twitter.*",),
    ),
    AppSpec(
        "tv.twitch.android.app",
        "twitch",
        "Twitch",
        ("app/src/main/java/io/github/nexalloy/revanced/twitch",),
        ("io.github.nexalloy.revanced.twitch.*",),
    ),
    AppSpec(
        "com.instagram.android",
        "instagram",
        "Instagram",
        (
            "app/src/main/java/io/github/nexalloy/revanced/instagram",
            "app/src/main/java/io/github/nexalloy/revanced/meta",
        ),
        ("io.github.nexalloy.revanced.instagram.*", "io.github.nexalloy.revanced.meta.*"),
    ),
    AppSpec(
        "com.instagram.barcelona",
        "threads",
        "Threads",
        ("app/src/main/java/io/github/nexalloy/revanced/threads",),
        ("io.github.nexalloy.revanced.threads.*",),
    ),
    AppSpec(
        "com.facebook.katana",
        "facebook",
        "Facebook",
        ("app/src/main/java/io/github/nexalloy/revanced/facebook",),
        ("io.github.nexalloy.revanced.facebook.*",),
    ),
    AppSpec(
        "com.tumblr",
        "tumblr",
        "Tumblr",
        ("app/src/main/java/io/github/nexalloy/revanced/tumblr",),
        ("io.github.nexalloy.revanced.tumblr.*",),
    ),
    AppSpec(
        "jp.pxv.android",
        "pixiv",
        "Pixiv",
        ("app/src/main/java/io/github/nexalloy/revanced/pixiv",),
        ("io.github.nexalloy.revanced.pixiv.*",),
    ),
    AppSpec(
        "com.google.android.gm",
        "gmail",
        "Gmail",
        ("app/src/main/java/io/github/nexalloy/revanced/gmail",),
        ("io.github.nexalloy.revanced.gmail.*",),
    ),
    AppSpec(
        "com.google.android.apps.photos",
        "googlephotos",
        "Google Photos",
        ("app/src/main/java/io/github/nexalloy/revanced/googlephotos",),
    ),
    AppSpec(
        "com.quora.android",
        "quora",
        "Quora",
        ("app/src/main/java/io/github/nexalloy/revanced/quora",),
    ),
    AppSpec(
        "com.medium.reader",
        "medium",
        "Medium",
        ("app/src/main/java/io/github/nexalloy/revanced/medium",),
        ("io.github.nexalloy.revanced.medium.*",),
    ),
    AppSpec(
        "org.wikipedia",
        "wikipedia",
        "Wikipedia",
        ("app/src/main/java/io/github/nexalloy/revanced/wikipedia",),
        ("io.github.nexalloy.revanced.wikipedia.*",),
    ),
    AppSpec(
        "easy.sudoku.puzzle.solver.free",
        "sudoku",
        "Easy Sudoku",
        ("app/src/main/java/io/github/nexalloy/revanced/sudoku",),
    ),
    AppSpec(
        "com.linkedin.android",
        "linkedin",
        "LinkedIn",
        ("app/src/main/java/io/github/nexalloy/revanced/linkedin",),
        ("io.github.nexalloy.revanced.linkedin.*",),
        supports_baselines=False,
    ),
    AppSpec(
        "ca.vsong.scpreader",
        "scpreader",
        "SCP Reader",
        ("app/src/main/java/io/github/nexalloy/revanced/scpreader",),
        supports_baselines=False,
    ),
    AppSpec(
        "com.imdb.mobile",
        "imdb",
        "IMDb",
        ("app/src/main/java/io/github/nexalloy/revanced/imdb",),
        supports_baselines=False,
    ),
)

SPECS_BY_PACKAGE = {spec.package_name: spec for spec in APP_SPECS}


@dataclass
class ApkMetadata:
    package_name: str
    version_name: str
    version_code: str


@dataclass
class PinnedPatchInfo:
    patch_name: str
    source_file: str
    supported_versions: list[str]
    supports_target: bool


@dataclass
class CommandResult:
    name: str
    command: list[str]
    exit_code: int
    stdout: str
    stderr: str


@dataclass
class TriageReport:
    input_path: str
    base_apk: str
    sha256: str
    metadata: ApkMetadata
    app_alias: str | None
    previous_apks: list[str] = field(default_factory=list)
    pinned_patches: list[PinnedPatchInfo] = field(default_factory=list)
    baseline_lines: list[str] = field(default_factory=list)
    slowest_queries: list[dict[str, object]] = field(default_factory=list)
    baseline_ok: bool | None = None
    reflection_ok: bool | None = None
    reflection_summary: str = ""
    reflection_problems: list[str] = field(default_factory=list)
    unit_tests_ok: bool | None = None
    unit_test_summary: list[dict[str, object]] = field(default_factory=list)
    method_drift: dict[str, object] | None = None
    method_drift_note: str = ""
    suggested_commands: list[str] = field(default_factory=list)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_version_tuple(text: str) -> tuple[int, ...]:
    parts = re.findall(r"\d+", text)
    return tuple(int(p) for p in parts) if parts else (0,)


def find_sdk_tool(tool_name: str, repo_root: Path = REPO_ROOT) -> Path | None:
    on_path = shutil.which(tool_name)
    if on_path:
        return Path(on_path)

    sdk_roots: list[Path] = []
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(env_key)
        if value:
            sdk_roots.append(Path(value))

    local_props = repo_root / "local.properties"
    if local_props.is_file():
        for line in local_props.read_text(errors="ignore").splitlines():
            line = line.strip()
            if line.startswith("sdk.dir="):
                raw = line.split("=", 1)[1].replace(r"\:", ":").replace(r"\\", "\\")
                sdk_roots.append(Path(raw))

    sdk_roots.append(Path.home() / "Library" / "Android" / "sdk")
    sdk_roots.append(Path.home() / "Android" / "Sdk")

    candidates: list[Path] = []
    for root in sdk_roots:
        bt_dir = root / "build-tools"
        if bt_dir.is_dir():
            for child in bt_dir.iterdir():
                candidate = child / tool_name
                if candidate.is_file():
                    candidates.append(candidate)
    if not candidates:
        return None
    candidates.sort(key=lambda p: parse_version_tuple(p.parent.name), reverse=True)
    return candidates[0]


def parse_aapt2_badging(output: str) -> ApkMetadata:
    match = re.search(
        r"package:\s+name='([^']+)'\s+versionCode='([^']*)'\s+versionName='([^']*)'",
        output,
    )
    if not match:
        raise ValueError("Could not parse package/version metadata from aapt2 output")
    return ApkMetadata(
        package_name=match.group(1),
        version_code=match.group(2),
        version_name=match.group(3),
    )


def inspect_apk_metadata(apk_path: Path, aapt2_path: Path) -> ApkMetadata:
    proc = subprocess.run(
        [str(aapt2_path), "dump", "badging", str(apk_path)],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"aapt2 dump badging failed ({proc.returncode}): {proc.stderr.strip()}")
    return parse_aapt2_badging(proc.stdout)


def is_split_bundle(path: Path) -> bool:
    if not zipfile.is_zipfile(path):
        raise ValueError(f"{path} is not a valid APK or zip archive")
    with zipfile.ZipFile(path) as archive:
        names = set(archive.namelist())
        if "AndroidManifest.xml" in names:
            return False
        if "base.apk" in names:
            return True
        apk_entries = [n for n in names if n.endswith(".apk")]
        if apk_entries:
            return True
    raise ValueError(f"{path} contains neither AndroidManifest.xml nor base.apk")


def extract_base_apk_to(source: Path, dest: Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(source) as archive:
        entry = "base.apk"
        if entry not in archive.namelist():
            candidates = sorted(
                n for n in archive.namelist() if n.endswith(".apk") and "base" in Path(n).name.lower()
            )
            if not candidates:
                candidates = sorted(n for n in archive.namelist() if n.endswith(".apk"))
            if not candidates:
                raise ValueError(f"{source} has no embedded APK entry")
            entry = candidates[0]
        with archive.open(entry) as src_stream, dest.open("wb") as dst_stream:
            shutil.copyfileobj(src_stream, dst_stream)


def stage_base_apk(
    input_path: Path,
    binaries_dir: Path,
    aapt2_path: Path,
    no_copy: bool = False,
) -> tuple[Path, ApkMetadata, str]:
    split = is_split_bundle(input_path)
    if split:
        with tempfile.TemporaryDirectory(prefix="nexalloy-triage-") as tmpdir:
            temp_apk = Path(tmpdir) / "base.apk"
            extract_base_apk_to(input_path, temp_apk)
            meta = inspect_apk_metadata(temp_apk, aapt2_path)
            digest = sha256_file(temp_apk)
            if no_copy:
                staged = binaries_dir / f"{meta.package_name}_{meta.version_name}.apk"
                return staged, meta, digest
            staged = binaries_dir / f"{meta.package_name}_{meta.version_name}.apk"
            binaries_dir.mkdir(parents=True, exist_ok=True)
            if not staged.exists() or sha256_file(staged) != digest:
                shutil.copy2(temp_apk, staged)
            return staged, meta, digest

    meta = inspect_apk_metadata(input_path, aapt2_path)
    digest = sha256_file(input_path)
    if no_copy:
        return input_path.resolve(), meta, digest

    staged = binaries_dir / f"{meta.package_name}_{meta.version_name}.apk"
    binaries_dir.mkdir(parents=True, exist_ok=True)
    if input_path.resolve() != staged.resolve():
        if not staged.exists() or sha256_file(staged) != digest:
            shutil.copy2(input_path, staged)
    return staged, meta, digest


def find_previous_apks(binaries_dir: Path, package_name: str, current_apk: Path) -> list[Path]:
    if not binaries_dir.is_dir():
        return []
    prefix = f"{package_name}_"
    current_resolved = current_apk.resolve()
    matches = [
        p
        for p in binaries_dir.iterdir()
        if p.is_file()
        and p.suffix == ".apk"
        and p.name.startswith(prefix)
        and p.resolve() != current_resolved
    ]
    matches.sort(key=lambda p: parse_version_tuple(p.stem[len(prefix) :]), reverse=True)
    return matches


def collect_string_constants(source_dirs: tuple[str, ...], repo_root: Path = REPO_ROOT) -> dict[str, str]:
    consts: dict[str, str] = {}
    const_re = re.compile(r'\b(?:const\s+)?val\s+([A-Z][A-Z0-9_]+)\s*=\s*"([^"]+)"')
    for rel in source_dirs:
        root = repo_root / rel
        if not root.is_dir():
            continue
        for kt in root.rglob("*.kt"):
            text = kt.read_text(errors="ignore")
            for name, value in const_re.findall(text):
                consts[name] = value
    return consts


def scan_pinned_patches(
    source_dirs: tuple[str, ...],
    target_version: str,
    repo_root: Path = REPO_ROOT,
) -> list[PinnedPatchInfo]:
    """Find patches with supportedVersions = setOf(...) / listOf(...) in the app's sources."""
    consts = collect_string_constants(source_dirs, repo_root)
    results: list[PinnedPatchInfo] = []
    patch_re = re.compile(r"\bpatch\s*\((.*?)\)\s*\{", re.DOTALL)
    name_re = re.compile(r'\bname\s*=\s*"([^"]+)"')
    versions_re = re.compile(r"\bsupportedVersions\s*=\s*(?:setOf|listOf)\s*\(([^)]*)\)", re.DOTALL)
    token_re = re.compile(r'"([^"]+)"|\b([A-Z][A-Z0-9_]+)\b')

    for rel in source_dirs:
        root = repo_root / rel
        if not root.is_dir():
            continue
        for kt in sorted(root.rglob("*.kt")):
            text = kt.read_text(errors="ignore")
            for match in patch_re.finditer(text):
                header = match.group(1)
                ver_match = versions_re.search(header)
                if not ver_match:
                    continue
                name_match = name_re.search(header)
                patch_name = name_match.group(1) if name_match else kt.stem
                resolved: list[str] = []
                for literal, ident in token_re.findall(ver_match.group(1)):
                    if literal:
                        resolved.append(literal)
                    elif ident in consts:
                        resolved.append(consts[ident])
                    elif ident:
                        resolved.append(f"<{ident}>")
                results.append(
                    PinnedPatchInfo(
                        patch_name=patch_name,
                        source_file=str(kt.relative_to(repo_root)),
                        supported_versions=resolved,
                        supports_target=target_version in resolved,
                    )
                )
    return results


def parse_slowest_queries(scan_json_path: Path, app_alias: str, version_name: str, limit: int = 5) -> list[dict[str, object]]:
    if not scan_json_path.is_file():
        return []
    try:
        data = json.loads(scan_json_path.read_text())
    except (OSError, json.JSONDecodeError):
        return []
    entries: list[dict[str, object]] = []
    for apk in data.get("apks", []):
        if apk.get("app") != app_alias or apk.get("versionName") != version_name:
            continue
        for group in apk.get("groups", []):
            pkg = group.get("package_name", "")
            for result in group.get("results", []):
                duration = result.get("duration_ms")
                if isinstance(duration, (int, float)):
                    entries.append(
                        {
                            "fingerprint": f"{pkg}.{result.get('fingerprint', '')}",
                            "status": result.get("status"),
                            "duration_ms": duration,
                            "matches": len(result.get("matches") or []),
                        }
                    )
    entries.sort(key=lambda item: item["duration_ms"], reverse=True)
    return entries[:limit]


def parse_junit_results(
    results_dir: Path,
    prefixes: tuple[str, ...],
    min_mtime: float = 0.0,
) -> list[dict[str, object]]:
    if not results_dir.is_dir():
        return []
    normalized = tuple(p.rstrip(".*") for p in prefixes)
    summaries: list[dict[str, object]] = []
    for xml_file in sorted(results_dir.glob("TEST-*.xml")):
        if min_mtime and xml_file.stat().st_mtime < min_mtime:
            continue
        try:
            root = ET.parse(xml_file).getroot()
        except ET.ParseError:
            continue
        suite_name = root.attrib.get("name", "")
        if normalized and not any(suite_name.startswith(pref) for pref in normalized):
            continue
        failures: list[str] = []
        skipped_cases: list[str] = []
        for case in root.findall("testcase"):
            case_name = case.attrib.get("name", "")
            fail_node = case.find("failure") or case.find("error")
            if fail_node is not None:
                msg = (fail_node.attrib.get("message") or fail_node.text or "").strip().splitlines()
                first_line = msg[0] if msg else "failed"
                failures.append(f"{case_name}: {first_line}")
            if case.find("skipped") is not None:
                skipped_cases.append(case_name)
        summaries.append(
            {
                "suite": suite_name,
                "tests": int(root.attrib.get("tests", 0)),
                "skipped": int(root.attrib.get("skipped", 0)),
                "failures": int(root.attrib.get("failures", 0)) + int(root.attrib.get("errors", 0)),
                "failure_details": failures,
                "skipped_cases": skipped_cases,
            }
        )
    return summaries


def read_method_drift(path: Path, app_alias: str, version_name: str, sha256: str, started: float):
    """Return (entry, note) for the drift report produced by this run for this exact APK.

    A report from an earlier run, from another host, from another version or from a
    different build of the same version is never used. Missing data is reported as
    unavailable, never as an absence of risk.
    """
    if not path.is_file() or path.stat().st_mtime < started:
        return None, "no method-drift report was produced by this run"
    try:
        data = json.loads(path.read_text())
    except (OSError, json.JSONDecodeError):
        return None, "method-drift report could not be read"
    if not isinstance(data, dict) or not isinstance(data.get("apks"), list):
        return None, "invalid method-drift report"
    matched = False
    for entry in data["apks"]:
        if not isinstance(entry, dict):
            continue
        if entry.get("host") != app_alias or entry.get("current_version") != version_name:
            continue
        matched = True
        if entry.get("current_sha256") != sha256:
            continue
        try:
            method_drift.render_summary(entry)
        except (KeyError, TypeError, ValueError, AttributeError):
            return None, "invalid method-drift entry"
        return entry, ""
    if matched:
        return None, "method-drift report was produced for a different build of this version"
    return None, f"method-drift report has no entry for {app_alias} {version_name}"


def reflection_results(path: Path, apk: str, started: float) -> tuple[str, list[str]]:
    """Read only a completed section for this invocation and this exact archive."""
    if not path.is_file() or path.stat().st_mtime < started:
        return "", []
    active = False
    problems = []
    for line in path.read_text().splitlines():
        if line.startswith("["):
            active = line == f"[{apk}]"
        elif active:
            if line.startswith(apk + " "):
                return line, problems
            if line.startswith(("mismatch ", "missing-class ", "query-error ")):
                problems.append(line)
    return "", []


def extract_reflection_problems(output: str) -> list[str]:
    problems: list[str] = []
    capture = False
    for line in output.splitlines():
        if "hardcoded reflection name(s) no longer resolve:" in line:
            capture = True
            continue
        if capture:
            stripped = line.strip()
            if not stripped or stripped.startswith("at ") or stripped.startswith("> Task"):
                if problems:
                    capture = False
                continue
            problems.append(stripped)
    return problems


def tail_lines(stdout: str, stderr: str, limit: int = 10) -> list[str]:
    merged = [line.strip() for line in (stderr + "\n" + stdout).splitlines() if line.strip()]
    return merged[-limit:]


def run_gradle(args: list[str], repo_root: Path = REPO_ROOT, online: bool = False) -> CommandResult:
    cmd = ["./gradlew", "--max-workers=2"]
    if not online:
        cmd.append("--offline")
    cmd.extend(args)
    proc = subprocess.run(
        cmd,
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=False,
    )
    return CommandResult(
        name=" ".join(args),
        command=cmd,
        exit_code=proc.returncode,
        stdout=proc.stdout,
        stderr=proc.stderr,
    )


def format_report(report: TriageReport) -> str:
    lines: list[str] = []
    lines.append(f"=== NexAlloy APK Triage: {report.metadata.package_name} {report.metadata.version_name} ===")
    lines.append(f"Base APK   : {report.base_apk}")
    lines.append(f"Version    : {report.metadata.version_name} (code {report.metadata.version_code})")
    lines.append(f"SHA-256    : {report.sha256}")
    lines.append(f"App alias  : {report.app_alias or 'unregistered'}")
    if report.previous_apks:
        lines.append(f"Prev APK(s): {', '.join(report.previous_apks)}")
    else:
        lines.append("Prev APK(s): none in app/binaries/")

    lines.append("")
    lines.append("-- Pinned patches (supportedVersions) --")
    if not report.pinned_patches:
        lines.append("  None (all patches are version-unrestricted or dynamically gated)")
    else:
        for item in report.pinned_patches:
            status = "OK" if item.supports_target else "EXCLUDED"
            versions = ", ".join(item.supported_versions) if item.supported_versions else "(dynamic)"
            lines.append(f"  [{status}] {item.patch_name} ({item.source_file}) -> {versions}")

    if report.baseline_ok is not None:
        lines.append("")
        status = "PASS" if report.baseline_ok else "NEEDS ATTENTION"
        lines.append(f"-- Fingerprint baselines ({status}) --")
        for line in report.baseline_lines or ["  (no baseline output)"]:
            lines.append(f"  {line}")
        if report.slowest_queries:
            lines.append("  Slowest queries:")
            for q in report.slowest_queries:
                lines.append(
                    f"    {q['duration_ms']} ms  {q['fingerprint']} ({q['status']}, matches={q['matches']})"
                )

    if report.method_drift is not None:
        lines.append("")
        lines.append(method_drift.render_summary(report.method_drift).rstrip())
        lines.append("")
        lines.append("Details: app/build/reports/fingerprints/method-drift.txt")
    elif report.method_drift_note:
        lines.append("")
        lines.append("-- Method behavior risks (UNAVAILABLE) --")
        lines.append(f"  {report.method_drift_note}")
        lines.append("  No comparison was made; this is not a statement that nothing changed.")

    if report.reflection_ok is not None:
        lines.append("")
        status = "PASS" if report.reflection_ok else "FAIL"
        lines.append(f"-- Reflection audit ({status}) --")
        if report.reflection_summary:
            lines.append(f"  {report.reflection_summary}")
            lines.append("  Details in app/build/reports/reflection/audit.txt")
        if not report.reflection_ok:
            for prob in report.reflection_problems or ["  Audit failed (see Gradle output)"]:
                lines.append(f"  {prob}")

    if report.unit_tests_ok is not None:
        lines.append("")
        status = "PASS" if report.unit_tests_ok else "FAIL"
        lines.append(f"-- App unit/fingerprint tests ({status}) --")
        if not report.unit_test_summary:
            lines.append("  (no test XML results matched)")
        for suite in report.unit_test_summary:
            lines.append(
                f"  {suite['suite']}: tests={suite['tests']} failures={suite['failures']} skipped={suite['skipped']}"
            )
            for detail in suite["failure_details"]:
                lines.append(f"    FAIL: {detail}")
            for skipped in suite["skipped_cases"]:
                lines.append(f"    SKIP: {skipped}")

    if report.suggested_commands:
        lines.append("")
        lines.append("-- Suggested next commands --")
        for cmd in report.suggested_commands:
            lines.append(f"  {cmd}")

    return "\n".join(lines) + "\n"


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="Path to host .apk, .apks, .apkm, or .xapk")
    parser.add_argument("--binaries-dir", type=Path, default=BINARIES_DIR, help="Directory for staged base APKs")
    parser.add_argument("--no-copy", action="store_true", help="Do not extract/copy base APK into app/binaries/")
    parser.add_argument("--skip-gradle", action="store_true", help="Skip all Gradle checks (metadata + pinned scan only)")
    parser.add_argument("--skip-baselines", action="store_true", help="Skip :app:checkFingerprintBaselines")
    parser.add_argument("--skip-reflection", action="store_true", help="Skip ReflectionNameAuditTest")
    parser.add_argument("--skip-unit-tests", action="store_true", help="Skip app-specific unit tests")
    parser.add_argument("--online", action="store_true", help="Run Gradle without --offline")
    parser.add_argument("--json", type=Path, dest="json_out", help="Write structured JSON report to this path")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)
    input_path = args.input
    if not input_path.is_file():
        print(f"triage_apk: file not found: {input_path}", file=sys.stderr)
        return 2

    aapt2 = find_sdk_tool("aapt2")
    if aapt2 is None:
        print("triage_apk: aapt2 not found (set ANDROID_HOME or local.properties sdk.dir)", file=sys.stderr)
        return 2

    staged_apk, meta, digest = stage_base_apk(input_path, args.binaries_dir, aapt2, no_copy=args.no_copy)
    spec = SPECS_BY_PACKAGE.get(meta.package_name)
    prev_apks = find_previous_apks(args.binaries_dir, meta.package_name, staged_apk)

    report = TriageReport(
        input_path=str(input_path),
        base_apk=str(staged_apk),
        sha256=digest,
        metadata=meta,
        app_alias=spec.alias if spec else None,
        previous_apks=[str(p) for p in prev_apks],
    )

    if spec:
        report.pinned_patches = scan_pinned_patches(spec.source_dirs, meta.version_name)

    any_failed = False
    if spec and not args.skip_gradle and not args.no_copy:
        if spec.supports_baselines and not args.skip_baselines:
            started = time.time()
            res = run_gradle(
                [":app:checkFingerprintBaselines", f"-Pnexalloy.fingerprintApps={spec.alias}"],
                online=args.online,
            )
            baselines_txt = REPORTS_DIR / "baselines.txt"
            if baselines_txt.is_file() and baselines_txt.stat().st_mtime >= started:
                report.baseline_lines = [
                    line for line in baselines_txt.read_text().splitlines() if line.strip()
                ]
                report.slowest_queries = parse_slowest_queries(
                    REPORTS_DIR / "scanFingerprintBaselines.json",
                    spec.alias,
                    meta.version_name,
                )
            else:
                report.baseline_lines = tail_lines(res.stdout, res.stderr)
            report.baseline_ok = res.exit_code == 0
            if not report.baseline_ok:
                any_failed = True
                report.method_drift_note = "fingerprint check failed"
            else:
                report.method_drift, report.method_drift_note = read_method_drift(
                    REPORTS_DIR / "method-drift.json", spec.alias, meta.version_name, digest, started
                )

        if spec.supports_reflection_audit and not args.skip_reflection:
            started = time.time() - 1.0
            res = run_gradle(
                [
                    ":app:testDebugUnitTest",
                    "--tests",
                    "io.github.nexalloy.ReflectionNameAuditTest",
                    f"-Pnexalloy.reflectionAuditApps={spec.alias}",
                    f"-Pnexalloy.reflectionAuditApk={staged_apk.resolve()}",
                ],
                online=args.online,
            )
            combined = res.stdout + "\n" + res.stderr
            report.reflection_summary, report.reflection_problems = reflection_results(
                REPORTS_DIR.parent / "reflection" / "audit.txt", staged_apk.name, started
            )
            report.reflection_ok = res.exit_code == 0 and bool(report.reflection_summary) and not report.reflection_problems
            if res.exit_code == 0 and not report.reflection_summary:
                report.reflection_problems = [f"No fresh, complete reflection report for {staged_apk.name}"]
            elif not report.reflection_ok and not report.reflection_problems:
                report.reflection_problems = extract_reflection_problems(combined) or tail_lines(
                    res.stdout, res.stderr
                )
            if not report.reflection_ok:
                any_failed = True

        if spec.test_patterns and not args.skip_unit_tests:
            started = time.time() - 1.0
            test_args = [":app:testDebugUnitTest"]
            for pattern in spec.test_patterns:
                test_args.extend(["--tests", pattern])
            res = run_gradle(test_args, online=args.online)
            report.unit_tests_ok = res.exit_code == 0
            report.unit_test_summary = parse_junit_results(
                TEST_RESULTS_DIR, spec.test_patterns, min_mtime=started
            )
            if not report.unit_tests_ok:
                if not report.unit_test_summary:
                    report.unit_test_summary = [
                        {
                            "suite": "gradle",
                            "tests": 0,
                            "skipped": 0,
                            "failures": 1,
                            "failure_details": tail_lines(res.stdout, res.stderr, limit=6),
                            "skipped_cases": [],
                        }
                    ]
                any_failed = True

    if prev_apks:
        old_apk = prev_apks[0]
        if report.reflection_problems:
            first_cls = re.search(r"(?:class|on)\s+([A-Za-z0-9_.$]+)", report.reflection_problems[0])
            if first_cls:
                report.suggested_commands.append(
                    f"python3 tools/diff_apk_targets.py {old_apk} {staged_apk} --class {first_cls.group(1)}"
                )
        else:
            report.suggested_commands.append(
                f"python3 tools/diff_apk_targets.py {old_apk} {staged_apk} --string <anchor>"
            )
    if spec and spec.supports_baselines and any(
        line.startswith("NEW ") for line in report.baseline_lines
    ):
        report.suggested_commands.append(
            f"./gradlew --offline :app:updateFingerprintBaselines -Pnexalloy.fingerprintApps={spec.alias}"
        )

    print(format_report(report), end="")
    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(asdict(report), indent=2, ensure_ascii=False) + "\n")

    return 1 if any_failed else 0


if __name__ == "__main__":
    sys.exit(main())
