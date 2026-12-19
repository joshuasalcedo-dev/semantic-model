# semantic

> **Status:** 2.0.0 is not released yet, so there are no files to download and it is not on Maven Central. Until then, [build it](#build).

One command that finds the structure in existing information: what a value is, what a file holds, what model would describe it, and what changed between two versions. It reads input, writes one result and exits. It works offline, and never runs SQL, scripts or generated code.

## Add it from GitHub

**The command.** Download a file from the [latest release](https://github.com/joshuasalcedo-dev/semantic-model/releases/latest), unpack it and put the folder on your `PATH`.

| File | For |
| --- | --- |
| `semantic-windows-x64.zip` | Windows, one program |
| `semantic-linux-x64.tar.gz` | Linux, one program |
| `semantic-windows-x64-with-java.zip`, `semantic-linux-x64-with-java.tar.gz` | The same with its own Java runtime; keep the folder together |
| `semantic.jar` | Any system with Java 25 |

On Linux:

```bash
curl -L https://github.com/joshuasalcedo-dev/semantic-model/releases/latest/download/semantic-linux-x64.tar.gz | tar xz
./semantic --version
```

**The source, inside your own repository.** As a submodule, your repository remembers the exact commit:

```bash
git submodule add https://github.com/joshuasalcedo-dev/semantic-model.git tools/semantic-model
git commit -m "Add semantic-model"
```

Others then clone yours with `git clone --recurse-submodules`, or run `git submodule update --init` in a clone they have. To move to the newest version:

```bash
git submodule update --remote tools/semantic-model
git commit -m "Update semantic-model" tools/semantic-model
```

**The library, from source.** Needs Java 25 and Maven. This puts the modules in your local Maven repository, where the [dependency](#as-a-library) finds them:

```bash
git clone https://github.com/joshuasalcedo-dev/semantic-model.git
cd semantic-model
mvn install
```

## Run it

| Distribution | Where it is after building | Needs |
| --- | --- | --- |
| Native | `target/native/semantic.exe`, `target/linux/semantic` | nothing |
| With its own Java runtime | `target/windows/semantic/`, `target/linux/semantic-jvm/` (keep the folder together) | nothing |
| JAR | `java -jar target/semantic.jar` | Java 25 |

Windows 11 x64 and Linux x64 are built and tested. Others are not.

## Examples

Run these from this folder.

```text
semantic identify "149.99 USD"
semantic detect "Contact me at jane@example.com"
semantic scan examples/notes.txt --format table
semantic parse "2.5 kg"
semantic validate value "jane@example.com" --type email

semantic discover examples/customers.csv --format table
semantic collections examples/dataset.json --format table
semantic collections examples --format table
semantic check examples/customers.csv --format table
semantic check examples
semantic profile examples/transactions.jsonl --sample 10
semantic profile examples/dataset.json --collection orders
semantic columns examples/dataset.json --format table
semantic patterns examples/customers.csv --format table
semantic variables examples/replies.txt

semantic infer examples/customers.csv
semantic infer constraints examples/customers.csv --format table
semantic infer relationships examples/dataset.json
semantic infer examples/customers.csv --rules examples/rules.json

semantic schemaorg search invoice
semantic schemaorg describe Invoice
semantic schemaorg properties Person --select name,email,birthDate
semantic schemaorg property paymentDueDate
semantic schemaorg suggest examples/customers.csv --format table
semantic schemaorg match examples/dataset.json

semantic generate sql examples/customers.csv
semantic generate sql examples/maintenance.yaml --surrogate-keys --accept-suggestions low
semantic generate java examples/dataset.json --package com.example
semantic generate json-schema examples/customers.csv --pretty
semantic generate openapi examples/schema-v1.sql --format yaml
semantic generate mermaid examples/schema-v1.sql
semantic generate model examples/dataset.json

semantic validate schema examples/schema-v1.sql
semantic validate record examples/customers.csv --model examples/rules.json
semantic diff examples/schema-v1.sql examples/schema-v2.sql --format table
```

Commands combine through pipes: `semantic infer customers.csv | semantic generate sql -`.
`semantic COMMAND --help` lists every option.

## The process contract

**Result.** JSON on stdout by default: `{"contract": "semantic-result/1", "operation", "input", "result", "diagnostics"}`. [schemas/semantic-result-1.schema.json](schemas/semantic-result-1.schema.json) describes it for every operation, and [schemas/semantic-model-1.schema.json](schemas/semantic-model-1.schema.json) describes models. `generate` writes the bare source; `--envelope` wraps it in a result, with its assumptions. Nothing but the result is ever on stdout. A change that breaks a reader gets a new contract number.

**Diagnostics.** Warnings and errors are also written to stderr as `warning [code] message`. They never quote input values. `--quiet` turns stderr off for diagnostics.

**Exit codes**

| Code | Meaning |
| --- | --- |
| 0 | Done |
| 1 | Done, and the answer is no: invalid, not parseable, not found, source not generated, or a difference `--fail-on` asked about |
| 2 | Wrong usage. Nothing on stdout |
| 3 | The input is missing, unreadable, malformed, unsafe or over a limit. Nothing on stdout |
| 4 | The result could not be written. `--output` never replaces a file without `--force` |
| 70 | A defect in this tool |

**Output options.** `--format json|yaml|table|text`, `--pretty`, `--output FILE`, `--quiet`, `--no-color`. Commands with a main list also take `--limit` (100 by default, 10 for `schemaorg search`) and `--fields`; the result reports `total` and `returned`.

## Input

INPUT is a file, a folder, inline data, or `-` for stdin. Leave it out to read a pipe. The tool never prompts.

- Commands about a value (`identify`, `detect`, `parse`, `validate value`) take INPUT as text. The others take it as a file if there is one, fail if it looks like a file name and there is none, and otherwise read it as inline data. `--source text|file|stdin` decides.
- A value that is the word of a subcommand goes in `--input`, or after `--`: `semantic infer -- entity`.
- `compare` accepts `-` for one of its two inputs. `validate record` reads records from stdin; its `--model` is a file.

| Format | Notes |
| --- | --- |
| `csv` `tsv` `delimited` | Quoted cells, embedded line breaks, `--delimiter`, `--[no-]header` |
| `fixed-width` | Columns that are places in the line. They are found when the first line names them; `--columns "id=1-15,name=16-76"` gives or corrects them |
| `json` `jsonl` `yaml` | An object that holds only lists of records is read as several collections. YAML tags never build objects |
| `xml` | Attributes and children are fields, repeated children are lists. In a large document each repeated element is read as a record. A DOCTYPE is refused |
| `key-value` | `Label: value` or `label=value`; a blank line starts the next record |
| `text` | One record per line |
| `sql` `json-schema` `openapi` `model` | Read as a structure. SQL means CREATE TABLE, CREATE TYPE AS ENUM, CREATE UNIQUE INDEX and ALTER TABLE ADD |

The format comes from the file name, then the content. The result says which (`formatBasis`) and what else it could have been; `--input-format` overrides it. Text is UTF-8 or UTF-16 with a byte order mark; `--encoding` names anything else.

The whole input is read, whatever its size. Only what has to be held in memory stops at 64 MiB: a JSON document that is one object, YAML, and PDF. The result then says `truncated`, or the file is refused. Deeper than 64 levels or more than 2,000 fields is refused. `--max-bytes`, `--max-records`, `--max-depth` and `--max-fields` change that. A malformed record is left out, counted and reported with its line.

## Collections

A list is a group of like things, so each one is treated as a collection, wherever it is. `semantic collections` shows them all, with how alike their items are: `same`, `alike` or `mixed`, and then the field that tells the kinds apart. `like` points out lists in different places that hold the same kind of thing.

- **A wrapper document** such as `{"meta": {...}, "data": [...]}` is opened: each list in it is profiled as records, and what is left is `(document)`.
- **An object whose keys are data**, such as `{"u-1001": {...}, "u-1002": {...}}`, is read as a list, with each key in `key`. That takes three or more entries with the same fields, and the result says so. Generated schemas then describe the list and not the original object.
- **`--collection data.items`** makes any list the records, for every command that reads records.
- **A folder** is one input. Files whose records share at least 80% of their fields are one collection, named after the files, or after the folder when their names are only dates and numbers. Hidden files are left out; PDFs, images and plain text are skipped and counted.
- **`--recover`** reads JSON that was cut short up to its last complete item. Without it such a file is refused.

## Checking data

`semantic check` says what needs attention before data is used, the worst first. Check files that belong together as one folder, so that references between them are found.

| Severity | Code | What it means |
| --- | --- | --- |
| error | `secret` | A key, token or password, with the line it is on |
| warning | `no-fields` | The input was read as plain text, so nothing is known of its columns |
| warning | `partial` `rejected` `skipped-files` | Something was not read: the rest of the input, some records, or files |
| warning | `crossing-value` | A value runs over the edge of its fixed-width column, so the columns may be wrong |
| warning | `exact-copies` | Records that are there more than once |
| warning | `repeated-key` | Different records share what looks like their key |
| warning | `no-match` | Values that are missing from the collection they refer to |
| warning | `mixed-types` | Words among numbers, and the like |
| warning | `empty` | A field without any value |
| warning or info | `date-order` | Whether the day or the month comes first, or that the dates do not say or disagree |
| info | `incomplete` `leading-zeros` `sensitive` `suspected-copies` | Gaps, digits to keep as text, private data, and records that differ only in spelling |

`--fail-on error|warning|any` exits with 1, for a script or a build. No findings means that none of these checks found anything, not that the data is right.

## What the numbers mean

- **observations** is how often a field's parent was there: records for a top-level field, array elements for a nested one. present + missing = observations, and present = null + blank + usable for a plain field.
- **uniqueness** is distinct / usable. Distinct counts are exact. Past a million values in one field, 64-bit hashes, never the values, go to a temporary file that is deleted when the count is done; if it cannot be written the count is a lower bound with `distinctExact: false`.
- **Sampling.** `--sample N` takes the first N records; `--sample-method reservoir` reads everything and takes an even, repeatable sample. `population` is null when reading stopped early, so a sample is never passed off as a total.
- **Confidence** is `support × n / (n + 4)`: high from 0.85, medium from 0.6. It ranks suggestions. It is not a probability.
- **Offsets** are Unicode code points, not bytes or UTF-16 units.

## Declared and inferred

`constraints` were stated by somebody: in DDL, in a schema, in a model, or in a `--rules` file. `inferences` are suggestions from a sample. A suggestion never becomes a rule by itself: generated source carries it as a comment until `--accept-suggestions low|medium|high`. A stated rule always wins, and when the sample breaks it you get a warning.

A blank value is treated as not given. In the proposed SQL it would be NULL; keep it as `''` if an empty string means something in your data.

Generated SQL is a PostgreSQL schema proposal, not a migration. Checks and defaults that are not plain expressions are left out with a warning.

## Privacy

Emails, phones, addresses, cards, IBANs, tax ids, IP addresses, coordinates and secrets are masked in previews, and fields that hold them, or are named like them, show no values. `--show-values` turns that off; `parse` always prints the value, as that is its job. Detection is by pattern, so a person's name inside ordinary text is not recognised. `generate` writes enumeration values into source, and `variables` shows the text every message shares.

## Shell

`semantic shell` starts an interactive session with the same commands, completion (Tab), highlighting and multi-line input. History stays in memory, and lines with sensitive values are not kept. It refuses to start without a terminal.

## PDF and other files that are not text

A PDF is read as the plain text it holds, page after page. The result says how many pages had none: those are scans and
need text recognition first. Nothing in the file is run. In a folder, PDFs are left out unless `--input-format text` is given.

Other kinds can be added without touching the rest: implement the port `io.joshuasalcedo.semantic.ports.TextExtractor` and name
the class in `META-INF/services`, as `semantic-pdf` does.

## For AI tools

The skill [semantic](skills/semantic/SKILL.md) tells an AI tool when to use the command, which one to choose and how to read the answer. Four agents use it for a whole task:

| Agent | Task |
| --- | --- |
| [data-checker](agents/data-checker.md) | Is this data fit to import, share or build on? |
| [schema-drafter](agents/schema-drafter.md) | A table, class, schema or diagram from sample data |
| [change-reviewer](agents/change-reviewer.md) | What changed between two versions, and what in the project it breaks |
| [privacy-reviewer](agents/privacy-reviewer.md) | Where secrets and private data are, without showing them |

The command itself has to be [on the `PATH`](#add-it-from-github).

**Claude Code.** This repository is a plugin with the skill and the agents:

```text
/plugin marketplace add joshuasalcedo-dev/semantic-model
/plugin install semantic@semantic-model
```

To let it run the command without asking each time, add `Bash(semantic *)` to `permissions.allow` in your settings. That includes `--output`, which writes a file.

**Other tools that read skills.** Copy the folder `skills/semantic` to where the tool keeps its skills. For one that only reads `AGENTS.md`, add this to yours:

```text
To find out what is in a data file, run `semantic check FILE` and `semantic columns FILE` instead of reading the file or
writing a script. `semantic --help` lists the other commands. Never pass --show-values unless I ask for it.
```

**Your own program.** [tools/semantic.json](tools/semantic.json) defines the command as one tool, in the form of the Claude API; other APIs call `input_schema` `parameters`. Start the program directly with the `args` of a call, not through a shell, and return stdout, stderr and the exit code.

## As a library

| Module | Artifact | Holds |
|---|---|---|
| `core/` | `io.joshuasalcedo:semantic-core` | everything the commands do, the port, no command line and no PDF |
| `pdf/` | `io.joshuasalcedo:semantic-pdf` | the port for PDF; found by itself on the class path |
| `cli/` | `io.joshuasalcedo:semantic-cli` | the commands and the shell |

Needs Java 25. Until the release, run `mvn install` in this repository first.

```xml
<dependency>
    <groupId>io.joshuasalcedo</groupId>
    <artifactId>semantic-core</artifactId>
    <version>2.0.0</version>
</dependency>
```

```java
try (Input input = Input.stream(name, content, null, maxBytes, Extractors.installed())) {
    var found = Discovery.run(input, FormatDetector.detect(input, null, null), new Readers.Options(limits, null), Discovery.Sample.ALL, diagnostics);
    found.collections().forEach((name, c) -> c.fields(false).forEach(f -> use(ModelJson.profile(f))));
}
```

`fields(false)` masks sensitive values; `fields(true)` does not. An application with an extractor of its own passes
`Extractors.of(mine)`.

## Build

Java 25 and Maven. All dependencies come from Maven Central.

```text
mvn clean verify
pwsh packaging/package-windows.ps1
pwsh packaging/build-native.ps1
docker build -f packaging/linux.Dockerfile --output type=local,dest=target/linux .
python packaging/verify.py record target/expected.json java -jar target/semantic.jar
python packaging/verify.py compare target/expected.json target/native/semantic.exe
```

The native build needs GraalVM 25 and, on Windows, the MSVC build tools.

To release, raise the version in the four `pom.xml` files, `tool.yaml` and `.claude-plugin/plugin.json`, run `mvn -Pcentral clean deploy`, which needs the
signing key and the Maven Central token, and push the tag `v` + version. The [workflow](.github/workflows/release.yml)
then builds the packages and attaches them to the release.

[ROADMAP.md](ROADMAP.md) tracks progress. The [reports](reports) have the evidence, measurements and known limitations.

## License

[MIT](LICENSE), except the vocabulary: see [NOTICE](NOTICE). The bundled vocabulary is Schema.org 30.1, licensed CC BY-SA 3.0. `packaging/vocabulary/build_vocabulary.py` makes it from a pinned release.
