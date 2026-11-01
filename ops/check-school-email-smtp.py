#!/usr/bin/env python3
"""Check TLS and SMTP authentication without sending mail or logging credentials."""

import argparse
import json
from pathlib import Path
import smtplib
import ssl
import subprocess
import sys


def check(settings):
    try:
        with smtplib.SMTP(settings["SMTP_HOST"], int(settings["SMTP_PORT"]), timeout=10) as smtp:
            smtp.ehlo()
            smtp.starttls(context=ssl.create_default_context())
            smtp.ehlo()
            smtp.login(settings["SMTP_USERNAME"], settings["SMTP_PASSWORD"])
        print("SMTP TLS connection and authentication passed; no email was sent.")
        return 0
    except (OSError, smtplib.SMTPException) as error:
        # Provider exception messages can contain addresses or other data.
        # Report only the exception type and numeric SMTP status.
        code = getattr(error, "smtp_code", None)
        print(f"SMTP check failed: {type(error).__name__}" + (f" (status {code})" if code else ""), file=sys.stderr)
        return 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("env_file", nargs="?")
    parser.add_argument("--ssh-target", help="Run the check from this backend host")
    parser.add_argument("--identity-file")
    parser.add_argument("--port", type=int, help="Check an alternative STARTTLS port")
    parser.add_argument("--stdin-settings", action="store_true", help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.stdin_settings:
        return check(json.load(sys.stdin))
    if not args.env_file:
        parser.error("env_file is required")
    values = {}
    for line in Path(args.env_file).read_text().splitlines():
        if "=" in line and not line.startswith("#"):
            name, value = line.split("=", 1)
            values[name] = value
    required = ("SMTP_HOST", "SMTP_PORT", "SMTP_USERNAME", "SMTP_PASSWORD")
    if any(not values.get(name) for name in required):
        parser.error("SMTP_HOST, SMTP_PORT, SMTP_USERNAME, and SMTP_PASSWORD must be set")
    settings = {name: values[name] for name in required}
    if args.port:
        settings["SMTP_PORT"] = args.port
    if not args.ssh_target:
        return check(settings)
    # Send the probe source and credentials through SSH stdin, never command arguments.
    source = Path(__file__).read_text()
    remote_code = "import json,sys; payload=json.load(sys.stdin); sys.argv=['smtp-check','--stdin-settings']; import io; sys.stdin=io.StringIO(json.dumps(payload['settings'])); exec(compile(payload['source'],'smtp-check','exec'))"
    import shlex
    command = ["ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10"]
    if args.identity_file:
        command += ["-i", args.identity_file]
    command += [args.ssh_target, "python3 -c " + shlex.quote(remote_code)]
    result = subprocess.run(command, input=json.dumps({"settings": settings, "source": source}), text=True)
    return result.returncode


if __name__ == "__main__":
    sys.exit(main())
