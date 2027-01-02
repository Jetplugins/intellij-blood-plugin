# Blood Pro Changelog

## Unreleased

### Added

### Changed

### Fixed

## 2026.1.10 - 2027-01-03

### Fixed

- **Structure view.** When a declaration is incomplete and its first token is missing, the Structure tool window now shows a fallback icon.

## 2026.1.9 - 2027-01-02

### Changed

- **GitHub distribution.** You can now download the Blood Pro plugin ZIP from [GitHub Releases](https://github.com/Jetplugins/intellij-blood-plugin/releases). This release supports Blood 0.0.29 and 0.0.30.

### Fixed

- **Windows toolchains.** Install and detect the compiler in the official Windows ZIP and use its bundled standard library and package signatures for code completion.
- **Windows project paths.** Refactoring and UI previews now recognize the same project through short and long Windows paths. You can apply reviewed changes and select preview variants without reopening the project.

## 2026.1.8 - 2027-01-01

### Added

- **Blood 0.0.29 and 0.0.30 support.** Install Blood 0.0.30 or a project’s pinned 0.0.29 toolchain in Settings. Build UI previews with matching sources for either version.
- **Editor and testing.** Use completion for `@sealed` and generate isolated tests with `std.Log.Sim` when the compiler supports it.

### Changed

- **Migration review.** Find missing `.Random` permissions for `crypto.awslc` when migrating to 0.0.29 or 0.0.30. Jump to the dependency or grant before deciding whether to allow access.

### Fixed

- **Borrow diagnostics.** Go to the correct file and line even when the compiler includes an expression number before the source location.

## 2026.1.7 - 2026-12-31

### Added

- **Blood 0.0.28 support.** Install the compiler and matching UI preview sources in Settings. You can still preview projects using Blood 0.0.27, 0.0.26 and 0.0.23.
- **Migration to 0.0.28.** Find removed OpenSSL packages in dependencies and grant paths, jump to the affected lines, and review the AWS-LC replacements before changing permissions.

### Fixed

- **IntelliJ compatibility.** The test runner now loads on IntelliJ 2026.3. Editor navigation, refactoring, benchmark hints, WebAssembly tool lookup, licensing, and run and debug configurations use updated IntelliJ APIs while retaining support for IntelliJ 2025.2.
- **Toolchain installation.** Failed downloads no longer expose temporary download URLs in error messages.

## 2026.1.6 - 2026-12-30

### Added

- **Blood 0.0.27 support.** Install the compiler and matching UI preview sources in Settings. Browse the expanded package catalog and use the updated HTTP starter. UI previews still support Blood 0.0.26 and 0.0.23.
- **Migration preview.** Choose both compiler versions in one dialog. When upgrading to 0.0.27, review grants missing a source in your package or workspace and jump to each entry before migrating.
- **Ownership and effects.** See how long a view may borrow a value and jump to a possible conflicting move. Inspect effects at calls and apply quick fixes for missing effects, out-of-range integers and missing enum cases.
- **Interactive UI editing.** Pick a control in a running Blood UI preview, inspect its properties and update its label in source when the match is unique.
- **Testing and verification.** Generate tests with isolated filesystem and clock providers, compare property test inputs and save a reduced failure as a regression test. Follow VM task events, replay verification paths, compare reports and see which functions and tests a change may affect.
- **Performance tools.** See benchmark changes beside declarations, compare runs with a baseline and inspect counters for the selected row. Follow SIMD instructions and bounds checks back to source.
- **WebAssembly and examples.** Call local WebAssembly exports and inspect memory in the IDE. Try six editable, runnable examples in Scratch Files and Examples.

### Changed

- Refresh completion and navigation for derived members when opening or saving files in trusted packages.
- Keep benchmark timing columns visible in narrow windows.

### Fixed

- Parse multiline fallback expressions after `??` and omit service parameter defaults from generated layer methods.
- Stop calls to a WebAssembly instance after a trap. Choose **Reset** to start a fresh instance.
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
