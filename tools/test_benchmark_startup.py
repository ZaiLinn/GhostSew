import unittest
import xml.etree.ElementTree as ET

from benchmark_startup import first_frame_result, line_pid, parse_main_pid, startup_event, without_identity


class BenchmarkParsingTest(unittest.TestCase):
    def test_stale_pid_and_foreign_packages_cannot_be_used_as_measurements(self):
        line = '[ 2026-11-28T18:00:00.000 10883: 1234: 1234 I/LSPosedFramework ] GhostSew com.google.android.youtube warm init: 500ms'
        self.assertEqual(1234, line_pid(line))
        self.assertIsNone(startup_event(line, 'com.google.android.youtube', 4321))
        self.assertIsNone(startup_event(line, 'com.reddit.frontpage', 1234))
        self.assertEqual(500, startup_event(line, 'com.google.android.youtube', 1234)['total_ms'])
        legacy = '[ 2026-11-28T18:00:00.000 10883: 1234: 1234 I/LSPosedFramework ] NexAlloy com.google.android.youtube warm init: 500ms'
        self.assertEqual(500, startup_event(legacy, 'com.google.android.youtube', 1234)['total_ms'])

    def test_structured_metrics_and_logcat_pids(self):
        line = '11-28 18:00:00.000 1234 1234 I TAG: GhostSew startup: {"package":"com.reddit.frontpage","mode":"warm","schema":1,"total_ms":200}'
        self.assertEqual(200, startup_event(line, 'com.reddit.frontpage', 1234)['total_ms'])
        self.assertIsNone(startup_event(line + 'truncated', 'com.reddit.frontpage', 1234))
        legacy = '11-28 18:00:00.000 1234 1234 I TAG: NexAlloy startup: {"package":"com.reddit.frontpage","mode":"warm","schema":1,"total_ms":200}'
        self.assertEqual(200, startup_event(legacy, 'com.reddit.frontpage', 1234)['total_ms'])

    def test_rescan_preserves_plans_and_results_until_module_invalidation(self):
        raw = b'<map><string name="id">old</string><string name="prefetch-plan:v1:ads">a|b</string><string name="dkcb::result">descriptor</string></map>'
        result = ET.fromstring(without_identity(raw))
        self.assertEqual({'prefetch-plan:v1:ads': 'a|b', 'dkcb::result': 'descriptor'},
                         {node.attrib['name']: node.text for node in result})

    def test_cloned_app_pid_is_not_confused_with_primary_user(self):
        ps = 'USER PID NAME\nu10_a123 100 com.reddit.frontpage\nu0_a123 200 com.reddit.frontpage\nu0_a123 300 com.reddit.frontpage:worker\n'
        self.assertEqual(200, parse_main_pid(ps, 'com.reddit.frontpage', 0))
        self.assertEqual(100, parse_main_pid(ps, 'com.reddit.frontpage', 10))

    def test_activity_manager_timeout_is_not_reported_as_a_first_frame(self):
        self.assertEqual((None, 'timeout'), first_frame_result('Status: timeout\nWaitTime: 10285\nComplete\n'))
        self.assertEqual((2500, 'reported'), first_frame_result('Status: ok\nTotalTime: 2500\n'))


if __name__ == '__main__':
    unittest.main()
