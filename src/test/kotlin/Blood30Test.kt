package dev.jetplugins.blood

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class Blood30Test : BasePlatformTestCase() {
    fun testSealedDeclarationsAndFfiLinks() {
        for (source in
            listOf(
                """@sealed pub trait Marker {}
@sealed pub service Writer { fn write(value: str) }
@sealed pub struct Token { pub id: u64 }""",
                """Package { name: "reader", ffi: Ffi { links: [Link { target: "linux", libs: ["z"] }] } }""",
            )) {
            val file = myFixture.configureByText("example.blood", source)
            for (tree in listOf(file, requireNotNull(file.expressions()))) {
                assertNull(PsiTreeUtil.findChildOfType(tree, PsiErrorElement::class.java))
            }
        }
        myFixture.configureByText("marker.blood", "@sea<caret>\npub trait Marker {}")
        myFixture.completeBasic()
        assertTrue(
            myFixture.file.text.startsWith("@sealed") ||
                "sealed" in myFixture.lookupElementStrings.orEmpty()
        )
    }
}
