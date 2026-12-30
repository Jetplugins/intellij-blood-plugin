package dev.jetplugins.blood

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class Blood27SyntaxTest : BasePlatformTestCase() {
    private fun problems(s: String): List<String> {
        val file = myFixture.configureByText("fallback.blood", s)
        return listOf(file, requireNotNull(file.expressions())).flatMap {
            PsiTreeUtil.findChildrenOfType(it, PsiErrorElement::class.java).map { e ->
                e.errorDescription
            }
        }
    }

    fun testContinuation() {
        val errors =
            problems(
                """fn read() {
    let data = load() ??
        return reject()
    let pair = decode(data) ?? // handle a missing pair
        ("error", 0)
}"""
            )
        assertTrue(errors.toString(), errors.isEmpty())
    }

    fun testMissing() {
        assertTrue(
            problems("fn read() { let value = load() ??\n}").any { it.contains("needs a fallback") }
        )
    }
}
