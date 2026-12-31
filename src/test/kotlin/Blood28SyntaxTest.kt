package dev.jetplugins.blood

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class Blood28SyntaxTest : BasePlatformTestCase() {
    fun testUnsafeAlongsideServiceProviders() {
        val file =
            myFixture.configureByText(
                "providers.blood",
                """fn save() needs { std.Unsafe, std.sys.Fs } {}
fn run() { provide { std.Unsafe, std.sys.MemFs } { save() } }""",
            )
        val call = file.names().last { it.text == "save" }
        assertEquals(listOf("std.Unsafe", "std.sys.Fs"), callEffects(call)["needs"])
        assertTrue(missingEffects(call).isEmpty())
        assertNull(
            PsiTreeUtil.findChildOfType(
                requireNotNull(file.expressions()),
                PsiErrorElement::class.java,
            )
        )
    }

    fun testQualifiedFfiPointers() {
        val file =
            myFixture.configureByText(
                "handle.blood",
                """fn consume(body: std.ffi.CFn<fn(Option<std.ffi.Ptr<u8>>) -> ()>, out: std.ffi.MutPtr<u8>) {}""",
            )
        for (tree in listOf(file, requireNotNull(file.expressions()))) {
            assertNull(PsiTreeUtil.findChildOfType(tree, PsiErrorElement::class.java))
        }
    }

    fun testShippedSignatureCatalog() {
        val binary = System.getenv("BLOOD_EXAMPLE_COMPILER") ?: return
        val library = Libraries()
        fun names(namespace: String) = library.members(binary, namespace).map { it.name }
        for (provider in listOf("crypto", "tls")) {
            assertFalse("openssl" in names(provider))
            assertTrue(names("$provider.awslc").containsAll(listOf("Sys", "Live")))
        }
        assertTrue("WheelDeltaKind" in names("motion"))
        assertTrue("USER_AGENT" in names("otel"))
        assertTrue("protected_resource_metadata_candidates" in names("mcp.oauth"))
        project.tools().compiler = binary
        try {
            myFixture.configureByText("motion.blood", "fn use() { motion.WheelDel<caret> }")
            myFixture.completeBasic()
            assertTrue(
                myFixture.file.text.contains("motion.WheelDeltaKind") ||
                    myFixture.lookupElementStrings.orEmpty().contains("WheelDeltaKind")
            )
        } finally {
            project.tools().compiler = ""
        }
    }

    fun testChainedMethodReceiver() {
        val file =
            myFixture.configureByText(
                "chain.blood",
                """struct Row { price: u64 }
fn Row.next(r: Row) -> Row { r }
fn Row.total(r: Row) -> u64 { r.price }
fn amount(row: Row) -> u64 { row.next().next().total() }""",
            )
        val calls = file.names().filter { it.text == "total" }
        assertEquals(calls.first(), calls.last().reference?.resolve())
    }
}
