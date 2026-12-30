# Blood Pro  /  Marketplace screenshots

## Suggested upload order

Use one layout per feature. The recommended ZIP contains these seven annotated PNGs in order.

1. `01-control-project.png`\
   Pick a switch in the live preview and update its label in Blood source.
2. `02-ownership-focus.png`\
   Trace a borrow from its declaration to the last use of the view.
3. `03-grants-focus.png`\
   Find missing grant sources before migrating to Blood 0.0.27.
4. `04-trace-project.png`\
   Follow task creation, cancellation and cleanup in a saved VM trace.
5. `05-proof-focus.png`\
   Step through a failed airlock check in Verification Explorer.
6. `06-bench-focus.png`\
   Compare medians against a baseline and inspect P95 timings.
7. `07-wasm-project.png`\
   Run an exported Blood function and inspect module memory without leaving the IDE.

## Capture notes

Captured in IntelliJ IDEA Ultimate 2025.2 on macOS with the local Blood Pro 2026.1.5 development build at 689b3a0 and Blood 0.0.27. These features are unreleased. Publish the screenshots with a matching plugin release.

The VM trace, verification witness and benchmark records are examples. The timings illustrate how the comparison works. The WebAssembly module was compiled locally and the preview ran with WebGPU.

The raw PNGs are native 2560 × 1600 captures. The annotated PNGs place the same image at full resolution inside a 3200 × 2000 layout.
