# Blood plugin comparison

Reviewed 27 December 2026. Blood Pro is the local development preview. The three other columns use the approved versions listed by JetBrains and the capabilities documented in their public projects. A dash means the reviewed material did not establish support. No competitor binaries were run. This comparison measures feature coverage and records local correctness checks. It cannot establish relative latency, usability or accuracy across all four products.

| Capability | Blood Pro | [Blood](https://plugins.jetbrains.com/plugin/37683-blood) | [Blood Language](https://plugins.jetbrains.com/plugin/37676-blood-language) | [bloodlines](https://plugins.jetbrains.com/plugin/37719-bloodlines) |
| --- | --- | --- | --- | --- |
| Version | 2026.1.1 preview | 0.1.0 | 1.146 | 1.1.1 |
| Earliest platform | 2025.2 | 2025.3 | 2026.2 | 2026.3 |
| Language services | Native analysis and Red Hat LSP4IJ | JetBrains LSP where supported | Native and saved-file compiler checks | Native |
| Highlighting | Tokens, semantic roles, syntax errors, live compiler diagnostics | Tokens and LSP diagnostics | Tokens, interpolation, compiler diagnostics | Tokens, semantic roles, syntax and duplicates |
| P0 expression parsing | Full expression tree alongside Grammar-Kit navigation | — | Structural | Full expression tree |
| P0 type inference | Generic substitution, calls, patterns and member chains | — | Scopes and simple types | Generic and expression inference |
| P0 corpus | 6,135 release files and 970 application files | — | Examples | Release corpus |
| P0 Rename | Capture and collision checks, coordinated operations and shorthand | — | Coordinated operations and conflict checks | Coordinated operations and conflict checks |
| P0 Safe Delete | Usage-aware checks for fields, parameters, companions and private declarations | — | Usage review | Usage and safety analysis |
| P1 interpolation | Expressions, nested strings, coloring, resolution, completion and rename | Coloring | Coloring and references | Expression trees and references |
| P1 completion while indexing | Native member suggestions and local documentation | — | Native completion | Native fallback index |
| P1 Extract Function | Captures, companion placement, service and failure clauses, preview and compiler validation of effects | — | — | Captures, companions and effects |
| P1 Introduce Variable | Selected or equivalent occurrences | — | — | Selected or equivalent occurrences |
| P1 test support | Test and property gutters, result tree, source links, status icons, assertion diffs and exact reruns | — | Test gutters, status, tree, navigation and reruns | Test and property gutters, tree, navigation and reruns |
| P1 contextual and raw identifiers | Contextual coloring, declarations, lookup and rename | — | — | Contextual parsing and raw names |
| P2 documentation | Markdown and specialized types at usage | Server hover | Contract and documentation comments | Markdown and inferred types |
| P2 New File | Nearby namespaces, enclosing package and directory fallback | New File | Namespace template | Namespace template |
| P2 toolchains | Detection, verified bootstrap and explicit installation of a manifest pin | Detection | Installed compiler | Detection and explicit installation |
| Navigation | References, symbols, classes, usage counts and hierarchies | LSP navigation | References, symbols, classes and usage counts | References, symbols and classes |
| Standard library | Installed signatures, offline compiler definitions and package paths | Server-dependent | Installed library | Native built-in knowledge |
| Additional refactorings | Change Signature, Introduce Parameter, Inline, same-namespace Move and Extract Trait with restrictions | — | — | — |
| Formatting | Native and external formatter | Indentation | Indentation | Indentation |
| Run and debug | Run, test, build, LLDB DAP, conditional breakpoints, watches and type renderers | — | Run and test | Run and test |

The detailed feature descriptions come from [Blood](https://github.com/mhartington/idea-blood#features), [Blood Language](https://github.com/jonnyzzz/ij-blood#features) and [bloodlines](https://github.com/SkanaviLabs/bloodlines/tree/f943b3ce2eb0cb4843066ff06a622cade72f0430#features). Blood Pro incorporates adapted Apache-licensed bloodlines code for its expression engine. See [attribution and changes](../THIRD_PARTY_NOTICES.md).

## Repository checks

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
