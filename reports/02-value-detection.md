# 02 · Value identification and detection

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`identify`, `detect`, `scan`, `parse` and `validate value` work on 35 types.

    semantic parse "01/02/2026"

gives both possible dates and no single answer.

## Changes
- `detection/Recognizer` adds currency symbols, national phone numbers, street addresses, business identifiers, secrets, relative dates and timestamps without a zone to the library's types.
- Dropped library readings that are wrong in prose: `all 5` as Albanian lek, `kg` as Kyrgyzstan, 2026-02-31 as a date.
- Scanning runs the library's patterns one by one, skipping those that cannot match, on virtual threads. 200,000 lines took 15.5 s before and 2.8 s after with the JAR.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`DetectionTest` (18) and `ValueObjectAdapterTest`, which compares over 3,000 found values with the library's own scan.

On the 87 labelled values in `fixtures/values.tsv`, from `target/detection-report.txt`:

| | Precision | Recall |
| --- | --- | --- |
| value-object alone | 0.884 | 0.644 |
| recognizer | 1.000 | 1.000 |

The file lists results per type. Timings there vary between runs: 22 to 33 µs per value for the library, 35 to 111 µs for the recognizer.

## Limitations
- **The labelled values were written together with the rules and the rules were corrected against them.** The scores show the rules do what was intended. They do not predict accuracy on other data.
- On real web traffic, long identifiers that pass the Luhn check are reported as card numbers.
- Names of people in free text are not recognised, so they are not masked. Types are found by pattern only.
- A value that runs over a line end is not found.
- `parse` and `--show-values` print sensitive values on purpose.

## Next step
Milestone 03.
