#!/usr/bin/env python3
"""Export controller route signatures; a MySQL HTTP test verifies this against Spring's mappings."""
import json
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[2]
routes = set()
for source in (root / 'src/main/kotlin').rglob('*.kt'):
    content = source.read_text()
    if '@RestController' not in content:
        continue
    header = content.split('class ', 1)[0]
    match = re.search(r'@RequestMapping\s*\(([^)]*)\)', header)
    prefix = re.findall(r'"([^"]*)"', match.group(1))[0] if match else ''
    for mapping in re.finditer(r'@(Get|Post|Put|Patch|Delete)Mapping(?:\s*\(([^)]*)\))?', content):
        for path in re.findall(r'"([^"]*)"', mapping.group(2) or '') or ['']:
            full = prefix + path
            if full.startswith('/api/'):
                routes.add(mapping.group(1).upper() + ' ' + full)
text = json.dumps({'routes': sorted(routes)}, indent=2) + '\n'
target = root / 'docs/contracts/http-routes.json'
if '--check' in sys.argv:
    if not target.exists() or target.read_text() != text:
        sys.exit('HTTP route snapshot differs. Run python3 ops/contracts/export-http-routes.py and update the web contract.')
else:
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text)
print(f'{len(routes)} HTTP routes verified' if '--check' in sys.argv else f'Exported {len(routes)} HTTP routes')
