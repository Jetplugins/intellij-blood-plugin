package dev.jetplugins.blood

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.*
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.jetplugins.blood.generated.BloodTypes as T

class BloodEditorTest:BasePlatformTestCase(){
 private fun parse(text:String)=myFixture.configureByText("main.blood",text) as BloodFile
 private fun target(text:String):NameNode?{
 val file=parse(text)
 return file.names().last().reference?.resolve() as? NameNode
 }
 fun testSample(){for(name in listOf("package","main")){
 val source=java.io.File("samples/hello/$name.blood").readText()
 assertNull(PsiTreeUtil.findChildOfType(parse(source),PsiErrorElement::class.java))
 }}
 fun testIncompleteFunction(){assertNotNull(PsiTreeUtil.findChildOfType(parse("fn broken("),PsiErrorElement::class.java))}
 fun testMissingBinding(){assertNotNull(PsiTreeUtil.findChildOfType(parse("fn () {}"),PsiErrorElement::class.java))}
 fun testLocal(){assertEquals("let",target("fn f(){ let v = 1; v }")?.kind)}
 fun testNestedShadow(){assertEquals(24,target("fn f(){ let a = 1; {let a = 2; a} }")?.textOffset)}
 fun testNoLeak(){assertNull(target("fn f(){ let a = 1 } fn g(){a}"))}
 fun testParameter(){assertEquals("parameter",target("fn f(x: u64) -> u64 { x }")?.kind)}
 fun testCrossFile(){
 myFixture.addFileToProject("util.blood","namespace app\npub fn greet() {}")
 assertEquals("util.blood",target("namespace app\nfn main(){greet()}")?.containingFile?.name)
 }
 fun testRenaming(){
 parse("fn <caret>original() {}\nfn main(){ original() } // original")
 myFixture.renameElementAtCaret("updated")
 assertEquals("fn updated() {}\nfn main(){ updated() } // original",myFixture.file.text)
 }
 fun testCompletion(){
 parse("fn collect() {}\nfn main() { col<caret> }")
 myFixture.completeBasic()
 assertTrue(myFixture.editor.document.text.contains("{ collect")||"collect" in myFixture.lookupElementStrings.orEmpty())
 }
 fun testFormat(){
 val file=parse("fn f(x:u64){\nlet a=x+2\n}")
 fun format()=WriteCommandAction.runWriteCommandAction(project){CodeStyleManager.getInstance(project).reformat(file)}
 format()
 val formatted=file.text
 assertTrue(formatted,formatted.contains("let a = x + 2"))
 format()
 assertEquals(formatted,file.text)
 }
}
