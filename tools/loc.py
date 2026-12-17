"""Reproducible size measurement. Usage: python tools/loc.py  (writes docs/measurements.json)
Counts physical lines and non-blank, non-comment-only lines (//, /*, *, -- prefixes) per file.
Application = src/main/java + webapp/js (own code; prototype-1.7.1.js is vendored and excluded).
Tests = src/test/java. Design/markup and SQL/CSS/HTML/scripts are reported separately."""
import json, os, re, sys, datetime
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def count(path, comment):
    phys = code = 0
    with open(path, encoding='utf-8') as f:
        for line in f:
            phys += 1
            s = line.strip()
            if s and not comment.match(s):
                code += 1
    return phys, code
C = re.compile(r'^(//|/\*|\*|\*/)'); S = re.compile(r'^--')
groups = {'application_java': ('src/main/java', '.java', C), 'application_js': ('webapp/js', '.js', C),
          'tests_java': ('src/test/java', '.java', C), 'sql': ('database', '.sql', S), 'css': ('webapp/css', '.css', C)}
out = {'generated': datetime.datetime.utcnow().strftime('%Y-%m-%d %H:%M:%SZ'), 'groups': {}, 'files': []}
for g, (d, ext, cm) in groups.items():
    tp = tc = 0
    for dp, _, fs in os.walk(os.path.join(root, d)):
        for fn in sorted(fs):
            if not fn.endswith(ext) or fn.startswith('prototype-'):
                continue
            p = os.path.join(dp, fn); ph, cd = count(p, cm)
            tp += ph; tc += cd
            out['files'].append({'group': g, 'file': os.path.relpath(p, root).replace('\\', '/'), 'physical': ph, 'code': cd})
    out['groups'][g] = {'physical': tp, 'code': tc}
g = out['groups']
out['application_plus_tests_code'] = g['application_java']['code'] + g['application_js']['code'] + g['tests_java']['code']
out['target'] = '8500-11500'
json.dump(out, open(os.path.join(root, 'docs', 'measurements.json'), 'w'), indent=1)
print(json.dumps(out['groups'])); print('application+tests code lines:', out['application_plus_tests_code'])
