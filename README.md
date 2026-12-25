# Blood Pro

Kotlin plugin for Blood on IntelliJ Platform 2025.2 and newer. Requires Red Hat LSP4IJ. This is a development preview targeting Blood 0.0.23.

Open `samples/hello` as a trusted project. In **Settings → Languages & Frameworks → Blood**, select a compiler or install the checksum-pinned distribution. The plugin discovers installations under ~/.blood/bin and on PATH. The official language server runs through `blood lsp`.

Use **Run → Edit Configurations → Blood** for commands including run, build, test, lint and pkg. Use **Reformat Code** with native formatting or configure a stdin/stdout formatter. LLDB debugging requires an adapter supporting --connection and a package entry point.

## Development

Use JDK 21 and JDK 25 for the UI Driver process. Run `./gradlew check verifyPluginStructure`, `./gradlew integrationTest` and `./gradlew verifyPlugin`. Launch the development sandbox with `./gradlew runIde`. Protected commercial artifacts are built by `./gradlew buildPlugin`. The Marketplace product code is provisional. Do not distribute test fixtures.
