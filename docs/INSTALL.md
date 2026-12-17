# Installation

Prerequisites: Windows 10/11 (or any OS with a JDK), JDK 8 or newer on PATH (tested only with Java 17.0.12), a web browser. No database server to install: HSQLDB runs embedded inside the Java process. Internet is needed only if you re-download jars; all jars (`lib/`, `lib-test/`) and `webapp/js/prototype-1.7.1.js` are already in the project.

1. `scripts\check-env.cmd` - confirms Java, jars, config.
2. Copy `config\app.properties.template` to `config\app.properties` (a copy already exists).
3. `scripts\build.cmd` (or `bash scripts/build.sh`) -> `BUILD OK`.
4. `scripts\db-init.cmd` creates schema and reference data in `data\pmui-demo\`.
5. `scripts\db-seed.cmd` loads synthetic data. Without `PMUI_DEMO_PASSWORD` set, a random password for all demo users is written to `data\demo-credentials.txt` (git-ignored, never committed). With it set, nothing is written.
6. `scripts\start.cmd`, open http://127.0.0.1:8041/ and sign in as `admin`.
7. `scripts\stop.cmd` stops only the AppServer java process.

Third-party components: Prototype 1.7.1 (MIT, vendored, source: Google Hosted Libraries, SHA-256 48a4fd51466ac55d081ff932371021b328f118f74ee6ba93c0ec8fd163e34a30); Jetty 7.6.9.v20130131 (Apache 2 / EPL), Servlet API 2.5.0.v201103041518, HSQLDB 2.2.8 (BSD-style), JUnit 4.10 (EPL), all from Maven Central, SHA-256 values recorded in `docs/DEPENDENCIES.txt`.
