# Test and acceptance

## Automated (recorded: docs/test-run-final.log)
Command: `scripts\test.cmd`. Result at snapshot: **OK (56 tests)**, about 4 s. 8 rating/status tests and 8 util tests (CSV escaping, money parsing, JSON escaping, PBKDF2 stored-salt verification, password policy) plus 40 integration tests on a throwaway HSQLDB file DB created from the real schema and seed: seed counts, financial consistency, login/lockout/session expiry/logout/password change, authorization denial, duplicate and validation rules, quote/bind/referral/cancel/reinstate/endorse/renew, moratorium, payments/refunds/approval limits, late fees, claims flow, ledger rollback on injected failure, bind rollback, concurrent double-issue (exactly one succeeds), fraud blocking, subrogation limits, documents and path stripping, letters, tasks, admin guards, config, all jobs and idempotence, reports, DB constraints, audit.
Not covered: browser rendering, restart persistence inside JUnit (done manually, below).

## Manual acceptance executed (Chromium preview, 2026-12-17)
| Step | Result |
| --- | --- |
| Login as admin; dashboard counts | Pass (screenshots 00, 01) |
| Policy search ACTIVE | Pass (02) |
| Quote: select customer, calculate, factors shown, save, bind | Pass (03, 05); premium for DWELLING line re-computed by hand: 675.02 |
| FNOL, auto-assign, fraud score | Pass (claim CL700071) |
| Reserve, approve status, payment request | Pass |
| Admin approving own payment | Correctly denied |
| Logout, login as cmgr, menus role-filtered, approve + issue check K200023 | Pass (04) |
| Report CLAIMS_LOSS_RUN | 71 rows |
| Server restart; claim still reserve 8000 / paid 7000 | Pass |
| 401 no/bad token, 403 adjuster->admin API, 405 GET, directory listing 403, path traversal 400 | Pass |
| Database/server unavailable message | **Not run** |
| All other screens in a browser | **Not run** (see STATUS.md) |
