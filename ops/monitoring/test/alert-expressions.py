"""Run promtool against the actual Terraform expressions without cloud credentials."""
import json
from pathlib import Path
import re
import subprocess
import tempfile

source = (Path(__file__).resolve().parents[3] / "infra/observability/grafana.tf").read_text()
rules = dict(re.findall(r'name\s+= "(BoardBuddy\w+)"[^{}]*?query\s+= (".*")', source))
tests = []


def check(rule, metric, absence_minutes):
    query = json.loads(rules["BoardBuddy" + rule])
    query = query.replace("${environment}", "staging").replace("${target.host}", "boardbuddy-stg")
    labels = metric[metric.index("{"):]
    cases = [("1", "0m", False), ("0", "0m", True)]
    if absence_minutes:
        cases += [("1", f"{absence_minutes - 1}m", False), ("1", f"{absence_minutes + 1}m", True)]
    for value, when, firing in cases:
        tests.append({
            "name": f"{rule} with {value} at {when}",
            "interval": "1m",
            "input_series": [{"series": metric, "values": value}],
            "promql_expr_test": [{
                "expr": query, "eval_time": when,
                "exp_samples": [{"labels": labels, "value": 1}] if firing else [],
            }],
        })


check("PublicHealthFailed", 'probe_success{job="boardbuddy-staging-health"}', 12)
for rule, job in [("BackendUnreachable", "boardbuddy-backend"), ("TelemetryMissing", "boardbuddy-node")]:
    check(rule, 'up{environment="staging",host="boardbuddy-stg",job="' + job + '"}', 5)
for name, container in [("Container", "boardbuddy-backend"), ("Database", "boardbuddy-mysql")]:
    for state, metric in [("Missing", "present"), ("NotRunning", "running"), ("Unhealthy", "healthy")]:
        check(name + state, 'boardbuddy_container_' + metric + '{container="' + container +
              '",environment="staging"}', 5 if state == "Missing" else None)

with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / "alerts.yml"
    path.write_text(json.dumps({"tests": tests}))
    subprocess.run(["promtool", "test", "rules", str(path)], check=True)
    print(f"{len(tests)} cases passed")
