# 04 · Semantic model inference

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`infer` proposes a `semantic-model/1` in which rules and suggestions are kept apart.

    semantic infer examples/customers.csv --rules examples/rules.json

## Changes
- `schemas/semantic-model-1.schema.json` defines the contract.
- References need at least 80% of the values to exist in a unique target. A matching name is support and never enough.
- Fixed: a foreign key was also suggested as an enumeration, and two counters with the same name were linked.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`InferenceTest` (11): the customer example, equal findings from CSV and JSON, facility maintenance as a second domain, orphans, same names without shared values, leading zeros, and stated rules that survive a round trip and win.

## Limitations
- Confidence is a formula for ranking, not a probability.
- A model read back from a file keeps its inferences and not its observation counts.
- Composite keys are not suggested.

## Next step
Milestone 05.
