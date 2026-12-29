# Third-party notices for Blood Pro

This distribution includes adaptations of the following sources. The paths in the last column are relative to `src/main/kotlin/dev/jetplugins/blood`. Each modified file identifies its origin. Original terms and notices are preserved under `META-INF/licenses` in the plugin JAR and [in the source tree](src/main/resources/META-INF/licenses).

| Source and revision | Terms and attribution | Adaptation |
| --- | --- | --- |
| [Blood by Mike Hartington](https://github.com/mhartington/idea-blood/blob/17cd8d476f48dde105f5474ea194298461ec5ebb/src/main/kotlin/dev/mhartington/blood/NewBloodFileAction.kt) | MIT, copyright (c) 2026 Mike Hartington. See `idea-blood/LICENSE`. | `NewBloodFileAction.kt` uses Blood Pro’s file type, template and package namespace lookup. |
| [Blood Language by Eugene Petrenko](https://github.com/jonnyzzz/ij-blood/blob/6299532beac3d8f4848469e8bd8ad95b066445dad632235e4e6dfb0ccf900c5c/src/main/kotlin/com/jonnyzzz/blood/features/UsageCounts.kt) | Apache License 2.0, copyright 2026 Eugene Petrenko. See `ij-blood/LICENSE.md` and `ij-blood/NOTICE.md`. | `UsageCounts.kt` integrates reference counts with Blood Pro PSI and IntelliJ Platform 252 Code Vision. |
| [bloodlines by Skanavi](https://github.com/SkanaviLabs/bloodlines/blob/e7d3bd6719c3cdfa125834490d5574153629d5b9/src/main/kotlin/org/bloodlang/intellij/editor/BloodEnterHandler.kt) | Apache License 2.0, copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi. See `bloodlines/LICENSE` and `bloodlines/NOTICE`. | `NativeEditing.kt` adapts Enter handling for our lexer and indentation settings. |

## Native expression analysis

The Kotlin files in `vendor/bloodlines` are derived from [bloodlines 1.1.1 at f943b3ce2eb0cb4843066ff06a622cade72f0430](https://github.com/SkanaviLabs/bloodlines/tree/f943b3ce2eb0cb4843066ff06a622cade72f0430/src/main/kotlin/org/bloodlang/intellij). Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi. Apache License 2.0. The original `bloodlines/LICENSE` and `bloodlines/NOTICE` apply.

These files retain the upstream relative paths and carry modification notices. They cover lexing, parsing, syntax trees, indexing, resolution, inference, completion, usage search, rename conflicts, safe deletion and extraction. JetPlugins moved them to a private package, adapted them to the 252 APIs and a second PSI root on Blood Pro documents, and exposed proposed edits for Blood Pro’s preview and compiler validation. No bloodlines binary or plugin registration is used.

## Blood UI

The samples in `samples/ui` adapt the switches, checklist and field examples from [Blood 0.0.23](https://github.com/anomalyco/blood/tree/v0.0.23). The preview builder implements the staging steps in `tools/ui-preview` in Kotlin. The optional runtime uses version-matched Blood sources, generated Wasm exports and the browser host from `pkg/ui/web/js`. The adapter specializes model names and callbacks and can force Canvas rendering. Copyright (c) 2026 Anomaly. See the [MIT license](samples/ui/LICENSE) and the matching notice in `META-INF/licenses/blood-ui/LICENSE`.

## Test data

The 15 Blood examples in [src/test/testData/blood](src/test/testData/blood) are from [the Blood Language test corpus](https://github.com/jonnyzzz/ij-blood/tree/6299532beac3d8f4848469e8bd8ad95b066445dad632235e4e6dfb0ccf900c5c/src/test/testData/blood). Copyright (c) 2026 Anomaly. The [MIT license](src/test/testData/blood/LICENSE) accompanies these files. They are excluded from the plugin.

## Tooling and licensing

The public license verification trust anchors in `jetbrains-licensing.pem` come from the [JetBrains Marketplace licensing example](https://github.com/JetBrains/marketplace-makemecoffee-plugin/blob/master/src/main/java/com/company/license/CheckLicense.java). The Kotlin verifier follows the protocol in the [JetBrains Marketplace documentation](https://plugins.jetbrains.com/docs/marketplace/add-marketplace-license-verification-calls-to-the-plugin-code.html).

Blood Pro uses JetBrains IntelliJ Platform and Grammar-Kit, and depends on Red Hat LSP4IJ (https://github.com/redhat-developer/lsp4ij). Blood (https://github.com/anomalyco/blood) and LLDB are external tools. The Blood installer downloads an unmodified release with its license and third-party notices. The sample is adapted from blood new.
