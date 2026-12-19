"""Unit tests for tools/verify_device.py without requiring an ADB device."""

import os
from pathlib import Path
import tempfile
import unittest

import verify_device


class VerifyDeviceTest(unittest.TestCase):
    def test_resolve_package_alias_and_literal(self) -> None:
        self.assertEqual("org.wikipedia", verify_device.resolve_package("wikipedia"))
        self.assertEqual("com.facebook.katana", verify_device.resolve_package("Facebook"))
        self.assertEqual("com.example.custom", verify_device.resolve_package("com.example.custom"))
        with self.assertRaises(ValueError):
            verify_device.resolve_package("nonexistent_app")

    def test_find_latest_apk_prefers_newest_release(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            old = dist / "NexAlloy-v2.1.150.apk"
            new = dist / "NexAlloy-v2.1.154.apk"
            dbg = dist / "NexAlloy-v2.1.155-debug.apk"
            other = dist / "unrelated.apk"
            for idx, p in enumerate((old, new, dbg, other), start=1):
                p.write_bytes(b"apk")
                os.utime(p, (idx * 100, idx * 100))
            self.assertEqual(new, verify_device.find_latest_apk(dist, include_debug=False))
            self.assertEqual(dbg, verify_device.find_latest_apk(dist, include_debug=True))

    def test_parse_adb_devices_and_dumpsys(self) -> None:
        devices_out = (
            "List of devices attached\n"
            "emulator-5554\tdevice\n"
            "12345678\toffline\n"
        )
        self.assertEqual(
            [("emulator-5554", "device"), ("12345678", "offline")],
            verify_device.parse_adb_devices(devices_out),
        )
        dump = "    versionCode=50625 minSdk=26 targetSdk=35\n    versionName=50625-r-2026-12-14\n"
        self.assertEqual(("50625-r-2026-12-14", "50625"), verify_device.parse_dumpsys_version(dump))

    def test_filter_and_sanitize_logs(self) -> None:
        sample = (
            "12-19 13:00:01.000  1234  1234 I NexAlloy: loaded for org.wikipedia X-WMF-UUID=secret-123\n"
            "12-19 13:00:01.100  1234  1234 E NexAlloy: hook failed on Foo\n"
            "12-19 13:00:01.200  9999  9999 I Noise: unrelated line\n"
        )
        res = verify_device.filter_log_lines(sample, "org.wikipedia", pid="1234")
        self.assertEqual(2, len(res["relevant"]))
        self.assertEqual(1, len(res["errors"]))
        self.assertIn("X-WMF-UUID=<redacted>", res["relevant"][0])
        self.assertNotIn("secret-123", res["relevant"][0])


if __name__ == "__main__":
    unittest.main()
