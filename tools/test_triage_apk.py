"""Unit tests for tools/triage_apk.py without requiring real APKs or Gradle."""

from pathlib import Path
import tempfile
import unittest
import zipfile

import triage_apk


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


if __name__ == "__main__":
    unittest.main()
