package dev.jetplugins.blood

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ui.Messages
import java.io.File
import java.nio.file.Files

internal fun BloodContext.wasm(){
 val targets=listOf("WASI executable","Web module","Run WASI with Wasmtime","Inspect with wasm-objdump")
 choose("WebAssembly",targets){op->
    val i=targets.indexOf(op)
    if(i>=2){
       val file=ask("Local module path","app.wasm")?.let{root.resolve(it).canonicalFile}?:return@choose
       require(file.isFile && file.extension=="wasm"){"Select a local .wasm file."}
       val tool=if(i==2)"wasmtime" else "wasm-objdump"
       val binary=com.intellij.execution.configurations.PathEnvironmentVariableUtil.findInPath(tool)?:error("Install $tool and add it to PATH.")
       external(binary,listOf(if(i==2)"run" else "-x",file.path))
    }else{
       val target=if(i==0)"wasm32-wasip1" else "wasm32-unknown-unknown"
       val out=ask("Output file name","app.wasm")?:return@choose
       require(out.matches(Regex("""[\w-]+\.wasm""")) && !Files.exists(root.resolve(out).toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)){"Choose a new .wasm file name."}
       val args=listOf("build","--target",target,"-o",out)+if(i==1)listOf("--emit","cdylib")else emptyList()
       cli(args){LocalFileSystem.getInstance().refreshIoFiles(listOf(root.resolve(out)));details("Built $out",it.ifBlank{target})}
    }
 }
}

internal fun BloodContext.external(binary:File,args:List<String>){
 require(com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)){"Trust the project first."}
 Licensing.problem()?.let{error(it)}
 val owner=project
 val cmd=com.intellij.execution.configurations.GeneralCommandLine(listOf(binary.path)+args).withWorkDirectory(root)
 object:com.intellij.openapi.progress.Task.Backgroundable(owner,"Running "+binary.name,true){
    var result=""
    override fun run(indicator:com.intellij.openapi.progress.ProgressIndicator){
       val output=com.intellij.execution.process.CapturingProcessHandler(cmd).runProcessWithProgressIndicator(indicator,60000)
       result=output.stdout+output.stderr+if(output.isTimeout)"\nTimed out" else "\nExit code "+output.exitCode
    }
    override fun onSuccess(){if(!owner.isDisposed)show(binary.name+".txt",result)}
 }.queue()
}
