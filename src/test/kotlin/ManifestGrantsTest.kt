package dev.jetplugins.blood

import java.io.File
import junit.framework.TestCase

class ManifestGrantsTest : TestCase() {
    fun testNearestWorkspaceWithinProject() {
        val root = java.nio.file.Files.createTempDirectory("blood-migration").toFile()
        try {
            root.resolve("workspace.blood").writeText("Workspace {}")
            val nested = root.resolve("member")
            val pkg = nested.resolve("app").apply { mkdirs() }
            assertNull(migrationWorkspace(pkg, nested))
            assertEquals(root.resolve("workspace.blood"), migrationWorkspace(pkg, root))
            val manifest = nested.resolve("workspace.blood")
            manifest.writeText("""Workspace { toolchain: "0.0.25" }""")
            assertEquals(manifest, migrationWorkspace(pkg, root))
            assertEquals("0.0.25", projectPin(manifest.parentFile))
        } finally {
            root.deleteRecursively()
        }
    }

    fun testSources() {
        val text =
            """Workspace {
    // Grant { via: ["fake"] }
    grants: [
      Grant { via: ["http","tls"], caps: [.Fs] }
      Grant { via: ["api","store"], source: .Git { url: "https://example.org/}repo", path: "lib" }, caps: [.Net] }
    ]
}"""
        val issue = grantIssues(text, File("workspace.blood")).single()
        assertEquals("4", issue.where)
        assertEquals("http → tls", issue.description)
        val edges = capabilityEdges(text)
        assertEquals(2, edges.size)
        assertTrue(edges.last(), edges.last().contains(".Net") && edges.last().contains(".Git"))
    }

    fun testRemovedBackendsInDependenciesAndGrantPaths() {
        val manifest =
            """Package {
    // Dep { name: "tls.openssl" }
    deps: [
        Dep { name: "crypto.openssl", source: .Blood }
        Dep { name: "tls.openssl", source: .Git { url: "https://example.org/lib" } }
        Dep { name: "crypto.openssl", source: .Path { path: "../custom" } }
        Dep { name: "tls.awslc", source: .Blood }
        Dep { name: "quic", source: .Blood } // "tls.openssl"
    ]
    grants: [Grant { via: ["http", "tls.openssl"], source: .Blood }]
}"""
        val rows = backendIssues(manifest, File("package.blood"))
        assertEquals(listOf(4, 10), rows.map { it.location?.line })
        assertEquals("crypto.openssl → crypto.awslc", rows.first().description)
        assertTrue(rows.last().detail.contains("tls.awslc"))
        val tls = backendIssues("""Dep { name: "tls.openssl" }""", File("package.blood")).single()
        assertTrue(tls.detail.contains(".Random"))
        assertTrue(tls.detail.contains("allow_ffi"))
    }

    fun testRandomCapabilityAppliesToOfficialDependenciesAndGrantDestinations() {
        val manifest =
            """Package {
    // Dep { name: "crypto.awslc" }
    deps: [
        Dep { name: "crypto.awslc", source: .Blood, caps: [.Fs] } // .Random
        Dep { name: "crypto.awslc", source: .Git { url: "https://example.org/crypto" } }
        Dep { caps: [.Random, .Fs], name: "crypto.awslc" }
        Dep { name: "crypto.awslc", source: .Path { path: "../backend" } }
    ]
    grants: [
        Grant { via: ["http", "crypto.awslc"], source: .Blood }
        Grant { via: ["crypto.awslc", "crypto"], source: .Blood }
        Grant { via: ["crypto.awslc"], source: .Blood, caps: [.Fs, .Random] }
    ]
}"""
        val rows = randomCapabilityIssues(manifest, File("package.blood"))
        assertEquals(listOf(4, 10), rows.map { it.location?.line })
        assertTrue(rows.all { ".Random" in it.detail })
    }

    fun testStarter() {
        val manifest = ProjectKind.HTTP.files("sample").getValue("package.blood")
        assertEquals(3, manifestEdges(manifest).count { it.grant && it.source == "Blood" })
        assertTrue(grantIssues(manifest, File("package.blood")).isEmpty())
    }
}
