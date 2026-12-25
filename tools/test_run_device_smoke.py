import argparse
import json
from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from tools import run_device_smoke as smoke


class SmokeRunnerTest(unittest.TestCase):
    def test_exact_apks_and_stale_metadata(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            expected = []
            for folder, name, package in (
                ("debug", "app-debug.apk", smoke.APP),
                ("androidTest/debug", "app-debug-androidTest.apk", smoke.TEST),
            ):
                directory = root / "app/build/outputs/apk" / folder
                directory.mkdir(parents=True)
                metadata = directory / "output-metadata.json"
                metadata.write_text(json.dumps(dict(applicationId=package, elements=[dict(outputFile=name)])))
                (directory / name).touch()
                expected.append(directory / name)
            self.assertEqual(smoke.apk_paths(root), expected)
            for package, name in (("stale", name), (smoke.TEST, "../debug.apk"), (smoke.TEST, "missing.apk")):
                metadata.write_text(json.dumps(dict(applicationId=package, elements=[dict(outputFile=name)])))
                with self.assertRaises(RuntimeError):
                    smoke.apk_paths(root)

    def test_device_selection(self):
        output = "List of devices attached\na offline\nb unauthorized\n"
        with self.assertRaises(RuntimeError):
            smoke.choose_device(output, None)
        output += "c\tdevice model:Phone\n"
        self.assertEqual(smoke.choose_device(output, None), "c")
        output += "d\tdevice\n"
        with self.assertRaisesRegex(RuntimeError, "serial"):
            smoke.choose_device(output, None)
        self.assertEqual(smoke.choose_device(output, "d"), "d")
        with self.assertRaises(RuntimeError):
            smoke.choose_device(output, "b")

    def test_instrument_counts(self):
        self.assertEqual(smoke.instrument_counts("OK (1 test)"), (1, 0))
        raw = "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_STATUS_CODE: -4\nOK (2 tests)"
        self.assertEqual(smoke.instrument_counts(raw), (1, 1))
        for output in ("OK (0 tests)", "Process crashed", "OK (2 tests)\nFAILURES!!!",
                       "INSTRUMENTATION_STATUS_CODE: -2\nOK (2 tests)"):
            with self.assertRaises(RuntimeError):
                smoke.instrument_counts(output)

    def test_signature_conflicts(self):
        for message in ("INSTALL_FAILED_UPDATE_INCOMPATIBLE", "signatures do not match",
                        "INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES", "signature mismatch"):
            self.assertTrue(smoke.signature_conflict(message))
        self.assertFalse(smoke.signature_conflict("INSTALL_FAILED_VERSION_DOWNGRADE"))

    def test_shell_json_is_one_argument(self):
        value = """don't split $HOME; "quoted" & *"""
        with patch.object(smoke.json, "dumps", return_value=value):
            args = shlex.split(smoke.content_command())
        self.assertEqual(args[-2:], ["--arg", value])
        self.assertEqual(json.loads(shlex.split(smoke.content_command())[-1])["appliedCount"], 1)

    def test_crash_log_delta(self):
        old = f"123 E AndroidRuntime: Process: {smoke.APP}, PID: 1"
        other = f"124 E AndroidRuntime: Process: {smoke.APP}.test, PID: 2"
        new = f"125 E AndroidRuntime: Process: {smoke.APP}:remote, PID: 3"
        self.assertEqual(smoke.crash_records("\n".join([old, other, new])) - smoke.crash_records(old), {new})

    def simulate(self, conflict=False, failed=False):
        calls = []

        def fake(command, **kwargs):
            calls.append(command)
            text = "Success"
            if "devices" in command:
                text = "serial123 device\n"
            elif "install" in command and conflict:
                text = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]"
            elif "instrument" in command:
                text = "FAILURES!!!" if failed else "OK (10 tests)"
            elif command[-1].startswith("content call"):
                text = "Result: null"
            return subprocess.CompletedProcess(command, 0, text)

        args = argparse.Namespace(adb="adb", serial=None, skip_build=True)
        with patch("builtins.print"), patch.object(smoke, "apk_paths", return_value=["app.apk", "test.apk"]), \
                patch.object(smoke.subprocess, "run", side_effect=fake):
            if conflict or failed:
                with self.assertRaisesRegex(RuntimeError, "不会自动卸载" if conflict else "Instrumentation"):
                    smoke.run(args)
            else:
                smoke.run(args)
        return [c[3:] for c in calls[1:]]

    def test_conflict_stops_at_first_install(self):
        calls = self.simulate(conflict=True)
        self.assertEqual(calls[-1], ["install", "-r", "-t", "app.apk"])
        self.assertFalse(any("uninstall" in c for c in calls))

    def test_only_new_test_package_cleaned_even_on_failure(self):
        for failure in (False, True):
            calls = self.simulate(failed=failure)
            self.assertIn(["shell", "am", "force-stop", smoke.APP], calls)
            self.assertIn(["shell", "am", "instrument", "-w", "-r", smoke.RUNNER], calls)
            self.assertEqual([c for c in calls if "uninstall" in c], [["uninstall", smoke.TEST]])
