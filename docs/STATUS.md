# Status: what has and has not been done (read first)

Snapshot: 2026-12-17 (local), measured by `tools/loc.py` and the recorded runs below.

| State | Item |
| --- | --- |
| **Verified by execution** | `scripts/build.sh` compiles main + tests (exit 0). `scripts/test.sh`: **56 JUnit tests, 0 failures** (`docs/test-run-final.log`). `DbTool init` + `seed` on a fresh HSQLDB file DB: 120 customers, 121 bound + 41 referred policies, 88 payments, 70 claims, 12 users (the seed run itself prints these). Seed refuses a second run; reset refuses without the typed phrase. Server started (85 API actions), data persisted across a server restart, HTTP 401/403/405/400 checks, CSV export. Browser run (Chromium preview pane, Prototype 1.7.1): login, dashboard, policy search, quote worksheet (calculate, save), bind, FNOL, reserve, status change, payment request, separation-of-duties denial, logout, re-login as another role, role-filtered menu, approval + issue, claim search, report run. Six screenshots in `docs/screenshots/`. |
| **Statically checked only** | Nothing else claimed. |
| **Not run** | Screens not driven in a browser: customer edit, property add, endorse, cancel/reinstate, renew, billing screens, refunds, commissions, referral decision, rate/moratorium/treaty screens, document upload/download in browser, letters, diary, tasks, notifications, user/role/config/lookup/template admin, audit/error viewers, job monitor. They share the same widgets and are exercised at service level by the JUnit tests (except the browser rendering). Windows Task Scheduler registration. Real IE6-IE9 / Firefox 3 browsers. Internet Explorer-era behavior is **not** tested; only a modern Chromium was used. Server-unavailable behavior in the browser (code path exists in `core.js`). |

## Deviations and honest gaps
* **Size target missed.** Measured application+tests code lines: see `docs/measurements.json` (6,888 vs. requested 8,500-11,500). All included areas work; nothing was padded.
* **Server stack is not historical.** Prototype 1.7.1 (released 2010-11-16 as tag `1.7`; 1.7.1 tagged 2012-06-05) is era-correct for 2005-2012, and the UI uses XHTML 1.0 Transitional, `Ajax.Request`, `Class.create`, `Template`, `PeriodicalExecuter`. The server, however, runs on **Java 17** with Jetty 7.6.9 (2013) and HSQLDB 2.2.8, compiled with `-source 8`. A true 2005-2012 JVM (Java 5/6) was not available and was not tested.
* `FileReader`/base64 upload in the UI needs a browser with the File API (Firefox 3.6+, Chrome, IE10+); IE6-9 cannot use document upload. Not verifiable here.
* Web search was unavailable (proxy error); release facts came from the official GitHub tags page and CHANGELOG, fetched directly. Prototype vendor pages cover 1.7 changelog entries; 1.7.1 notes were not separately verified.
* Auth is app-level only. Anyone with filesystem access to `data/pmui-demo/` can read or alter the database (HSQLDB embedded, SA/no password, in-process only).
* Session tokens travel in a header (and in the query string for downloads, which can reach logs). Plain HTTP on loopback; no TLS.
* The reference .NET app was inspected, not run. Several of its handlers are placeholders (e.g. "Refund creation dialog would open here"); none were copied. Its `App.config` holds a database password; none was used.
* Unused reference scope: litigation tracker, salvage, vendor management, catastrophe manager, 9 of the 15 reference batch jobs, 148 stored procedures (business rules live in Java services here).
* Local-environment note: the user's `~/.m2/settings.xml` contains credentials; they were not read into or used by the project (jars were fetched with plain `curl` from Maven Central).
