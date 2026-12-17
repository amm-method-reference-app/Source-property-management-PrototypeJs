# Property Insurance Claims - Prototype.js 1.7.1 UI (M041)

Synthetic, non-production training system. Legacy AJAX-era UI (Prototype 1.7.1, XHTML 1.0, hand-written CSS; **no React/Angular/modern framework**) over a Java servlet API and a persistent HSQLDB file database. Screens and workflows were modeled on the supplied VB.NET thick client (customers/properties, quote and bind, claims, underwriting, billing, reinsurance, admin, batch jobs).

**Read `docs/STATUS.md` first** for what was and was not run. Summary: build and 56 tests pass; seed, server, persistence and the main browser flows were executed; many secondary screens were not browser-tested.

## Stack (versions actually used)
| Layer | Technology |
| --- | --- |
| UI | Prototype.js 1.7.1 (vendored, SHA-256 48a4fd51...), XHTML 1.0 Transitional, CSS 2 |
| Server | Jetty 7.6.9 (blocking SocketConnector), Servlet 2.5 API 2.5.0, Java 17 compiled `-source 8` |
| Database | HSQLDB 2.2.8 embedded file DB, MVCC, JDBC |
| Tests | JUnit 4.10 |

## Run (Windows; JDK 8+ on PATH)
```
scripts\build.cmd
scripts\db-init.cmd
scripts\db-seed.cmd        (writes a random password to data\demo-credentials.txt, or set PMUI_DEMO_PASSWORD first)
scripts\start.cmd          (http://127.0.0.1:8041/)
scripts\stop.cmd
scripts\test.cmd
scripts\run-job.cmd RENEWAL (stop the server first; embedded DB is single-process)
scripts\db-reset.cmd "DELETE DEMO DATA"
```
Git Bash equivalents: `scripts/build.sh`, `scripts/test.sh`. Config: copy `config/app.properties.template` to `config/app.properties`. Users: admin, csr1, csr2, uw1, uw2, adj1-3, cmgr, bill1, fin1, audit1.

## Layout
`src/main/java/com/pmui/{util,sec,svc,web,tools}`, `src/test/java/com/pmui`, `webapp/` (index.html, css, js), `database/` (schema, reference data), `scripts/`, `docs/` (STATUS, summary pages, screenshots, measurements). Rule enforcement is in the Java services (trusted boundary) and DB constraints; the browser does no authorization.

## Documents
[STATUS](docs/STATUS.md) | [INSTALL](docs/INSTALL.md) | [OPERATIONS](docs/OPERATIONS.md) | [TEST-ACCEPTANCE](docs/TEST-ACCEPTANCE.md) | [ARCHITECTURE](docs/ARCHITECTURE.md) | [project-summary.html](docs/project-summary.html) | [token-usage-and-time.html](docs/token-usage-and-time.html)
