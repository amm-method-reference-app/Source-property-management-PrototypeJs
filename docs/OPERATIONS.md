# Operations, troubleshooting, backup/restore

## Start/stop order
Only one process may open the embedded database. Stop the server before `run-job.cmd`, `db-*.cmd` or a backup. Start: `scripts\start.cmd`. Stop: Ctrl+C or `scripts\stop.cmd`.

## Batch jobs
Six jobs (RENEWAL, EXPIRATION, FRAUD, PAYMENT, RESERVE, REINSURANCE) run from Admin > Batch Job Monitor (needs JOB_RUN) or headless with `scripts\run-job.cmd <JOB>` (exit 0 = no failed items). Each run is stored in `job_run`; item failures go to the error log. A job already running is refused. Documented schedules (config keys `job.*.schedule`) are informational: schedule `run-job.cmd` with Windows Task Scheduler yourself; registration was **not** tested.

## Logs
`data\logs\pmui.log` (lifecycle, jobs, errors; no passwords or tokens). Audit trail and error log are in the database (Admin menu).

## Backup / restore
Stop the server, then copy the folder `data\pmui-demo\` and `data\documents\` (zip them). Restore: stop server, replace both folders with the backup. Not exercised by an automated test in this delivery.

## Safe reset
`scripts\db-reset.cmd "DELETE DEMO DATA"` - refused without the exact phrase, refused unless the DB path contains `pmui-demo`, is an embedded file DB, and carries the marker row `demo.marker=PMUI-M041-DEMO`. Seeding is refused if customers or policies already exist.

## Troubleshooting
| Symptom | Likely cause / action |
| --- | --- |
| "Unable to establish loopback connection" at start | NIO selector blocked by the sandbox/firewall; this project already uses the blocking SocketConnector. |
| Database lock error on start | Another java process holds `data\pmui-demo`; stop it. |
| "Config file not found" | Copy `config\app.properties.template` to `config\app.properties`. |
| Login says locked | 5 failures lock for 15 min (admin can edit config or set status ACTIVE in User Management). |
| Browser says "Server unavailable" in the status bar | Server stopped; restart it. |
| Upload does nothing in an old browser | Needs File API (not IE6-9). |
| HTTP 500 + "Reference logged" | See Admin > Error Log and `pmui.log`. |

## Network matrix
| Component | Protocol | Port | Binding | Configurable |
| --- | --- | --- | --- | --- |
| Web UI + API | HTTP | 8041 | 127.0.0.1 | `http.host`, `http.port` |
| Database | In-process JDBC (no network) | none | n/a | `db.url` |
No extra dynamic ports. No firewall opening is needed; do not bind to a public address (no TLS, demo auth).
