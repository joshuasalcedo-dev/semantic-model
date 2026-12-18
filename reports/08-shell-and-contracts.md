# 08 · Optional JLine shell and interface parity

## Status
In progress: one check open. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`semantic shell` runs the same commands with completion, highlighting and history in memory. Every result follows `semantic-result/1`.

## Changes
- `schemas/semantic-result-1.schema.json` describes the result of every operation.
- Lines with sensitive values are not kept in history.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`ContractTest` (9) checks every operation against the schemas, JSON against YAML, and every help page. `DocumentationTest` runs every README example and compares `tool.yaml` with the tool. `ShellTest` (8) runs on a terminal in memory. `packaging/shell_windows.py` and `shell_linux.py` drove all four packages through a real console: completion, a failing command, and leaving with `exit` or Ctrl+D.

**Open:** leaving on Ctrl+C is implemented and not tested.

## Limitations
- Command output in the shell is not paged.

## Next step
Add a Ctrl+C test.
