# Blood plugins for IntelliJ IDEA

Reviewed 27 December 2026. [See the feature tables](comparison.md).

Blood Pro is a development preview. The other three versions are approved JetBrains Marketplace releases. We checked Blood Pro locally and reviewed the other authors’ listings and documentation. We did not run the other plugins. An omitted feature means we could not confirm it from those sources.

## Choosing a plugin

- **Blood Pro 2026.1.1 preview** supports IntelliJ Platform 2025.2 and newer. Choose it for cross-file signature changes, code formatting and LLDB debugging.
- **[Blood 0.1.0](https://plugins.jetbrains.com/plugin/37683-blood)** starts at 2025.3. It fits an editing workflow built around the official language server.
- **[Blood Language 1.146](https://plugins.jetbrains.com/plugin/37676-blood-language)** starts at 2026.2. It combines installed library navigation, usage counts and compiler feedback on save.
- **[bloodlines 1.1.1](https://plugins.jetbrains.com/plugin/37719-bloodlines)** starts at 2026.3. It offers native type inference and extraction without a running language server.

## Blood Pro

**Editing and navigation.** Blood Pro parses complete expressions and colors names by role. It understands contextual keywords and raw names, follows generic member chains and completes fields and enum variants. Inside nested string interpolation, you can complete, navigate and rename references. Local suggestions and documentation remain available during indexing.

Quick Documentation renders Markdown and shows the specialized type at the cursor. Find Usages, usage counts, symbol and class search, and call and type hierarchies help trace a declaration. Blood Pro also follows package paths and opens installed standard library signatures and definitions.

**Diagnostics and formatting.** Native syntax checks and inspections work alongside live diagnostics from the official Blood server through Red Hat LSP4IJ. You can enable lint checks on save. Reformat Code uses native style settings or a configured external formatter.

**Refactoring.** Rename checks whether a new name would collide with another declaration or change what a reference means. It handles shorthand fields and related implementations. Safe Delete checks usages of fields, parameters, companion functions and private declarations.

Introduce Variable can replace one expression or equivalent occurrences. Extract Function infers inputs, result types, required services and propagated failures. You can preview edits, and the compiler checks inferred effects. Change Signature updates callers across files and preserves `move` and `mut` with compiler validation. Other actions include Introduce Constant, Introduce Parameter, Inline, Move within a namespace and Extract Trait. Some operations are package-local. See [refactoring limits](verification.md#coverage-and-limits).

**Projects, tests and debugging.** The native wizard creates executables, libraries and workspaces. New files inherit a nearby namespace, falling back to the package or directory. Blood Pro detects the compiler, verifies its bootstrap download and offers to install a release pinned by the project.

Run programs, builds and compiler commands from the IDE. Gutter actions run named tests and properties and show recorded status. Test results link to source, compare values for supported equality failures and rerun failures by exact name. With `lldb-dap`, you can set conditional breakpoints, inspect watches and view summaries for common Blood types.

## Blood

**Editing and setup.** Blood highlights tokens and nested string interpolation, offers customizable colors and handles indentation, folding, paired quotes and brackets. New files start with the package namespace. These features work without a compiler.

**Language server.** In a trusted project, Blood detects an installed toolchain and starts `blood lsp` when the IDE supports JetBrains LSP. The server supplies diagnostics, hover information and navigation. The reviewed documentation does not establish native completion, refactoring, a test runner or debugging.

## Blood Language

**Editing and navigation.** Blood Language highlights code inside strings and resolves references there. It uses scopes, namespaces and simple types for completion, so some member lookups can be ambiguous. It supports Find Usages, usage counts, class and symbol search, and documentation with signatures, contracts and comments. It reads the installed standard library for completion, navigation and documentation.

**Diagnostics and refactoring.** Structural checks catch broken syntax as you edit. The plugin runs `blood check` on open or save. Rename checks conflicts and coordinates trait and service operations with implementations. Safe Delete shows usages first. The author documents indentation support and lists Reformat Code and Introduce Variable as unavailable.

**Projects and tests.** New files start with a namespace. Gutter actions run a program, one test or tests in a file and show test status. The results tree links to source and can rerun failures.

## bloodlines

**Editing and navigation.** The native parser handles full expressions, contextual keywords, raw identifiers and nested interpolation. Semantic colors distinguish declaration roles. Completion follows generic types and member chains and suggests fields and enum variants. A fallback project index supports work during indexing. Documentation includes Markdown and inferred types. You can search for usages, symbols and classes, and navigate through implementations. The plugin models built-in types and operations.

**Diagnostics and refactoring.** The editor reports syntax errors and duplicate declarations. Compiler errors appear during runs. Rename checks conflicts and handles shorthand fields, implementations and interpolated references. Safe Delete checks callers, usages and implementations. Extract Variable can replace equivalent expressions. Extract Function infers inputs, result types and `needs` and `fails` clauses.

**Projects and tests.** New files inherit a nearby namespace or the package name. The plugin detects the toolchain, offers installation of a pinned release and uses `blood new` for applications, libraries and workspaces. Run configurations cover programs, tests and compiler commands. You can run a `test`, a `prop`, a file or a directory, then follow source links, compare assertion values and rerun failures. The author documents indentation support and lists formatting and debugging as unavailable.

## Repository checks

Blood Pro parsed **7,105 files with zero syntax errors**. IntelliJ found no errors or warnings, including weak warnings, in the 14 files changed by the four renames. The parser sweep covered every file. The inspection results cover the edited files only.

- **Blood 0.0.23** contributed 6,135 files. Renaming `count_newlines` affected four files. The CSV package passed its compiler check and 45 tests before and after.
- **Bloodshot** contributed 890 files. Renaming `parse_frames` affected three files. The farm tool passed its compiler check and four selected tests before and after.
- **Thorn** contributed 37 files. Renaming `commit_id` affected four files. The workspace passed its compiler check with local dependencies before and after.
- **bpack** contributed 43 files. Renaming `archive_header` affected three files. The OCI library passed its compiler check and three tests before and after.

The same 52 selected tests passed in each run on Apple Silicon macOS. Full upstream application suites and cross-platform runs remain unverified. See the [exact revisions and reproduction commands](comparison.md#repository-checks).

## Sources

The detailed feature descriptions come from [Blood](https://github.com/mhartington/idea-blood#features), [Blood Language](https://github.com/jonnyzzz/ij-blood#features) and [bloodlines](https://github.com/SkanaviLabs/bloodlines/tree/f943b3ce2eb0cb4843066ff06a622cade72f0430#features). Blood Pro incorporates adapted Apache-licensed bloodlines code for its expression engine. See [attribution and changes](../THIRD_PARTY_NOTICES.md).
