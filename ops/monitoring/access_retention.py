#!/usr/bin/env python3
"""Prepare a private Caddyfile candidate. Never change the running service."""
import argparse
import os
from pathlib import Path
import re

ROTATION_MIB = 100
DAYS = 90


def plan(config: str, environment: str, peak_mib: int, budget_mib: int):
    """Size by uncompressed peak traffic, allowing one partial and one active file."""
    if peak_mib <= 0 or budget_mib <= 0:
        raise ValueError("Specify positive peak and budget sizes in MiB")
    required = (peak_mib * DAYS + ROTATION_MIB - 1) // ROTATION_MIB
    archives = max(10, required + 1)
    if (archives + 1) * ROTATION_MIB > budget_mib:
        raise ValueError("Access log budget insufficient for peak traffic and active file")
    name = {"production": "api-access.log", "staging": "api-stg-access.log"}[environment]
    target = re.escape("/var/log/caddy/" + name)
    pattern = rf"(?m)^[ \t]*output file {target} \{{[ \t]*\n(?P<body>[^{{}}]*)^[ \t]*\}}[ \t]*$"
    matches = list(re.finditer(pattern, config))
    if len(matches) != 1:
        raise ValueError("Expected exactly one matching Caddy access log block")
    match = matches[0]
    body = match["body"]
    directives = [line.strip() for line in body.splitlines() if line.strip() and not line.lstrip().startswith("#")]
    if sorted(directives) != sorted(["roll_size 100MiB", "roll_keep 10", "roll_keep_for 720h"]):
        raise ValueError("Unexpected rotation configuration. Review the current file first")
    body = re.sub(r"(?m)^([ \t]*)roll_keep 10[ \t]*$", rf"\g<1>roll_keep {archives}", body)
    body = re.sub(r"(?m)^([ \t]*)roll_keep_for 720h[ \t]*$", rf"\g<1>roll_keep_for {DAYS * 24}h", body)
    return config[:match.start("body")] + body + config[match.end("body"):], archives


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("environment", choices=["staging", "production"])
    parser.add_argument("source", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--peak-mib-per-day", type=int, required=True)
    parser.add_argument("--log-budget-mib", type=int, required=True)
    args = parser.parse_args()
    try:
        result, count = plan(args.source.read_text(), args.environment, args.peak_mib_per_day, args.log_budget_mib)
        fd = os.open(args.candidate, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w") as out:
            out.write(result)
    except (OSError, ValueError) as error:
        parser.error(str(error))
    print(f"Prepared {count} archives at {ROTATION_MIB} MiB for {DAYS} days. No live changes.")


if __name__ == "__main__":
    main()
