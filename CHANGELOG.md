# Blood Pro Changelog

## [Unreleased]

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
