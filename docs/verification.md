# Blood Pro verification

The compatibility baseline is IntelliJ Platform 252, Blood 0.0.23 and Red Hat LSP4IJ 0.21.0. The build uses JDK 21. Install JDK 25 as well for the separate IDE Starter process.

## Reproduce

1. Put the official Blood toolchain on PATH. From the repository root run `python3 scripts/test_lsp.py` to exercise initialize, document symbols, definitions and orderly shutdown in a disposable workspace.
2. Run `./gradlew check checkKotlinFormatting verifyPluginStructure verifyPlugin`. This exercises the lexer, generated parser, editor fixtures, resolution, completion, inspections, refactoring transformations, plugin metadata and the protected ZIP.
3. Run `./gradlew integrationTest` on a desktop. The UI Driver opens the sample in 2025.2, waits for indexing, opens completion and checks a long toolchain path in the resized settings dialog. Set `BLOOD_DEBUG_TEST=true` with a working LLDB DAP installation for the test runner, breakpoint and resume checks. Set `BLOOD_INSTALL_TEST=true` to download and install the pinned toolchain in the sandbox. On macOS, `BLOOD_SCREENSHOTS=true` saves the IDE window rectangles under `build/gallery`. Keep the test IDE in the foreground during capture.
4. For a specific product, add `-Pblood.ui.product=CL`, `PY`, `GO`, `RM` or `IU`. Use `-Pblood.verify.product=CL` etc. for Plugin Verifier.
5. In `samples/hello` run `blood check`, `blood test`, `blood run` and `blood lint`. The program prints “hello from hello”.

## Local results

On Apple Silicon macOS, all 48 IDE fixture and unit tests passed with Blood on PATH. The suite includes a temporary package that exercises actual lint findings and both passing and failing Blood tests. An external formatter fixture tested UTF-8 input, quoted arguments and a path containing spaces. A separate stdio integration test checked the live language server. Plugin Verifier on IntelliJ IDEA Community 2025.2 reported compatibility with ten experimental API usages. These include Red Hat debugger APIs and IntelliJ execution services.

The UI Driver sandbox uses IntelliJ IDEA Ultimate 2025.2. Captures show the editor at 1080 × 680, settings at their default and reduced sizes, completion and a suspended native process on line 8. The driver installed the compiler through Settings, checked the resulting executable and confirmed one passing test in IntelliJ’s test tree. The test project runs from a temporary directory whose macOS symlink requires source mapping. The debugger test checks the suspension position and resumes to termination. It does not assert individual values, evaluate expressions or step through a library.

Still unverified are light-theme appearance, assistive technologies, download failures, other IDE products, Marketplace activation and compatibility with third-party formatters. The Gradle plugin warns that Kotlin API 2.2 exceeds the platform baseline of 2.1. Keep the 2025.2 runtime tests in place when changing Kotlin APIs.

## Coverage and limits

| Area | Current behavior | Remaining verification or work |
| --- | --- | --- |
| Parsing | Grammar-Kit PSI, Kotlin lexer, syntax recovery, semantic coloring and LSP diagnostics | Grammar is structural. Compiler diagnostics supply detailed expression, ownership and effect checking. Interpolation, patterns, generics and closures have incomplete native resolution. |
| Navigation | Reference search, Go to Class/Symbol, scope-aware declarations and cross-file references | Workspace index uses IntelliJ's file type index. Large workspace performance, generated declarations and exhaustive dependency visibility need further work. |
| Packages | Qualified names, package entry points, direct member and path links, CLI commands and completion from installed std.sig and pkg.sig | No glob expansion or automatic dependency source attachment. The signature catalog includes first-party packages even if absent from the current manifest. |
| Refactoring | Rename, literal-only safe deletion and inlining, expression extraction, introduce variable/constant/parameter, private arithmetic function inlining and simple parameter reordering | Structural edits show a diff. Compiler validation requires a configured toolchain and manifest. Complex signatures, moves, hierarchy changes, trait extraction and advanced ownership-sensitive transformations remain open. |
| Inspections | Native declaration and simplification checks, a quick fix, optional saved-file Blood lint and live diagnostics | Compiler diagnostics supply the detailed type, ownership and capability checks. |
| Formatting | Native spacing and indentation, configurable external stdin/stdout formatter | External executable compatibility, range formatting and style controls need more coverage. |
| Debugging | Builds with symbols, launches LLDB DAP, maps canonical source paths and presents common scalar/container types | Full container layout decoding, stepping across library frames, watches, conditionals and other IDE products need verification. |
| Distribution | ProGuard, descriptor and archive checks, local development ZIP and UI Driver fixture | The paid product code is provisional. Marketplace registration, signing, licensing and publishing are unverified. UI Driver uses the protected code with the paid descriptor removed only from its local fixture. |

The GitHub workflow has no schedule. GitHub blocked all three jobs before startup on the initial branch push because of the organization’s billing limit. Linux and Windows results remain unknown. Windows support in Blood itself is experimental.
