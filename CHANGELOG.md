# Blood Pro Changelog

## [Unreleased]

### Added
- Add a native expression parser and generic type inference alongside the navigation grammar, including contextual names and nested interpolation.
- Check for capture during rename and extend safe deletion to fields, parameters and companion functions.
- Infer captures and effects when extracting functions, and preview equivalent occurrences for Introduce Variable.
- Show types at usage, inherit nearby namespaces, and offer the release pinned in the project manifest.
- Run property tests by exact name, navigate from test results and show recorded test status in the gutter.
- Create Blood files from a namespace-aware template. Continue documentation comments, pair quotes and customize the Blood color scheme.
- Browse declarations in File Structure and breadcrumbs, see usage counts in Code Vision and navigate indexed project symbols and types.
- Complete generic fields and enum variants, and resolve service operations, explicit trait methods and names inside nested string interpolation.
- Rename shorthand fields independently from their values, coordinate operation renames across implementations and extract simple calls with compiler-checked effects.
- Open a comparison view for supported failed equality assertions in the Blood test runner.
