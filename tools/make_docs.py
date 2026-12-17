"""Generates docs/project-summary.html and docs/token-usage-and-time.html from docs/measurements.json."""
import json, os, html, re
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
m = json.load(open(os.path.join(root, 'docs', 'measurements.json')))
g = m['groups']; e = html.escape
log = open(os.path.join(root, 'docs', 'test-run-final.log'), encoding='utf-8', errors='replace').read()
tests = re.search(r'OK \((\d+) tests\)', log)
tests_txt = tests.group(1) + ' tests, 0 failures' if tests else 'see log'
CSS = lambda c: ("body{font-family:Arial,sans-serif;background:#e8e8e8;margin:0}header{background:%s;color:#fff;padding:18px}header h1{margin:0;font-size:22px}"
  "main{width:1000px;margin:16px auto}section{background:#fff;padding:14px 18px;margin-bottom:14px;border:1px solid #ccc}h2{margin-top:0;font-size:17px}"
  ".cards div{display:inline-block;width:210px;margin:4px;padding:8px;border:1px solid #bbb;vertical-align:top}.cards b{font-size:22px;display:block}"
  "table{border-collapse:collapse;width:100%%}th,td{border:1px solid #ccc;padding:4px 8px;text-align:left;font-size:13px}th{background:#f0f0f0}td.n{text-align:right}.s{font-size:12px;color:#555}") % c
def page(title, color, body):
    return '<!DOCTYPE html>\n<html lang="en"><head><meta charset="utf-8"><title>%s</title><style>%s</style></head><body><header><h1>%s</h1></header><main>%s</main></body></html>\n' % (e(title), CSS(color), e(title), body)
rows = ''.join('<tr><td>%s</td><td>%s</td><td class="n">%d</td><td class="n">%d</td></tr>' % (e(f['group']), e(f['file']), f['physical'], f['code']) for f in sorted(m['files'], key=lambda f: -f['code'])[:14])
total = m['application_plus_tests_code']
summary = '''
<section><h2>At a glance</h2><div class="cards">
<div>Application code lines<b>%d</b>Java %d + JS %d</div><div>Test code lines<b>%d</b>JUnit 4.10</div><div>Total (app+tests)<b>%d</b>target 8,500-11,500: <b>missed</b></div>
<div>JUnit result<b>%s</b>docs/test-run-final.log</div><div>API actions<b>85</b>from server start log</div><div>Seed run<b>120 / 162 / 70</b>customers / policies (121 bound, 41 referred) / claims</div></div>
<p class="s">Measured by tools/loc.py on %s (UTC); Prototype 1.7.1 (vendored) excluded. Non-blank, non-comment-only lines.</p></section>
<section><h2>Technology stack</h2><table><tr><th>Layer</th><th>Technology</th><th>Notes</th></tr>
<tr><td>UI</td><td>Prototype.js 1.7.1, XHTML 1.0 Transitional, CSS 2</td><td>Ajax.Request, Class.create, Template, PeriodicalExecuter. No modern framework.</td></tr>
<tr><td>Server</td><td>Jetty 7.6.9, Servlet 2.5, Java 17 (-source 8)</td><td>Not a historical JVM; blocking connector.</td></tr>
<tr><td>Database</td><td>HSQLDB 2.2.8 embedded file DB</td><td>%d SQL code lines, 40 tables, CHECK/FK constraints.</td></tr>
<tr><td>Tests</td><td>JUnit 4.10</td><td>Unit + integration against a real HSQLDB file DB.</td></tr></table></section>
<section><h2>Source size and largest files</h2><table><tr><th>Group</th><th>File</th><th>Physical</th><th>Code</th></tr>%s</table>
<p class="s">Groups: application_java %d/%d, application_js %d/%d, tests_java %d/%d, sql %d/%d, css %d/%d (physical/code). Full list: docs/measurements.json.</p></section>
<section><h2>Architecture</h2><p>Browser (Prototype) &rarr; POST /api/&lt;action&gt; (X-Session header) &rarr; ApiServlet &rarr; Routes &rarr; services (authorization + rules + transaction) &rarr; Db (JDBC) &rarr; HSQLDB.</p>
<table><tr><th>Area</th><th>Responsibility</th></tr><tr><td>util</td><td>Db/transactions, params validation, money, JSON, audit, config</td></tr><tr><td>sec</td><td>PBKDF2 salted hashes, sessions, lockout, permissions</td></tr>
<tr><td>svc</td><td>Customer, Policy, Rating, Claim, Fraud, Billing, Underwriting, Workflow/documents, Jobs, Reports, Admin</td></tr><tr><td>web</td><td>Servlets, routes, embedded server</td></tr><tr><td>tools</td><td>Init/seed/reset with demo-only guards, job runner</td></tr></table></section>
<section><h2>Implemented surface and limitations</h2><p>Working end to end at service level (tested): login/lockout/session expiry/password change; customers, properties; quote, rating, referral, bind, endorse, cancel, reinstate, renew; FNOL, assignment, reserves, payments with approval, status flow, fraud scoring, subrogation; invoices, payments, refunds with approval, plan change, commissions; moratoria, rate factors, treaties, cessions; documents, letters, tasks, diaries, notifications; reports with CSV; admin, audit; six batch jobs.</p>
<p><b>Limitations:</b> size target missed; Java 17 server; only modern Chromium used (IE6-9 untested); app-level auth only; HTTP on loopback; many screens not browser-tested (see STATUS.md); several reference features omitted.</p></section>
<section><h2>Verification status</h2><table><tr><th>Check</th><th>Result</th></tr>
<tr><td>Compile main+tests</td><td>BUILD OK (scripts/build.sh)</td></tr><tr><td>JUnit</td><td>%s</td></tr>
<tr><td>Seed, restart persistence, HTTP auth checks</td><td>Executed; see STATUS.md</td></tr>
<tr><td>Browser flows (login, quote, bind, FNOL, reserve, payment, approval, report)</td><td>Executed in Chromium preview; 6 screenshots</td></tr>
<tr><td>Other browser screens (billing, refunds, admin, upload, etc.)</td><td><b>Not run</b></td></tr>
<tr><td>IE / Firefox 3 era browsers</td><td><b>Not tested</b></td></tr><tr><td>Java 5/6 runtime</td><td><b>Not tested</b></td></tr></table>
<p class="s"><a href="STATUS.md">STATUS.md</a> &middot; <a href="../README.md">README</a> &middot; <a href="token-usage-and-time.html">usage page</a></p></section>''' % (
  g['application_java']['code'] + g['application_js']['code'], g['application_java']['code'], g['application_js']['code'], g['tests_java']['code'], total, e(tests_txt), e(m['generated']),
  g['sql']['code'], rows, g['application_java']['physical'], g['application_java']['code'], g['application_js']['physical'], g['application_js']['code'],
  g['tests_java']['physical'], g['tests_java']['code'], g['sql']['physical'], g['sql']['code'], g['css']['physical'], g['css']['code'], e(tests_txt))
open(os.path.join(root, 'docs', 'project-summary.html'), 'w', encoding='utf-8').write(page('Project Summary - Property Insurance (Prototype.js UI, M041)', '#1f4e79', summary))
na = '<b>Unavailable</b>'
usage = '''
<section><h2>Summary</h2><div class="cards"><div>Context tokens in use<b>346,550</b>of 1,000,000 window (35%%)</div><div>Input/output/cache tokens<b>unavailable</b></div><div>Cost<b>unavailable</b></div><div>Wall-clock<b>~1h 05m</b>estimate, see Timeline</div></div>
<p class="s">Only one measurement was available: this session's context-window size from the app's get_usage tool, read once during the final phase. It is a snapshot of the live context, not cumulative billed tokens.</p></section>
<section><h2>Tokens by type</h2><p>%s. Per-type input, output, cache-read and cache-write totals are not exposed to the assistant. Context breakdown snapshot: messages 310,220; system tools 14,083; system prompt 9,455; MCP tools 8,984; skills 3,808.</p></section>
<section><h2>By model</h2><p>%s. The session label shows a gateway model; no per-model counts were available.</p></section>
<section><h2>By phase</h2><p>%s. No per-phase token records exist.</p></section>
<section><h2>Timeline</h2><table><tr><th>Local (UTC+5:30, inferred)</th><th>UTC</th><th>Event (source)</th></tr>
<tr><td>11:27</td><td>05:57</td><td>Workspace folder created (directory mtime)</td></tr><tr><td>11:38</td><td>06:08</td><td>Prototype 1.7.1 downloaded (file mtime)</td></tr>
<tr><td>12:08</td><td>06:38</td><td>First JUnit run (test log)</td></tr><tr><td>12:14</td><td>06:44</td><td>Demo DB seeded (job_run rows)</td></tr><tr><td>12:18-12:22</td><td>06:48-06:52</td><td>Browser acceptance, screenshots saved (file mtimes)</td></tr>
<tr><td>~12:25</td><td>06:55</td><td>Final measurement (date -u 06:55)</td></tr></table>
<p class="s">Active time per message-gap rule: <b>unavailable</b> (message timestamps are not exposed). The ~1h05m wall-clock is first to last file/log timestamp (11:27 to ~12:25 is ~58 min; plus earlier research with no file evidence), an estimate, not a recorded value.</p></section>
<section><h2>What this does not show</h2><p>No billed tokens, cost, request durations, per-model or per-phase splits, thinking time, or sub-agent usage. Earlier turns (research, clarifying questions) have no file timestamps.</p></section>
<section><h2>How these numbers were produced</h2><p>Context figures: mcp__ccd_session_mgmt__get_usage (self), one call. Timestamps: file system mtimes via ls and log lines. No transcript contents are included. Nothing was estimated except the labeled wall-clock.</p>
<p class="s"><a href="project-summary.html">project-summary.html</a></p></section>''' % (na, na, na)
open(os.path.join(root, 'docs', 'token-usage-and-time.html'), 'w', encoding='utf-8').write(page('Token Usage and Time - Property Insurance (M041)', '#5b2c6f', usage.replace('%%', '%')))
