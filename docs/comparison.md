# Blood plugins for IntelliJ IDEA

Reviewed 27 December 2026. [Read the comparison without tables](comparison-no-tables.md).

Blood Pro is a development preview. The other three versions are approved JetBrains Marketplace releases. The comparison uses Blood Pro’s implementation and local tests alongside the other authors’ listings and documentation. We did not run the other plugins. A dash means the sources do not establish support. Where an author explicitly rules out a feature, the entry says so.

## Choosing a plugin

| Plugin | Version | Minimum platform | Where it fits |
| --- | --- | --- | --- |
| **Blood Pro** | 2026.1.1 preview | 2025.2 | You want to edit, reformat, change signatures and debug in one IDE. |
| [Blood](https://plugins.jetbrains.com/plugin/37683-blood) | 0.1.0 | 2025.3 | You want syntax highlighting and the official language server in an IDE with LSP support. |
| [Blood Language](https://plugins.jetbrains.com/plugin/37676-blood-language) | 1.146 | 2026.2 | You want installed library navigation, usage counts and compiler feedback on save. |
| [bloodlines](https://plugins.jetbrains.com/plugin/37719-bloodlines) | 1.1.1 | 2026.3 | You want native type inference and extraction without running a language server. |

## Editing and navigation

| Feature | Blood Pro | Blood | Blood Language | bloodlines |
| --- | --- | --- | --- | --- |
| Analysis | Native parser plus Red Hat LSP4IJ | Optional JetBrains LSP | Native analysis plus `blood check` | Native analysis |
| Syntax and highlighting | Full expression tree, semantic colors, contextual and raw names | Tokens, customizable colors | Structural syntax and code coloring | Full expression tree, semantic colors, contextual and raw names |
| String interpolation | Nested expressions, completion, navigation and rename | Nested highlighting | Highlighting and references | Nested expressions, navigation and rename |
| Completion and types | Generics, member chains, fields and variants | — | Names, namespaces and members using simple types | Generics, member chains, fields and variants |
| During indexing | Local completion and documentation | — | — | Fallback project index |
| Quick documentation | Markdown and specialized types at the cursor | Server hover | Signatures, contracts and comments | Markdown and inferred types |
| Navigation | Usages, symbols, classes, usage counts, call and type hierarchies | Server navigation | Usages, symbols, classes and usage counts | Usages, symbols and classes |
| Standard library | Installed signatures, definitions and package paths | Server-dependent | Installed library completion, navigation and docs | Built-in types and operations |
| Diagnostics | Syntax checks, inspections, live server errors and optional lint on save | Server errors | Syntax checks and compiler errors on open or save | Syntax and duplicates while editing, compiler errors on run |
| Formatting | Native Reformat Code or an external formatter | Indentation | Indentation only | Indentation only |

## Refactoring

| Feature | Blood Pro | Blood | Blood Language | bloodlines |
| --- | --- | --- | --- | --- |
| Rename | Detects conflicts and capture, handles shorthand fields and related implementations | — | Checks conflicts and coordinates implementations | Checks conflicts, shorthand fields and implementations |
| Safe Delete | Checks usages of fields, parameters, companion functions and private declarations | — | Previews usages | Checks usages, callers and implementations |
| Introduce Variable | Selected or equivalent occurrences | — | Unavailable | Selected or equivalent occurrences |
| Extract Function | Infers inputs, result, services and failures. Previews changes and checks effects with the compiler | — | — | Infers inputs, result, services and failures |
| Change Signature | Updates callers and previews edits across files | — | — | — |
| Other transformations | Introduce Constant or Parameter, Inline, Move within a namespace, Extract Trait | — | — | — |

Blood Pro limits some transformations to the current package. For example, Change Signature can reorder parameters and update sibling files. It preserves `move` and `mut` and checks those changes with the compiler. See [refactoring limits](verification.md#coverage-and-limits).

## Projects, tests and debugging

| Feature | Blood Pro | Blood | Blood Language | bloodlines |
| --- | --- | --- | --- | --- |
| New file | Nearby namespace, package or directory fallback | Package namespace | Namespace template | Nearby namespace or package |
| New project | Native executable, library and workspace wizard | — | — | Application, library or workspace via `blood new` |
| Toolchain | Detection, checksum-verified bootstrap and explicit installation of a project pin | Detection | Uses installed compiler | Detection and explicit installation of a pinned release |
| Run configurations | Programs, tests, builds and compiler commands | — | Programs and tests | Programs, tests and compiler commands |
| Test actions | Run `test` and `prop` from the gutter, see status | — | Run individual tests or a file, see status | Run `test`, `prop`, files and directories |
| Test results | Source links, assertion diffs and exact-name reruns | — | Source links and failed-test reruns | Source links, assertion diffs and failed-test reruns |
| Debugging | LLDB DAP, conditional breakpoints, watches and type summaries | — | — | Unavailable |

The detailed feature descriptions come from [Blood](https://github.com/mhartington/idea-blood#features), [Blood Language](https://github.com/jonnyzzz/ij-blood#features) and [bloodlines](https://github.com/SkanaviLabs/bloodlines/tree/f943b3ce2eb0cb4843066ff06a622cade72f0430#features). Blood Pro incorporates adapted Apache-licensed bloodlines code for its expression engine. See [attribution and changes](../THIRD_PARTY_NOTICES.md).

## Repository checks

Blood Pro parsed **7,105 files with zero syntax errors**. The editor found no warnings or errors in the 14 files changed by the four renames.

Each file was parsed in both IntelliJ syntax trees. The fixtures require a round trip after normalizing CRLF and zero syntax error elements. Each rename starts from a resolved reference, invokes IntelliJ Rename and checks the updated references. The declaration file is highlighted before and after. Every changed caller file is highlighted after the edit. The four local inspections are enabled and the threshold includes weak warnings. The parser sweep does not run inspections or compiler checks on every file.

| Pinned checkout | Files | Parser errors | Rename | Changed files | Blood 0.0.23 in isolated copies, before and after |
| --- | ---: | ---: | --- | ---: | --- |
| [Blood 0.0.23](https://github.com/anomalyco/blood/tree/f3fc22cb0beab5bef698feaf274a7d472deb61af) | 6,135 | 0 | `count_newlines` → `count_line_breaks` | 4 | CSV check and 45 tests |
| [Bloodshot](https://github.com/anomalyco/bloodshot/tree/9d14171c3d03f120a897fdc688c706e52b4ace2c) | 890 | 0 | `parse_frames` → `parse_frame_list` | 3 | Farm check and 4 frame and worker tests |
| [Thorn](https://github.com/anomalyco/thorn/tree/13372945078cc47416069cf0774d06cddb6f6078) | 37 | 0 | `commit_id` → `is_commit_id` | 4 | Workspace check with local dependency sources |
| [bpack](https://github.com/anomalyco/bpack/tree/1b916d47e8befbac98a46b037a7fa7971597f119) | 43 | 0 | `archive_header` → `create_archive_header` | 3 | OCI library check and 3 tests |

The selected packages passed all 52 tests in each run. The compiler checks used Apple Silicon macOS. This leaves full compiler self-hosting, GPU rendering, SSH distribution, Thorn’s installer and native end-to-end scripts, bpack’s Linux image workflows and builds using other compiler versions unverified. The tests do not measure the speed of opening or indexing the entire compiler repository.

## Reproduce locally

Use trusted copies of the four revisions above. Place or extract them in `build/review` as `blood-0.0.23`, `bloodshot-corpus`, `thorn` and `bpack`. Use a clean source tree with no generated Blood files. For the Thorn check place the following source directories under `build/validation/thorn`.

| Local directory | Source |
| --- | --- |
| `psychoscript` | [psychoscript/blood/psychoscript](https://github.com/anomalyco/psychoscript/tree/430022e57b26604c9ea329e3c05abd0f8b3e83ba/blood/psychoscript) |
| `pkg/casket` | [casket/lib](https://github.com/anomalyco/casket/tree/ab444a57ded3265a553c52e5222f91f27db15c7e/lib) |
| `pkg/regex` and `pkg/verify` | [Blood package sources](https://github.com/anomalyco/blood/tree/2d107f137191b2c89b36998034017627a48fbf34/pkg) |

Use JDK 21 and put Blood 0.0.23 on PATH. The following commands use a POSIX shell. Windows uses a semicolon as the path separator.

```sh
export BLOOD_CORPUS=build/review/blood-0.0.23:build/review/thorn:build/review/bpack:build/review/bloodshot-corpus
./gradlew test
python3 scripts/test_repositories.py
```

The Gradle fixtures write diagnostics and edited copies under `build/reports/blood-corpus`. The Python script uses fresh temporary copies for each compiler invocation group, disables dependency downloads and verdict caching, and checks the selected test names and counts. Neither step edits the checkouts. Without `BLOOD_CORPUS`, ordinary plugin tests do not fetch or validate these repositories.
