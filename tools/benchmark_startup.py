#!/usr/bin/env python3
"""Benchmark module initialization and Android's reported first frame.

Examples (from the repository root, with one rooted device connected):
  python3 tools/benchmark_startup.py --label release-warm --rounds 5
  python3 tools/benchmark_startup.py --label release-rescan --mode rescan --rounds 3
  python3 tools/benchmark_startup.py --label first-install --mode fresh --rounds 1

warm: prime once, then restart with query results. rescan: remove only the cache
identity, retaining learned dependencies. fresh: remove the module query cache
and its plans. These modes never clear host app data or module feature settings.
Raw warmup samples and logs are retained; summary medians exclude warmups.
query_work_inclusive_ms includes nested queries and is not CPU time. Benchmark
wall_ms includes adb/log delivery; first_frame_ms is am start -W TotalTime, not
network content readiness. Device power/thermal state is recorded, not changed.
"""
import argparse
import datetime as dt
import hashlib
import json
from pathlib import Path
import queue
import re
import shlex
import statistics
import subprocess
import threading
import time
import uuid
import xml.etree.ElementTree as ET

APPS = {
    "youtube": ("com.google.android.youtube", "com.google.android.apps.youtube.app.watchwhile.WatchWhileActivity"),
    "music": ("com.google.android.apps.youtube.music", "com.google.android.apps.youtube.music.activities.MusicActivity"),
    "reddit": ("com.reddit.frontpage", "com.reddit.launch.main.MainActivity"),
}
REPO = Path(__file__).resolve().parent.parent


def line_pid(line):
    match = re.search(r"\[\s+\S+\s+\d+:\s*(\d+):\s*\d+\s+[A-Z]/", line)
    if not match:
        match = re.match(r"\d\d-\d\d\s+\S+\s+(\d+)\s+\d+\s+[A-Z]\s", line)
    return int(match[1]) if match else None


def startup_event(line, package, pid):
    if line_pid(line) != pid:
        return None
    for marker in ("GhostSew startup: ", "NexAlloy startup: "):
        if marker in line:
            try:
                data = json.loads(line.split(marker, 1)[1])
                return data if data.get("package") == package else None
            except (ValueError, TypeError):
                return None
    match = re.search(r"(?:GhostSew|NexAlloy) " + re.escape(package) + r" (cold|warm) init: (\d+)ms", line)
    return {"package": package, "mode": match[1], "total_ms": int(match[2])} if match else None


def without_identity(raw):
    root = ET.fromstring(raw)
    for node in list(root):
        if node.attrib.get("name") == "id":
            root.remove(node)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def parse_main_pid(ps, package, user):
    for line in ps.splitlines():
        fields = line.split()
        if len(fields) == 3 and fields[0].startswith(f"u{user}_") and fields[2] == package:
            return int(fields[1])
    return None


def first_frame_result(stdout):
    frame = re.search(r"^TotalTime:\s*(\d+)", stdout, re.M)
    status = re.search(r"^Status:\s*(.+)", stdout, re.M)
    return (int(frame[1]), "reported") if frame else (None, status[1].strip() if status else "unavailable")


class Adb:
    def __init__(self, serial=None):
        self.prefix = ["adb"] + (["-s", serial] if serial else [])
        self.user = int(self.shell("am get-current-user").strip())

    def run(self, *args, check=True, timeout=20, binary=False):
        return subprocess.run(self.prefix + list(args), capture_output=True,
                              text=not binary, errors=None if binary else "replace",
                              check=check, timeout=timeout)

    def shell(self, command, check=True):
        return self.run("shell", command, check=check).stdout

    def root(self, command, check=True):
        return self.shell("su -c " + shlex.quote(command), check=check)

    def main_pid(self, package):
        return parse_main_pid(self.shell("ps -A -o USER,PID,NAME"), package, self.user)

    def reset(self, package, mode, output):
        pref = f"/data/user/{self.user}/{package}/shared_prefs/xpmorphe.xml"
        if mode == "fresh":
            self.root(f"rm -f {shlex.quote(pref)} {shlex.quote(pref + '.bak')}")
        elif mode == "rescan":
            raw = self.root("cat " + shlex.quote(pref), check=False)
            if not raw.strip():
                return
            local = output / "rescan-cache.xml"
            local.write_bytes(without_identity(raw))
            remote = f"/data/local/tmp/ghostsew-cache-{uuid.uuid4().hex}.xml"
            try:
                self.run("push", str(local), remote)
                # Keep the original preference file's ownership and permissions.
                self.root(f"cat {shlex.quote(remote)} > {shlex.quote(pref)} && rm -f {shlex.quote(pref + '.bak')}")
            finally:
                self.root("rm -f " + shlex.quote(remote), check=False)
                local.unlink(missing_ok=True)

    def state(self):
        battery = self.shell("dumpsys battery")
        power = self.shell("dumpsys power")
        values = {}
        for key in ("level", "temperature", "status"):
            match = re.search(r"^\s*" + key + r":\s*(\d+)", battery, re.M)
            if match:
                values[key] = int(match[1])
        match = re.search(r"mWakefulness=(\w+)", power)
        if match:
            values["wakefulness"] = match[1]
        return values


class LogStream:
    def __init__(self, command, events, source):
        self.process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                        text=True, errors="replace", bufsize=1)
        self.thread = threading.Thread(target=self._read, args=(events, source), daemon=True)
        self.thread.start()

    def _read(self, events, source):
        for line in self.process.stdout:
            events.put((source, line))

    def close(self):
        self.process.terminate()
        try:
            self.process.wait(timeout=3)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait(timeout=3)
        self.thread.join(timeout=1)
        self.process.stdout.close()


def sample(adb, app, mode, output, timeout):
    package, activity = APPS[app]
    adb.shell(f"am force-stop --user {adb.user} {package}")
    adb.reset(package, mode, output)
    state = adb.state()
    events = queue.Queue()
    streams, logs = [], []
    launch = None
    report = {"app": app, "package": package, "device_before": state}
    try:
        paths = adb.root("ls -t /data/adb/lspd/log/modules_*.log", check=False).splitlines()
        if paths and paths[0].startswith("/data/adb/lspd/log/"):
            command = "su -c " + shlex.quote("tail -n 1 -F " + shlex.quote(paths[0]))
            streams.append(LogStream(adb.prefix + ["shell", command], events, "module"))
        streams.append(LogStream(adb.prefix + ["logcat", "-T", "1", "-v", "threadtime",
                         "ActivityTaskManager:I", "ActivityManager:I", "AndroidRuntime:E",
                         "LSPosedFramework:I", "GhostSew:I", "NexAlloy:I", "*:S"], events, "system"))
        started = time.monotonic()
        launch = subprocess.Popen(adb.prefix + ["shell", "am", "start", "--user", str(adb.user),
                        "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                        "-n", package + "/" + activity], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                        text=True, errors="replace")
        pid = None
        while time.monotonic() - started < min(timeout, 15):
            pid = adb.main_pid(package)
            if pid:
                break
            if launch.poll() is not None and launch.returncode != 0:
                raise RuntimeError("Activity did not start: " + launch.communicate()[1])
            time.sleep(.1)
        if not pid:
            raise RuntimeError("Host main process not found")
        report["pid"] = pid
        metric = None
        while time.monotonic() - started < timeout:
            try:
                source, line = events.get(timeout=.1)
                logs.append(f"[{source}] {line}")
                found = startup_event(line, package, pid)
                if found and (metric is None or "schema" in found):
                    metric = found
                    report["metrics"] = metric
                if line_pid(line) == pid and "FATAL EXCEPTION" in line:
                    raise RuntimeError("Host crashed; inspect retained logs")
            except queue.Empty:
                pass
            if metric is not None and launch.poll() is not None:
                stdout, stderr = launch.communicate()
                report.update(metrics=metric, launch_output=stdout, launch_error=stderr)
                report["first_frame_ms"], report["first_frame_status"] = first_frame_result(stdout)
                report["wall_ms"] = round((time.monotonic() - started) * 1000)
                expected = "warm" if mode == "warm" else "cold"
                if metric["mode"] != expected:
                    report["mode_mismatch"] = f"Expected {expected}, observed {metric['mode']}"
                break
        else:
            raise TimeoutError("No complete initialization/first-frame result before deadline")
    except (OSError, RuntimeError, ValueError, TimeoutError, subprocess.SubprocessError) as error:
        report["error"] = str(error)
    finally:
        if launch is not None:
            if launch.poll() is None:
                launch.terminate()
            try:
                launch.communicate(timeout=3)
            except subprocess.TimeoutExpired:
                launch.kill()
                launch.communicate()
        for stream in streams:
            stream.close()
        while not events.empty():
            source, line = events.get_nowait()
            logs.append(f"[{source}] {line}")
        (output / "startup.log").write_text("".join(logs))
        adb.shell(f"am force-stop --user {adb.user} {package}", check=False)
    report["device_after"] = adb.state()
    (output / "sample.json").write_text(json.dumps(report, indent=2))
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apps", nargs="+", choices=APPS, default=list(APPS))
    parser.add_argument("--serial")
    parser.add_argument("--label", default="startup")
    parser.add_argument("--mode", choices=("warm", "rescan", "fresh"), default="warm")
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--warmups", type=int)
    parser.add_argument("--timeout", type=int, default=90)
    parser.add_argument("--require-first-frame", action="store_true",
                        help="Fail if am start -W cannot report first frame (its internal wait may time out on long rescans)")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.rounds < 1 or args.timeout < 1 or (args.warmups is not None and args.warmups < 0):
        parser.error("rounds/timeout must be positive; warmups must be non-negative")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+", args.label) or args.label in (".", ".."):
        parser.error("label may contain letters, digits, dots, underscores and hyphens")
    if not args.serial:
        devices = subprocess.check_output(["adb", "devices"], text=True)
        ready = re.findall(r"^(\S+)\s+device$", devices, re.M)
        if len(ready) != 1:
            parser.error("Connect one authorized device or specify --serial")
    adb = Adb(args.serial)
    warmups = args.warmups if args.warmups is not None else (1 if args.mode == "warm" else 0)
    output = args.output or REPO / "app/build/reports/startup" / (args.label + "-" + dt.datetime.now().strftime("%Y%m%d-%H%M%S"))
    output.mkdir(parents=True, exist_ok=False)
    report = {"schema": 1, "label": args.label, "mode": args.mode, "created_at": dt.datetime.now(dt.timezone.utc).isoformat(),
              "device": adb.shell("getprop ro.product.model").strip(), "user": adb.user,
              "module_path": adb.shell("pm path io.github.zailinn.ghostsew").strip(), "samples": []}
    report["versions"] = {}
    for package in [APPS[app][0] for app in args.apps] + ["io.github.zailinn.ghostsew"]:
        info = adb.shell("dumpsys package " + package)
        version = re.search(r"versionName=([^\s]+)", info)
        report["versions"][package] = version[1] if version else None
    module = report["module_path"].splitlines()[0].removeprefix("package:")
    digest = adb.shell("sha256sum " + shlex.quote(module), check=False).split()
    if digest and re.fullmatch(r"[a-fA-F0-9]{64}", digest[0]):
        report["installed_release_sha256"] = digest[0]
    apk = REPO / "app/build/outputs/apk/release/app-release.apk"
    if apk.exists():
        report["local_release_sha256"] = hashlib.sha256(apk.read_bytes()).hexdigest()
        report["local_release_note"] = "Local artifact only; not proof that this APK is installed"
    failed = False
    for index in range(warmups + args.rounds):
        for app in args.apps:
            folder = output / f"{index:02d}-{app}"
            folder.mkdir()
            result = sample(adb, app, args.mode, folder, args.timeout)
            result.update(round=index, warmup=index < warmups)
            report["samples"].append(result)
            if not result["warmup"] and ("error" in result or "mode_mismatch" in result):
                failed = True
            if not result["warmup"] and args.require_first_frame and result.get("first_frame_status") != "reported":
                failed = True
            print(json.dumps(result), flush=True)
            (output / "report.json").write_text(json.dumps(report, indent=2))
    report["summary"] = {}
    for app in args.apps:
        samples = [r for r in report["samples"] if r["app"] == app and not r["warmup"] and "error" not in r and "mode_mismatch" not in r]
        report["summary"][app] = {"samples": len(samples), "module_median_ms": statistics.median([r["metrics"]["total_ms"] for r in samples]) if samples else None,
            "first_frame_median_ms": statistics.median([r["first_frame_ms"] for r in samples if r["first_frame_ms"] is not None]) if any(r["first_frame_ms"] is not None for r in samples) else None}
    (output / "report.json").write_text(json.dumps(report, indent=2))
    print("Report:", output / "report.json")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
