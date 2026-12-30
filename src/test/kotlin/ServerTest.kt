package dev.jetplugins.blood

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.redhat.devtools.lsp4ij.server.CannotStartProcessException
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ServerTest : BasePlatformTestCase() {
    private val root = Files.createTempDirectory("blood launcher ").toFile()

    // A reused light project's nominal base may have been deleted by a prior fixture.
    private val workspace by lazy {
        object : Project by project {
            override fun getBasePath() = root.path
        }
    }

    override fun tearDown() {
        try {
            project.tools().apply {
                compiler = ""
                server = true
                serverArgs = ""
            }
            project.service<ServerSession>().reset()
            root.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    fun testPreferPathOnNixAndKeepConfiguredWrapper() {
        fun install(name: String) =
            root.resolve(name).apply {
                mkdir()
                resolve(executableName).apply {
                    writeText("stub")
                    setExecutable(true)
                }
            }
        val managed = install("managed")
        val shell = install("shell")
        val path = listOf("", ".", shell.path).joinToString(File.pathSeparator)
        assertEquals(shell.resolve(executableName).path, findBlood(listOf(managed), path, true))
        assertEquals(managed.resolve(executableName).path, findBlood(listOf(managed), path, false))
        assertEquals(managed.resolve(executableName).path, findBlood(listOf(managed), "", true))
        project.tools().compiler = root.resolve("wrapper with spaces").path
        assertEquals(project.tools().compiler, project.tools().binary())
    }

    fun testExternalToolsRespectPathOrderAndIgnoreUnusableEntries() {
        val name = if (SystemInfo.isWindows) "wasmtime.exe" else "wasmtime"
        val first = root.resolve("first bin").apply { mkdir() }.resolve(name)
        val next = root.resolve("second bin").apply { mkdir() }.resolve(name)
        val path = listOf("", ".", first.parent, next.parent).joinToString(File.pathSeparator)
        assertNull(findExecutable(name, path))
        next.writeText("stub")
        next.setExecutable(true)
        first.mkdir()
        assertEquals(next, findExecutable(name, path))
        first.delete()
        first.writeText("stub")
        if (!SystemInfo.isWindows) assertEquals(next, findExecutable(name, path))
        first.setExecutable(true)
        assertEquals(first, findExecutable(name, path))
    }

    fun testRepeatedEditorLookupsCacheMissesAndHits() {
        var scans = 0
        val cache = CompilerLookup { if (++scans == 1) "" else "/bin/blood" }
        repeat(10000) { assertEquals("", cache.lookup(it.toLong())) }
        assertEquals(1, scans)
        repeat(10000) { assertEquals("/bin/blood", cache.lookup(5_000_000_000L + it)) }
        assertEquals(2, scans)
        cache.invalidate()
        assertEquals("/bin/blood", cache.lookup(6_000_000_000L))
        assertEquals(3, scans)
    }

    fun testFailureIsSessionLocalAndLateFailuresAreIgnored() {
        val state = project.service<ServerSession>()
        val first = ServerAttempt("a", "--token=secret")
        state.begin(first)
        first.append("x".repeat(100000))
        first.append("tail")
        assertTrue(state.fail(first, "Loader unavailable"))
        assertFalse(state.fail(first, "Duplicate"))
        assertTrue(state.blocked("a", first.arguments))
        assertFalse(state.blocked("a", ""))
        assertFalse(state.blocked("b", first.arguments))
        val report = first.report(true)
        assertTrue(report.endsWith("tail"))
        assertTrue(report.length < 9000)
        assertTrue(report.contains("NixOS"))
        assertFalse(report.contains("secret"))
        assertFalse(first.report(false).contains("NixOS"))
        state.reset()
        val second = ServerAttempt("a", first.arguments)
        state.begin(second)
        assertFalse(state.fail(first, "Late"))
        second.stopped = true
        assertFalse(state.fail(second, "Stopped deliberately"))
        assertFalse(state.blocked("a", first.arguments))
    }

    fun testMissingInterpreterIsLoggedBeforeAProcessExists() {
        if (SystemInfo.isWindows) return
        val binary = root.resolve("broken wrapper")
        binary.writeText("#!/missing-blood-test-interpreter\n")
        assertTrue(binary.setExecutable(true))
        project.tools().compiler = binary.path
        val server = BloodServer()
        assertTrue(server.isEnabled(workspace))
        val provider = server.createConnectionProvider(workspace)
        val errors = StringBuffer()
        provider.addLogErrorHandler { errors.append(it) }
        try {
            assertTrue(
                runCatching { provider.start() }.exceptionOrNull() is CannotStartProcessException
            )
            assertTrue(errors.toString(), errors.contains("Show Log"))
            val attempt = project.service<ServerSession>().last!!
            assertTrue(attempt.report(false).contains(binary.path))
            assertFalse(server.isEnabled(workspace))
            assertTrue(project.tools().server)
            project.tools().serverArgs = "--new"
            assertTrue(server.isEnabled(workspace))
        } finally {
            provider.stop()
        }
    }

    fun testEarlyExitBlocksRetriesUntilReset() {
        if (SystemInfo.isWindows) return
        val binary = root.resolve("blood wrapper")
        val count = root.resolve("starts")
        binary.writeText(
            """#!/bin/sh
echo start >> "${count.path}"
echo "missing dynamic loader" >&2
exit 127
"""
        )
        assertTrue(binary.setExecutable(true))
        project.tools().compiler = binary.path
        val server = BloodServer()
        val exit = CountDownLatch(1)
        val provider = server.createConnectionProvider(workspace)
        provider.addUnexpectedServerStopHandler { exit.countDown() }
        try {
            provider.start()
            assertTrue(exit.await(10, TimeUnit.SECONDS))
            repeat(1000) { assertFalse(server.isEnabled(workspace)) }
            val state = project.service<ServerSession>()
            assertTrue(state.last!!.report(true).contains("missing dynamic loader"))
            val other = server.createConnectionProvider(workspace)
            assertTrue(
                runCatching { other.start() }.exceptionOrNull() is CannotStartProcessException
            )
            assertEquals(1, count.readLines().size)
            state.reset()
            assertTrue(server.isEnabled(workspace))
        } finally {
            provider.stop()
        }
    }
}
