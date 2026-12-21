"""Unit tests for tools/triage_apk.py without requiring real APKs or Gradle."""

from dataclasses import asdict
import json
import os
from pathlib import Path
import re
import tempfile
import unittest
import zipfile
from unittest.mock import patch, Mock

import triage_apk


class HostRegistryTest(unittest.TestCase):
    """Check the cross-language boundary without starting Gradle or opening APKs."""

    def test_specs_match_audit_hosts_and_fingerprint_capabilities(self):
        root = triage_apk.REPO_ROOT / "app/src/test/java/io/github/nexalloy"
        audit = (root / "ReflectionNameAuditTest.kt").read_text()
        report = (root / "FingerprintTestReport.kt").read_text()
        # Compare lists before constructing maps so duplicate keys cannot disappear.
        hosts = re.findall(r'(?m)^\s*Host\(\s*"([^"]+)"\s*,\s*"([^"]+)"', audit)
        block = re.search(r'val targets\s*=\s*mapOf\((.*?)\n\s*\)', report, re.S)
        self.assertIsNotNone(block, "Cannot locate FingerprintTestReport.targets")
        targets = re.findall(r'"([^"]+)"\s+to\s+"([^"]+)"', re.sub(r'//.*', '', block[1]))
        specs = triage_apk.APP_SPECS
        self.assertCountEqual([(s.package_name, s.alias) for s in specs], hosts,
                              "triage packages and aliases must match ReflectionNameAuditTest")
        self.assertCountEqual([(s.package_name, s.alias) for s in specs if s.supports_baselines],
                              targets, "supports_baselines must match FingerprintTestReport.targets")
        for spec in specs:
            with self.subTest(host=spec.package_name):
                self.assertTrue(spec.supports_reflection_audit)
                self.assertRegex(spec.alias, r'^[a-z0-9]+$')
                self.assertNotEqual(spec.alias, "all")
                self.assertTrue(spec.source_dirs)
                for directory in spec.source_dirs:
                    self.assertTrue((triage_apk.REPO_ROOT / directory).is_dir(), directory)


class TriageApkTest(unittest.TestCase):
    def test_parse_aapt2_badging(self) -> None:
        sample = (
            "package: name='org.wikipedia' versionCode='50625' versionName='50625-r-2026-12-14' "
            "platformBuildVersionName='17'\n"
            "sdkVersion:'26'\n"
        )
        meta = triage_apk.parse_aapt2_badging(sample)
        self.assertEqual("org.wikipedia", meta.package_name)
        self.assertEqual("50625", meta.version_code)
        self.assertEqual("50625-r-2026-12-14", meta.version_name)

    def test_split_bundle_detection_and_extraction(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            standalone = root / "standalone.apk"
            with zipfile.ZipFile(standalone, "w") as zf:
                zf.writestr("AndroidManifest.xml", b"manifest")
                zf.writestr("classes.dex", b"dex")
            self.assertFalse(triage_apk.is_split_bundle(standalone))

            bundle = root / "sample.apks"
            with zipfile.ZipFile(bundle, "w") as zf:
                zf.writestr("base.apk", standalone.read_bytes())
                zf.writestr("split_config.arm64_v8a.apk", b"split")
            self.assertTrue(triage_apk.is_split_bundle(bundle))

            extracted = root / "out" / "base.apk"
            triage_apk.extract_base_apk_to(bundle, extracted)
            self.assertEqual(standalone.read_bytes(), extracted.read_bytes())

    def test_find_previous_apks_orders_newest_first(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old1 = root / "com.facebook.katana_588.0.0.42.55.apk"
            old2 = root / "com.facebook.katana_590.1.0.10.11.apk"
            curr = root / "com.facebook.katana_591.1.0.61.56.apk"
            other = root / "org.wikipedia_50625-r-2026-12-14.apk"
            for p in (old1, old2, curr, other):
                p.write_bytes(b"apk")
            prev = triage_apk.find_previous_apks(root, "com.facebook.katana", curr)
            self.assertEqual([old2, old1], prev)

    def test_scan_pinned_patches_resolves_constants(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            pkg = root / "app" / "src" / "main" / "java" / "demo"
            pkg.mkdir(parents=True)
            (pkg / "Hook.kt").write_text('internal const val VER_NEW = "2.0"\n')
            (pkg / "PatchA.kt").write_text(
                'val PatchA = patch(\n'
                '    name = "Feature A",\n'
                '    supportedVersions = setOf("1.0", VER_NEW),\n'
                ') {}\n'
                'val PatchB = patch(\n'
                '    name = "Feature B",\n'
                '    supportedVersions = setOf("1.0"),\n'
                ') {}\n'
            )
            pinned = triage_apk.scan_pinned_patches(("app/src/main/java/demo",), "2.0", repo_root=root)
            self.assertEqual(2, len(pinned))
            by_name = {p.patch_name: p for p in pinned}
            self.assertTrue(by_name["Feature A"].supports_target)
            self.assertEqual(["1.0", "2.0"], by_name["Feature A"].supported_versions)
            self.assertFalse(by_name["Feature B"].supports_target)

    def test_reflection_report_must_be_fresh_complete_and_for_selected_apk(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "audit.txt"
            problem = "mismatch Sample.kt:12 c.getMethod(load) on x.Player"
            path.write_text("[old.apk]\nmissing-class Old.kt:10\n[new.apk]\n" + problem + "\n")
            self.assertEqual(("", []), triage_apk.reflection_results(path, "new.apk", 0))
            summary = "new.apk 2.0: {mismatch=1}"
            path.write_text(path.read_text() + summary + "\n")
            self.assertEqual((summary, [problem]), triage_apk.reflection_results(path, "new.apk", 0))
            self.assertEqual(("", []), triage_apk.reflection_results(path, "other.apk", 0))
            self.assertEqual(("", []), triage_apk.reflection_results(path, "new.apk", path.stat().st_mtime + 1))

    def test_extract_reflection_problems(self) -> None:
        log = (
            "org.opentest4j.AssertionFailedError: 2 hardcoded reflection name(s) no longer resolve:\n"
            "  Foo.kt:12: class com.example.Missing not in com.example\n"
            "  Bar.kt:44: getDeclaredMethod(\"baz\") on com.example.Ok in com.example — no member with that name\n"
            "    at org.junit.jupiter.api.Assertions.assertTrue(Assertions.java:1)\n"
        )
        problems = triage_apk.extract_reflection_problems(log)
        self.assertEqual(2, len(problems))
        self.assertIn("com.example.Missing", problems[0])
        self.assertIn("baz", problems[1])

    def test_parse_junit_results(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "TEST-io.github.nexalloy.revanced.wikipedia.SampleTest.xml").write_text(
                '<testsuite name="io.github.nexalloy.revanced.wikipedia.SampleTest" tests="2" skipped="1" failures="0" errors="0">'
                '<testcase name="okTest"/>'
                '<testcase name="skipTest"><skipped/></testcase>'
                '</testsuite>'
            )
            results = triage_apk.parse_junit_results(root, ("io.github.nexalloy.revanced.wikipedia.*",))
            self.assertEqual(1, len(results))
            self.assertEqual(2, results[0]["tests"])
            self.assertEqual(1, results[0]["skipped"])
            self.assertEqual(["skipTest"], results[0]["skipped_cases"])


class MethodDriftTriageTest(unittest.TestCase):
    """The drift section is advisory and never reuses a report from another run."""

    def entry(self, **overrides):
        base = {
            "host": "twitter",
            "current_version": "12.52.0-prod.01",
            "current_sha256": "b" * 64,
            "reference_version": "12.48.0-prod.01",
            "reference_source": "baseline",
            "status": "available",
            "reason": None,
            "unique_method_targets": 79,
            "comparable_methods": 70,
            "not_comparable": 4,
            "ambiguous": 1,
            "body_unavailable": 4,
            "callers_unavailable": 0,
            "high": 1,
            "medium": 1,
            "info": 12,
            "unchanged": 68,
            "risks": [
                {
                    "host": "twitter",
                    "old_version": "12.48.0-prod.01",
                    "new_version": "12.52.0-prod.01",
                    "fingerprint_keys": ["example.High"],
                    "old_descriptor": "La;->a()Z",
                    "new_descriptor": "La;->a()Z",
                    "severity": "HIGH",
                    "reason_codes": ["BODY_BECAME_CONSTANT"],
                    "pairing_method": "identical_descriptor",
                    "old_features": {"bodyKind": "NORMAL", "instructionCount": 42,
                                     "directCallerCount": 12, "conditionalBranchCount": 5,
                                     "invokeCount": 7, "fieldReadCount": 1,
                                     "fieldWriteCount": 0, "constantKind": "NONE"},
                    "new_features": {"bodyKind": "CONSTANT_RETURN", "instructionCount": 2,
                                     "directCallerCount": 0, "conditionalBranchCount": 0,
                                     "invokeCount": 0, "fieldReadCount": 0,
                                     "fieldWriteCount": 0, "constantKind": "ZERO"},
                },
                {
                    "host": "twitter",
                    "old_version": "12.48.0-prod.01",
                    "new_version": "12.52.0-prod.01",
                    "fingerprint_keys": ["example.Medium"],
                    "old_descriptor": "Lb;->b()V",
                    "new_descriptor": "Lb;->b()V",
                    "severity": "MEDIUM",
                    "reason_codes": ["CALLERS_DROPPED_TO_ZERO"],
                    "pairing_method": "identical_descriptor",
                    "old_features": {"bodyKind": "NORMAL", "instructionCount": 20,
                                     "directCallerCount": 8, "conditionalBranchCount": 2,
                                     "invokeCount": 3, "fieldReadCount": 0,
                                     "fieldWriteCount": 0, "constantKind": "NONE"},
                    "new_features": {"bodyKind": "NORMAL", "instructionCount": 20,
                                     "directCallerCount": 0, "conditionalBranchCount": 2,
                                     "invokeCount": 3, "fieldReadCount": 0,
                                     "fieldWriteCount": 0, "constantKind": "NONE"},
                },
                {
                    "host": "twitter",
                    "old_version": "12.48.0-prod.01",
                    "new_version": "12.52.0-prod.01",
                    "fingerprint_keys": ["example.Info"],
                    "old_descriptor": "Lc;->c()V",
                    "new_descriptor": "Lc;->c()V",
                    "severity": "INFO",
                    "reason_codes": ["OPCODE_HASH_CHANGED"],
                    "pairing_method": "identical_descriptor",
                    "old_features": {"bodyKind": "NORMAL", "instructionCount": 10,
                                     "directCallerCount": 2, "conditionalBranchCount": 1,
                                     "invokeCount": 1, "fieldReadCount": 0,
                                     "fieldWriteCount": 0, "constantKind": "NONE"},
                    "new_features": {"bodyKind": "NORMAL", "instructionCount": 10,
                                     "directCallerCount": 2, "conditionalBranchCount": 1,
                                     "invokeCount": 1, "fieldReadCount": 0,
                                     "fieldWriteCount": 0, "constantKind": "NONE"},
                },
            ],
            "not_comparable_details": [],
            "ambiguous_details": [],
        }
        base.update(overrides)
        return base

    def report(self, **overrides):
        base = dict(
            input_path="in.apk",
            base_apk="base.apk",
            sha256="b" * 64,
            metadata=triage_apk.ApkMetadata("com.twitter.android", "12.52.0-prod.01", "1"),
            app_alias="twitter",
        )
        base.update(overrides)
        return triage_apk.TriageReport(**base)

    def write_drift(self, directory, apks, mtime=None):
        path = Path(directory) / "method-drift.json"
        path.write_text(json.dumps({"apks": apks}))
        if mtime is not None:
            os.utime(path, (mtime, mtime))
        return path

    def test_fresh_report_for_this_apk_is_used(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = self.write_drift(tmp, [self.entry()])
            entry, note = triage_apk.read_method_drift(
                path, "twitter", "12.52.0-prod.01", "b" * 64, 0)
            self.assertEqual("", note)
            self.assertEqual("available", entry["status"])

    def test_main_skips_or_rejects_drift_after_baseline_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "input.apk"
            apk.touch()
            staged = (apk, self.report().metadata, "b" * 64)
            with patch.object(triage_apk, "find_sdk_tool", return_value="aapt2"), \
                    patch.object(triage_apk, "stage_base_apk", return_value=staged), \
                    patch.object(triage_apk, "REPORTS_DIR", Path(tmp)), \
                    patch.object(triage_apk, "run_gradle") as run, \
                    patch.object(triage_apk, "read_method_drift") as read, patch("builtins.print"):
                args = [str(apk), "--binaries-dir", tmp, "--skip-reflection", "--skip-unit-tests"]
                for flag in ("--skip-gradle", "--skip-baselines"):
                    self.assertEqual(0, triage_apk.main(args + [flag]))
                run.assert_not_called()
                run.return_value = Mock(exit_code=1, stdout="", stderr="failed")
                self.assertEqual(1, triage_apk.main(args))
                read.assert_not_called()
                run.return_value.exit_code = 0
                read.return_value = (self.entry(), "")
                self.assertEqual(0, triage_apk.main(args))
                read.assert_called_once()

    def test_incomplete_report_is_unavailable(self):
        with tempfile.TemporaryDirectory() as tmp:
            for item in (self.entry(current_sha256=None), self.entry(risks=None)):
                path = self.write_drift(tmp, [item])
                entry, note = triage_apk.read_method_drift(
                    path, "twitter", "12.52.0-prod.01", "b" * 64, 0)
                self.assertIsNone(entry)
                self.assertTrue(note)

    def test_missing_report_is_unavailable(self):
        with tempfile.TemporaryDirectory() as tmp:
            entry, note = triage_apk.read_method_drift(
                Path(tmp) / "method-drift.json", "twitter", "12.52.0-prod.01", "b" * 64, 0)
            self.assertIsNone(entry)
            self.assertIn("no method-drift report", note)

    def test_stale_report_is_not_reused(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = self.write_drift(tmp, [self.entry()])
            entry, note = triage_apk.read_method_drift(
                path, "twitter", "12.52.0-prod.01", "b" * 64, path.stat().st_mtime + 1)
            self.assertIsNone(entry)
            self.assertIn("no method-drift report", note)

    def test_report_of_another_host_or_version_is_not_reused(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = self.write_drift(tmp, [self.entry()])
            for alias, version in (("instagram", "12.52.0-prod.01"), ("twitter", "12.48.0-prod.01")):
                entry, note = triage_apk.read_method_drift(path, alias, version, "b" * 64, 0)
                self.assertIsNone(entry)
                self.assertIn("no entry", note)

    def test_report_of_another_build_is_not_reused(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = self.write_drift(tmp, [self.entry()])
            entry, note = triage_apk.read_method_drift(
                path, "twitter", "12.52.0-prod.01", "c" * 64, 0)
            self.assertIsNone(entry)
            self.assertIn("different build", note)

    def test_unreadable_report_is_unavailable(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "method-drift.json"
            path.write_text("{")
            entry, note = triage_apk.read_method_drift(
                path, "twitter", "12.52.0-prod.01", "b" * 64, 0)
            self.assertIsNone(entry)
            self.assertIn("could not be read", note)

    def test_summary_lists_high_and_medium_but_not_info(self):
        text = triage_apk.format_report(self.report(method_drift=self.entry()))
        self.assertIn("=== Method behavior risks ===", text)
        self.assertIn("HIGH: 1", text)
        self.assertIn("MEDIUM: 1", text)
        self.assertIn("INFO: 12", text)
        self.assertIn("[HIGH] example.High", text)
        self.assertIn("[MEDIUM] example.Medium", text)
        self.assertNotIn("[INFO]", text)
        self.assertIn("method-drift.txt", text)

    def test_no_reference_is_shown_as_a_reason(self):
        entry = self.entry(status="no_reference", reason="no_older_baseline", risks=[])
        text = triage_apk.format_report(self.report(method_drift=entry))
        self.assertIn("no_reference", text)
        self.assertIn("not a statement that nothing changed", text)

    def test_reference_without_shapes_is_shown_as_a_reason(self):
        entry = self.entry(status="no_reference_data", reason="reference_has_no_method_shapes",
                           risks=[])
        text = triage_apk.format_report(self.report(method_drift=entry))
        self.assertIn("no_reference_data", text)

    def test_unavailable_drift_is_not_reported_as_zero_risk(self):
        text = triage_apk.format_report(
            self.report(method_drift=None, method_drift_note="no method-drift report was produced"))
        self.assertIn("Method behavior risks (UNAVAILABLE)", text)
        self.assertNotIn("HIGH: 0", text)

    def test_skipped_drift_leaves_the_other_sections_untouched(self):
        text = triage_apk.format_report(
            self.report(baseline_ok=True, baseline_lines=["twitter 1.0 unchanged=1"],
                        reflection_ok=True, reflection_summary="base.apk: {}"))
        self.assertNotIn("Method behavior risks", text)
        self.assertIn("-- Fingerprint baselines (PASS) --", text)
        self.assertIn("-- Reflection audit (PASS) --", text)

    def test_json_output_carries_the_structured_drift(self):
        payload = json.loads(json.dumps(asdict(self.report(method_drift=self.entry()))))
        drift = payload["method_drift"]
        self.assertEqual("available", drift["status"])
        self.assertEqual("12.48.0-prod.01", drift["reference_version"])
        self.assertEqual("12.52.0-prod.01", drift["current_version"])
        self.assertEqual(70, drift["comparable_methods"])
        self.assertEqual(1, drift["high"])
        self.assertEqual(1, drift["medium"])
        self.assertEqual(12, drift["info"])
        self.assertEqual(1, drift["ambiguous"])
        self.assertEqual(3, len(drift["risks"]))
        risk = drift["risks"][0]
        for field in ("host", "old_version", "new_version", "fingerprint_keys",
                      "old_descriptor", "new_descriptor", "severity", "reason_codes",
                      "old_features", "new_features", "pairing_method"):
            self.assertIn(field, risk)


if __name__ == "__main__":
    unittest.main()
