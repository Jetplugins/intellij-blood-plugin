# Blood Pro

Blood Pro brings code completion, cross-file refactoring, testing and LLDB debugging to Blood projects in IntelliJ IDEA. Its native parser and type inference work without a compiler. Connect the [Blood](https://blood-lang.org/) toolchain for live diagnostics, standard library navigation and compiler checks on selected refactorings.

This Kotlin development preview targets IntelliJ Platform 2025.2 or newer and [Blood 0.0.30](https://github.com/anomalyco/blood/releases/tag/v0.0.30). Projects pinned to [0.0.29](https://github.com/anomalyco/blood/releases/tag/v0.0.29) can install that version directly in Settings. See the [migration guide](docs/workflows.md#moving-a-project-to-blood-0029-or-0030). Blood Pro requires Red Hat LSP4IJ.

![Blood completion in IntelliJ IDEA](docs/screenshots/completion.png)

Compare the four Blood plugins [in tables](docs/comparison.md) or [without tables](docs/comparison-no-tables.md). See the [repository checks](docs/comparison.md#repository-checks) for validation details.

## Tools → Blood

Use [the workflow guide](docs/workflows.md) to explore generated code, replay property failures, inspect verification witnesses, manage packages and compare benchmarks. The guide covers compiler versions, native dependencies and limits.

## Try the sample

1. Install Red Hat LSP4IJ. Launch the development IDE with `./gradlew runIde` or install the local ZIP from `./gradlew developmentZip`.
2. Open `samples/hello` as a trusted project. In **Settings → Languages & Frameworks → Blood**, choose a compiler or install the checksum-pinned release. Blood Pro also detects installations under `~/.blood/bin` and on PATH. If the root workspace or package pins a release, the Install button shows that version. Installing other releases uses the Blood CLI and requires a trusted project.
3. Open `main.blood`. Invoke completion, navigate to `greet`, or use **Refactor → Rename**. Use the gutter to run the entry point or a test.
4. For debugging, install LLDB DAP. On macOS the default is `xcrun lldb-dap`. Set a breakpoint on line 8 and debug the Blood run configuration.
5. Use **New → Blood Package** in the Project view to create a package or workspace. Use **Run → Edit Configurations → Blood** for additional commands including check, build, test, bench, lint, pkg and toolchain.

Use **File → New → Project → Blood** to start an executable, a library or an empty workspace without downloading a compiler. The generator checks for existing files before writing a starter.

## If the language server cannot start

Blood Pro launches the selected executable with `lsp`. The plugin ZIP contains no native Blood compiler. **Install Blood** downloads a separate compiler when requested.

1. In **Settings → Languages & Frameworks → Blood**, check **Blood executable** and **Use the Blood language server**. In a terminal, run `command -v blood` on Unix and test that executable with `--version` from the project root. Use the absolute path in Settings. The IDE can have a different PATH from a login shell.
2. On NixOS, select a working Nix-packaged executable or a wrapper that forwards all arguments and standard input and output. An upstream Linux binary can have execute permission and still require [a missing dynamic loader](https://wiki.nixos.org/wiki/Nix-ld). Automatic detection on NixOS checks the IDE's PATH before the downloaded installations. An explicit path takes precedence.
3. After a launch failure or unexpected exit, automatic retries pause for this project. Select **Show Log** above the editor or in Blood settings for the last attempt and recent error output. Check for private details before sharing the log. Applying changed server settings restarts the server. If you repaired the executable in place, select **Retry** in the editor.

To isolate high CPU use, temporarily clear **Use the Blood language server** and apply. Native editing stays available. If CPU usage remains high, note whether the busy process is the IDE or `blood` and capture an IDE CPU profile during the slowdown.

## Preview a Blood UI

1. Use IntelliJ IDEA 2025.2 or newer with the bundled JetBrains Runtime and JCEF. Open [samples/ui](samples/ui) as a trusted project. Each sample is a standalone view.
2. Choose a Blood 0.0.30, 0.0.29, 0.0.28, 0.0.27, 0.0.26 or 0.0.23 compiler in **Settings → Languages & Frameworks → Blood**. Under **UI Previews**, install the matching sources from GitHub. The plugin verifies the download. Install LLVM 23 LLD and select its `wasm-ld` executable there if it is outside PATH. On macOS, install Homebrew LLVM with `brew install llvm@23` for the WebAssembly target missing from Apple Clang.
3. Open `checklist.blood` and click the preview gutter icon on `draw`. Alternatively use **Alt+Enter → Preview Blood UI** or the editor context menu. Toggle **Docs reviewed** to enable the sample button. The example only updates its local state.
4. Choose **Fit** or a viewport size, or enter custom dimensions such as `414 × 896`. Use the camera to export the visible preview as a PNG in the project root. **Rebuild** applies edits and resets state. Resize the running view without rebuilding. Open **Preview tools** beside the camera for visual comparisons, accessible controls and helper files. Rebuild on save is optional. A compiler failure leaves the previous view running. **Stop** releases the browser and server.

The split editor runs the real Blood view with Blood's Wasm browser host. It uses WebGPU with a Canvas 2D fallback. You can force Canvas 2D in settings. Fonts and desktop services can differ from a native window. The native launch button runs the original package when the view file includes a desktop `main` calling `ui.run` or `ui.app.run`.

The adapter stages the selected view, optional saved sibling files, its Blood UI dependencies and a generated wrapper. Use a default-constructible `ui.App<Msg>` model or compatible `draw` and `on` functions like [preferences.blood](samples/ui/preferences.blood). Helper files must share the namespace. Keep platform services and custom packages out of the preview view. For custom state use **Alt+Enter → Create Blood UI Preview** and edit the initializer. Save the catalog before rebuilding.

The [sample catalog](samples/ui/blood-pro-ui.toml) shows the supported TOML subset. Use `version = 1`, then one `[[preview]]` entry per variant with a name, a project-relative file path and optional model, initial expression and size. Use single-line double-quoted values without embedded quotes. The initializer is Blood code and runs as part of the preview. No JavaScript package manager or project build script is required.

## Edit and navigate

- Use **New → Blood File** to inherit a nearby namespace or fall back to the package name. Press Enter after a `///` comment to continue the documentation. Quick Documentation renders emphasis, code spans, headings, lists and fenced blocks.
- **View → Tool Windows → Structure** and editor breadcrumbs show declarations without starting the language server. Code Vision shows usage counts when enabled. Customize Blood’s token and semantic colors under **Settings → Editor → Color Scheme → Blood**.
- Complete fields through generic containers, choose an enum variant after a leading dot, or navigate to a service operation. Rename keeps shorthand field labels and local bindings distinct and updates related trait and service implementations in the package.
- **Extract Function** analyzes captured values, result types, companion placement, services and failure propagation. The preview requires a compiler check for edits with inferred `needs` or `fails` clauses. **Introduce Variable** can replace equivalent occurrences in the same block.
- **Safe Delete** checks usage of fields, parameters and companion functions. Rename checks for bindings that could change meaning.
- Inside interpolated strings, use completion and navigation in expressions. Quick documentation shows the specialized type at the cursor when inference succeeds. Local analysis stays available while the IDE indexes.
- Run a named `test` or `prop` from its gutter icon. Double-click a result to navigate to the source, or rerun failed tests by exact name.
- For a failed equality assertion, the test runner offers IntelliJ’s comparison view when the compiler reports a single unambiguous pair of values.
- **Navigate → Call Hierarchy** shows callers and callees. **Type Hierarchy** and **Go to Implementation** follow explicit trait implementations.
- **Parameter Info** shows the active argument. **Go to Declaration** opens a read-only copy of a library definition with its documentation or body when available. In trusted projects the plugin runs `blood --json show` offline. If the compiler cannot return a definition, the editor opens the corresponding line in the installed signature index. Workspace member globs can resolve to several packages.
- **Refactor → Change Signature** opens a parameter table. Reorder or rename parameters, remove unused ones, or add a parameter with a literal for existing callers. Use the file selector in the diff to review each change. Apply the proposal in one undoable operation. Use Alt+Up or Alt+Down to move the selected parameter. For `move` and `mut`, Blood Pro preserves passing modes and requires the compiler to check the edited package.
- **Refactor → Move Blood Declaration** moves a free declaration, including documentation and attributes, into an existing file in its namespace. **Extract Blood Trait** generates a trait and forwarding implementation for eligible companion methods.
- **Extract Function** also handles consecutive typed numeric bindings that produce a single result. **Introduce Parameter** and **Inline Function** can update callers in sibling files.

![Review changes to a Blood signature](docs/screenshots/preview.png)

Use **Settings → Editor → Code Style → Blood** to customize indentation, operator spacing and blank lines. Use **Reformat Code** for native spacing and indentation. The settings page also accepts a formatter that reads source on stdin and returns formatted code on stdout.

[New project](docs/screenshots/project.png) · [Workspace](docs/screenshots/workspace.png) · [Change Signature](docs/screenshots/signature.png) · [Editor](docs/screenshots/editor.png) · [Documentation editing](docs/screenshots/editing.png) · [Settings](docs/screenshots/settings.png) · [Compact settings](docs/screenshots/long-path.png) · [Test runner](docs/screenshots/tests.png) · [Debugger](docs/screenshots/debug.png)

## Verification and distribution

Read the [third-party notices](THIRD_PARTY_NOTICES.md) and the [verification guide and coverage limits](docs/verification.md) before using the preview on a large workspace. JDK 21 is required for the build and JDK 25 for UI Driver. Run `./gradlew check verifyPluginStructure verifyPlugin` and `./gradlew integrationTest`.

The protected distribution is built by `./gradlew buildPlugin`. The confirmed Marketplace product code is `PBLOODPRO`. To sign and verify the protected ZIP, supply `CERTIFICATE_CHAIN`, `PRIVATE_KEY` and the key's `PRIVATE_KEY_PASSWORD` if needed through your secret store and run `./gradlew verifyPluginSignature`. Keep development and UI test fixtures local.
