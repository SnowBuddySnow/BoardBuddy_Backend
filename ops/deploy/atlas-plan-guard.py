#!/usr/bin/env python3
"""Gate Atlas declarative plans so only reviewed destructive statements run.

Atlas keeps `allow_destructive = true` (see docs/database-schema.md), so every
difference between the target database and the desired schema is planned. This
guard reads Atlas' JSON output (`--format '{{ json .Changes }}'`) and splits
each statement into operations:

* additive operations (CREATE TABLE, CREATE INDEX, ALTER TABLE ... ADD ...) and
  in-place replacement of a named CHECK constraint run without approval;
* every other operation (drops, MODIFY/CHANGE/RENAME, collation or option
  changes, unknown statements) must match an operation listed in a reviewed
  file under db/destructive-approvals/. Anything unparseable fails closed.

Subcommands:
  plan       check a dry-run plan before apply
  applied    check what an apply actually executed (detects a plan that
             changed between dry-run and apply)
  converged  require an empty post-apply plan
  approvals  validate the approval files themselves
"""
import argparse
import json
import re
import sys
from pathlib import Path

EXIT_REJECTED = 2
EXIT_INVALID = 3

_IDENT = r'(?:`(?:[^`]|``)+`|[A-Za-z0-9_$]+)'
_QUALIFIED = rf'{_IDENT}(?:\.{_IDENT})?'
_ALTER_TABLE = re.compile(rf'^ALTER\s+TABLE\s+({_QUALIFIED})\s+(.*)$', re.IGNORECASE | re.DOTALL)
_DROP_TABLE = re.compile(r'^DROP\s+TABLE\s+(?:IF\s+EXISTS\s+)?(.*)$', re.IGNORECASE | re.DOTALL)
_CREATE_TABLE = re.compile(r'^CREATE\s+TABLE\s', re.IGNORECASE)
_CREATE_INDEX = re.compile(r'^CREATE\s+(?:UNIQUE\s+|FULLTEXT\s+|SPATIAL\s+)?INDEX\s', re.IGNORECASE)
_ADD_CHECK = re.compile(rf'^ADD\s+CONSTRAINT\s+({_IDENT})\s+CHECK\s*\(', re.IGNORECASE)
_DROP_CHECK = re.compile(rf'^DROP\s+(?:CHECK|CONSTRAINT)\s+({_IDENT})$', re.IGNORECASE)


class GuardError(Exception):
    """Input that the guard cannot interpret safely."""


def _split_top_level(text, separator):
    """Split on `separator` outside quotes, backticks and parentheses."""
    parts, current, depth, quote, index = [], [], 0, None, 0
    while index < len(text):
        char = text[index]
        if quote:
            current.append(char)
            if char == '\\' and quote != '`' and index + 1 < len(text):
                current.append(text[index + 1])
                index += 2
                continue
            if char == quote:
                if index + 1 < len(text) and text[index + 1] == quote:
                    current.append(quote)
                    index += 2
                    continue
                quote = None
        elif char in '\'"`':
            quote = char
            current.append(char)
        elif char == '(':
            depth += 1
            current.append(char)
        elif char == ')':
            depth -= 1
            if depth < 0:
                raise GuardError(f'Unbalanced parentheses in: {text[:200]}')
            current.append(char)
        elif char == separator and depth == 0:
            parts.append(''.join(current))
            current = []
        else:
            current.append(char)
        index += 1
    if quote or depth:
        raise GuardError(f'Unterminated quote or parenthesis in: {text[:200]}')
    parts.append(''.join(current))
    return parts


def _strip_comments(text):
    """Drop `-- ...` line comments that are outside quotes."""
    lines = []
    for line in text.splitlines():
        quote, cut = None, None
        for index, char in enumerate(line):
            if quote:
                if char == quote:
                    quote = None
            elif char in '\'"`':
                quote = char
            elif line.startswith('--', index) and (index + 2 == len(line) or line[index + 2] in ' \t'):
                cut = index
                break
        lines.append(line if cut is None else line[:cut])
    return '\n'.join(lines)


def normalize(text):
    """Collapse whitespace outside quotes and drop a trailing semicolon."""
    out, quote, pending_space, index = [], None, False, 0
    text = text.strip()
    while index < len(text):
        char = text[index]
        if quote:
            out.append(char)
            if char == '\\' and quote != '`' and index + 1 < len(text):
                out.append(text[index + 1])
                index += 2
                continue
            if char == quote:
                quote = None
        elif char.isspace():
            pending_space = True
        else:
            if pending_space and out:
                out.append(' ')
            pending_space = False
            if char in '\'"`':
                quote = char
            out.append(char)
        index += 1
    result = ''.join(out)
    while result.endswith(';'):
        result = result[:-1].rstrip()
    return result


def _unquote(identifier):
    return '.'.join(part[1:-1].replace('``', '`') if part.startswith('`') else part
                    for part in re.findall(_IDENT, identifier))


def operations(statement):
    """Return [(is_safe, key, display)] for one SQL statement."""
    sql = normalize(statement)
    if not sql:
        return []
    if _CREATE_TABLE.match(sql) or _CREATE_INDEX.match(sql):
        return [(True, ('', sql), sql)]
    match = _ALTER_TABLE.match(sql)
    if match:
        table = _unquote(match.group(1))
        clauses = [normalize(clause) for clause in _split_top_level(match.group(2), ',')]
        if not all(clauses):
            raise GuardError(f'Empty ALTER TABLE clause in: {sql[:200]}')
        added_checks = {_unquote(m.group(1)) for m in map(_ADD_CHECK.match, clauses) if m}
        result = []
        for clause in clauses:
            drop_check = _DROP_CHECK.match(clause)
            safe = (clause.upper().startswith('ADD ') and not clause.upper().startswith('ADD PARTITION')) or \
                bool(drop_check and _unquote(drop_check.group(1)) in added_checks)
            result.append((safe, (table, clause), f'ALTER TABLE `{table}` {clause}'))
        return result
    match = _DROP_TABLE.match(sql)
    if match:
        tables = [normalize(name) for name in _split_top_level(match.group(1), ',')]
        if not tables or not all(re.fullmatch(_QUALIFIED, name) for name in tables):
            raise GuardError(f'Unrecognized DROP TABLE statement: {sql[:200]}')
        return [(False, (_unquote(name), 'DROP TABLE'), f'DROP TABLE `{_unquote(name)}`') for name in tables]
    # Unknown statement types are never safe; approve them verbatim.
    return [(False, ('', sql), sql)]


def load_changes(path):
    raw = Path(path).read_text()
    candidates = [raw.strip()] + [line.strip() for line in reversed(raw.splitlines())]
    for candidate in candidates:
        if not candidate.startswith('{'):
            continue
        try:
            data = json.loads(candidate)
        except json.JSONDecodeError:
            continue
        if isinstance(data, dict):
            break
    else:
        raise GuardError(f'No Atlas JSON object found in {path}')
    unknown = set(data) - {'Applied', 'Pending', 'Error'}
    if unknown:
        raise GuardError(f'Unexpected Atlas JSON keys in {path}: {sorted(unknown)}')
    for key in ['Applied', 'Pending']:
        value = data.get(key) or []
        if not isinstance(value, list) or not all(isinstance(item, str) for item in value):
            raise GuardError(f'Atlas JSON field {key} in {path} is not a list of SQL strings')
    return data


def load_approvals(directory):
    approved, files = {}, sorted(Path(directory).glob('*.sql')) if Path(directory).is_dir() else []
    for path in files:
        text = path.read_text()
        if not re.search(r'^--\s*reason:\s*\S', text, re.IGNORECASE | re.MULTILINE):
            raise GuardError(f'{path} needs a "-- reason: ..." line explaining the destructive change')
        risky = []
        for statement in _split_top_level(_strip_comments(text), ';'):
            for safe, key, display in operations(statement):
                if not safe:
                    risky.append((key, display))
        if not risky:
            raise GuardError(f'{path} approves no destructive operation; delete it or fix the SQL')
        for key, _ in risky:
            approved.setdefault(key, path.name)
    return approved


def _classify(statements, approved):
    report, missing = [], []
    for statement in statements:
        for safe, key, display in operations(statement):
            if safe:
                report.append(('additive', display, None))
            elif key in approved:
                report.append(('approved', display, approved[key]))
            else:
                report.append(('UNAPPROVED', display, None))
                missing.append(display)
    return report, missing


def _print_report(title, report):
    print(f'==> {title}: {len(report)} operation(s)')
    for kind, display, source in report:
        first_line = display.splitlines()[0] if display else display
        suffix = f'  [{source}]' if source else ''
        print(f'    {kind:<10} {first_line[:220]}{suffix}')


def _reject(missing, directory):
    print('ERROR: Atlas planned destructive schema operations that have no reviewed approval.', file=sys.stderr)
    print(f'Add the exact statements below to a file in {directory}/ (with a "-- reason:" line),', file=sys.stderr)
    print('get it reviewed in the pull request, and deploy again:', file=sys.stderr)
    for display in missing:
        print(f'  {display};', file=sys.stderr)
    return EXIT_REJECTED


def command_plan(args):
    changes = load_changes(args.changes)
    if changes.get('Error'):
        print(f'ERROR: Atlas reported a planning error: {json.dumps(changes["Error"])}', file=sys.stderr)
        return EXIT_REJECTED
    pending = changes.get('Pending') or []
    if args.sql_out:
        Path(args.sql_out).write_text(''.join(normalize(s) + ';\n' for s in pending) or '-- Schema is synced\n')
    if not pending:
        print('==> Atlas plan is empty; the schema is already converged.')
        return 0
    report, missing = _classify(pending, load_approvals(args.approvals))
    _print_report('Atlas plan', report)
    return _reject(missing, args.approvals) if missing else 0


def command_applied(args):
    changes = load_changes(args.changes)
    applied = changes.get('Applied') or []
    report, missing = _classify(applied, load_approvals(args.approvals))
    _print_report('Atlas applied', report)
    if changes.get('Error'):
        print(f'ERROR: Atlas apply failed: {json.dumps(changes["Error"])}', file=sys.stderr)
        return EXIT_REJECTED
    if missing:
        print('ERROR: Atlas executed destructive operations that were not approved. The plan changed '
              'between dry-run and apply; investigate the database before retrying.', file=sys.stderr)
        for display in missing:
            print(f'  {display};', file=sys.stderr)
        return EXIT_REJECTED
    return 0


def command_converged(args):
    changes = load_changes(args.changes)
    if changes.get('Error') or changes.get('Pending') or changes.get('Applied'):
        print('ERROR: Atlas still reports pending schema changes after apply:', file=sys.stderr)
        for statement in changes.get('Pending') or changes.get('Applied') or []:
            print(f'  {normalize(statement)};', file=sys.stderr)
        if changes.get('Error'):
            print(f'  error: {json.dumps(changes["Error"])}', file=sys.stderr)
        return EXIT_REJECTED
    print('==> Atlas reports the schema is converged.')
    return 0


def command_approvals(args):
    approved = load_approvals(args.approvals)
    print(f'==> {len(approved)} approved destructive operation(s) in {args.approvals}')
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest='command', required=True)
    for name in ['plan', 'applied', 'converged']:
        command = sub.add_parser(name)
        command.add_argument('--changes', required=True, help="Atlas output of --format '{{ json .Changes }}'")
        if name != 'converged':
            command.add_argument('--approvals', required=True)
        if name == 'plan':
            command.add_argument('--sql-out', help='archive the planned SQL here')
    sub.add_parser('approvals').add_argument('--approvals', required=True)
    args = parser.parse_args(argv)
    handler = {'plan': command_plan, 'applied': command_applied,
               'converged': command_converged, 'approvals': command_approvals}[args.command]
    try:
        return handler(args)
    except (GuardError, OSError) as error:
        print(f'ERROR: {error}', file=sys.stderr)
        return EXIT_INVALID


if __name__ == '__main__':
    sys.exit(main())
