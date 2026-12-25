import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.intellij.platform.gradle.tasks.BuildPluginTask
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import java.time.Duration
plugins {
    id("org.jetbrains.intellij.platform.grammarkit")
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}
val proguardTools = configurations.create("proguardClasspath")
val bloodLsp4ijVersion = providers.gradleProperty("lsp4ijVersion")
kotlin {
    jvmToolchain(21)
    compilerOptions {
        // IntelliJ 2025.2 reads coroutine debug metadata version 1.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2)
        jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY)
    }
}
dependencies {

    add(proguardTools.name, "com.guardsquare:proguard-base:7.10.0")
    testImplementation("junit:junit:4.13.2")
    intellijPlatform {
        intellijIdeaCommunity("2025.2")
        bundledModule("intellij.platform.coverage")
        bundledModule("intellij.platform.coverage.agent")
        bundledModule("intellij.spellchecker")
        plugin("com.redhat.devtools.lsp4ij:${bloodLsp4ijVersion.get()}")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier(providers.gradleProperty("blood.verify.cli.version").orElse("1.411"))
    }
}
intellijPlatform {
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        channels = providers.environmentVariable("PUBLISH_CHANNEL")
            .map { value -> value.split(',').map(String::trim).filter(String::isNotEmpty) }
            .orElse(listOf("default"))
        hidden = providers.environmentVariable("PUBLISH_HIDDEN").map(String::toBoolean).orElse(false)
    }
    // Share downloaded IDEs across plugin builds; keep sandboxes project-local.
    caching.ides {
        enabled = true
        path = rootProject.layout.projectDirectory.dir("../cache")
    }

    pluginVerification {
        failureLevel.set(
            listOf(
                VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
                VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
                VerifyPluginTask.FailureLevel.DEPRECATED_API_USAGES,
                VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
                VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
                VerifyPluginTask.FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
            ),
        )
        ides {
            val productTypes = mapOf(
                "IU" to IntelliJPlatformType.IntellijIdeaUltimate,
                "CL" to IntelliJPlatformType.CLion,
                "PY" to IntelliJPlatformType.PyCharmProfessional,
                "GO" to IntelliJPlatformType.GoLand,
                "RM" to IntelliJPlatformType.RubyMine,
            )
            val product = providers.gradleProperty("blood.verify.product").orNull
            val localPath = providers.gradleProperty("blood.verify.path").orNull
            if (localPath != null) {
                local(file(localPath))
            } else if (product == null) {
                current()
            } else {
                val type = productTypes.getValue(product)
                val version = providers.gradleProperty("blood.verify.version").getOrElse("2025.2")
                if (version == "latest") {
                    latest {
                        types.set(listOf(type))
                        channels.set(listOf(ProductRelease.Channel.RELEASE))
                    }
                } else {
                    create(type, version)
                }
            }
        }
    }
    pluginConfiguration {
        id = "dev.jetplugins.blood"
        name = "Blood Pro"
        changeNotes = provider {
            changelog.renderItem(
                (changelog.getOrNull(project.version.toString()) ?: changelog.getUnreleased())
                    .withHeader(false).withEmptySections(false),
                org.jetbrains.changelog.Changelog.OutputType.HTML,
            )
        }
        productDescriptor {
            code = providers.gradleProperty("pluginProductCode")
            releaseDate = providers.gradleProperty("pluginReleaseDate")
            releaseVersion = providers.gradleProperty("pluginReleaseVersion")
        }
        ideaVersion { sinceBuild = "252" }
    }
}
tasks.named<VerifyPluginTask>("verifyPlugin") {
    // Keep extracted/dependency caches local to this project, with an override for
    // clean-cache reproduction of Marketplace dependency-resolution reports.
    val verifierHome = providers.gradleProperty("blood.verify.home")
        .map { file(it).absolutePath }
        .getOrElse(layout.buildDirectory.dir("plugin-verifier-home").get().asFile.absolutePath)
    jvmArgs("-Dplugin.verifier.home.dir=$verifierHome")
}
changelog {
    version.set(project.version.toString())
    groups.set(listOf("Added", "Changed", "Fixed"))
}
tasks.patchChangelog {
    // Existing versioned notes are authoritative; publishPlugin also depends on this task.
    onlyIf { project.changelog.getOrNull(project.version.toString()) == null }
}
tasks.test {
    systemProperty("java.awt.headless", "true")
    systemProperty("idea.log.path", layout.buildDirectory.dir("test-logs").get().asFile.absolutePath)
    if (providers.gradleProperty("realTools").orNull == "true") {
        // These tests provision executables outside the test report outputs. Cached
        // results cannot recreate those runtimes on a fresh CI runner.
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
        include("**/BloodRealToolsTest*", "**/BloodRealDebuggerTest*", "**/BloodRealFormatterTest*", "**/BlooduRealToolsTest*", "**/BloodRealWorkflowTest*", "**/BloodBustedRealTest*")
        reports.junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/realTools"))
        reports.html.outputLocation.set(layout.buildDirectory.dir("reports/tests/realTools"))
    }
    else exclude("**/BloodRealToolsTest*", "**/BloodRealDebuggerTest*", "**/BloodRealFormatterTest*", "**/BlooduRealToolsTest*", "**/BloodRealWorkflowTest*", "**/BloodBustedRealTest*")
}

// Use the same release safeguards as Swift Pro: descriptor-driven keep rules,
// reflective state graphs, byte-for-byte resource checks and final-ZIP validation.
val pluginProgramJars = files(tasks.composedJar.flatMap { it.archiveFile })
val externalRuntime = configurations.runtimeClasspath
val generatePluginKeepRules = tasks.register<GeneratePluginKeepRulesTask>("generatePluginKeepRules") {
    programJars.from(pluginProgramJars)
    keepRules.set(layout.buildDirectory.file("generated/proguard/entry-points.pro"))
}
val verifyProductDescriptor = tasks.register<VerifyPluginProductDescriptorTask>("verifyProductDescriptor") {
    group = "verification"
    description = "Verify active paid-product metadata and its match to the plugin version"
    dependsOn(tasks.patchPluginXml)
    pluginXml.set(layout.buildDirectory.file("tmp/patchPluginXml/plugin.xml"))
}
val verifyMarketplaceDependencies = tasks.register<VerifyMarketplaceDependencyTask>("verifyMarketplaceDependencies") {
    group = "verification"
    description = "Require a publicly installable LSP4IJ release on the supported and regression IDE builds"
    pluginId.set("com.redhat.devtools.lsp4ij")
    minimumVersion.set(bloodLsp4ijVersion)
    ideBuilds.set(listOf("IU-252.23892.409"))
    report.set(layout.buildDirectory.file("reports/marketplace/dependencies.txt"))
}
val obfuscatePluginJar = tasks.register<ObfuscatePluginJarTask>("obfuscatePluginJar") {
    group = "build"
    description = "Obfuscate Blood Pro implementation classes without shrinking resources"
    proguardClasspath.from(proguardTools)
    programJars.from(pluginProgramJars)
    mainJar.set(tasks.composedJar.flatMap { it.archiveFile })
    libraryClasspath.from(configurations.compileClasspath)
    rules.set(layout.projectDirectory.file("proguard-rules.pro"))
    generatedRules.set(generatePluginKeepRules.flatMap { it.keepRules })
    javaHome.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
        .map { it.metadata.installationPath.asFile.absolutePath })
    outputJar.set(layout.buildDirectory.file("obfuscated/${project.name}-${project.version}.jar"))
    reports.set(layout.buildDirectory.dir("outputs/proguard"))
}
val verifyObfuscation = tasks.register<VerifyPluginObfuscationTask>("verifyObfuscation") {
    group = "verification"
    description = "Verify stable descriptor classes, members, resources and effective obfuscation"
    programJars.from(pluginProgramJars)
    protectedJar.set(obfuscatePluginJar.flatMap { it.outputJar })
    mapping.set(obfuscatePluginJar.flatMap { it.reports.file("mapping.txt") })
    mustObfuscateClasses.set(listOf(
        "dev.jetplugins.blood.ScopeResolver",
    ))
    report.set(layout.buildDirectory.file("reports/obfuscation/verification.txt"))
}
tasks.named<PrepareSandboxTask>("prepareSandbox") {
    pluginJar.set(obfuscatePluginJar.flatMap { it.outputJar })
    dependsOn(verifyObfuscation)
}
tasks.named<BuildPluginTask>("buildPlugin") {
    dependsOn(verifyProductDescriptor, verifyObfuscation, verifyMarketplaceDependencies)
    val protectedJar = obfuscatePluginJar.flatMap { it.outputJar }
    doLast { verifyProtectedDistribution(archiveFile.get().asFile, protectedJar.get().asFile, externalRuntime.get().files) }
}
val verifyPluginDistribution = tasks.register<VerifyPluginDistributionTask>("verifyPluginDistribution") {
    group = "verification"
    description = "Verify the final ZIP contains commercial metadata and only the verified protected plugin"
    pluginArchive.set(tasks.named<BuildPluginTask>("buildPlugin").flatMap { it.archiveFile })
    protectedJar.set(obfuscatePluginJar.flatMap { it.outputJar })
    runtimeJars.from(externalRuntime)
    report.set(layout.buildDirectory.file("reports/obfuscation/distribution.txt"))
}
tasks.check {
    dependsOn("verifyPluginProjectConfiguration", verifyProductDescriptor, verifyObfuscation, verifyPluginDistribution)
}

// Local development/test fixtures are never inputs to buildPlugin or publishing.
val prepareDevelopmentPluginJar = tasks.register<PrepareDevelopmentPluginJarTask>("prepareDevelopmentPluginJar") {
    mainJar.set(tasks.composedJar.flatMap { it.archiveFile })
    outputJar.set(layout.buildDirectory.file("development-plugin/${project.name}-${project.version}.jar"))
}
tasks.named<PrepareSandboxTask>("prepareSandbox_runIde") {
    pluginJar.set(prepareDevelopmentPluginJar.flatMap { it.outputJar })
}
val prepareObfuscatedDevelopmentPluginJar = tasks.register<PrepareDevelopmentPluginJarTask>("prepareObfuscatedDevelopmentPluginJar") {
    dependsOn(verifyObfuscation)
    mainJar.set(obfuscatePluginJar.flatMap { it.outputJar })
    outputJar.set(layout.buildDirectory.file("development-plugin-obfuscated/${project.name}-${project.version}.jar"))
}
intellijPlatformTesting.runIde.register("runIdeObfuscated") {
    prepareSandboxTask {
        pluginJar.set(prepareObfuscatedDevelopmentPluginJar.flatMap { it.outputJar })
        dependsOn(verifyProductDescriptor, verifyObfuscation)
    }
}
val prepareObfuscatedUiTestPlugin = tasks.register<PrepareObfuscatedUiTestPluginTask>("prepareObfuscatedUiTestPlugin") {
    dependsOn(verifyPluginDistribution)
    pluginArchive.set(tasks.named<BuildPluginTask>("buildPlugin").flatMap { it.archiveFile })
    protectedJar.set(obfuscatePluginJar.flatMap { it.outputJar })
    outputArchive.set(layout.buildDirectory.file("ui-test-plugin/blood-pro-obfuscated-ui-test.zip"))
}

val bloodDriverVersion=providers.gradleProperty("blood.ui.sdk").getOrElse("262.10968.63")
val integrationTestSourceSet = sourceSets.create("integrationTest")
configurations.named("integrationTestImplementation") { extendsFrom(configurations.testImplementation.get()) }
dependencies {
    intellijPlatform { testFramework(TestFrameworkType.Starter, version = bloodDriverVersion, configurationName = "integrationTestImplementation") }
    add("integrationTestImplementation", "com.jetbrains.intellij.tools:ide-starter-product-idea-ultimate:$bloodDriverVersion")
    add("integrationTestImplementation", "com.jetbrains.intellij.tools:ide-starter-product-clion:$bloodDriverVersion")
    add("integrationTestImplementation", "com.jetbrains.intellij.tools:ide-starter-product-pycharm:$bloodDriverVersion")
    add("integrationTestImplementation", "com.jetbrains.intellij.tools:ide-starter-product-goland:$bloodDriverVersion")
    add("integrationTestImplementation", "com.jetbrains.intellij.tools:ide-starter-product-rubymine:$bloodDriverVersion")
    add("integrationTestImplementation", "org.junit.jupiter:junit-jupiter:6.1.3")
    add("integrationTestRuntimeOnly", "org.junit.platform:junit-platform-launcher:6.1.3")
    add("integrationTestImplementation", "org.kodein.di:kodein-di-jvm:7.33.0")
    if(!bloodDriverVersion.startsWith("263."))add("integrationTestImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.11.0")
}
if(bloodDriverVersion.startsWith("263."))configurations.matching {it.name.startsWith("integrationTest")}.configureEach {
    // 263 Starter uses JetBrains' coroutine fork (runBlockingK); do not shadow it with Maven Central's fork.
    exclude(group="org.jetbrains.kotlinx",module="kotlinx-coroutines-core-jvm")
}
fun org.gradle.api.tasks.testing.Test.configureBloodUiDriver() {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) })
    // 263 Starter loads MultiRoutingFsPath when extracting Linux IDE archives.
    // Its BasicFileAttributesHolder interface is in this JDK-internal package.
    jvmArgs("--add-exports=java.base/sun.nio.fs=ALL-UNNAMED")
    inputs.file(prepareObfuscatedUiTestPlugin.flatMap { it.outputArchive })
    inputs.property("debug", providers.environmentVariable("BLOOD_DEBUG_TEST").orElse("false"))
    inputs.property("gallery", providers.environmentVariable("BLOOD_SCREENSHOTS").orElse("false"))
    outputs.upToDateWhen { false }
    dependsOn(prepareObfuscatedUiTestPlugin)
    testClassesDirs = integrationTestSourceSet.output.classesDirs
    classpath = integrationTestSourceSet.runtimeClasspath
    useJUnitPlatform()
    systemProperty("blood.test.ide.product", providers.gradleProperty("blood.ui.product").getOrElse("IU"))
    systemProperty("blood.test.obfuscated", "true")
    systemProperty("blood.test.release.plugin.path", tasks.named<BuildPluginTask>("buildPlugin").flatMap { it.archiveFile }.get().asFile.absolutePath)
    systemProperty("blood.test.protected.jar.path", obfuscatePluginJar.flatMap { it.outputJar }.get().asFile.absolutePath)
    systemProperty("blood.test.plugin.path", prepareObfuscatedUiTestPlugin.flatMap { it.outputArchive }.get().asFile.absolutePath)
    doFirst {
        val configured=providers.systemProperty("blood.test.lsp4ij.path").orNull
        val zip=if(configured!=null)file(configured) else fileTree(gradle.gradleUserHomeDir.resolve("caches/modules-2/files-2.1/com.jetbrains.plugins/com.redhat.devtools.lsp4ij/${bloodLsp4ijVersion.get()}")).matching { include("**/*.zip") }.files.single()
        systemProperty("blood.test.lsp4ij.path", zip.absolutePath)
    }
    maxParallelForks=1
    // Each scenario starts a fresh IDE (~90 seconds on cold hosted runners).

    failFast = providers.gradleProperty("blood.ui.failFast").getOrElse("true").toBoolean()
    timeout.set(Duration.ofMinutes(30))
}

tasks.register<Test>("integrationTest") { configureBloodUiDriver() }

sourceSets.main { java.srcDir(layout.buildDirectory.dir("generated/blood")) }
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask>("generateParser") {
    systemProperty("idea.log.path", layout.buildDirectory.dir("grammar-logs").get().asFile.absolutePath)
    systemProperty("idea.system.path", layout.buildDirectory.dir("grammar-system").get().asFile.absolutePath)
    sourceFile.set(layout.projectDirectory.file("src/main/grammar/Blood.bnf"))
    targetRootOutputDir.set(layout.buildDirectory.dir("generated/blood"))
    pathToParser.set("dev/jetplugins/blood/generated/BloodGeneratedParser.java")
    pathToPsiRoot.set("dev/jetplugins/blood/generated")
    purgeOldFiles.set(true)
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { dependsOn("generateParser") }
tasks.withType<JavaCompile>().configureEach { dependsOn("generateParser") }

// Keep formatting isolated from shipped dependencies and runtime classpaths.
val kotlinFormatter = configurations.create("kotlinFormatter")
dependencies { add(kotlinFormatter.name, "com.facebook:ktfmt:0.64") }
fun JavaExec.configureBloodFormatter(checkOnly: Boolean) {
    group = "formatting"
    classpath = kotlinFormatter
    mainClass.set("com.facebook.ktfmt.cli.Main")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    args("--kotlinlang-style")
    if (checkOnly) args("--dry-run", "--set-exit-if-changed")
    args(fileTree("src") { include("**/*.kt") }.files.sorted().map { it.absolutePath })
}
tasks.register<JavaExec>("formatKotlin") { configureBloodFormatter(false) }
tasks.register<JavaExec>("checkKotlinFormatting") { configureBloodFormatter(true) }
tasks.buildSearchableOptions { enabled = false }

// Separate, locally installable development build. Never an input to publication.
tasks.register<Zip>("developmentZip") {
    group = "build"
    archiveFileName.set("blood-pro-development.zip")
    destinationDirectory.set(layout.buildDirectory.dir("development-plugin"))
    from(prepareDevelopmentPluginJar.flatMap { it.outputJar }) { into("Blood Pro/lib") }
}
