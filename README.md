# Blood Pro

A Kotlin plugin for developing [Blood](https://blood-lang.org/) packages in IntelliJ Platform IDEs 2025.2 and newer. This development preview targets Blood 0.0.23 and requires Red Hat LSP4IJ.

![Blood completion in IntelliJ IDEA](docs/screenshots/completion.png)

## Try the sample

1. Install Red Hat LSP4IJ. Launch the development IDE with `./gradlew runIde` or install the local ZIP from `./gradlew developmentZip`.
2. Open `samples/hello` as a trusted project. In **Settings → Languages & Frameworks → Blood**, choose a compiler or install the checksum-pinned release. Blood Pro also detects installations under ~/.blood/bin and on PATH.
3. Open `main.blood`. Invoke completion, navigate to `greet`, or use **Refactor → Rename**. Use the gutter to run the entry point or a test.
4. For debugging, install LLDB DAP. On macOS the default is `xcrun lldb-dap`. Set a breakpoint on line 8 and debug the Blood run configuration.
5. Use **New → Blood Package** in the Project view to create a package or workspace. Use **Run → Edit Configurations → Blood** for additional commands including check, build, test, bench, lint, pkg and toolchain.

Use **File → New → Project → Blood** to start an executable, a library or an empty workspace without downloading a compiler. The generator checks for existing files before writing a starter.

## Edit and navigate

- **Navigate → Call Hierarchy** shows callers and callees. **Type Hierarchy** and **Go to Implementation** follow explicit trait implementations.
- **Parameter Info** shows the active argument. **Go to Declaration** opens a read-only copy of a library definition with its documentation or body when available. In trusted projects the plugin runs `blood --json show` offline. If the compiler cannot return a definition, the editor opens the corresponding line in the installed signature index. Workspace member globs can resolve to several packages.
- **Refactor → Change Signature** opens a parameter table. Reorder or rename parameters, remove unused ones, or add a parameter with a literal for existing callers. Use the file selector in the diff to review each change. Apply the proposal in one undoable operation. Use Alt+Up or Alt+Down to move the selected parameter. For `move` and `mut`, Blood Pro preserves passing modes and requires the compiler to check the edited package.
- **Refactor → Move Blood Declaration** moves a free declaration, including documentation and attributes, into an existing file in its namespace. **Extract Blood Trait** generates a trait and forwarding implementation for eligible companion methods.
- **Extract Function** also handles consecutive typed numeric bindings that produce a single result. **Introduce Parameter** and **Inline Function** can update callers in sibling files.

![Review changes to a Blood signature](docs/screenshots/preview.png)

Use **Settings → Editor → Code Style → Blood** to customize indentation, operator spacing and blank lines. Use **Reformat Code** for native spacing and indentation. The settings page also accepts a formatter that reads source on stdin and returns formatted code on stdout.

[New project](docs/screenshots/project.png) · [Workspace](docs/screenshots/workspace.png) · [Change Signature](docs/screenshots/signature.png) · [Editor](docs/screenshots/editor.png) · [Settings](docs/screenshots/settings.png) · [Compact settings](docs/screenshots/long-path.png) · [Test runner](docs/screenshots/tests.png) · [Debugger](docs/screenshots/debug.png)

## Verification and distribution

Read the [verification guide and coverage limits](docs/verification.md) before using the preview on a large workspace. JDK 21 is required for the build and JDK 25 for UI Driver. Run `./gradlew check verifyPluginStructure verifyPlugin` and `./gradlew integrationTest`.

The protected distribution is built by `./gradlew buildPlugin`. The confirmed Marketplace product code is `PBLOODPRO`. To sign and verify the protected ZIP, supply `CERTIFICATE_CHAIN`, `PRIVATE_KEY` and the key's `PRIVATE_KEY_PASSWORD` if needed through your secret store and run `./gradlew verifyPluginSignature`. Keep development and UI test fixtures local.
