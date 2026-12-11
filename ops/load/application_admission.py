#!/usr/bin/env python3
"""Burst a disposable loopback event's admission API with real account JWTs."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import ipaddress
import json
from pathlib import Path
import time
from urllib.parse import urlsplit
from urllib.request import Request, urlopen


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="Loopback server, e.g. http://127.0.0.1:8080")
    parser.add_argument("--event-id", required=True, type=int)
    parser.add_argument("--tokens-file", required=True, type=Path, help="JSON array: one disposable JWT per distinct active test account")
    parser.add_argument("--requests", type=int, default=1000)
    parser.add_argument("--workers", type=int, default=24)
    parser.add_argument("--concurrent", type=int, default=50, help="The server's APPLICATION_ADMISSION_CONCURRENT")
    args = parser.parse_args()
    parsed = urlsplit(args.base_url)
    try:
        loopback = ipaddress.ip_address(parsed.hostname or "").is_loopback
    except ValueError:
        loopback = parsed.hostname == "localhost"
    if not loopback or parsed.scheme != "http" or parsed.username or parsed.password or parsed.query or parsed.fragment:
        parser.error("Use an HTTP loopback server with disposable data")
    tokens = json.loads(args.tokens_file.read_text())
    if not isinstance(tokens, list) or not tokens or not all(isinstance(token, str) and token for token in tokens):
        parser.error("Tokens file must contain a non-empty JSON array of JWT strings")
    if len(set(tokens)) != len(tokens):
        parser.error("Supply one JWT per distinct test account, without duplicates")
    if not 1 <= args.workers <= 64 or args.requests < len(tokens) or args.event_id < 1:
        parser.error("Use 1..64 workers, a positive event ID, and at least one request per token")
    endpoint = args.base_url.rstrip("/") + f"/api/events/{args.event_id}/admission"

    def request(index, action):
        req = Request(endpoint, data=json.dumps({"action": action}).encode(), method="POST",
                      headers={"Authorization": f"Bearer {tokens[index]}", "Content-Type": "application/json"})
        with urlopen(req, timeout=20) as response:
            return json.load(response)["data"]

    started = time.monotonic()
    try:
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            replies = list(pool.map(lambda n: (n % len(tokens), request(n % len(tokens), "JOIN")), range(args.requests)))
        sequences = {}
        for identity, reply in replies:
            assert reply["status"] in ("WAITING", "ADMITTED"), reply["status"]
            sequences.setdefault(identity, set()).add(reply["sequence"])
        assert all(len(values) == 1 for values in sequences.values()), "A retry changed position; check test accounts"
        assert len({next(iter(values)) for values in sequences.values()}) == len(tokens), "Different accounts shared an entry"
        # One polling pass settles the room: joins that committed late may still wait for a batch.
        for index in range(len(tokens)):
            request(index, "STATUS")
        states = [request(index, "STATUS") for index in range(len(tokens))]
        admitted = sum(state["status"] == "ADMITTED" for state in states)
        assert admitted == min(args.concurrent, len(tokens)), f"Expected {min(args.concurrent, len(tokens))} admitted, got {admitted}"
        assert all(state["ticket"] for state in states if state["status"] == "ADMITTED"), "Admitted applicants need a ticket"
        positions = sorted(state["position"] for state in states if state["status"] == "WAITING")
        assert positions == list(range(1, len(positions) + 1)), "Queue rank is inconsistent"
        print(json.dumps({"requests": len(replies), "applicants": len(tokens), "seconds": round(time.monotonic() - started, 3),
                          "unique_sequences": len(sequences), "admitted": admitted, "waiting": len(positions)}))
    finally:
        for index in range(len(tokens)):
            try:
                request(index, "LEAVE")
            except Exception:
                pass  # abandoned entries expire server-side; never print tokens


if __name__ == "__main__":
    main()
