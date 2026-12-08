#!/usr/bin/env python3
"""Operator CLI. Credentials stay in process memory, never argv, files or diagnostics."""
import argparse
import ipaddress
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request


class InputError(Exception):
    pass


class ApiError(Exception):
    pass


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise InputError(message)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def validate_url(value):
    try:
        url = urllib.parse.urlsplit(value)
        if url.scheme not in ("https", "http") or not url.hostname or url.username is not None or url.password is not None:
            raise ValueError()
        if url.query or url.fragment or url.port == 0:
            raise ValueError()
        if url.scheme == "http" and url.hostname != "localhost":
            if not ipaddress.ip_address(url.hostname).is_loopback:
                raise ValueError()
    except ValueError:
        raise InputError("Use an HTTPS base URL; HTTP is allowed only on localhost/loopback, without credentials, query or fragment.") from None
    return value.rstrip("/")


def request(base, token, path, payload=None):
    data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode()
    req = urllib.request.Request(base + path, data=data, method="GET" if payload is None else "PUT", headers={
        "Authorization": "Bearer " + token, "Content-Type": "application/json", "Accept": "application/json"
    })
    try:
        with urllib.request.build_opener(NoRedirect()).open(req, timeout=10) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        hint = " Reload the list before retrying." if error.code == 409 else ""
        code = error.code
        error.close()
        raise ApiError(f"API returned HTTP {code}.{hint}") from None
    except (OSError, ValueError, urllib.error.URLError):
        raise ApiError("API request failed or returned invalid JSON.") from None


def main(argv=None):
    parser = Parser(description=__doc__)
    parser.add_argument("--env", required=True, choices=("prod", "staging", "local"))
    parser.add_argument("--base-url", help="Override API base URL, including /api")
    commands = parser.add_subparsers(dest="command", required=True, parser_class=Parser)
    commands.add_parser("list")
    change = commands.add_parser("set")
    change.add_argument("key")
    change.add_argument("value", choices=("on", "off"))
    change.add_argument("--reason", required=True)
    args = parser.parse_args(argv)
    base = validate_url(args.base_url or {
        "prod": "https://api.boardbuddy.kr/api",
        "staging": "https://api-stg.boardbuddy.kr/api",
        "local": "http://127.0.0.1:8080/api"
    }[args.env])
    token = os.environ.get("OPERATOR_TOKEN", "").strip()
    if not token or any(c in token for c in "\r\n"):
        raise InputError("Set OPERATOR_TOKEN in the environment.")
    if args.command == "set":
        if not re.fullmatch(r"[a-z][a-z0-9]*(?:-[a-z0-9]+)*", args.key) or len(args.key) > 64:
            raise InputError("Invalid flag key.")
        reason = args.reason.strip()
        if not 1 <= len(reason) <= 500:
            raise InputError("Reason must contain 1 to 500 characters after trimming.")
    snapshot = request(base, token, "/operator/feature-flags")
    if not isinstance(snapshot, dict) or not isinstance(snapshot.get("flags"), list) or not all(isinstance(item, dict) for item in snapshot["flags"]):
        raise ApiError("Invalid operator list response.")
    if args.command == "list":
        print(json.dumps(snapshot, ensure_ascii=False, indent=2))
        return 0
    flag = next((item for item in snapshot["flags"] if item.get("key") == args.key), None)
    if flag is None or flag.get("source") == "RETIRED":
        raise InputError("Choose an active key from the operator list.")
    if not isinstance(flag.get("enabled"), bool):
        raise ApiError("Invalid operator flag value.")
    result = request(base, token, "/operator/feature-flags/" + args.key, {
        "enabled": args.value == "on", "expectedEnabled": flag["enabled"], "reason": reason
    })
    if not isinstance(result, dict) or not isinstance(result.get("changed"), bool) or not isinstance(result.get("enabled"), bool):
        raise ApiError("Invalid change response; read the list before retrying.")
    print(json.dumps(result))
    print("Allow about 10 seconds plus request time for normal cache propagation; failures can delay it further.")
    import shlex
    override = " --base-url " + shlex.quote(base) if args.base_url else ""
    print(f"Verify: ./flags.sh --env {args.env}{override} list")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except InputError as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
    except ApiError as error:
        print(str(error), file=sys.stderr)
        sys.exit(2)
