import copy
from datetime import date, timedelta
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("flag_registry", Path(__file__).resolve().parents[1] / "registry.py")
registry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(registry)


def release(key="checkout"):
    return {"key": key, "kind": "RELEASE", "clientVisible": True, "owner": "owner", "ticket": 123,
            "removeBy": (date.today() - timedelta(days=1)).isoformat()}


class RegistryTest(unittest.TestCase):
    def test_overdue_flags_do_not_fail_prs(self):
        registry.validate({"active": [release()], "retired": []})

    def test_removed_keys_must_retire_and_tombstones_are_immutable(self):
        previous = {"active": [release()], "retired": []}
        with self.assertRaises(AssertionError):
            registry.compare_base({"active": [], "retired": []}, previous)
        retired = {"active": [], "retired": [{"key": "checkout", "final": True, "clientVisible": True}]}
        registry.compare_base(retired, previous)
        changed = copy.deepcopy(retired)
        changed["retired"][0]["final"] = False
        with self.assertRaises(AssertionError):
            registry.compare_base(changed, retired)
        changed["retired"][0]["final"] = True
        changed["retired"][0]["clientVisible"] = False
        registry.compare_base(changed, retired)
        with self.assertRaises(AssertionError):
            registry.compare_base(retired, changed)

    def test_wip_counts_registered_releases_and_only_blocks_additions(self):
        oversized = {"active": [release(f"flag-{i}") for i in range(6)], "retired": []}
        registry.compare_base(oversized, oversized)
        with self.assertRaises(AssertionError):
            registry.compare_base(oversized, {"active": [], "retired": []})
        ops = {"active": [{"key": f"worker-{i}", "kind": "OPS"} for i in range(20)], "retired": []}
        registry.compare_base(ops, {"active": [], "retired": []})

    def test_ops_never_enter_public_contract_and_missing_metadata_fails(self):
        document = {"active": [release(), {"key": "worker", "kind": "OPS"}], "retired": []}
        registry.validate(document)
        artifacts = registry.artifacts(document)
        self.assertIn('"checkout"', artifacts["docs/contracts/feature-flags.generated.ts"])
        self.assertNotIn('"worker"', artifacts["docs/contracts/feature-flags.generated.ts"])
        document["active"][1]["clientVisible"] = True
        with self.assertRaises(AssertionError):
            registry.validate(document)
        document["active"] = [release()]
        del document["active"][0]["owner"]
        with self.assertRaises(KeyError):
            registry.validate(document)

    def test_retirement_cannot_make_a_private_ops_key_public(self):
        previous = {"active": [{"key": "worker", "kind": "OPS"}], "retired": []}
        current = {"active": [], "retired": [{"key": "worker", "final": True, "clientVisible": True}]}
        with self.assertRaises(AssertionError):
            registry.compare_base(current, previous)
