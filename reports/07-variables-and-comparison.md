# 07 · Variable discovery and comparison

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
    semantic variables examples/replies.txt

gives `Hello ${customerName}, your invoice ${invoiceNumber} is due ${dueDate}.`

`compare` and `diff` say what changed and what could break.

## Changes
- Templates are rebuilt against every message before they are reported.
- Differences are `confirmed` or `speculative`; renames are always speculative.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`ComparisonTest` (8): the example messages, repeated literals, empty slots, relative dates, Japanese, Turkish and emoji, rebuilt from the output's offsets alone; schema revisions, data drift and single records.

## Limitations
- Variable names come from neighbouring words, in English and a few greetings.
- At most 5,000 messages are compared.
- Lists in two records are compared by position.

## Next step
Milestone 08.
