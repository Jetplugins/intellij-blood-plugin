package dev.jetplugins.blood

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.IOException
import java.nio.file.Files

class InstallationTest : BasePlatformTestCase() {
    fun testReleaseArchives() {
        val entries =
            requireNotNull(javaClass.getResourceAsStream("/checksums.txt")).bufferedReader().use {
                it.readLines()
            }
        val platforms =
            listOf(
                "macos-arm64.tar.gz",
                "linux-x86_64.tar.gz",
                "linux-arm64.tar.gz",
                "windows-x86_64.zip",
            )
        assertEquals(
            setOf("0.0.30", "0.0.29")
                .flatMap { version -> platforms.map { "blood-$version-$it" } }
                .toSet(),
            entries.map { it.substringAfter("  ") }.toSet(),
        )
        assertTrue(entries.all { it.substringBefore("  ").matches(Regex("[0-9a-f]{64}")) })
    }

    fun testWindowsDistributionAndCompletionData() {
        val root = Files.createTempDirectory("Blood Windows ZIP ").toFile()
        try {
            val compiler = root.resolve("bin/blood.exe")
            compiler.parentFile.mkdirs()
            compiler.createNewFile()
            assertEquals(compiler, managedCompiler(root, windows = true))
            val catalog = root.resolve("share/blood/skill").apply { mkdirs() }
            catalog.resolve("std.sig").writeText("layer std.Log.Sim: std.Log, std.sim.Log")
            catalog.resolve("pkg.sig").writeText("fn bibtex.parse(src: str)")
            val libraries = Libraries()
            assertEquals("Sim", libraries.members(compiler.path, "std.Log").single().name)
            assertEquals("parse", libraries.members(compiler.path, "bibtex").single().name)
            assertEquals(root.resolve("blood"), managedCompiler(root, windows = false))
        } finally {
            root.deleteRecursively()
        }
    }

    fun testOfficialArchive() {
        checkArchive(release, "BLOOD_RELEASE_ARCHIVE")
        checkArchive(previousRelease, "BLOOD_RELEASE_ARCHIVE_29")
    }

    private fun checkArchive(expected: String, variable: String) {
        val archive = System.getenv(variable)?.let { java.io.File(it) } ?: return
        val root = Files.createTempDirectory("blood-install").toFile()
        try {
            val binary =
                Installer.installInto(EmptyProgressIndicator(), root.resolve(expected), expected) {
                    archive.copyTo(it)
                }
            val process = ProcessBuilder(binary.path, "version").directory(root).start()
            val version = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor())
            assertTrue(version, version.contains("blood $expected"))
        } finally {
            root.deleteRecursively()
        }
    }

    fun testInterruptedAndCancelledDownloadsLeaveNoPartialCompiler() {
        val root = Files.createTempDirectory("Blood installation ").toFile()
        val destination = root.resolve(release)
        try {
            val interrupted = runCatching {
                Installer.installInto(EmptyProgressIndicator(), destination) {
                    it.writeText("incomplete")
                    throw IOException("connection closed")
                }
            }
            assertTrue(interrupted.exceptionOrNull() is IOException)
            assertTrue(root.listFiles()!!.isEmpty())
            val indicator = EmptyProgressIndicator()
            val cancelled = runCatching {
                Installer.installInto(indicator, destination) {
                    it.writeText("cancelled")
                    indicator.cancel()
                }
            }
            assertTrue(cancelled.exceptionOrNull() is ProcessCanceledException)
            assertTrue(root.listFiles()!!.isEmpty())
            val invalid = runCatching {
                Installer.installInto(EmptyProgressIndicator(), destination) {
                    it.writeText("truncated archive")
                }
            }
            assertTrue(invalid.exceptionOrNull()?.message.orEmpty().contains("checksum"))
            assertTrue(root.listFiles()!!.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    fun testExistingToolchainIsNotOverwritten() {
        val root = Files.createTempDirectory("Blood installation ").toFile()
        try {
            val directory = root.resolve(release).apply { mkdirs() }
            val binary = directory.resolve(executableName).apply { writeText("installed") }
            assertEquals(
                binary,
                Installer.installInto(EmptyProgressIndicator(), directory) {
                    fail("Unexpected download")
                },
            )
            assertEquals("installed", binary.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
