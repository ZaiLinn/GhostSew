import json
from pathlib import Path
import tempfile
import unittest

import method_drift
from method_drift import (
    HIGH, INFO, MEDIUM,
    analyze, analyze_host, compare_versions, evaluate, is_method_descriptor,
    load_baseline, pair_targets, render_summary, select_reference, signature_compatible,
)

DESC = "Lexample/Manager;->check()Z"
OTHER = "Lexample/Manager;->other()Z"
RENAMED = "Lx/a;->b()Z"


def shape(**overrides):
    base = dict(
        availability="AVAILABLE",
        instructionCount=40,
        opcodeHash="hash-old",
        invokeCount=5,
        conditionalBranchCount=4,
        switchCount=0,
        fieldReadCount=2,
        fieldWriteCount=1,
        returnCount=1,
        throwCount=0,
        allocationCount=0,
        gotoCount=0,
        monitorCount=0,
        directCallerCount=6,
        selfRecursive=False,
        bodyKind="NORMAL",
        constantKind="NONE",
        isConstructor=False,
        isStaticInitializer=False,
        isBridge=False,
        isSynthetic=False,
    )
    base.update(overrides)
    return base


def reason_codes(old, new):
    outcome = evaluate(old, new)
    return () if outcome is None else tuple(outcome[1])


def severity(old, new):
    outcome = evaluate(old, new)
    return 0 if outcome is None else outcome[0]


def reference(version="1.0"):
    return {"version": version, "path": None, "reason": None, "downgrade": False, "skipped": []}


def host_entry(old_shapes, new_shapes, old_checks=None, new_checks=None, ref=None):
    return analyze_host(
        app="example",
        current_version="2.0",
        current_sha256="0" * 64,
        new_checks=new_checks if new_checks is not None else {"example.Fingerprint": [DESC]},
        new_shapes=new_shapes,
        reference=ref if ref is not None else reference(),
        old_checks=old_checks if old_checks is not None else {"example.Fingerprint": [DESC]},
        old_shapes=old_shapes,
        reference_source="baseline",
    )


class VersionOrderTest(unittest.TestCase):
    def test_numeric_segments_compare_numerically(self):
        self.assertEqual(1, compare_versions("9.10", "9.9"))
        self.assertEqual(-1, compare_versions("9.9", "9.10"))

    def test_multi_segment_android_versions(self):
        self.assertEqual(1, compare_versions("591.1.0.61.56", "588.0.0.42.55"))
        self.assertEqual(0, compare_versions("588.0.0.42.55", "588.0.0.42.55"))

    def test_release_suffix_is_compared_as_a_segment(self):
        self.assertEqual(1, compare_versions("12.52.0-prod.01", "12.48.0-prod.01"))
        self.assertEqual(0, compare_versions("12.48.0-prod.01", "12.48.0-prod.01"))

    def test_undecidable_orders_are_not_guessed(self):
        self.assertIsNone(compare_versions("1.0", "1.0.1"))
        self.assertIsNone(compare_versions("1.0-beta", "1.0.1"))
        self.assertIsNone(compare_versions("", "1.0"))
        self.assertIsNone(compare_versions("1.0", None))


class BaselineSelectionTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def write(self, app, version, shapes=None, **overrides):
        directory = self.root / app
        directory.mkdir(parents=True, exist_ok=True)
        payload = {
            "schema": 1,
            "app": app,
            "version": version,
            "sha256": "a" * 64,
            "checks": {"example.Fingerprint": [DESC]},
        }
        if shapes is not None:
            payload["methodShapeVersion"] = method_drift.METHOD_SHAPE_VERSION
            payload["methodShapes"] = shapes
        payload.update(overrides)
        path = directory / (version.replace("/", "_") + ".json")
        path.write_text(json.dumps(payload))
        return path

    def test_newest_older_baseline_is_selected(self):
        self.write("example", "1.0")
        self.write("example", "1.9")
        self.write("example", "1.10")
        chosen = select_reference("example", "2.0", self.root)
        self.assertEqual("1.10", chosen["version"])

    def test_current_version_is_never_its_own_reference(self):
        self.write("example", "2.0")
        chosen = select_reference("example", "2.0", self.root)
        self.assertIsNone(chosen["version"])
        self.assertEqual("no_older_baseline", chosen["reason"])

    def test_new_version_without_own_baseline_uses_the_previous_one(self):
        self.write("example", "1.0", shapes={DESC: shape()})
        chosen = select_reference("example", "2.0", self.root)
        self.assertEqual("1.0", chosen["version"])

    def test_baselines_of_another_host_are_ignored(self):
        self.write("other", "1.0")
        chosen = select_reference("example", "2.0", self.root)
        self.assertIsNone(chosen["version"])
        self.assertEqual("no_baseline_for_host", chosen["reason"])

    def test_downgrade_is_reported_instead_of_compared(self):
        self.write("example", "3.0")
        chosen = select_reference("example", "2.0", self.root)
        self.assertIsNone(chosen["version"])
        self.assertTrue(chosen["downgrade"])

    def test_unorderable_candidates_are_not_guessed(self):
        self.write("example", "1.0")
        self.write("example", "1.0-rc")
        chosen = select_reference("example", "2.0", self.root)
        self.assertIsNone(chosen["version"])
        self.assertEqual("version_order_unreliable", chosen["reason"])

    def test_broken_baselines_are_skipped_with_a_reason(self):
        self.write("example", "1.0", sha256="not-a-sha")
        (self.root / "example" / "broken.json").write_text("{")
        chosen = select_reference("example", "2.0", self.root)
        self.assertIsNone(chosen["version"])
        self.assertTrue(any("missing_sha256" in note for note in chosen["skipped"]))
        self.assertTrue(any("unreadable" in note for note in chosen["skipped"]))

    def test_explicit_reference_must_be_usable(self):
        self.write("example", "1.0")
        self.write("example", "1.5")
        self.assertEqual("1.0", select_reference("example", "2.0", self.root, "1.0")["version"])
        self.assertEqual(
            "explicit_reference_not_usable",
            select_reference("example", "2.0", self.root, "9.9")["reason"],
        )

    def test_load_baseline_rejects_an_incomplete_object(self):
        path = self.root / "bad.json"
        path.write_text(json.dumps({"schema": 1, "app": "example"}))
        data, reason = load_baseline(path)
        self.assertIsNone(data)
        self.assertEqual("missing_identity", reason)


class PairingTest(unittest.TestCase):
    def test_renamed_with_identical_body_is_still_visible(self):
        entry = host_entry({DESC: shape()}, {RENAMED: shape()}, new_checks={"example.Fingerprint": [RENAMED]})
        self.assertEqual(["DESCRIPTOR_CHANGED"], entry["risks"][0]["reason_codes"])
        self.assertEqual(1, entry["info"])

    def test_identical_descriptor_pairs(self):
        pairs, ambiguous, incompatible = pair_targets(
            {"example.A": [DESC]}, {"example.A": [DESC]},
        )
        self.assertEqual([], incompatible)
        self.assertEqual(1, len(pairs))
        self.assertEqual("identical_descriptor", pairs[0]["pairing_method"])
        self.assertEqual([], ambiguous)

    def test_obfuscated_rename_pairs_when_both_sides_are_unique(self):
        pairs, ambiguous, incompatible = pair_targets({"example.A": [DESC]}, {"example.A": [RENAMED]})
        self.assertEqual(1, len(pairs))
        self.assertEqual((DESC, RENAMED), (pairs[0]["old_descriptor"], pairs[0]["new_descriptor"]))
        self.assertEqual("unique_remaining", pairs[0]["pairing_method"])
        self.assertEqual([], ambiguous)

    def test_multi_target_order_does_not_matter(self):
        old = {"example.A": [DESC, OTHER]}
        new = {"example.A": [OTHER, DESC]}
        pairs, ambiguous, incompatible = pair_targets(old, new)
        self.assertEqual(2, len(pairs))
        self.assertTrue(all(p["pairing_method"] == "identical_descriptor" for p in pairs))
        self.assertEqual([], ambiguous)

    def test_multi_target_without_a_unique_correspondence_is_ambiguous(self):
        old = {"example.A": ["La;->a()V", "Lb;->b()V"]}
        new = {"example.A": ["Lc;->c()V", "Ld;->d()V"]}
        pairs, ambiguous, incompatible = pair_targets(old, new)
        self.assertEqual([], pairs)
        self.assertEqual(1, len(ambiguous))
        self.assertEqual("no_unique_correspondence", ambiguous[0]["reason"])

    def test_partial_change_pairs_the_shared_target_only(self):
        old = {"example.A": [DESC, OTHER]}
        new = {"example.A": [DESC, "Lc;->c()V"]}
        pairs, ambiguous, incompatible = pair_targets(old, new)
        self.assertEqual([DESC], [p["old_descriptor"] for p in pairs])
        self.assertEqual(1, len(ambiguous))

    def test_target_type_change_is_not_compared(self):
        pairs, ambiguous, incompatible = pair_targets(
            {"example.A": ["Lexample/Manager;"]}, {"example.A": [DESC]},
        )
        self.assertEqual([], pairs)
        self.assertEqual("target_type_changed", ambiguous[0]["reason"])

    def test_skipped_entries_are_not_paired(self):
        pairs, ambiguous, incompatible = pair_targets(
            {"example.A": {"skip": "version"}}, {"example.A": [DESC]},
        )
        self.assertEqual([], pairs)
        self.assertEqual([], ambiguous)

    def test_renamed_target_with_a_different_shape_is_not_compared(self):
        pairs, ambiguous, incompatible = pair_targets(
            {"example.A": ["La;->a()Z"]},
            {"example.A": ["Lb;->b(I)Ljava/lang/Object;"]},
        )
        self.assertEqual([], pairs)
        self.assertEqual([], ambiguous)
        self.assertEqual(1, len(incompatible))
        self.assertEqual("signature_changed", incompatible[0]["reason"])

    def test_is_method_descriptor(self):
        self.assertTrue(is_method_descriptor(DESC))
        self.assertFalse(is_method_descriptor("Lexample/Manager;"))
        self.assertFalse(is_method_descriptor("Lexample/Manager;->field:I"))


class SignatureTest(unittest.TestCase):
    def test_renamed_types_with_the_same_shape_are_compatible(self):
        self.assertTrue(signature_compatible(
            "LX/05ZB;->A04(LX/0Hpp;Lcom/instagram/common/session/UserSession;LX/06eQ;)LX/075A;",
            "LX/05MQ;->A03(LX/0Yfm;Lcom/instagram/common/session/UserSession;LX/02xD;)LX/05t5;",
        ))

    def test_different_arity_is_not_compatible(self):
        self.assertFalse(signature_compatible("La;->a()Z", "Lb;->b(I)Z"))

    def test_different_return_kind_is_not_compatible(self):
        self.assertFalse(signature_compatible("La;->a()Z", "Lb;->b()V"))
        self.assertFalse(signature_compatible("La;->a()I", "Lb;->b()J"))

    def test_arrays_keep_their_dimensions(self):
        self.assertTrue(signature_compatible(
            "La;->a([ILjava/lang/String;)Z", "Lb;->b([ILjava/lang/String;)Z",
        ))
        self.assertFalse(signature_compatible("La;->a([I)Z", "Lb;->b([[I)Z"))

    def test_malformed_descriptor_is_not_compatible(self):
        self.assertFalse(signature_compatible("La;->a(", "Lb;->b()V"))


class CallerRuleTest(unittest.TestCase):
    def test_zero_to_zero_is_not_a_risk(self):
        self.assertIsNone(evaluate(shape(directCallerCount=0), shape(directCallerCount=0)))

    def test_null_to_zero_is_not_a_caller_risk(self):
        old, new = shape(directCallerCount=None), shape(directCallerCount=0)
        self.assertNotIn("CALLERS_DROPPED_TO_ZERO", reason_codes(old, new))

    def test_zero_to_null_is_not_a_caller_risk(self):
        old, new = shape(directCallerCount=0), shape(directCallerCount=None)
        self.assertNotIn("CALLERS_DROPPED_TO_ZERO", reason_codes(old, new))

    def test_callers_dropping_to_zero_is_medium(self):
        old, new = shape(directCallerCount=5), shape(directCallerCount=0)
        self.assertEqual(MEDIUM, severity(old, new))
        self.assertIn("CALLERS_DROPPED_TO_ZERO", reason_codes(old, new))

    def test_callers_dropping_to_zero_with_a_degraded_body_is_high(self):
        old = shape(directCallerCount=12)
        new = shape(directCallerCount=0, instructionCount=2, invokeCount=0,
                    conditionalBranchCount=0, fieldReadCount=0, fieldWriteCount=0,
                    bodyKind="CONSTANT_RETURN", constantKind="ZERO")
        self.assertEqual(HIGH, severity(old, new))
        self.assertIn("CALLERS_DROPPED_TO_ZERO_WITH_DEGRADATION", reason_codes(old, new))

    def test_significant_caller_drop(self):
        old, new = shape(directCallerCount=10), shape(directCallerCount=1)
        self.assertIn("CALLERS_DROPPED_SIGNIFICANTLY", reason_codes(old, new))

    def test_small_caller_change_is_not_flagged(self):
        old, new = shape(directCallerCount=2), shape(directCallerCount=1)
        self.assertNotIn("CALLERS_DROPPED_SIGNIFICANTLY", reason_codes(old, new))
        self.assertNotIn("CALLERS_DROPPED_TO_ZERO", reason_codes(old, new))
        self.assertEqual(INFO, severity(old, new))

    def test_callers_growing_is_only_info(self):
        old, new = shape(directCallerCount=1), shape(directCallerCount=20)
        self.assertEqual(INFO, severity(old, new))
        self.assertIn("CALLERS_CHANGED", reason_codes(old, new))


class BodyRuleTest(unittest.TestCase):
    def test_identical_shapes_are_unchanged(self):
        self.assertIsNone(evaluate(shape(), shape()))

    def test_opcode_hash_alone_is_info(self):
        old, new = shape(), shape(opcodeHash="hash-new")
        self.assertEqual(INFO, severity(old, new))
        self.assertEqual(("OPCODE_HASH_CHANGED",), reason_codes(old, new))

    def test_small_instruction_change_is_info(self):
        old, new = shape(), shape(instructionCount=38, opcodeHash="hash-new")
        self.assertEqual(INFO, severity(old, new))

    def test_body_became_empty(self):
        old = shape()
        new = shape(instructionCount=1, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0, bodyKind="EMPTY_RETURN")
        self.assertEqual(HIGH, severity(old, new))
        self.assertIn("BODY_BECAME_EMPTY", reason_codes(old, new))

    def test_body_became_constant(self):
        old = shape()
        new = shape(instructionCount=2, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0, bodyKind="CONSTANT_RETURN",
                    constantKind="ZERO")
        self.assertEqual(HIGH, severity(old, new))
        self.assertIn("BODY_BECAME_CONSTANT", reason_codes(old, new))

    def test_body_became_forwarder_is_medium(self):
        old = shape()
        new = shape(instructionCount=3, invokeCount=1, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0, bodyKind="SIMPLE_FORWARDER")
        self.assertEqual(MEDIUM, severity(old, new))
        self.assertIn("BODY_BECAME_FORWARDER", reason_codes(old, new))

    def test_body_became_throw_only(self):
        old = shape()
        new = shape(instructionCount=1, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0, throwCount=1, bodyKind="THROW_ONLY")
        self.assertEqual(HIGH, severity(old, new))
        self.assertIn("BODY_BECAME_THROW_ONLY", reason_codes(old, new))

    def test_boolean_constant_flip_is_high(self):
        old = shape(bodyKind="CONSTANT_RETURN", constantKind="ZERO",
                    instructionCount=2, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0)
        new = dict(old, constantKind="ONE")
        self.assertEqual(HIGH, severity(old, new))
        self.assertIn("CONSTANT_FLIPPED", reason_codes(old, new))

        integer = "La;->value()I"
        checks = {"value": [integer]}
        entry = host_entry({integer: old}, {integer: new}, checks, checks)
        self.assertEqual((0, 1), (entry["high"], entry["info"]))

    def test_missing_callers_and_unpaired_targets_are_counted_separately(self):
        entry = host_entry({DESC: shape(directCallerCount=None)}, {DESC: shape(), OTHER: shape()},
                           {"key": [DESC]}, {"key": [DESC, OTHER]})
        self.assertEqual([OTHER], entry["unpaired_targets"])
        self.assertEqual(1, entry["callers_not_comparable"])

    def test_conditional_branches_removed(self):
        old = shape()
        new = shape(conditionalBranchCount=0, opcodeHash="hash-new")
        self.assertIn("CONDITIONAL_BRANCHES_REMOVED", reason_codes(old, new))

    def test_invokes_removed(self):
        old = shape()
        new = shape(invokeCount=0, opcodeHash="hash-new")
        self.assertIn("INVOKES_REMOVED", reason_codes(old, new))

    def test_body_shrank(self):
        old = shape(instructionCount=60)
        new = shape(instructionCount=10, opcodeHash="hash-new")
        self.assertIn("BODY_SHRANK", reason_codes(old, new))

    def test_field_access_removed(self):
        old = shape(fieldReadCount=4, fieldWriteCount=2)
        new = shape(fieldReadCount=0, fieldWriteCount=0, opcodeHash="hash-new")
        self.assertIn("FIELD_ACCESS_REMOVED", reason_codes(old, new))

    def test_short_getter_change_is_not_flagged(self):
        old = shape(instructionCount=3, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=1, fieldWriteCount=0, directCallerCount=20)
        new = shape(instructionCount=3, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=1, fieldWriteCount=0, directCallerCount=20,
                    opcodeHash="hash-new")
        self.assertEqual(INFO, severity(old, new))

    def test_constructor_and_bridge_bodies_are_not_degradation_targets(self):
        old = shape(isConstructor=True, bodyKind="UNKNOWN")
        new = shape(isConstructor=True, bodyKind="UNKNOWN", instructionCount=2,
                    invokeCount=0, conditionalBranchCount=0, opcodeHash="hash-new")
        self.assertLessEqual(severity(old, new), INFO)

    def test_losing_the_body_is_reported_without_comparing_counters(self):
        old = shape()
        new = shape(availability="ABSTRACT", instructionCount=0, invokeCount=0,
                    conditionalBranchCount=0, fieldReadCount=0, fieldWriteCount=0,
                    directCallerCount=None, bodyKind="NO_CODE")
        codes = reason_codes(old, new)
        self.assertEqual((), codes)
        self.assertNotIn("BODY_SHRANK", codes)

    def test_multiple_signals_merge_into_one_entry(self):
        old = shape(directCallerCount=12)
        new = shape(instructionCount=2, invokeCount=0, conditionalBranchCount=0,
                    fieldReadCount=0, fieldWriteCount=0, directCallerCount=0,
                    bodyKind="CONSTANT_RETURN", constantKind="ZERO")
        entry = host_entry({DESC: old}, {DESC: new})
        self.assertEqual(1, len(entry["risks"]))
        risk = entry["risks"][0]
        self.assertEqual("HIGH", risk["severity"])
        self.assertEqual(1, entry["high"])
        self.assertEqual(0, entry["medium"])
        self.assertGreaterEqual(len(risk["reason_codes"]), 3)

    def test_missing_caller_data_still_compares_the_body(self):
        old = shape(directCallerCount=None)
        new = shape(directCallerCount=None, instructionCount=1, invokeCount=0,
                    conditionalBranchCount=0, fieldReadCount=0, fieldWriteCount=0,
                    bodyKind="EMPTY_RETURN")
        self.assertEqual(HIGH, severity(old, new))


class HostAnalysisTest(unittest.TestCase):
    def test_no_reference_is_reported(self):
        entry = host_entry({DESC: shape()}, {DESC: shape()},
                           ref={"version": None, "reason": "no_older_baseline",
                                "downgrade": False, "skipped": []})
        self.assertEqual("no_reference", entry["status"])
        self.assertEqual([], entry["risks"])

    def test_reference_without_shapes_is_reported(self):
        entry = host_entry({}, {DESC: shape()})
        self.assertEqual("no_reference_data", entry["status"])
        self.assertEqual([], entry["risks"])

    def test_unchanged_methods_are_counted_without_a_risk(self):
        entry = host_entry({DESC: shape()}, {DESC: shape()})
        self.assertEqual("available", entry["status"])
        self.assertEqual(1, entry["comparable_methods"])
        self.assertEqual(1, entry["unchanged"])
        self.assertEqual([], entry["risks"])

    def test_unavailable_bodies_are_not_compared(self):
        old = shape()
        new = shape(availability="NATIVE", bodyKind="NO_CODE", instructionCount=0,
                    invokeCount=0, conditionalBranchCount=0, fieldReadCount=0,
                    fieldWriteCount=0, directCallerCount=None)
        entry = host_entry({DESC: old}, {DESC: new})
        self.assertEqual(0, entry["comparable_methods"])
        self.assertEqual("body_unavailable", entry["not_comparable_details"][0]["reason"])
        self.assertEqual([], entry["risks"])

    def test_missing_shape_on_one_side_is_not_comparable(self):
        entry = host_entry({DESC: shape()}, {})
        self.assertEqual(1, entry["not_comparable"])
        self.assertEqual(0, entry["comparable_methods"])
        self.assertEqual("missing_shape", entry["not_comparable_details"][0]["reason"])

    def test_two_fingerprints_on_one_method_produce_one_risk(self):
        old = {"example.A": [DESC], "example.B": [DESC]}
        new = {"example.A": [DESC], "example.B": [DESC]}
        degraded = shape(instructionCount=1, invokeCount=0, conditionalBranchCount=0,
                         fieldReadCount=0, fieldWriteCount=0, bodyKind="EMPTY_RETURN")
        entry = host_entry({DESC: shape()}, {DESC: degraded}, old_checks=old, new_checks=new)
        self.assertEqual(1, len(entry["risks"]))
        self.assertEqual(["example.A", "example.B"], entry["risks"][0]["fingerprint_keys"])

    def test_risk_order_is_stable(self):
        checks = {"example.B": [OTHER], "example.A": [DESC]}
        degraded = shape(instructionCount=1, invokeCount=0, conditionalBranchCount=0,
                         fieldReadCount=0, fieldWriteCount=0, bodyKind="EMPTY_RETURN")
        first = host_entry({DESC: shape(), OTHER: shape()}, {DESC: degraded, OTHER: degraded},
                           old_checks=checks, new_checks=checks)
        second = host_entry({DESC: shape(), OTHER: shape()}, {DESC: degraded, OTHER: degraded},
                            old_checks=checks, new_checks=checks)
        self.assertEqual(
            [r["old_descriptor"] for r in first["risks"]],
            [r["old_descriptor"] for r in second["risks"]],
        )
        self.assertEqual(DESC, first["risks"][0]["old_descriptor"])

    def test_ambiguous_pairings_are_counted(self):
        old_checks = {"example.A": ["La;->a()V", "Lb;->b()V"]}
        new_checks = {"example.A": ["Lc;->c()V", "Ld;->d()V"]}
        old_shapes = {"La;->a()V": shape(), "Lb;->b()V": shape()}
        new_shapes = {"Lc;->c()V": shape(), "Ld;->d()V": shape()}
        entry = host_entry(old_shapes, new_shapes, old_checks=old_checks, new_checks=new_checks)
        self.assertEqual(1, entry["ambiguous"])
        self.assertEqual(0, entry["comparable_methods"])


class ReportTest(unittest.TestCase):
    def test_summary_lists_only_high_and_medium(self):
        checks = {f"example.F{index}": [f"La{index};->a()V"] for index in range(3)}
        old = {value[0]: shape() for value in checks.values()}
        new = dict(old)
        new["La0;->a()V"] = shape(instructionCount=1, invokeCount=0, conditionalBranchCount=0,
                                  fieldReadCount=0, fieldWriteCount=0, bodyKind="EMPTY_RETURN")
        new["La1;->a()V"] = shape(directCallerCount=0)
        new["La2;->a()V"] = shape(opcodeHash="hash-new")
        entry = host_entry(old, new, old_checks=checks, new_checks=checks)
        text = render_summary(entry)
        self.assertIn("HIGH: 1", text)
        self.assertIn("MEDIUM: 1", text)
        self.assertIn("INFO: 1", text)
        self.assertIn("[HIGH]", text)
        self.assertIn("[MEDIUM]", text)
        self.assertNotIn("[INFO]", text)

    def test_summary_limits_the_number_of_listed_risks(self):
        checks = {f"example.F{index}": [f"La{index};->a()V"] for index in range(15)}
        old = {value[0]: shape() for value in checks.values()}
        new = {key: shape(directCallerCount=0) for key in old}
        entry = host_entry(old, new, old_checks=checks, new_checks=checks)
        text = render_summary(entry, limit=10)
        self.assertEqual(10, text.count("[MEDIUM]"))
        self.assertIn("5 more HIGH/MEDIUM risks", text)
        self.assertEqual(15, method_drift.render_detail({"apks": [entry]}).count("[MEDIUM]"))

    def test_summary_without_a_reference_does_not_claim_safety(self):
        entry = host_entry({DESC: shape()}, {DESC: shape()},
                           ref={"version": None, "reason": "no_older_baseline",
                                "downgrade": False, "skipped": []})
        text = render_summary(entry)
        self.assertIn("no_reference", text)
        self.assertIn("not a statement that nothing changed", text)

    def test_detail_report_keeps_every_risk(self):
        checks = {f"example.F{index}": [f"La{index};->a()V"] for index in range(3)}
        old = {value[0]: shape() for value in checks.values()}
        new = {key: shape(opcodeHash="hash-new") for key in old}
        entry = host_entry(old, new, old_checks=checks, new_checks=checks)
        detail = method_drift.render_detail({"apks": [entry]})
        self.assertEqual(3, detail.count("[INFO]"))


class AnalyzeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        directory = self.root / "example"
        directory.mkdir(parents=True)
        (directory / "1.0.json").write_text(json.dumps({
            "schema": 1, "app": "example", "version": "1.0", "sha256": "a" * 64,
            "checks": {"example.A": [DESC]},
        }))

    def report(self, shapes, version="2.0", method_shape_version=1):
        return {
            "schema_version": 1,
            "complete": True,
            "method_shape_version": method_shape_version,
            "apks": [{
                "app": "example",
                "versionName": version,
                "apk": "host.apk",
                "methodShapes": shapes,
                "groups": [],
            }],
        }

    def snapshots(self, version="2.0"):
        return {("example", version): {
            "app": "example", "version": version, "sha256": "b" * 64,
            "checks": {"example.A": [DESC]},
        }}

    def test_reference_without_shapes_reports_no_reference_data(self):
        result = analyze(self.report({DESC: shape()}), self.root, self.snapshots())
        self.assertEqual("no_reference_data", result["apks"][0]["status"])

    def test_scan_without_shapes_is_unavailable_not_zero_risk(self):
        result = analyze(self.report({}), self.root, self.snapshots())
        entry = result["apks"][0]
        self.assertEqual("unavailable", entry["status"])
        self.assertEqual("scan_has_no_method_shapes", entry["reason"])

    def test_shape_version_mismatch_is_not_compared(self):
        result = analyze(self.report({DESC: shape()}, method_shape_version=99),
                         self.root, self.snapshots())
        self.assertEqual("method_shape_version_mismatch", result["apks"][0]["reason"])

    def test_all_unavailable_is_not_a_clean_comparison(self):
        report = self.report({DESC: shape(availability="UNAVAILABLE")})
        entry = analyze(report, self.root, self.snapshots())["apks"][0]
        self.assertEqual("unavailable", entry["status"])

    def test_corrupt_metrics_are_distinct_from_a_legacy_snapshot(self):
        bad = {DESC: shape(invokeCount=-1)}
        entry = analyze(self.report(bad), self.root, self.snapshots())["apks"][0]
        self.assertEqual("invalid_method_metrics", entry["reason"])
        path = self.root / "example/1.0.json"
        data = dict(json.loads(path.read_text()), methodShapeVersion=1, methodShapes=bad)
        path.write_text(json.dumps(data))
        entry = analyze(self.report({DESC: shape()}), self.root, self.snapshots())["apks"][0]
        self.assertEqual("reference_invalid_method_metrics", entry["reason"])
        self.assertEqual("no_reference_data", entry["status"])

    def test_missing_snapshot_is_unavailable(self):
        result = analyze(self.report({DESC: shape()}), self.root, {})
        self.assertEqual("no_snapshot_for_apk", result["apks"][0]["reason"])

    def test_live_scan_of_the_reference_version_is_used_as_a_fallback(self):
        report = self.report({DESC: shape()})
        report["apks"].insert(0, {
            "app": "example", "versionName": "1.0", "apk": "old.apk",
            "methodShapes": {DESC: shape()}, "groups": [],
        })
        snapshots = self.snapshots()
        snapshots[("example", "1.0")] = {
            "app": "example", "version": "1.0", "sha256": "a" * 64,
            "checks": {"example.A": [DESC]},
        }
        result = analyze(report, self.root, snapshots)
        entry = next(e for e in result["apks"] if e["current_version"] == "2.0")
        self.assertEqual("available", entry["status"])
        self.assertEqual("scan", entry["reference_source"])
        for field, bad in (("sha256", "e" * 64), ("checks", {})):
            original = snapshots["example", "1.0"]
            snapshots["example", "1.0"] = dict(original, **{field: bad})
            rejected = analyze(report, self.root, snapshots)["apks"][-1]
            self.assertEqual("untrusted_reference_scan", rejected["reason"])
            snapshots["example", "1.0"] = original
        self.assertEqual("1.0", entry["reference_version"])


if __name__ == "__main__":
    unittest.main()
