"""Find an unexpired record from a successful Backend CI/CD run for this Git tree."""
import argparse
import json
import re
import subprocess
import sys

WORKFLOW_PATH = ".github/workflows/ci-cd.yml"
RELEASE_BRANCHES = {"develop", "main"}


def github_json(endpoint, *query):
    command = ["gh", "api", "--method", "GET", endpoint]
    for value in query:
        command.extend(("-f", value))
    return json.loads(subprocess.check_output(command, text=True, timeout=10))


def find_verified_run(repository, repository_id, current_run, tree):
    if not re.fullmatch(r"[0-9a-f]{40}", tree):
        raise ValueError("Expected a full Git tree SHA")
    artifact_name = f"backend-verified-tree-{tree}"
    api = f"repos/{repository}/actions"
    response = github_json(f"{api}/artifacts", f"name={artifact_name}", "per_page=30")
    for artifact in response["artifacts"]:
        source = artifact.get("workflow_run") or {}
        run_id = source.get("id")
        if (artifact.get("name") != artifact_name or artifact.get("expired") is not False
                or source.get("head_repository_id") != repository_id
                or source.get("repository_id") != repository_id
                or not isinstance(run_id, int) or run_id == current_run):
            continue
        run = github_json(f"{api}/runs/{run_id}")
        commit = run.get("head_commit") or {}
        head = run.get("head_sha")
        # GitHub records the actual pushed tree independently of the artifact name.
        if (run["path"] == WORKFLOW_PATH and run["status"] == "completed" and run["conclusion"] == "success"
                and run["event"] == "push" and run["head_branch"] in RELEASE_BRANCHES
                and run["head_repository"]["id"] == repository_id
                and head and commit.get("id") == head and commit.get("tree_id") == tree):
            jobs = github_json(f"{api}/runs/{run_id}/attempts/{run['run_attempt']}/jobs", "per_page=30")
            validation_jobs = {"Backend Unit Tests", "Backend Integration Tests",
                               "BoardBuddy Full-Stack Browser Test", "Backend Schema and Operations",
                               "Backend Validation"}
            successful = {job["name"] for job in jobs["jobs"] if job["conclusion"] == "success"}
            if validation_jobs <= successful:
                return run_id
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository")
    parser.add_argument("repository_id", type=int)
    parser.add_argument("current_run", type=int)
    parser.add_argument("tree")
    args = parser.parse_args()
    try:
        run_id = find_verified_run(args.repository, args.repository_id, args.current_run, args.tree)
    except (subprocess.SubprocessError, OSError, KeyError, TypeError, ValueError) as error:
        print(f"Validation evidence unavailable ({type(error).__name__}); running all checks.", file=sys.stderr)
        return
    if run_id is not None:
        print(run_id)


if __name__ == "__main__":
    main()
