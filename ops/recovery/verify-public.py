#!/usr/bin/env python3
"""Verify health and exact revision over public HTTPS; never print response bodies."""
import json
from pathlib import Path
import sys
from urllib.request import build_opener, HTTPRedirectHandler


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def verify(environment, revision):
    host = {'staging': 'api-stg.boardbuddy.kr', 'production': 'api.boardbuddy.kr'}[environment]
    opener = build_opener(NoRedirect())
    for path, field, expected in [('/actuator/health', 'status', 'UP'),
                                  ('/actuator/health/readiness', 'status', 'UP'),
                                  ('/actuator/info', 'revision', revision)]:
        with opener.open(f'https://{host}{path}', timeout=10) as response:
            data = json.loads(response.read(65537))
        if data.get(field) != expected:
            raise ValueError('Public verification did not match')


if __name__ == '__main__':
    try:
        result = json.loads(Path(sys.argv[2]).read_text())
        verify(sys.argv[1], result['revision'])
        print('Public health, readiness and revision verified.')
    except Exception:
        raise SystemExit('Public verification failed; operator attention required.') from None
