# Working with Blood Pro

Open a source file in a trusted package and use **Tools → Blood**. The active package determines where compiler commands run. Choose a compiler in **Settings → Languages & Frameworks → Blood**. The plugin disables automatic toolchain installation and uses offline mode for local analysis. Package operations that may contact hosts prompt first. Review code before running it, including benchmarks, documentation examples and preview initializers.

## Start with the tools you have

- **Language Guide** reads the topics shipped with the configured toolchain.
- **Scratch Files and Examples** creates an editable temporary tab. Run a standalone program, select an expression such as `2u64 + 3u64`, or run a self-contained fenced Blood example. Short results appear beside the caret. The temporary program runs separately from the current package. Choose **Open runnable example** for six small programs covering views, integer constraints, enums, clocks, tasks and properties. Edit a tab, then choose **Run scratch file**. Save anything you want to keep.
- **New Project → Blood** adds a command-line program, a property test, a native window and an HTTP service. The last two templates require external packages. Review the generated manifest before fetching packages. The UI template allows native callbacks. The HTTP template grants services access to the network and file system and serves on port 8080 when started.

## Code

- Click a supported `@derive` gutter icon or choose **Show Generated Code**. The first invocation opens a read-only snapshot. Repeating after a change compares it with the previous expansion. In a trusted package, opening or saving a file refreshes generated members in the background. Unsaved edits invalidate automatic results. The most recent 24 expansions supply completion and navigation for unique type-qualified functions. Use manual expansion for large files or unsupported derive syntax. **Find Compiler Usages** accepts a qualified binding. The compiler may omit references without a source location.
- **Ownership and Borrows** navigates compiler-reported locations. The uses list follows the selected binding in one file. It labels explicit `move` and `mut` operations. It cannot infer every live borrow. For a local binding or parameter, right-click and choose **Visualize Blood Ownership**. Review the estimated lifetime of a directly assigned view and jump to a move, mutable access or last use. A conflicting move is selected first. Confirm potential conflicts with the compiler.
- **Typed Effects** follows resolved calls. Add, remove or propagate simple clauses through package callers. Select code to wrap it in test providers or `try`. Editor hints show declared services and failures. On a flagged call, **Alt+Enter** offers a missing clause or isolated providers for supported services. The menu preview checks edits with the configured compiler. Review storage access, error handling and the intended authority of callers before applying.
- **Refinement Constraints** lists local type predicates. Selecting a predicate with an expression highlighted proposes a checked conversion. **Alt+Enter** offers a nearest boundary for simple out-of-range integer arguments to local functions. For a resolved enum variable, use **Add missing match cases** on the match keyword to insert remaining arms with wildcard payloads.
- **Generate Blood Code** creates editable scaffolding for a derive, simple enum match, single-line service operations, a function test or a headless UI test for free draw and handler functions. For function tests, choose an expected result or repeated call. Fallible filesystem functions also offer missing input, failed write and retry scenarios. The generator recognizes MemFs, SimFs with SimDisk and Clock.Fixed. Supply the assertion and component key path for UI tests. Complete any missing behavior before use.
- Click a swatch beside a literal `ui.Color` with four floating-point channels from zero to one to edit it.

## Testing

1. Run a named property from the gutter. In the test output, inspect the seed, probe count, original token and reduced token when available.
   Click **Debug reduced case in VM** to replay the latest recorded token and inspect frames and events. This replays recorded input through the VM. It does not start a native debugger.
2. Open **Testing → Property Tests and Replay**. Pick a case from the most recent failure report. Replay the original or reduced case, trace the reduced case or save it as a run configuration. Compare the original and reduced draws, including intermediate tokens when supplied. Open the property source and choose **Create regression in active file** for a test with a u64 seed and mutable std.Tape. Review the new strict tape and assertion before applying. Replay tokens are specific to the test and can become invalid after changes.
3. **VM Execution Timeline** shows the history the VM returned for one exact test or token. Select a dot or a row to follow events. Winner, cancellation, cleanup and timestamps appear when recorded. Select an `all`, `race`, `race_ok` or `scope` expression to inspect its source plan without execution. Frames may omit source locations. Events do not provide complete native thread timing.
4. **Verification Explorer** reads selected text or output from one test. Print `Spec.format_proof` to expose verdicts and numbered transitions. Play or step through the recorded transitions. Use the transition list to explore a branch and **Compare with Previous** to diff consecutive reports for the same test. A failing trace shows the shortest route through the supplied transitions to its final state. Jump to source when the report includes a Blood file, line and column. You can also open a Mermaid diagram in Markdown. Diagram rendering needs a compatible Markdown renderer. A bounded or sampled result is never treated as proof.
5. **Compilation and Test Impact** reports compiler counters and optionally runs the package tests using Blood’s verdict cache. Check the same file twice to see changed bodies, changed signatures and resolved callers and tests. This is a source estimate with a 100-declaration search limit. The compiler report separately distinguishes cached and uncached cases.

## Projects

**Manage Packages** uses the compiler’s offline catalog on 0.0.26 and later. On earlier versions use the direct name or source option where supported. Review the compiler’s dry run and requested privileges. Transitive grants, callbacks and dependencies with custom sources may require additional manifest edits. **Dependencies and Capabilities** lists explicit dependency paths and grants. Attach cached sources for this session from **Manage Packages**. Fetch them first if absent.

**Migrate Blood Compiler Version** uses the configured target compiler's bundled migrations. Blood 0.0.30 requires Linux or macOS for `blood rewrite`, including previews. Enter the original and target versions. Review the notes and source diff. Only supported text hunks within the selected package can be applied. File moves, cross-package rewrites and manual migration instructions require separate handling. Use Undo to revert the reviewed source edits. Run compiler checks and tests after upgrading dependencies.

### Moving a project to Blood 0.0.29 or 0.0.30

1. Open **Settings → Languages & Frameworks → Blood**. An unpinned project offers [Install Blood 0.0.30](screenshots/blood30-settings.png). Projects pinned to 0.0.29 can install that release directly. When upgrading a pinned project, select the target compiler executable and install its matching sources under **UI Previews**. On non-Windows ARM64 targets, Blood 0.0.30 requires upstream Clang 18+ or Apple Clang 17+.
2. In a trusted checkout, choose **Tools → Blood → Projects → Migrate Blood Compiler Version**. [Check both versions](screenshots/blood30-migration.png) and select **Preview Migration**. Blood Pro runs the selected compiler's rewrite command with `BLOOD_TOOLCHAIN=local` so an old checkout pin does not block the preview. Other commands retain normal pin checks.
3. If [Review Package Permissions](screenshots/blood30-permissions.png) opens, select an entry and choose **Go to Source**. Starting with 0.0.29, the official `crypto.awslc` package requires access to system randomness. Review the dependency or grant before adding `.Random` to its capabilities. Blood Pro never grants this access automatically. Review any older grant sources and removed backends too, then preview again.
4. Review the compiler's proposed edits and manual migration notes. Use `blood rewrite --pass ffi-links` to preview conversion of legacy FFI link sections. Review the package lockfile and rerun `blood load .`, `blood check`, `blood lint` and `blood test`. For any pre-upgrade package update in a trusted checkout, use `BLOOD_TOOLCHAIN=local blood pkg update` with the target compiler.

The [0.0.29 release notes](https://github.com/anomalyco/blood/releases/tag/v0.0.29) describe visibility changes to implementations and the new `@sealed` attribute. For functions that need `std.Log` or `std.sim.Log`, the test generator and **Provide isolated test services** quick fix use `std.Log.Sim` when the compiler catalog includes it. Run these tests natively. The VM can refuse host effects.

[Blood 0.0.30](https://github.com/anomalyco/blood/releases/tag/v0.0.30) also rejects rebinding a local while a view of its storage remains live. Use **Ownership and Borrows → Navigate compiler conflicts** to visit the reported source locations. Finish using the view before reassigning the local, or use a separate binding.

### Moving a project to Blood 0.0.28

In **Settings → Languages & Frameworks → Blood**, [select the 0.0.28 compiler](screenshots/blood28-settings.png). If the install button shows a pinned version, browse to the 0.0.28 executable. For UI previews, install the matching sources under **UI Previews**.

Choose **Tools → Blood → Projects → Migrate Blood Compiler Version**. [Check the current and target versions](screenshots/blood28-migration.png) and choose **Preview Migration**. The plugin uses the project pin when available. For an unpinned package, enter the version you are upgrading from. It checks the active package and enclosing workspace manifests smaller than 1 MiB before running the compiler.

If [Review Removed Backends](screenshots/blood28-backends.png) opens, select a row and choose **Go to Source**. Replace the official `crypto.openssl` and `tls.openssl` dependencies with `crypto.awslc` and `tls.awslc` respectively. Review matching grant paths, `Sys` and `Live` providers, and native FFI permissions. The TLS backend also requires `.Fs` and `.Random`. Recheck the migration after editing. The plugin leaves these permission decisions to you.

Review the [upstream migration sheet](https://github.com/anomalyco/blood/releases/download/v0.0.28/UPGRADE.md) for behavior changes and updates to exhaustive UI patterns. Review the lockfile after `blood pkg lock`. For an offline build, fetch locked native archives while connected using `blood pkg fetch`. Check project and external version pins separately and run `blood check`, `blood lint` and `blood test`.

### Moving a project to Blood 0.0.27

Open **Settings → Languages & Frameworks → Blood** and [select the 0.0.27 compiler](screenshots/blood27-settings.png). For UI previews, install the matching source archive under **UI Previews**. A pinned project can still select an older toolchain. The migration preview uses the selected binary directly.

Choose **Tools → Blood → Projects → Migrate Blood Compiler Version**. [Review both versions](screenshots/blood27-migration.png) and choose **Preview Migration**. Before running the rewrite, the plugin checks the active package and enclosing workspace for missing grant sources in manifests smaller than 1 MiB.

If [Review Grant Sources](screenshots/blood27-grants.png) opens, select a row and choose **Go to Source**. Match the grant’s source to the dependency. Use `source: .Blood` for official packages or `source: .Git { url: "…" }` with the matching optional repository path for Git packages. Review the dependency lock and capabilities, then run the preview again. Check external `.blood-version` pins separately.

If the project still pins 0.0.26, use the 0.0.27 binary with `BLOOD_TOOLCHAIN=local` for `blood pkg update` after fixing the grants. Review the [upstream migration sheet](https://github.com/anomalyco/blood/releases/download/v0.0.27/UPGRADE.md) for manual changes, including explicit TLS and crypto services, stricter ownership checks and the new `.Random` requirement for `bsqlite` and `sql.sqlite`. After a WebAssembly trap, choose **Reset** to start a new instance.

## Performance

Use **Benchmarks** to save a baseline and compare against it on the same target. Changes are percentages of median time. Select a row to see all counters. The latest comparison appears at matching benchmark declarations in the package. Select a VM report or one or two saved benchmark JSON records in a text file and choose **Explore Selected Blood Report**. When comparing two JSON Lines records, put the earlier one first. Instruction, allocation and copy counters depend on host support. **Profile Package** runs Blood’s native profiling commands, which may require a sampler. **Inspect Assembly** compares a function with the active source or its last assembly report. Choose **SIMD and bounds** to navigate from recognized packed operations, bounds symbols and traps to mapped project source. Use **Profile Package → Bounds and trap checks** for compiler evidence. Profiles execute project code.

## Applications

**UI Component Gallery** is a searchable list of compatible project views. Use the preview toolbar’s **Preview tools** menu to add saved sibling files from the same namespace, adjust the initial expression, compare three viewports or compile variants of explicit `ui.Theme.light()` and `ui.Theme.dark()` calls. The control inspector reads the browser accessibility mirror, highlights a selected control and locates a unique literal label. Choose **Pick a control** and click a visible control or use **Inspect layout and accessibility** with the keyboard. Edit a label only when one string matches in the current build. Rebuild to see the change. Esc cancels picking. The inspector cannot expose every painted element. Clock controls request virtual-time changes from Chromium. A rebuild resets runtime state.

Save a visual baseline, then compare images at the same window size, scale, variant and viewport. References stay in the IDE system directory. The comparison counts exact pixel differences, so fonts and animation can affect the result.

**HTTP Services** works on simple literal routes in the active file. Generate editable requests for localhost or an OpenAPI skeleton. Check parameters and replace placeholder types before use. Route changes affect the selected declaration and path. **Run Terminal UI** opens a PTY in the Run tool window. **WebAssembly** builds a new WASI executable or web module. Choose **Run in embedded browser** to load a self-contained package module up to 16 MiB. Call numeric exports, inspect results and see the first 64 bytes of exported memory. Add `n` to i64 arguments. Reset restarts the worker after a timeout. Modules with host imports list their requirements. The separate WASI and object inspection commands require local Wasmtime and wasm-objdump respectively. **C Interoperability** generates a header from exports and finds symbol text in project C or header files.

## Screenshots

These examples use the plugin in IntelliJ IDEA 2025.2 on macOS. The task and benchmark reports contain sample data for exploring the controls.

| Task | Standard window | Compact window |
| --- | --- | --- |
| Locate a possible move during a borrow | [Ownership](screenshots/ownership.png) | [Ownership](screenshots/ownership-small.png) |
| Follow an airlock counterexample | [Verification](screenshots/verification.png) | [Verification](screenshots/verification-small.png) |
| Find the winning task and cleanup | [Dark](screenshots/timeline.png) · [Light](screenshots/timeline-light.png) | [Timeline](screenshots/timeline-small.png) |
| Compare benchmark medians | [Dark](screenshots/bench.png) · [Light](screenshots/bench-light.png) | [Benchmarks](screenshots/bench-small.png) |
| Run an exported function | [WebAssembly](screenshots/module.png) | [WebAssembly](screenshots/module-small.png) |

[Inspect a switch and edit its label](screenshots/preview-control.png)
