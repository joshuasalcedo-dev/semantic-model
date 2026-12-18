# 06 · Generation and validation

## Status
In progress: one check open. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`generate` writes SQL, Java, JSON Schema, OpenAPI, Mermaid and models. `validate` checks models, schemas and records.

    semantic infer examples/customers.csv | semantic generate sql -

## Changes
- Suggestions stay comments until `--accept-suggestions`.
- Defaults and checks that are not contained expressions are left out, so a model cannot inject SQL.
- With an error there is no source, and the exit code is 1.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`GenerationTest` (18) reads the output with tools this project does not use: JSqlParser, javac, the JSON Schema 2020-12 metaschema and validator, and swagger-parser. `ValidationTest` (7) covers names, types, targets, collisions, constraints and a pattern that would backtrack forever.

**Open:** Mermaid output is only checked against a line grammar written here, not with Mermaid's own parser.

## Limitations
- SQL is for PostgreSQL only, and was parsed but never run on a server.
- CHECK expressions are passed on and not evaluated by `validate record`; it says so.
- Schemas made from an object keyed by data describe the list, not the original object.

## Next step
Parse the generated diagrams with the mermaid package.
