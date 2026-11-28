import copy
import runpy
import unittest
from pathlib import Path
from unittest.mock import patch

LOOKUP = runpy.run_path(str(Path(__file__).with_name("find-verified-backend-tree.py")))
find_verified_run = LOOKUP["find_verified_run"]

REPOSITORY = "example/backend"
TREE = "a" * 40
HEAD = "c" * 40
ARTIFACT = {
    "name": f"backend-verified-tree-{TREE}",
    "expired": False,
    "workflow_run": {"id": 8, "repository_id": 1, "head_repository_id": 1},
}
RUN = {
    "path": ".github/workflows/ci-cd.yml",
    "status": "completed",
    "conclusion": "success",
    "event": "push",
    "head_branch": "develop",
    "head_sha": HEAD,
    "head_commit": {"id": HEAD, "tree_id": TREE},
    "head_repository": {"id": 1},
    "run_attempt": 2,
}
JOBS = [
    {"name": name, "conclusion": "success"}
    for name in ("Backend Unit Tests", "Backend Integration Tests",
                 "BoardBuddy Full-Stack Browser Test", "Backend Schema and Operations",
                 "Backend Validation")
]


class VerifiedBackendTreeTest(unittest.TestCase):
    def lookup(self, artifact=ARTIFACT, run=RUN, jobs=JOBS):
        def github_json(endpoint, *query):
            if endpoint.endswith("/artifacts"):
                self.assertIn(f"name=backend-verified-tree-{TREE}", query)
                return {"artifacts": [artifact]}
            if endpoint.endswith("/runs/8/attempts/2/jobs"):
                return {"jobs": jobs}
            self.assertTrue(endpoint.endswith("/runs/8"), endpoint)
            return run

        with patch.dict(find_verified_run.__globals__, {"github_json": github_json}):
            return find_verified_run(REPOSITORY, 1, 9, TREE)

    def test_exact_tree_with_all_checks_passed_is_reused(self):
        for branch in ("develop", "main"):
            with self.subTest(branch=branch):
                self.assertEqual(self.lookup(run={**RUN, "head_branch": branch}), 8)

    def test_pull_request_and_feature_push_cannot_supply_release_evidence(self):
        for changes in ({"event": "pull_request"}, {"head_branch": "feature"}):
            with self.subTest(changes=changes):
                self.assertIsNone(self.lookup(run={**RUN, **changes}))

    def test_matching_artifact_name_cannot_override_github_commit_metadata(self):
        for commit in ({"id": HEAD, "tree_id": "b" * 40}, {"id": "d" * 40, "tree_id": TREE}, None):
            with self.subTest(commit=commit):
                self.assertIsNone(self.lookup(run={**RUN, "head_commit": commit}))
        self.assertIsNone(self.lookup(run={**RUN, "head_sha": None, "head_commit": {"tree_id": TREE}}))

    def test_different_tree_or_expired_result_runs_checks(self):
        for overrides in ({"name": "backend-verified-tree-" + "b" * 40}, {"expired": True}):
            with self.subTest(overrides=overrides):
                self.assertIsNone(self.lookup(artifact={**ARTIFACT, **overrides}))

    def test_current_or_forked_run_is_ignored(self):
        for overrides in ({"id": 9}, {"head_repository_id": 3}):
            with self.subTest(overrides=overrides):
                source = {**ARTIFACT["workflow_run"], **overrides}
                self.assertIsNone(self.lookup(artifact={**ARTIFACT, "workflow_run": source}))

    def test_failed_run_wrong_workflow_or_skipped_gate_runs_checks(self):
        self.assertIsNone(self.lookup(run={**RUN, "conclusion": "failure"}))
        self.assertIsNone(self.lookup(run={**RUN, "path": ".github/workflows/other.yml"}))
        jobs = copy.deepcopy(JOBS)
        jobs[1]["conclusion"] = "skipped"
        self.assertIsNone(self.lookup(jobs=jobs))
