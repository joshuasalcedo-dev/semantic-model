# 05 · Schema.org vocabulary discovery

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`schemaorg` answers from the bundled Schema.org 30.1.

    semantic schemaorg property paymentDueDate

expects Date or DateTime, and is used on Invoice and Order.

## Changes
- The vocabulary comes from the published 30.1 release (SHA-256 in the resource), not from schema-model's generated classes, which merge several expected types into one.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`SchemaOrgTest` (7): Invoice and paymentDueDate independently, inheritance through two parents, selection, unknown and mistyped names, limits, stable order, and matching that leaves rules alone.

## Limitations
- Matching is by name, a short list of everyday synonyms, and value type. A field with an unusual name finds nothing.

## Next step
Milestone 06.
