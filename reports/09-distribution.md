# 09 · Distribution and release verification

## Status
In progress: waits for milestones 06 and 08. 2026-12-17. Windows 11 x64 (Ryzen 5 5600), GraalVM CE 25.0.2, Maven 3.9.16; Linux x64 in Docker with Temurin 25. Working tree on top of commit 1fe8b08, not committed.

## Outcome
Four packages run without an installed Java:

    target/native/semantic.exe infer examples/customers.csv

## Changes
- `packaging/package-windows.ps1`, `build-native.ps1` and `linux.Dockerfile` build them; `verify.py` and `verify-linux.sh` check them.
- Fixed: the native build lacked most character sets, and `mvn clean` could not delete the packaged runtimes.

## Verification
`mvn -B clean verify`: 140 tests, 0 failed, 0 skipped, on Windows and in the Linux build. `packaging/verify.py compare`: 73 command lines give the same stdout, stderr and exit code from the JAR and from all four packages.

All packages were checked with PATH and JAVA_HOME removed. The Linux ones ran in `python:3.13-slim`, with no Java and `--network none`. Native Image succeeded on both platforms, including reflection, serialization, the vocabulary and the shell. No fallback image was made.

Median wall time and highest peak memory, from `python packaging/verify.py measure 200000 PROGRAM`. Short commands ran 15 times, `profile` 5 and `scan` 3, on a generated CSV of 200,000 records (14 MiB). The Windows package starts a child process, so its memory was not measured.

| | JAR, Windows | Package, Windows | Native, Windows | Package, Linux | Native, Linux |
| --- | --- | --- | --- | --- | --- |
| version | 449 ms, 175 MiB | 408 ms, n/a | 35 ms, 31 MiB | 323 ms, 72 MiB | 21 ms, 42 MiB |
| identify | 564 ms, 203 MiB | 544 ms, n/a | 43 ms, 38 MiB | 489 ms, 99 MiB | 29 ms, 52 MiB |
| infer 3 records | 593 ms, 207 MiB | 577 ms, n/a | 46 ms, 42 MiB | 563 ms, 107 MiB | 42 ms, 57 MiB |
| schemaorg describe | 519 ms, 205 MiB | 523 ms, n/a | 52 ms, 45 MiB | 476 ms, 97 MiB | 43 ms, 59 MiB |
| profile 200000 records | 2021 ms, 814 MiB | 4102 ms, n/a | 2850 ms, 161 MiB | 4288 ms, 201 MiB | 3886 ms, 189 MiB |
| scan 200000 lines | 2829 ms, 762 MiB | 4709 ms, n/a | 3971 ms, 115 MiB | 5808 ms, 154 MiB | 4638 ms, 166 MiB |
| Size | 5.4 MB | 78 MB | 50 MB | 54 MB | 49 MB |

SHA-256 of the files measured (builds are not bit-for-bit reproducible):

```text
f72612e68a7ae3b7140c8d12d74ff69bdb9c648107effe64004ab127aab2f81e *target/semantic.jar
f35ced07018f195879a40d81f0ed36b97679f86cff1cd2cc1ce7e119571bb2ce *target/native/semantic.exe
eaf11a4cb6d8f8fdf987e0136b584a0aead4212a5e18486357bccb5a2c11d9ac *target/windows/semantic/semantic.exe
8d5f950731b1597faffe893a868f7c3ef521704933ee5afc42691b3f00183261 *target/linux/semantic
```

## Limitations
- Windows 11 x64 and Linux x64 (glibc) only. macOS, ARM and musl were not built.
- The executables are not signed.
- With the JAR, memory grows with what the JVM is allowed; the native build uses far less.

## Next step
Close the open checks in 06 and 08, then publish RELEASE.md.
