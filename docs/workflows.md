# Working with Blood Pro

Open a source file in a trusted package and use **Tools → Blood**. The active package determines where compiler commands run. Choose a compiler in **Settings → Languages & Frameworks → Blood**. The plugin disables automatic toolchain installation and uses offline mode for local analysis. Package operations that may contact hosts prompt first. Review code before running it, including benchmarks, documentation examples and preview initializers.

## Start with the tools you have

- **Language Guide** reads the topics shipped with the configured toolchain.
- **Scratch Files and Examples** creates an editable temporary tab. Run a standalone program, select an expression such as `2u64 + 3u64`, or run a self-contained fenced Blood example. Short results appear beside the caret. The temporary program runs separately from the current package. Save anything you want to keep.
- **New Project → Blood** adds a command-line program, a property test, a native window and an HTTP service. The last two templates target Blood 0.0.26 and require external packages. Review the generated manifest before fetching packages. The UI template allows native callbacks. The HTTP template grants services access to the network and file system and serves on port 8080 when started.

## Code

- Click a supported `@derive` gutter icon or choose **Show Generated Code**. The first invocation opens a read-only snapshot. Repeating after a change compares it with the previous expansion. Re-expand after edits. The latest inspected snapshots supply completion and navigation for unique type-qualified functions. **Find Compiler Usages** accepts a qualified binding. The compiler may omit references without a source location.
- **Ownership and Borrows** navigates compiler-reported locations. The uses list follows the selected binding in one file. It labels explicit `move` and `mut` operations. It cannot infer every live borrow. Select an identifier to preview a clone.
- **Typed Effects** follows resolved calls. Add, remove or propagate simple clauses through package callers. Select code to wrap it in test providers or `try`. The preview checks edits with the configured compiler. Review storage access, error handling and the intended authority of callers before applying.
- **Refinement Constraints** lists local type predicates. Selecting a predicate with an expression highlighted proposes a checked conversion.
- **Generate Blood Code** creates editable scaffolding for a derive, simple enum match, single-line service operations, a function test or a headless UI test for free draw and handler functions. Supply the assertion and component key path. Complete any missing behavior before use.
- Click a swatch beside a literal `ui.Color` with four floating-point channels from zero to one to edit it.

## Testing

1. Run a named property from the gutter. In the test output, inspect the seed, probe count, original token and reduced token when available.
2. Open **Testing → Property Tests and Replay**. Pick a case from the most recent failure report. Replay the original or reduced case, trace the reduced case or save it as a run configuration. Replay tokens are specific to the test and can become invalid after changes.
3. **VM Execution Timeline** shows the history the VM returned for one exact test or token. Frames may omit source locations. Events do not provide complete native thread timing.
4. **Verification Explorer** reads selected text or output from one test. Print `Spec.format_proof` to expose verdicts and numbered transitions. Follow recorded steps, or open a Mermaid diagram in Markdown. Diagram rendering needs a compatible Markdown renderer. A bounded or sampled result is never treated as proof.
5. **Compilation and Test Impact** reports compiler counters and optionally runs the package tests using Blood’s verdict cache. The results distinguish cached and uncached cases.

## Projects

**Manage Packages** uses the compiler’s offline catalog on 0.0.26. On earlier versions use the direct name or source option where supported. Review the compiler’s dry run and requested privileges. Transitive grants, callbacks and dependencies with custom sources may require additional manifest edits. **Dependencies and Capabilities** lists explicit dependency paths and grants. Attach cached sources for this session from **Manage Packages**. Fetch them first if absent.

**Migrate Compiler Version** uses the configured target compiler's bundled migrations. Enter the original and target versions. Review the notes and source diff. Only supported text hunks within the selected package can be applied. File moves, cross-package rewrites and manual migration instructions require separate handling. Use Undo to revert the reviewed source edits. Run compiler checks and tests after upgrading dependencies.

## Performance

Use **Benchmarks** to save a baseline and compare against it on the same target. Changes are percentages of median time. Instruction, allocation and copy counters depend on host support. **Profile Package** runs Blood’s native profiling commands, which may require a sampler. **Inspect Assembly** compares a function with the active source or its last assembly report. Profiles execute project code.

## Applications

**UI Component Gallery** is a searchable list of compatible project views. Use the preview toolbar’s **Preview tools** menu to add saved sibling files from the same namespace, adjust the initial expression, compare three viewports or compile variants of explicit `ui.Theme.light()` and `ui.Theme.dark()` calls. The control inspector reads the browser accessibility mirror, highlights a selected control and locates a unique literal label. It cannot expose every painted element. Clock controls request virtual-time changes from Chromium. A rebuild resets runtime state.

Save a visual baseline, then compare images at the same window size, scale, variant and viewport. References stay in the IDE system directory. The comparison counts exact pixel differences, so fonts and animation can affect the result.

**HTTP Services** works on simple literal routes in the active file. Generate editable requests for localhost or an OpenAPI skeleton. Check parameters and replace placeholder types before use. Route changes affect the selected declaration and path. **Run Terminal UI** opens a PTY in the Run tool window. **WebAssembly** builds a new WASI executable or web module. Running and inspecting existing modules require local Wasmtime and wasm-objdump respectively. **C Interoperability** generates a header from exports and finds symbol text in project C or header files.
