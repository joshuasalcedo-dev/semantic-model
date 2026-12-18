# 01 · CLI foundation and input readers

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
One command reads inline text, files, folders and pipes.

    java -jar target/semantic.jar columns examples/customers.csv --format table

lists four fields: `name`, `email`, `age` and `department`.

## Changes
- Reused: value-object 0.1.0 (resolved from Maven Central with an empty cache in the Docker build), naming rules from schema-model, field-name lists from an earlier discovery tool.
- Not reused: schema-model's generator. It brings CEL, swagger-parser and JSqlParser and has its own model.
- Fixed: Windows gave Java its arguments in the ANSI code page. The command line is now read again as Unicode, which costs about 60 ms on the JVM.
- Fixed: `--input entity` did not work as the documented escape.
- Added after the user's request: folders as input, `--collection`, `--recover`.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`InputTest` (29) covers every format, detection, overrides, ambiguity, quoting, Unicode, byte order marks, malformed records, limits, DOCTYPE, YAML aliases and tags, and clean stdout.

`₱1,500.00` gives `1500.00 PHP` inline, from a UTF-8 file and piped, with the Windows JAR, package and native build, from Bash and PowerShell.

## Limitations
- The schema-designer and schemaorg-lookup prototypes could not serve as a baseline: their main files were empty, and they have since been removed.
- YAML, XML and single JSON documents are held in memory.
- With the `C` locale on Linux, the bundled-runtime package loses non-ASCII arguments. The native build does not. Use a UTF-8 locale.
- PDFs and images are refused.

## Next step
Milestone 02.
