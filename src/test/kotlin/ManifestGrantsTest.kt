package dev.jetplugins.blood

import java.io.File
import junit.framework.TestCase

class ManifestGrantsTest : TestCase() {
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

    fun testStarter() {
        val manifest = ProjectKind.HTTP.files("sample").getValue("package.blood")
        assertEquals(3, manifestEdges(manifest).count { it.grant && it.source == "Blood" })
        assertTrue(grantIssues(manifest, File("package.blood")).isEmpty())
    }
}
