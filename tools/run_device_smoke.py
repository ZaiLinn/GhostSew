#!/usr/bin/env python3
"""Build and run GhostSew's debug instrumentation suite on one Android device."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
APP = "io.github.zailinn.ghostsew"
TEST = APP + ".test"
RUNNER = TEST + "/androidx.test.runner.AndroidJUnitRunner"
CONFLICT = ("手机上已安装不同签名的正式版 GhostSew，请先改用模拟器或手动处理，"
            "脚本不会自动卸载以保护你的 LSPosed 配置")


def find_adb(explicit):
    if explicit:
        return explicit
    found = shutil.which("adb")
    if found:
        return found
    homes = [os.environ.get("ANDROID_HOME")]
    local = ROOT / "local.properties"
    if local.is_file():
        for line in local.read_text().splitlines():
            key, _, value = line.partition("=")
            if key.strip() == "sdk.dir":
                homes.append(value.strip().replace(r"\ ", " "))
    for home in filter(None, homes):
        path = Path(home) / "platform-tools" / "adb"
        if path.is_file():
            return str(path)
    raise RuntimeError("找不到 adb，请用 --adb 指定路径。")


def choose_device(output, serial):
    devices = [m[1] for m in re.finditer(r"^(\S+)[ \t]+device(?:[ \t]|$)", output, re.M)]
    if serial:
        if serial not in devices:
            raise RuntimeError("指定的设备未连接或未授权。")
        return serial
    if not devices:
        raise RuntimeError("没有可用的 ADB 设备，请连接并授权手机或启动模拟器。")
    if len(devices) > 1:
        raise RuntimeError("有多台设备，请使用 --serial 指定目标。")
    return devices[0]


def apk_paths(root):
    base = root / "app/build/outputs/apk"
    paths = []
    for folder, package in (("debug", APP), ("androidTest/debug", TEST)):
        directory = base / folder
        metadata = json.loads((directory / "output-metadata.json").read_text())
        elements = metadata.get("elements", [])
        if metadata.get("applicationId") != package or len(elements) != 1:
            raise RuntimeError(f"{folder} 构建包名或数量不符，请重新构建。")
        name = elements[0].get("outputFile", "")
        path = directory / name
        if Path(name).name != name or path.suffix != ".apk" or not path.is_file():
            raise RuntimeError(f"{folder} 找不到有效的 APK，请重新构建。")
        paths.append(path)
    return paths


def signature_conflict(output):
    return bool(re.search(r"INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures?.*(?:mismatch|do not match|"
                          r"inconsistent|incompatible|conflict)|INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES",
                          output, re.I))


def instrument_counts(output):
    ok = re.search(r"\bOK \((\d+) tests?\)", output)
    if not ok or any(marker in output for marker in (
        "FAILURES!!!", "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "INSTRUMENTATION_RESULT: shortMsg="
    )):
        raise RuntimeError("Instrumentation 未成功完成，请检查设备上的测试结果。")
    codes = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)\s*$", output, re.M)
    skipped = sum(code in ("-3", "-4") for code in codes)
    passed = codes.count("0") if codes else int(ok[1])
    if not int(ok[1]) or not passed or "-1" in codes or "-2" in codes:
        raise RuntimeError("没有通过的测试或存在失败用例。")
    return passed, skipped


def content_command():
    payload = json.dumps(dict(packageName="com.google.android.youtube", hostVersion="smoke",
                              moduleVersion="smoke", coldStart=False, totalMs=1, appliedCount=1))
    return (f"content call --uri content://{APP}.diagnostics --method record_diagnostics "
            f"--arg {shlex.quote(payload)}")


def crash_records(output):
    # Keep only timestamped process markers. Never echo raw logcat, identifiers or secrets.
    return {line for line in output.splitlines()
            if re.search(rf"Process: {re.escape(APP)}(?::[\w.]+)?, PID: \d+", line)}


def adb_output(adb, *args):
    proc = subprocess.run([*adb, *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, errors="replace")
    if args[0] == "install":
        if signature_conflict(proc.stdout):
            raise RuntimeError(CONFLICT)
        if "Success" not in proc.stdout or "Failure" in proc.stdout:
            raise RuntimeError("安装失败，已停止。请检查设备空间及版本兼容性。")
    if proc.returncode:
        raise RuntimeError(f"ADB 操作失败 ({args[0]}，退出码 {proc.returncode})")
    return proc.stdout


def run(args):
    exe = find_adb(args.adb)
    serial = choose_device(adb_output([exe], "devices", "-l"), args.serial)
    adb = [exe, "-s", serial]
    if not args.skip_build:
        cmd = ["./gradlew", "--max-workers=2"]
        if args.gradle_init_script:
            cmd.extend(["-I", str(args.gradle_init_script.resolve())])
        cmd.extend([":app:assembleDebug", ":app:assembleDebugAndroidTest"])
        if subprocess.run(cmd, cwd=ROOT).returncode:
            raise RuntimeError("构建失败。若依赖下载失败，可用 --gradle-init-script 指定本地镜像脚本 (-I)。")
    app, test = apk_paths(ROOT)
    existing = adb_output(adb, "shell", "pm", "list", "packages", TEST)
    if "Error" in existing or "Exception" in existing:
        raise RuntimeError("无法确认测试包安装状态，已停止。")
    already_installed = f"package:{TEST}" in existing.splitlines()
    adb_output(adb, "install", "-r", "-t", str(app))
    adb_output(adb, "shell", "am", "force-stop", APP)
    adb_output(adb, "install", "-r", "-t", str(test))
    try:
        print("运行设置启动、开关持久化、诊断 IPC 和诊断卡 UI 测试…", flush=True)
        result = adb_output(adb, "shell", "am", "instrument", "-w", "-r", RUNNER)
        passed, skipped = instrument_counts(result)
        print(f"Instrumentation 通过 {passed} 项，跳过 {skipped} 项。")
        if skipped:
            print("跳过的分支未验证（无 LSPosed 服务时跳过远程偏好测试）。")
        log = ("logcat", "-d", "-t", "300", "-v", "epoch", "-s", "AndroidRuntime:E")
        before = crash_records(adb_output(adb, *log))
        response = adb_output(adb, "shell", content_command()).strip()
        if crash_records(adb_output(adb, *log)) - before:
            raise RuntimeError("外部调用期间检测到 GhostSew 进程崩溃。")
        if response not in ("Result: null", "No result found.", "No result found"):
            raise RuntimeError("Shell UID 调用未得到预期的空结果。")
        print("Shell UID 写入被拒，限量日志中未发现模块新增崩溃。未验证真实宿主注入。")
    finally:
        if not already_installed:
            if "Success" not in adb_output(adb, "uninstall", TEST):
                raise RuntimeError("测试 APK 清理失败。")


def main():
    parser = argparse.ArgumentParser(description="在一台 Android 设备上运行 GhostSew 冒烟测试")
    parser.add_argument("--adb")
    parser.add_argument("--serial")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--gradle-init-script", type=Path)
    try:
        run(parser.parse_args())
    except (RuntimeError, OSError, ValueError) as error:
        print(f"冒烟测试未完成：{error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
