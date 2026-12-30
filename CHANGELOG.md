# Blood Pro Changelog

## Unreleased

### Added

- Install Blood 0.0.27, build matching UI previews and browse the expanded package catalog. Migration checks help locate grants missing their package source.
- Visualize local view lifetimes, navigate possible ownership conflicts and see typed effects at calls. Apply quick fixes for missing effects, simple integer constraints and missing enum cases.
- Generate tests with isolated filesystem and clock providers. Compare property draws, trace reduced cases from test output and turn a supported failure into a regression test.
- Step through VM task events, play verification witnesses, compare consecutive reports and estimate affected functions and tests.
- Pick a rendered control to inspect its properties and edit an unambiguous source label. Run local WebAssembly exports in the embedded browser.
- Follow SIMD operations and bounds symbols to source, see benchmark changes beside declarations and run six editable playground examples.

### Changed

- Refresh derived member completion and navigation on open and save in trusted packages. Reuse resolved effect summaries and function ownership during highlighting.
- Keep benchmark timing columns visible in compact windows and show additional counters for the selected row.

### Fixed

- Parse multiline fallbacks after `??`, omit service parameter defaults from generated layer methods and include sources in HTTP starter grants.
- Require a fresh WebAssembly instance after a trap. Use Reset to continue.
- Read ordinary benchmark output as well as saved baselines.

## 2026.1.5 - 2026-12-30

### Fixed

- Pause automatic retries after a Blood language server launch failure. Use the editor banner to view recent errors, change settings or retry.
- Cache repeated toolchain searches, including unsuccessful searches. On NixOS, automatic detection checks PATH before downloaded compilers.

## 2026.1.4 - 2026-12-29

### Added

- **Tools → Blood.** Search the installed guide, run scratch programs and documentation examples, and start command-line, UI, HTTP or property-testing projects from New Project.
- **Property tests and verification.** Replay original and reduced failures, save a replay configuration, run a seed or a timed fuzz session, inspect VM events and step through printed verification witnesses.
- **Code insight.** Open generated implementations from the derive gutter, compare expansions and follow compiler-reported usages. Explore borrow conflicts, review typed effect changes, inspect refinement constraints and generate code from declarations.
- **Packages and upgrades.** Browse the offline package catalog on Blood 0.0.26, review dependency edits and capabilities, attach cached sources and inspect compiler migration diffs before applying supported changes.
- **UI preview tools.** Browse components, include sibling files, edit initial state, compare viewport sizes and palettes, inspect accessible controls and compare screenshots with a local baseline.
- **Performance.** Run benchmarks from the gutter, save and compare baselines, inspect assembly and open profiling, incremental compilation and test reuse reports.
- **Application development.** Generate HTTP requests and OpenAPI skeletons, review route parameters, launch terminal applications, build WebAssembly modules and generate C headers. Some actions require additional local tools.

### Changed

- Changing a running preview’s viewport preserves its current state. Rebuilding still resets it.

## 2026.1.3 - 2026-12-29

### Added

- **Interactive Blood UI previews.** Click the gutter icon beside a supported view or choose **Alt+Enter → Preview Blood UI**. Interact with the running view alongside its source, or switch to a full-width preview.
- **Preview different states and sizes.** Define initial states in `blood-pro-ui.toml`, switch between them, and try preset or custom viewport dimensions. Use the camera button to save a PNG.
- **Rebuild while editing.** Rebuild on demand or enable rebuild on save. If compilation fails, the last working preview stays visible alongside the compiler output.
- **Set up previews** under **Settings → Languages & Frameworks → Blood → UI Previews**. Install the matching UI sources for Blood 0.0.23 or 0.0.26 and configure `wasm-ld` from LLVM 23. Embedded previews support self-contained, single-file views and require a JetBrains Runtime with JCEF.

## 2026.1.2 - 2026-12-29

### Fixed

- Reduce memory use in large Blood projects when highlighting code, navigating to declarations and opening completion suggestions.
- Show suggestions faster in large namespaces, especially after typing a dot. Type part of a name to search the entire namespace.
- Speed up highlighting in large files with repeated names and unused local variables.
- Refresh Code Vision usage counts faster when the project has not changed.
- Keep the Blood language server running when only formatter, debugger or lint settings change.

## 2026.1.1

### Added

- **Projects and toolchains.** Create executables, libraries and workspaces from the project wizard. New files inherit a nearby namespace or use the package name. Detect a local compiler, install Blood 0.0.23 or request the version pinned in the root manifest.
- **Editing and completion.** Parse full expressions and customize colors for names by role. Continue `///` comments and pair quotes automatically. Complete members through generic types, suggest enum variants and follow references inside nested string interpolation. Local completion and documentation remain available during indexing.
- **Navigation.** Browse File Structure and breadcrumbs, find usages across files, follow call and type hierarchies and open installed library definitions. See usage counts in Code Vision, signatures in Parameter Info and inferred types in Quick Documentation.
- **Diagnostics and formatting.** Combine native syntax checks and inspections with Blood language server diagnostics through Red Hat LSP4IJ. Enable saved-file lint checks, apply quick fixes and reformat with native settings or an external formatter.
- **Rename and Safe Delete.** Detect when a rename would change which declaration a name refers to. Rename shorthand fields independently of their values and coordinate trait and service operations with their implementations. Check uses of fields, parameters and companion functions before deletion.
- **Extraction and signature changes.** Extract functions with inferred inputs, result types and service and failure clauses. Introduce a variable for one or several equivalent expressions. Preview parameter changes and updates to callers across files. The compiler checks edits that require ownership or effect validation.
- **Other refactorings.** Introduce constants and parameters, inline eligible variables and functions, move declarations within a namespace and extract traits from eligible companion methods.
- **Running and testing.** Run programs, named tests and properties from the gutter. See recorded test status, jump to source from the test tree, compare values for supported equality failures and rerun failed tests by exact name.
- **Debugging.** Launch programs through LLDB DAP, set conditional breakpoints, step across files and inspect watches with summaries for common scalar and container types.

### Fixed

- Prevent false syntax errors on qualified names such as `std.test`, contextual identifiers, multiline strings, function types and macro splices.
- Preserve qualified standard library types such as `std.sys.IoError` when extracting a function that propagates a failure.
- Avoid repeatedly scanning unrelated declarations during highlighting and skip language server startup when the project directory no longer exists.
