import copy
import json
from pathlib import Path
import tempfile
import unittest

from fingerprint_baselines import compare, write_drift


class BaselineTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk = self.root / "host.apk"
        self.apk.write_bytes(b"original")
        self.results = [
            dict(fingerprint="player", status="matched", matches=["A", "B"], duration_ms=5),
            dict(fingerprint="chat", status="matched", matches=["C"]),
        ]
        self.group = dict(package_name="example", completed=True, results=self.results)
        self.host = dict(app="twitter", versionName="1-prod.01", apk=str(self.apk), groups=[self.group])
        self.report = dict(schema_version=1, complete=True, apks=[self.host])
        self.path = self.root / "twitter/1-prod.01.json"
        compare(self.report, self.root, update=True)
        self.original = self.path.read_bytes()

    def check(self, failed):
        lines, result = compare(self.report, self.root)
        self.assertEqual(failed, result, lines)
        self.assertEqual(self.original, self.path.read_bytes())
        return "\n".join(lines)

    def test_ignore_order_time_and_local_path(self):
        self.results[0].update(matches=["B", "A"], duration_ms=999)
        self.results.reverse()
        self.check(False)
        compare(self.report, self.root, update=True)
        self.assertEqual(self.original, self.path.read_bytes())
        self.assertNotIn(str(self.root), self.original.decode())

    def test_wrong_unique_match_and_new_ambiguity_fail(self):
        for matches in (["D"], ["C", "D"]):
            self.results[1]["matches"] = matches
            self.assertIn("CHANGED example.chat", self.check(True))

    def test_removed_and_skipped_targets_fail(self):
        self.results[1].update(status="skipped", matches=[], reason="version")
        self.check(True)
        self.results.pop()
        self.assertIn("MISSING example.chat", self.check(True))

    def test_new_entries_and_versions_are_advisory(self):
        self.results.append(dict(fingerprint="new", status="matched", matches=["D"]))
        self.assertIn("ADDED", self.check(False))
        self.host["versionName"] = "2"
        self.assertIn("NEW", self.check(False))
        self.assertFalse((self.root / "twitter/2.json").exists())

    def test_changed_binary_requires_review(self):
        self.apk.write_bytes(b"rebuild")
        self.assertIn("APK CHANGED", self.check(True))

    def test_bad_second_apk_prevents_partial_update(self):
        other = copy.deepcopy(self.host)
        other["versionName"] = "2"
        self.report["apks"].append(other)
        self.results[1]["matches"] = ["changed"]
        for status in ("unvalidated", "failed", "unknown"):
            other["groups"][0]["results"][0]["status"] = status
            with self.assertRaises(ValueError):
                compare(self.report, self.root, update=True)
            self.assertEqual(self.original, self.path.read_bytes())

    def test_duplicate_or_incomplete_reports_are_rejected(self):
        self.results.append(self.results[0])
        with self.assertRaises(ValueError):
            compare(self.report, self.root, update=True)
        self.results.pop()
        for obj, key in ((self.group, "completed"), (self.report, "complete")):
            obj[key] = False
            with self.assertRaises(ValueError):
                compare(self.report, self.root, update=True)
            obj[key] = True

    def test_explicit_update_only_writes_selected_app(self):
        self.host["app"] = "other"
        self.results[1]["matches"] = ["D"]
        compare(self.report, self.root, update=True)
        self.assertEqual(self.original, self.path.read_bytes())
        new = json.loads((self.root / "other/1-prod.01.json").read_text())
        self.assertEqual(new["checks"]["example.chat"], ["D"])


class ShapeBaselineTest(unittest.TestCase):
    """Method shapes are optional baseline data and never change the check verdict."""

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk = self.root / "host.apk"
        self.apk.write_bytes(b"original")
        self.shapes = {"La;->a()V": {"availability": "AVAILABLE", "instructionCount": 3}}
        self.host = dict(
            app="twitter",
            versionName="1-prod.01",
            apk=str(self.apk),
            groups=[dict(package_name="example", completed=True, results=[
                dict(fingerprint="player", status="matched", matches=["La;->a()V"]),
            ])],
        )
        self.report = dict(
            schema_version=1, complete=True, method_shape_version=1, apks=[self.host],
        )
        self.path = self.root / "twitter/1-prod.01.json"

    def test_shapes_are_recorded_without_touching_the_checks(self):
        self.host["methodShapes"] = self.shapes
        compare(self.report, self.root, update=True)
        recorded = json.loads(self.path.read_text())
        self.assertEqual(1, recorded["methodShapeVersion"])
        self.assertEqual(self.shapes, recorded["methodShapes"])
        self.assertEqual({"example.player": ["La;->a()V"]}, recorded["checks"])
        lines, failed = compare(self.report, self.root)
        self.assertFalse(failed, lines)

    def test_scan_without_shapes_records_a_baseline_without_shapes(self):
        compare(self.report, self.root, update=True)
        self.assertNotIn("methodShapes", json.loads(self.path.read_text()))

    def test_update_without_shapes_keeps_the_recorded_shapes(self):
        self.host["methodShapes"] = self.shapes
        compare(self.report, self.root, update=True)
        original = self.path.read_bytes()
        del self.host["methodShapes"]
        compare(self.report, self.root, update=True)
        self.assertEqual(original, self.path.read_bytes())

    def test_shape_data_does_not_hide_a_changed_target(self):
        self.host["methodShapes"] = self.shapes
        compare(self.report, self.root, update=True)
        self.host["groups"][0]["results"][0]["matches"] = ["Lb;->b()V"]
        self.host["methodShapes"] = {"Lb;->b()V": {"availability": "AVAILABLE"}}
        lines, failed = compare(self.report, self.root)
        self.assertTrue(failed)
        self.assertIn("CHANGED example.player", "\n".join(lines))

    def test_drift_reports_are_written_next_to_the_scan(self):
        self.host["methodShapes"] = self.shapes
        snapshots = {}
        compare(self.report, self.root, update=True, snapshots=snapshots)
        drift = write_drift(self.report, self.root, snapshots, self.root / "scan.json")
        self.assertTrue((self.root / "method-drift.json").exists())
        self.assertTrue((self.root / "method-drift.txt").exists())
        self.assertEqual("twitter", drift["apks"][0]["host"])
        self.assertEqual("1-prod.01", drift["apks"][0]["current_version"])


if __name__ == "__main__":
    unittest.main()
