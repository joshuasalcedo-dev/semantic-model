# Semantic modeling tool roadmap

**Status** — 6 of 9 milestones complete (01 to 05 and 07). 06 and 08 each have one unverified check, and 09 waits for them. 140 tests pass on Windows and Linux. The result and model contracts, default redaction and exit codes are verified in 01 to 03.

**2026-12-19** — Version 2.0.0: published as open source. The group is `io.joshuasalcedo` and the packages start with `io.joshuasalcedo.semantic`. The reports are from before the rename.

Also new in 2.0.0: `semantic check`, and a skill, four agents and a tool definition for AI tools. Exact copies of a record no longer hide a key and the references to it, a key that just fails is named, and one clear date settles the order of day and month for its field. Found with a made up shop of 804 customers and 5,000 orders with 15 known answers, of which 1.1.0 gave 12.

**2026-12-17** — Split into the library `core`, the port for PDF `pdf` and the tool `cli`, version 1.1.0, on the owner's request. 145 tests pass; 73 recorded command lines answer as before except for the version; all 232 PDFs in the ignored `temp` folder read the same from the JAR and the native program. Linux has not been rebuilt since. Found while testing on real data, still open: `scan` prints signed URLs in full; a list of states with spelling variants (READY, ready; COMPLETE, COMPLETED) gets no enum.

**Next action** — Parse the generated Mermaid diagrams with Mermaid's own parser ([06](reports/06-generation-and-validation.md)), and test Ctrl+C in the shell ([08](reports/08-shell-and-contracts.md)). Then publish `reports/RELEASE.md`.

Build one standalone `semantic` executable. A caller supplies input and selects an operation. The tool returns a result and exits. Only the optional shell stays open.

Existing prototype results are useful baselines. They do not count as verification of the unified executable.

## Progress rules

Use `[ ]` for open work and `[x]` for verified work. Each milestone names its report file relative to this directory. Create the report when work starts and replace the filename with a Markdown link when it exists. Mark the milestone complete only when its required checks pass and the report contains evidence. Explain each completed milestone to the user before continuing. Preserve previous reports and record regressions. See the [report format](#report-format) below.

## 01 · CLI foundation and input readers

- [x] **01 complete** — [reports/01-cli-and-inputs.md](reports/01-cli-and-inputs.md)
  - [x] Inventory reusable code, dependency tradeoffs and baseline behavior in the sibling tools and local libraries. Record the revisions and the intended input and output contracts.
  - [x] Build a Java 25 Maven project with Picocli, a runnable JAR, help, version, manifest and documented exit codes. Run the first end-to-end command on inline text, a path and piped stdin.
  - [x] Handle multiline and key-value text, CSV, TSV, JSON, JSONL, YAML, XML, SQL DDL and existing model files. Verify automatic detection, explicit overrides, ambiguous input and stdin termination.
  - [x] Test Unicode, quoted delimiters, malformed records, bounded reads, disabled external resolution and safe handling of untrusted input. Verify clean stdout and diagnostics on stderr.

## 02 · Value identification and detection

- [x] **02 complete** — [reports/02-value-detection.md](reports/02-value-detection.md)
  - [x] Implement identify, detect, scan, parse and validate value. Verify single values, embedded matches, normalization, source offsets and invalid values.
  - [x] Compare candidate detectors on labeled positives, negatives and ambiguous identifiers. Report precision, recall, false positives and overhead by supported type family.
  - [x] Verify sensitive content stays out of diagnostics and default previews. Document unsupported types, offset conventions and redaction limits.

## 03 · Discovery and statistical profiling

- [x] **03 complete** — [reports/03-discovery-and-profiling.md](reports/03-discovery-and-profiling.md)
  - [x] Implement discover, profile, columns and patterns. Preserve nested paths, record order, lexical identifiers and duplicate evidence.
  - [x] Verify observed, present, missing, null, blank and usable counts independently. Test distinctness, frequencies, numeric and length ranges, type distributions and mixed records.
  - [x] Reproduce the customer CSV example. Test an empty sample, a late missing field, an all-null field and a large collection. Report sampling settings and coverage. Confirm no sampled count is presented as an exact population total.

## 04 · Semantic model inference

- [x] **04 complete** — [reports/04-model-inference.md](reports/04-model-inference.md)
  - [x] Define the versioned model contract with distinct observations, semantic and physical types, inferred constraints, explicit requirements and source evidence.
  - [x] Implement infer, infer entity, infer relationships and infer constraints. Include explanations and uncertainty for nullability, enums, cardinality and candidate keys.
  - [x] Test missing references, unrelated fields with matching names, accidental sample uniqueness and leading-zero identifiers. Confirm declared rules survive serialization and take precedence over inferred suggestions.
  - [x] Verify equivalent CSV and JSON collections yield comparable findings. Demonstrate two unrelated domains with the same executable.

## 05 · Schema.org vocabulary discovery

- [x] **05 complete** — [reports/05-schemaorg.md](reports/05-schemaorg.md)
  - [x] Implement offline search, describe, properties, property, suggest and match. Record the bundled vocabulary revision.
  - [x] Look up Invoice and paymentDueDate independently. Verify inheritance, related types, field selection, unknown queries and deterministic limits.
  - [x] Explain ranked matches from an inferred model. Confirm vocabulary suggestions leave declared constraints unchanged.

## 06 · Generation and validation

- [ ] **06 complete** — [reports/06-generation-and-validation.md](reports/06-generation-and-validation.md)
  - [x] Implement generate model, sql, java, json-schema, openapi and mermaid. Exercise explicit models and raw records through the same command family.
  - [x] Implement validate model, record and schema. Test duplicate names, invalid field types, missing targets, normalization collisions and constraint failures.
  - [ ] Verify output structure using format-aware parsers or compilers on synthetic fixtures. Check SQL keys and nullability, generated Java field types, and diagram relationships. Never execute submitted or generated programs or SQL. *Open: Mermaid output has not been read by a Mermaid parser.*
  - [x] Pipe an inferred model into a second command. Verify valid machine output, deterministic ordering, diagnostics and nonzero failure exits.

## 07 · Variable discovery and comparison

- [x] **07 complete** — [reports/07-variables-and-comparison.md](reports/07-variables-and-comparison.md)
  - [x] Implement variables. Recover stable text, changing spans, names, types and confidence from the invoice messages of the examples. Verify source offsets and selectable placeholder syntax.
  - [x] Test repeated literals, missing slots, relative dates, multilingual text and ambiguous patterns. Reconstruct known examples from the extracted slots.
  - [x] Implement compare and diff for records, models and schema revisions. Test additions, removals, type changes, relationships, nullability changes and possible renames. Explain compatibility findings.

## 08 · Optional JLine shell and interface parity

- [ ] **08 complete** — [reports/08-shell-and-contracts.md](reports/08-shell-and-contracts.md)
  - [ ] Provide explicit shell startup, completion, highlighting, help, multiline input, safe history and clean exit on EOF or interruption. *Open: interruption is not tested.*
  - [x] Verify the shell invokes the same command handlers as one-shot mode. Ensure redirected input and output never start an interactive session.
  - [x] Test JSON, YAML, text and table output, file output, field selection, sampling, limits, quiet mode, pretty printing and no-color behavior. Validate the versioned schemas and publish copyable examples.

## 09 · Distribution and release verification

- [ ] **09 complete** — [reports/09-distribution.md](reports/09-distribution.md)
  - [x] Run a clean Maven verification and the synthetic regression suite. Check the runnable JAR and the self-contained Windows package with Java removed from PATH for the latter.
  - [x] Attempt GraalVM Native Image and verify reflection, serialization, shell startup and Schema.org behavior. Record native compatibility and fallback results separately. Keep failed native verification open and identify the next fix.
  - [x] Build and test Linux where supported. Record unavailable targets explicitly. Verify platform-specific artifacts with checksums and smoke commands.
  - [x] Compare startup, peak memory, package size and processing throughput using documented fixtures and repeat counts. Verify behavior without network access or service credentials.
  - [ ] Complete the README, manifest, examples and release inventory. Publish the local consolidated report at `reports/RELEASE.md` after all required milestones pass.

## 10 · Language port and categories

Asked for by the owner on 2026-12-17. A column with `READY`, `ready`, `NOT READY`, `NOT_READY`, `COMPLETE` and `COMPLETED` is seen as a possible category with low confidence, nothing says that some values mean the same, and generation gives up and writes text.

- [ ] **10 complete** — `reports/10-language-and-categories.md`
  - [ ] Add a port for language next to `TextExtractor`: the words of a value, its base form (`COMPLETED` → `COMPLETE`, `stations` → `station`), negation (`NOT READY` is not `READY`) and known synonyms. The core works without an adapter, by spelling only. Start with an English adapter that needs no network and no AI.
  - [ ] Reuse what `schema-model` has instead of writing it again. `TextCase` finds the same words in `NOT READY`, `not_ready` and `NotReady`. `Taxonomy.Term` has a code, a label, **aliases**, a parent and an active flag, which is the shape a category needs. It has no base forms, no negation and no synonyms: its `Vocabulary` only answers whether a term exists. `Names` here has a small plural rule to replace.
  - [ ] Group the spellings of one value into one category value with aliases, and count each. Join values that differ only in case or separators. Only suggest joining different words such as `COMPLETE` and `COMPLETED`, with the reason, because they may differ on purpose. Never join a value with its negation.
  - [ ] Always generate the enum: Java with the original spellings as aliases, SQL `CHECK`, JSON Schema `enum`, and a taxonomy for schema-model. Name two values that would get the same Java name instead of falling back to text.
  - [ ] Recognise a column that only repeats another one (`cleaned` and `cleaning_status`), a column that is the cleaned-up form of another (`depot_raw` and `depot`), and keys of several columns.

## Report format

Use these headings for every milestone report. Write enough detail for another developer to reproduce the outcome.

| Section | Required content |
| --- | --- |
| Status | Milestone number, date, environment, implementation revision and completion state |
| Outcome | What the user can now do and one runnable example with its expected result |
| Changes | Files, commands, contract changes, dependencies and decisions |
| Verification | Exact commands, synthetic fixture identifiers, expected and actual results, test counts and failed or skipped checks |
| Limitations | Unsupported input, ambiguity, privacy and performance risks, and how to recover from failures |
| Next step | First open checkbox, concrete blocker if any, and the next action |

After each completed milestone, update the status and next action at the top of this file. In the completion message, link the report and explain what worked, how it was verified, what remains uncertain and what comes next.
