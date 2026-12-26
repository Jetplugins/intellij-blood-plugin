# Blood Pro verification

The compatibility baseline is IntelliJ Platform 252, Blood 0.0.23 and Red Hat LSP4IJ 0.21.0. The build uses JDK 21. Install JDK 25 as well for the separate IDE Starter process.

## Reproduce

1. Put the official Blood toolchain on PATH. From the repository root run `python3 scripts/test_lsp.py` to exercise initialize, document symbols, definitions and orderly shutdown in a disposable workspace.
2. Run `./gradlew check checkKotlinFormatting verifyPluginStructure verifyPlugin`. This exercises the lexer, generated parser, editor fixtures, resolution, completion, inspections, refactoring transformations, plugin metadata and the protected ZIP.
3. Run `./gradlew integrationTest` on a desktop. The UI Driver opens the sample in 2025.2, waits for indexing, opens completion and checks a long toolchain path in the resized settings dialog. Set `BLOOD_DEBUG_TEST=true` with a working LLDB DAP installation for the test runner, breakpoint and resume checks. Set `BLOOD_LIGHT_TEST=true` for light-theme refactoring dialogs. Set `BLOOD_INSTALL_TEST=true` to download and install the pinned toolchain in the sandbox. On macOS, `BLOOD_SCREENSHOTS=true` saves the IDE window rectangles under `build/gallery`. Keep the test IDE in the foreground during capture.
4. In `samples/hello` run `blood check`, `blood test`, `blood run` and `blood lint`. The program prints “hello from hello”.
5. On macOS run `python3 scripts/test_lldb.py` with LLDB and Blood on PATH. This builds a temporary program with symbols, loads the packaged Python source, checks short and long strings, vector contents, a map and an option, then steps and resumes.

## Local results

On Apple Silicon macOS, all 96 IDE fixture and unit tests passed with Blood on PATH. The suite includes a temporary package that exercises actual lint findings and both passing and failing Blood tests. An external formatter fixture tested UTF-8 input, quoted arguments and a path containing spaces. A separate stdio integration test checked the live language server. Plugin Verifier on IntelliJ IDEA Community 2025.2 reported compatibility with ten experimental API usages. These include Red Hat debugger APIs and IntelliJ execution services.

In IntelliJ IDEA Ultimate 2025.2, the UI Driver checked completion, a long executable path in a smaller settings window and the native test tree. A separate run installed the official compiler through Settings. The debugger fixture adds two locals to the sample and stops on line 10. The Variables tree shows `hello from hello` and `Some(42)`. Step Over stops at the assertion before Resume runs to termination. In light mode the driver reordered parameters and checked the resulting declaration and caller in separate files. It also selected Blood in New Project, inspected the executable and workspace file lists, then cancelled. Separate compiler tests create fresh executable and library projects and run their sample tests.

In IntelliJ IDEA Ultimate, Go to Declaration opened the read-only declaration and documentation of `std.sys.Stdio.write_out`. A command-line test used `blood --json show` to retrieve the body of `std.text.contains` before and after running lint. The editor falls back to the signature index for unavailable definitions.

The plugin uses Kotlin 2.4.21 with Kotlin API 2.1 for platform 252 compatibility. Assistive technologies, interrupted installations, Marketplace activation and compatibility with third-party formatters remain unverified.

## Coverage and limits

| Area | Current behavior | Remaining verification or work |
| --- | --- | --- |
| Parsing | Grammar-Kit PSI, Kotlin lexer, syntax recovery, semantic coloring and LSP diagnostics | Grammar is structural. Compiler diagnostics supply detailed expression, ownership and effect checking. Simple generics, interpolated names, closure arguments and is-patterns resolve locally. Nested patterns and full ownership inference remain partial. |
| Navigation | Reference search, Go to Class/Symbol, parameter info, call and type hierarchies, explicit trait implementations and cross-file references | Workspace index uses IntelliJ's file type index. Large workspace performance, generated declarations and exhaustive dependency visibility need further work. |
| Packages | Qualified names, package entry points, member globs, path links, the project wizard, CLI tools, offline definition lookup and navigation into installed std.sig and pkg.sig | No automatic remote dependency source attachment. The signature catalog includes first-party packages even if absent from the current manifest. |
| Refactoring | Rename, safe deletion of literal bindings and unused private declarations, expression and statement extraction, introduce variable/constant/parameter, private numeric function inlining, parameter table and caller migration, same-namespace moves and trait extraction | Structural edits show a diff. Compiler validation requires a configured toolchain and manifest. Public caller migration is package-local. Cross-package moves, generic constraints, complex trait methods, effectful argument reordering and ownership-sensitive transformations remain limited. |
| Inspections | Declaration, manifest, unused literal and simplification checks, quick fixes, optional saved-file Blood lint and live diagnostics | Compiler diagnostics supply the detailed type, ownership and capability checks. |
| Formatting | Native code style and spacing, configurable external stdin/stdout formatter | The external service formats whole documents. A fixture verifies Unicode and quoted arguments. |
| Debugging | Builds with symbols, launches LLDB DAP, maps canonical source paths and presents common scalar/container types | LLDB summaries target 64-bit little-endian Blood 0.0.23 layouts. Unknown layouts fall back to LLDB. Library stepping, watches, conditional breakpoints and additional container types need coverage. |
| Distribution | ProGuard, descriptor and archive checks, local development ZIP and UI Driver fixture | The paid product code is provisional. Marketplace registration, signing, licensing and publishing are unverified. UI Driver uses the protected code with the paid descriptor removed only from its local fixture. |

The GitHub workflow has no schedule. GitHub blocked all three jobs before startup on the initial branch push because of the organization’s billing limit. Linux and Windows results remain unknown. Windows support in Blood itself is experimental.
