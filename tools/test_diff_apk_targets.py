"""Unit tests for tools/diff_apk_targets.py (APK-free & dependency-free)."""

import unittest

import diff_apk_targets


class DiffApkTargetsTest(unittest.TestCase):
    def test_to_dex_descriptor(self) -> None:
        self.assertEqual(
            "Lorg/wikipedia/page/PageActivity;",
            diff_apk_targets.to_dex_descriptor("org.wikipedia.page.PageActivity"),
        )
        self.assertEqual(
            "Lorg/wikipedia/page/PageActivity;",
            diff_apk_targets.to_dex_descriptor("Lorg/wikipedia/page/PageActivity;"),
        )

    def test_parse_aapt2_resources(self) -> None:
        sample = (
            "    resource 0x7f0a058e id/main_drawer_donate_container\n"
            "    resource 0x7f080123 drawable/fb_ic_download_outline_24\n"
        )
        parsed = diff_apk_targets.parse_aapt2_resources(sample)
        self.assertEqual("0x7f0a058e", parsed["id/main_drawer_donate_container"])
        self.assertEqual("0x7f080123", parsed["drawable/fb_ic_download_outline_24"])

    def test_score_candidate_prefers_matching_strings_and_invokes(self) -> None:
        old = diff_apk_targets.MethodSignature(
            owner="Lcom/example/Old;",
            name="a",
            descriptor="(Ljava/lang/String;)Z",
            access="public",
            strings=["X-WMF-UUID", "User-Agent"],
            invokes=["Lokhttp3/Request$Builder;->header(Ljava/lang/String;Ljava/lang/String;)Lokhttp3/Request$Builder;"],
        )
        good = diff_apk_targets.MethodSignature(
            owner="Lcom/example/Renamed;",
            name="b",
            descriptor="(Ljava/lang/String;)Z",
            access="public",
            strings=["X-WMF-UUID", "User-Agent"],
            invokes=["Lokhttp3/Request$Builder;->header(Ljava/lang/String;Ljava/lang/String;)Lokhttp3/Request$Builder;"],
        )
        weak = diff_apk_targets.MethodSignature(
            owner="Lcom/example/Other;",
            name="c",
            descriptor="()V",
            access="public",
            strings=["X-WMF-UUID"],
            invokes=[],
        )
        good_score, good_s, good_i = diff_apk_targets.score_candidate(old, good)
        weak_score, _, _ = diff_apk_targets.score_candidate(old, weak)
        self.assertGreater(good_score, weak_score)
        self.assertEqual(["User-Agent", "X-WMF-UUID"], good_s)
        self.assertEqual(1, len(good_i))

    def test_dex_defines_class_rejects_non_dex(self) -> None:
        self.assertFalse(diff_apk_targets.dex_defines_class(b"not-a-dex", "Lcom/example/Foo;"))


if __name__ == "__main__":
    unittest.main()
