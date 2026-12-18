# 03 · Discovery and statistical profiling

## Status
Complete. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
`discover`, `collections`, `profile`, `columns` and `patterns` describe records, at any depth.

    semantic profile examples/customers.csv

reports 3 observations for each field, and for `email` 2 usable and 1 blank.

## Changes
- `collections` lists every group of like things: lists at any depth, objects whose keys are data, and files of a folder that share their fields.
- Distinct counts stay exact past a million values through a temporary file of hashes, which never holds values.
- Profiling looks inside values: a column with a token in some of its values shows none of them.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

`ProfilingTest` (12), `CollectionTest` (9) and `HashesTest` (5.3 million distinct values counted exactly, no file left behind).

Against the prototype's reference results, types, distinct counts and coverage agree for all 25 fields.

On real data in the ignored `temp` folder: 2,294 daily CSV files read as one collection of 230,918 records in 4 to 8 s, and a 48 MB HAR cut off mid-response gave its 790 complete entries with `--recover` in 2 s.

## Limitations
- Meaning is judged on the first 300 distinct values of a field, and the result says so.
- Suspected duplicates are records equal apart from case, spacing and punctuation. Only the first 500,000 records are compared.
- Combinations of fields are not tested as keys.
- Reading an object as a list is a judgement: three or more entries with the same fields. The result reports it.

## Next step
Milestone 04.
