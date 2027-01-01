# Blood Pro verification

The compatibility baseline is IntelliJ Platform 252, Blood 0.0.30 and Red Hat LSP4IJ 0.21.0. The build uses JDK 21. Install JDK 25 as well for the separate IDE Starter process.

## Reproduce

1. Put the official Blood toolchain on PATH. From the repository root run `python3 scripts/test_lsp.py` to exercise initialize, document symbols, definitions and orderly shutdown in a disposable workspace.
2. Run `./gradlew check checkKotlinFormatting verifyPluginStructure verifyPlugin`. This exercises the lexer, generated parser, editor fixtures, resolution, completion, inspections, refactoring transformations, plugin metadata and the protected ZIP.
3. Run `./gradlew integrationTest` on a desktop. Set `BLOOD_UI_INSTALLER` to the full path of the cached IntelliJ IDEA Ultimate 252.23892.409 installer to run the editor, migration and preview scenarios without a release lookup. The UI Driver opens the sample in 2025.2, waits for indexing, opens completion and checks a long toolchain path in the resized settings dialog. Set `BLOOD_DEBUG_TEST=true` with a working LLDB DAP installation for the test runner, breakpoint and resume checks. Set `BLOOD_LIGHT_TEST=true` for light-theme refactoring dialogs. Set `BLOOD_INSTALL_TEST=true` to download and install the pinned toolchain in the sandbox. On macOS, `BLOOD_SCREENSHOTS=true` saves the IDE window rectangles under `build/gallery`. Set `BLOOD_UI_OUTPUT` to a fresh directory for a separate set of captures. Keep the test IDE in the foreground during capture.
4. In `samples/hello` run `blood check`, `blood test`, `blood run` and `blood lint`. The program prints “hello from hello”.
5. On macOS run `python3 scripts/test_lldb.py` with LLDB and Blood on PATH. This builds a temporary program with symbols, loads the packaged Python source, checks short and long strings, vector contents, a map and an option, then steps and resumes. Run `python3 scripts/test_dap.py` to test conditional breakpoints, watch evaluations, stepping within a second source file and returning to the caller through LLDB DAP.

For the four pinned checkouts, see [repository validation and feature comparison](comparison.md).

## Local results

### Blood 0.0.29 and 0.0.30

On macOS arm64, both release archives passed checksum verification and installation in a temporary directory. Each compiler passed the language server, LLDB, debugger adapter and native log simulation checks. The preview tests built Wasm with matching sources for both releases and exercised 0.0.23, 0.0.26, 0.0.27 and 0.0.28 as well. Dry runs with pinned manifests covered 0.0.28 → 0.0.29, 0.0.28 → 0.0.30 and 0.0.29 → 0.0.30.

For the multi-version tests, set `BLOOD_EXAMPLE_COMPILER` and `BLOOD_RELEASE_ARCHIVE` to the 0.0.30 executable and archive. Set `BLOOD_UI_29` and `BLOOD_RELEASE_ARCHIVE_29` to the corresponding 0.0.29 files. Put the matching source ZIPs under `BLOOD_UI_ARCHIVES` as `30.zip` and `29.zip`. Set `BLOOD_CORPUS` to the extracted source directories separated by the platform path separator. Use `--rerun-tasks` when changing external fixtures.

### Memory use during editing

Run `./gradlew test --tests '*WorkspaceTest'` to check how many unrelated files the editor loads. The field resolution test creates a caller, a model and 120 other files that declare the same type in different namespaces. After indexing, resolving `r.id` loaded all 120 unrelated expression trees on the previous implementation and zero with indexed lookup. This measures syntax trees loaded by one lookup. It does not measure peak heap usage or reproduce an IDE freeze.

The completion test checks that both syntax trees of an unrelated file stay unloaded. Separate tests cover cross-file methods, namespace completion and cache invalidation after editing a sibling file. During indexing, local analysis remains available and cross-file expression lookup waits until the index is ready.

### Inspection and resolution performance

Run `./gradlew test --tests '*InspectionPerformanceTest.testRepeatedLocalNamesInSeparateFunctions'` to measure two inspections and parameter lookup. Each generated function repeats a parameter and a local name, and contains one uniquely named unused literal binding. The test checks the number of findings and verifies that each use resolves to the parameter of the correct function.

The table shows local medians from three fresh 400-function files after a 20-function warm-up. Each row compares the operation before its optimization with the final implementation. Timings exclude parsing and collecting the name nodes. They vary by machine and JVM warm-up, so the test has no timing threshold.

| Operation | Before | After |
| --- | ---: | ---: |
| Duplicate and shadowing inspection | 49.8 ms | 4.9 ms |
| Unused literal binding inspection | 97.9 ms | 7.9 ms |
| 400 parameter lookups and scope checks | 182.5 ms | 6.0 ms |

### Completion and Code Vision profiles

Run `BLOOD_PROFILE=1 ./gradlew test --rerun --tests '*EditorProfileTest'` on JDK 21. The test XML under `build/test-results/test` contains `PROFILE` rows with the workload, pass number, elapsed microseconds, process CPU microseconds and bytes allocated by all threads in the test JVM. Pass zero is the first request. Use `BLOOD_PROFILE=jfr` for separate Flight Recorder samples under `build/reports/blood-profile`. The fixture disables the server. These measurements include IntelliJ's headless completion machinery and background work. They cannot establish retained heap size or the cause of a particular IDE freeze.

The namespace grows from 1 to 10 to 120 files with 40 functions each. Two functions match `catalog.rareMa`. The table shows a local run on IntelliJ Platform 252. Repeated measurements use the median of seven requests, or three for the two empty-prefix rows. Each baseline precedes the corresponding optimization. The manual empty-prefix baseline already includes the receiver type lookup fix. The automatic popup baseline also includes the signature index and batched results.

| Workload | Before | After | JVM allocation before | JVM allocation after |
| --- | ---: | ---: | ---: | ---: |
| First selective request after growing to 120 files | 287 ms | 18.8 ms | 148 MiB | 5.6 MiB |
| Repeated selective request | 31.5 ms | 9.9 ms | 33.7 MiB | 2.6 MiB |
| Manual completion after `catalog.` | 206 ms | 173 ms | 99.3 MiB | 58.9 MiB |
| Automatic popup after `catalog.` | 117 ms | 38 ms | 62.3 MiB | 20.2 MiB |
| Recheck 40 declarations with one usage each | 17.1 ms | 0.056 ms | 2.63 MiB | 0.002 MiB |
| Recheck 40 unused declarations | 16.1 ms | 0.055 ms | 1.80 MiB | 0.002 MiB |

The original selective request went from 10 loaded library expression trees to 120. The indexed version had zero loaded before and after both completion cases. Signature extraction now runs during indexing, outside the timed section. Documentation loads the selected file on demand. With an empty prefix, the automatic popup offers up to 500 indexed declarations and restarts the search on typing. Explicit completion still submits all matches to IntelliJ for ranking.

Code Vision measures the provider directly. Counts are cached on the declaration until an edit, root change or indexing transition. The first search still costs time. For 40 used names the first pass took 72 ms before and 85 ms after in this run. The fixture also checks a name used in eight files and the search cost guard for a name used in 120 files.

### Blood language server profile

On macOS or Linux, put Blood on PATH and run `python3 scripts/profile_lsp.py 120 --edits 20`. Each invocation starts a fresh server in a disposable workspace and checks the target of every definition request. Each edit changes one literal and immediately requests a definition in another file. The server runs independently of the IDE.

Local medians across three processes per size with Blood 0.0.23 on macOS follow. CPU covers the child process through shutdown. RSS is the peak resident memory reported by the operating system.

| Library files | Open through first definition | Median edit and definition | CPU for run | Peak RSS |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 152 ms | 113 ms | 2.44 s | 227 MiB |
| 10 | 181 ms | 144 ms | 3.20 s | 242 MiB |
| 120 | 249 ms | 195 ms | 6.37 s | 314 MiB |

One 200-edit run at 120 files also peaked at 314 MiB. This short run cannot rule out a longer-term leak. Applying unrelated settings now leaves the server running, avoiding the cost of reopening its workspace.

### Previous verification

On Apple Silicon macOS, all 162 IDE fixture and unit tests passed with Blood on PATH. The suite includes a temporary package that exercises actual lint findings and both passing and failing Blood tests. An external formatter fixture tested UTF-8 input, quoted arguments and a path containing spaces. A separate stdio integration test checked the live language server. Plugin Verifier on IntelliJ IDEA Community 2025.2 reported compatibility with eleven experimental API usages. These include Red Hat debugger APIs and IntelliJ execution services. The build still reports the Kotlin 2.1 API compatibility setting, upstream Kotlin metadata warnings and Gradle deprecations.

The last protected UI run completed without an error-level IDE log entry. The IDE's remote UI converter logged four warnings about icon coordinates for `blood.svg`. The [captured editor](screenshots/editor.png) shows the icon, highlighting and run gutters. The compiler used a temporary cache when its normal cache was read-only.

The generated workspace test added 4,800 functions in 120 files. On one local run, setup through the first indexed lookup took 649 ms. The next 100 lookups for distinct names took 86 ms in total. These measurements cover the index in the IntelliJ fixture, not end-to-end completion latency. The test asserts correctness without a wall-clock threshold. A second test edits a document and verifies that only its replacement name resolves after commit. A live compiler test checks an extracted call that propagates both a service requirement and a failure.

In IntelliJ IDEA Ultimate 2025.2, the UI Driver checked completion, a long executable path in a smaller settings window and the native test tree. A separate run installed the official compiler through Settings. The debugger fixture adds three locals to the sample. A breakpoint on line 10 with the condition `answer == 0` is skipped and the session stops at line 11. UI Driver adds a watch for `answer` through the debug session and verifies its value of 42 outside Locals. The Variables tree shows `hello from hello` and `Some(42)`. Step Over stops at the assertion before Resume runs to termination. The driver found the settings fields by their accessible names. In light mode it used Alt+Down to reorder a mutable parameter and a moved vector. It verified the accessible signature preview and checked the resulting declaration and caller in separate files. It saved both files, ran the compiler on the migrated package, pressed Enter after a documentation comment in the updated caller and verified the new comment prefix at [920 × 540](screenshots/editing.png). An earlier screenshot showed a diagnostic on the argument before saving. After Save All and analysis the editor showed no errors. It also selected Blood in New Project, inspected the executable and workspace file lists, then cancelled. Separate compiler tests create fresh executable and library projects and run their sample tests.

In IntelliJ IDEA Ultimate, Go to Declaration opened the read-only declaration and documentation of `std.sys.Stdio.write_out`. A command-line test used `blood --json show` to retrieve the body of `std.text.contains` before and after running lint. The editor falls back to the signature index for unavailable definitions.

The plugin uses Kotlin 2.4.21 with Kotlin API 2.1 for platform 252 compatibility. The installer tests simulate an interrupted connection, cancellation and a corrupt download, and verify that staging files are removed and an existing compiler survives. The IDE fixtures check accessible names and descriptions, read-only passing modes and Alt+Up/Down keyboard reordering. The new file template, color descriptors, Code Vision counts and test comparison events have fixture coverage. Their dialogs, settings and click-through behavior have not been exercised end to end. A real network interruption during installation and compatibility with third-party formatters remain unverified.

## Upstream sources

[Third-party notices](../THIRD_PARTY_NOTICES.md) identify the upstream revisions, changed files and test-only examples. No other Blood plugin is required. The distribution check verifies the original notices and licenses are in the protected JAR and compares the JAR with the copy in the ZIP. Review the repository’s existing Apache 2.0 license and JetBrains attribution before publication. The commercial product descriptor does not change the source license.

## Marketplace verification

The descriptor and the protected ZIP are checked against the confirmed `PBLOODPRO` code. The paid build checks IntelliJ's confirmation stamp before execution and reviewed refactorings, using the [JetBrains Marketplace protocol](https://plugins.jetbrains.com/docs/marketplace/add-marketplace-license-verification-calls-to-the-plugin-code.html). Tests cover the bundled trust anchors, malformed responses, account changes, ticket freshness and cache expiration. No license contents are written to disk by the verifier.

Gradle signed a protected local ZIP with a disposable certificate and the JetBrains ZIP Signer verified its signature. The disposable key and signed test ZIP were removed. The ZIP under `build/distributions` is the unsigned protected output. For production use [JetBrains plugin signing](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html) with the vendor certificate. Test activation on the paid ZIP separately from the development fixture.

## Coverage and limits

| Area | Current behavior | Remaining verification or work |
| --- | --- | --- |
| Parsing | Shared Grammar-Kit navigation and expression trees, syntax recovery, type inference, semantic coloring and LSP diagnostics | Both trees round-trip the 7,022 files from [Blood 0.0.30](https://github.com/anomalyco/blood/tree/c28f09053cb2fdabfd3bd6ee6aa8222ad3614309), the 7,018 files from [Blood 0.0.29](https://github.com/anomalyco/blood/tree/e81cbcb1b714fe58b5f7105029795fb684385674), the 6,800 files from [Blood 0.0.28](https://github.com/anomalyco/blood/tree/c3b7430d145ebedb7248e0b92a86780d14c8c211), the 6,774 files from [Blood 0.0.27](https://github.com/anomalyco/blood/tree/635fdfc3b31d20361847ba01d5da6d3fd8193937) and the 7,105 files from the four earlier checkouts. The compiler is authoritative for ownership, effects, generated code and ambiguous types. |
| Navigation | Reference search, Go to Class/Symbol, parameter info, call and type hierarchies, explicit trait implementations and cross-file references | A file-based declaration index serves exact name and type lookups. Broad completion, member resolution and implementation search can still enumerate project files on a cache miss. Generated declarations and dependency visibility remain partial. |
| Packages | Qualified names, package entry points, member globs, path links, the project wizard, CLI tools, offline definition lookup and navigation into installed std.sig and pkg.sig | No automatic remote dependency source attachment. The signature catalog includes first-party packages even if absent from the current manifest. |
| Refactoring | Rename, safe deletion of fields, unused parameters, companions, literal bindings and unused private declarations, expression and statement extraction, introduce variable/constant/parameter, private numeric function inlining, parameter table and caller migration, same-namespace moves and trait extraction | Structural edits show a diff. Extract Function requires compiler verification when the new signature declares effects. Generic captures, ownership transfers and ambiguous result types can prevent extraction. Coordinated operation renames are package-local. Changing a signature with `move` or `mut` requires an offline compiler check in an isolated package. Reordering preserves explicit modes at callers and rejects aliasing, dropped ownership parameters and effectful arguments. Public caller migration is package-local. Cross-package moves, generic constraints, complex trait methods, changing ownership modes and overlapping borrows remain limited. |
| Inspections | Declaration, manifest, unused literal and simplification checks, quick fixes, optional saved-file Blood lint and live diagnostics | Compiler diagnostics supply the detailed type, ownership and capability checks. |
| Formatting | Native code style and spacing, configurable external stdin/stdout formatter | The external service formats whole documents. A fixture verifies Unicode and quoted arguments. |
| Debugging | Builds with symbols, launches LLDB DAP, maps canonical source paths and presents common scalar/container types | LLDB summaries have been checked against 64-bit little-endian layouts in Blood 0.0.23, 0.0.27, 0.0.28, 0.0.29 and 0.0.30. Unknown layouts fall back to LLDB. The live adapter test exercises a conditional breakpoint in a sibling file, reads two watches and steps out to main. UI Driver also sets a condition through the IDE breakpoint manager and adds a watch through the session tab. Manual entry in the popups, stepping through precompiled std sources and additional container layouts need coverage. |
| Distribution | ProGuard, descriptor, license and archive checks, local development ZIP and UI Driver fixture | The confirmed product code is `PBLOODPRO`. Activation with a real paid or trial entitlement, production signing and publication are pending. UI Driver uses the protected code with the paid descriptor removed only from its local fixture. |

The GitHub workflow has no schedule. GitHub blocked all three jobs before startup on the initial branch push because of the organization’s billing limit. Linux and Windows results remain unknown. Windows support in Blood itself is experimental.
