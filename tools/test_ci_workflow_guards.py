#!/usr/bin/env python3
"""Behavioral tests for CI skip gates and unsigned-release guards (stdlib only)."""
from __future__ import annotations

import base64
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent
CI_YML = ROOT / ".github" / "workflows" / "ci.yml"
BUILD_YML = ROOT / ".github" / "workflows" / "build-apk.yml"


def extract_step(text: str, step_name: str) -> str:
    """Return the YAML block of a named step (up to the next sibling step)."""
    marker = f"- name: {step_name}"
    start = text.index(marker)
    m = re.search(r"\n      - name: ", text[start + len(marker):])
    end = start + len(marker) + m.start() if m else len(text)
    return text[start:end]


def extract_run_script(step_block: str) -> str:
    """Extract a literal `run: |` block from a step's YAML text."""
    lines = step_block.splitlines()
    out: list[str] = []
    in_run = False
    for line in lines:
        stripped = line.strip()
        if stripped == "run: |":
            in_run = True
            continue
        if in_run:
            if line.startswith("          ") or line.strip() == "":
                out.append(line[10:] if line.startswith("          ") else "")
            else:
                break
    return "\n".join(out) + "\n"


class CiSkipGateTest(unittest.TestCase):
    def test_hosted_ci_checks_skips_after_apk_free_tests(self) -> None:
        text = CI_YML.read_text(encoding="utf-8")
        unit_job = text[text.index("  unit-tests:"):text.index("  fingerprint-tests:")]
        run_idx = unit_job.index("testDebugUnitTest -Pnexalloy.skipApkTests=true")
        check_idx = unit_job.index("python3 tools/check_test_skips.py")
        self.assertGreater(check_idx, run_idx)

    def test_self_hosted_fingerprint_job_also_checks_skips(self) -> None:
        text = CI_YML.read_text(encoding="utf-8")
        fp_job = text[text.index("  fingerprint-tests:"):]
        self.assertIn("python3 tools/check_test_skips.py", fp_job)


class ReleaseSigningGuardTest(unittest.TestCase):
    def setUp(self) -> None:
        self.step = extract_step(BUILD_YML.read_text(encoding="utf-8"), "Configure release signing (from Secrets)")
        self.script = extract_run_script(self.step)

    def run_signing(
        self,
        event: str,
        with_secrets: bool,
    ) -> tuple[int, str, dict[str, str]]:
        script = self.script.replace("${{ github.event_name }}", event)
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ)
            env["RUNNER_TEMP"] = tmp
            env["GITHUB_ENV"] = str(Path(tmp) / "github_env")
            env["KEYSTORE_B64"] = base64.b64encode(b"fake-keystore-bytes").decode() if with_secrets else ""
            env["KEYSTORE_PASSWORD"] = "store-pass" if with_secrets else ""
            env["KEY_ALIAS"] = "alias" if with_secrets else ""
            env["KEY_PASSWORD"] = "key-pass" if with_secrets else ""
            proc = subprocess.run(
                ["bash", "-c", script],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            github_env = Path(env["GITHUB_ENV"])
            env_entries = {}
            if github_env.exists():
                for line in github_env.read_text().splitlines():
                    if "=" in line:
                        k, v = line.split("=", 1)
                        env_entries[k] = v
            return proc.returncode, proc.stdout + proc.stderr, env_entries

    def test_tag_push_without_secrets_fails_before_build(self) -> None:
        rc, out, env_entries = self.run_signing("push", with_secrets=False)
        self.assertNotEqual(rc, 0, out)
        self.assertNotEqual(env_entries.get("SIGNED_BUILD"), "true")

    def test_workflow_dispatch_has_no_release_publishing_input(self) -> None:
        workflow = BUILD_YML.read_text(encoding="utf-8")
        self.assertNotIn("create_release", workflow)

    def test_manual_artifact_only_without_secrets_allows_unsigned_build(self) -> None:
        rc, out, env_entries = self.run_signing("workflow_dispatch", with_secrets=False)
        self.assertEqual(rc, 0, out)
        self.assertEqual(env_entries.get("SIGNED_BUILD"), "false")

    def test_configured_secrets_enable_signed_build(self) -> None:
        rc, out, env_entries = self.run_signing("push", with_secrets=True)
        self.assertEqual(rc, 0, out)
        self.assertEqual(env_entries.get("SIGNED_BUILD"), "true")

    def test_publish_step_skips_or_refuses_when_unsigned_or_manual(self) -> None:
        publish = extract_step(BUILD_YML.read_text(encoding="utf-8"), "Publish GitHub Release")
        # YAML condition itself must require a signed tag push (single release path).
        self.assertIn("if: env.SIGNED_BUILD == 'true' && github.event_name == 'push'", publish)

        # And the shell guard must refuse to call gh even if reached unsigned or via workflow_dispatch.
        raw_script = extract_run_script(publish)
        script = raw_script.replace("${{ github.event_name }}", "push")
        manual_script = raw_script.replace("${{ github.event_name }}", "workflow_dispatch")
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / "dist").mkdir()
            (tmp_path / "dist" / "GhostSew-v0.0.1.apk").write_bytes(b"apk")
            gh_marker = tmp_path / "gh-called"
            fake_gh = tmp_path / "gh"
            fake_gh.write_text(f"#!/bin/sh\ntouch '{gh_marker}'\n")
            fake_gh.chmod(0o755)
            env = dict(os.environ)
            env["PATH"] = f"{tmp}:{env.get('PATH', '')}"
            env["GH_TOKEN"] = "dummy-token"
            env["GITHUB_REF_NAME"] = "v0.0.1"
            env["SIGNED_BUILD"] = "false"

            proc_unsigned = subprocess.run(["bash", "-c", script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertNotEqual(proc_unsigned.returncode, 0)
            self.assertFalse(gh_marker.exists(), "gh release create ran for an unsigned APK")

            env["SIGNED_BUILD"] = "true"
            proc_manual = subprocess.run(["bash", "-c", manual_script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertNotEqual(proc_manual.returncode, 0)
            self.assertFalse(gh_marker.exists(), "gh release ran for workflow_dispatch")

            proc_signed = subprocess.run(["bash", "-c", script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc_signed.returncode, 0, proc_signed.stderr)
            self.assertTrue(gh_marker.exists(), "gh release command did not run for a signed APK")

    def test_publish_step_creates_or_updates_existing_release(self) -> None:
        publish = extract_step(BUILD_YML.read_text(encoding="utf-8"), "Publish GitHub Release")
        script = extract_run_script(publish).replace("${{ github.event_name }}", "push")
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / "dist").mkdir()
            (tmp_path / "dist" / "GhostSew-v2.1.230.apk").write_bytes(b"apk")
            log_file = tmp_path / "gh.log"
            fake_gh = tmp_path / "gh"
            fake_gh.write_text(
                "#!/bin/sh\n"
                f"echo \"$*\" >> '{log_file}'\n"
                "if [ \"$1\" = \"release\" ] && [ \"$2\" = \"view\" ]; then\n"
                "  exit \"${FAKE_VIEW_RC:-1}\"\n"
                "fi\n"
                "exit 0\n"
            )
            fake_gh.chmod(0o755)
            env = dict(os.environ)
            env["PATH"] = f"{tmp}:{env.get('PATH', '')}"
            env["GH_TOKEN"] = "dummy-token"
            env["GITHUB_REF_NAME"] = "v2.1.230"
            env["SIGNED_BUILD"] = "true"

            # New release: view fails -> calls release create.
            env["FAKE_VIEW_RC"] = "1"
            proc_new = subprocess.run(["bash", "-c", script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc_new.returncode, 0, proc_new.stderr)
            calls_new = log_file.read_text().splitlines()
            self.assertTrue(any(line.startswith("release create v2.1.230 ") for line in calls_new), calls_new)

            # Existing release: view succeeds -> calls release upload --clobber.
            log_file.unlink()
            env["FAKE_VIEW_RC"] = "0"
            proc_existing = subprocess.run(["bash", "-c", script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc_existing.returncode, 0, proc_existing.stderr)
            calls_existing = log_file.read_text().splitlines()
            self.assertTrue(any("release upload v2.1.230 " in line and "--clobber" in line for line in calls_existing), calls_existing)
            self.assertFalse(any(line.startswith("release create ") for line in calls_existing), calls_existing)

    def test_release_checkout_does_not_fetch_the_triggering_tag_twice(self) -> None:
        workflow = BUILD_YML.read_text(encoding="utf-8")
        checkout = workflow.split("- uses: actions/checkout@", 1)[1].split("\n      - ", 1)[0]
        # A shallow tag checkout already maps the event SHA to refs/tags/<tag>.
        self.assertNotRegex(checkout, r"(?m)^\s*fetch-tags:\s*true")

    def test_seed_counter_matches_pushed_tag_and_stays_above_existing_tags(self) -> None:
        seed_step = extract_step(BUILD_YML.read_text(encoding="utf-8"), "Seed monotonic build counter")
        seed_script = extract_run_script(seed_step)

        # 1) Tag push v2.1.230 -> BUILD_NUMBER=399 (Gradle +1 -> 400 -> versionName 2.1.230).
        tag_script = (
            seed_script
            .replace("${{ github.event_name }}", "push")
            .replace("${{ github.run_number }}", "5")
        )
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ)
            env["GITHUB_REF_NAME"] = "v2.1.230"
            proc = subprocess.run(["bash", "-c", tag_script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertEqual((Path(tmp) / "build-number.properties").read_text().strip(), "BUILD_NUMBER=399")

        # 2) workflow_dispatch with existing tag v2.1.230 -> BUILD_NUMBER=400 (Gradle +1 -> 2.1.231).
        dispatch_script = (
            seed_script
            .replace("${{ github.event_name }}", "workflow_dispatch")
            .replace("${{ github.run_number }}", "5")
        )
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "init", "-q"], cwd=tmp, check=True)
            subprocess.run(["git", "config", "user.email", "test@example.com"], cwd=tmp, check=True)
            subprocess.run(["git", "config", "user.name", "Test"], cwd=tmp, check=True)
            (Path(tmp) / "f").write_text("x")
            subprocess.run(["git", "add", "f"], cwd=tmp, check=True)
            subprocess.run(["git", "commit", "-qm", "init"], cwd=tmp, check=True)
            for tag in ("v2.1.9", "v2.1.230", "v2.1.999-rc1"):
                subprocess.run(["git", "tag", tag], cwd=tmp, check=True)
            checkout = Path(tmp) / "checkout"
            subprocess.run(["git", "clone", "-q", "--depth=1", "--no-tags", Path(tmp).as_uri(), checkout], check=True)
            proc = subprocess.run(["bash", "-c", dispatch_script], cwd=checkout, capture_output=True, text=True)
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertEqual((checkout / "build-number.properties").read_text().strip(), "BUILD_NUMBER=400")

            subprocess.run(["git", "remote", "remove", "origin"], cwd=checkout, check=True)
            proc = subprocess.run(["bash", "-c", dispatch_script], cwd=checkout, capture_output=True, text=True)
            self.assertNotEqual(proc.returncode, 0)
            self.assertEqual((checkout / "build-number.properties").read_text().strip(), "BUILD_NUMBER=400")


if __name__ == "__main__":
    unittest.main()
