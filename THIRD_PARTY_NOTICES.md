# Third-party components

The public license verification trust anchors in `jetbrains-licensing.pem` come from the [JetBrains Marketplace licensing example](https://github.com/JetBrains/marketplace-makemecoffee-plugin/blob/master/src/main/java/com/company/license/CheckLicense.java). The Kotlin verifier follows the protocol in the [JetBrains Marketplace documentation](https://plugins.jetbrains.com/docs/marketplace/add-marketplace-license-verification-calls-to-the-plugin-code.html).

Blood Pro uses JetBrains IntelliJ Platform and Grammar-Kit, and depends on Red Hat LSP4IJ (https://github.com/redhat-developer/lsp4ij). Blood (https://github.com/anomalyco/blood) and LLDB are external tools. The Blood installer downloads an unmodified release with its license and third-party notices. The sample is adapted from blood new.
