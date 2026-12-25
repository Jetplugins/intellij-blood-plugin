import com.intellij.driver.sdk.*
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.components.elements.*
import com.intellij.driver.sdk.ui.remote.Window
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.editor.completionList
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.present
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.*
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import com.intellij.tools.ide.starter.product.clion.CLion
import com.intellij.tools.ide.starter.product.goland.GoLand
import com.intellij.tools.ide.starter.product.pycharm.PyCharm
import com.intellij.tools.ide.starter.product.rubymine.RubyMine
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class BloodUiTest {
 @Test fun editAndComplete(){
 val root=Files.createTempDirectory("blood-ui").resolve("hello")
 Path.of("samples/hello").toFile().copyRecursively(root.toFile())
 val product=when(System.getProperty("blood.test.ide.product")){
 "CL"->IdeInfo.CLion
 "PY"->IdeInfo.PyCharm
 "GO"->IdeInfo.GoLand
 "RM"->IdeInfo.RubyMine
 else->IdeInfo.IdeaUltimate
 }
 Starter.newContext("bloodEditor",TestCase(product.copy(version="2025.2",buildNumber=""),LocalProjectInfo(root))).apply{
 for(id in listOf("plugin","lsp4ij"))PluginConfigurator(this).installPluginFromPath(Path.of(System.getProperty("blood.test.$id.path")))
 PluginConfigurator(this).disablePlugins("com.intellij.kubernetes","org.jetbrains.plugins.fullLine","com.intellij.ml.llm")
 applyVMOptionsPatch { addSystemProperty("ide.show.tips.on.startup.default.value",false) }
 }.runIdeWithDriver().useDriverAndCloseIde{
 waitForProjectOpen(120.seconds)
 openFile("main.blood",singleProject(),waitForCodeAnalysis=false)
 ideFrame{
 val editor=codeEditorForFile("main.blood")
 editor.setFocus()
 waitFor("Sample is loaded",30.seconds){editor.text.contains("pub fn greet")}
 val frame=driver.cast(component,Window::class)
 waitFor("Indexing completed",120.seconds){!driver.service(BloodDumb::class,requireNotNull(project)).isDumb()}
 driver.withContext(OnDispatcher.EDT){frame.setBounds(60,55,1180,730);frame.toFront();driver.cast(editor.editor,BloodEditor::class).setFontSize(18)}
 fun capture(name:String, target:com.intellij.driver.sdk.ui.remote.Component=component){
 Thread.sleep(1300)
 if(System.getenv("BLOOD_SCREENSHOTS")=="true"){
 val rect=driver.withContext(OnDispatcher.EDT){target.getBounds()}
 val output=Files.createDirectories(Path.of("build/gallery"))
 check(ProcessBuilder("/usr/sbin/screencapture","-x","-R"+listOf(rect.x,rect.y,rect.width,rect.height).joinToString(","),output.resolve("$name.png").toString()).start().waitFor()==0)
 }else if(System.getenv("CI")=="true")driver.takeScreenshot(name)
 }
 Thread.sleep(5500)
 capture("editor")
 editor.moveCaretToOffset(editor.text.lastIndexOf("greet()")+3)
 editor.invokeActionByShortcut("CodeCompletion")
 waitFor("Blood completion",30.seconds){completionList().present()}
 capture("completion")
 driver.invokeAction("EditorEscape",now=false,component=editor.component)
 Thread.sleep(600)
 driver.invokeAction("Blood.Settings",now=false,component=editor.component)
 ui.dialog(title="Settings",titleContains=true){
 button("Detect").shouldBe(present)
 capture("settings",component)
 button("Cancel").click()
 }
 }
 }
 }
}

@Remote("com.intellij.openapi.project.DumbService")
interface BloodDumb {fun isDumb():Boolean}
@Remote("com.intellij.openapi.editor.impl.EditorImpl")
interface BloodEditor {fun setFontSize(size:Int)}
