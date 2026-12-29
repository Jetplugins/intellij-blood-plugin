package dev.jetplugins.blood

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.*
import com.intellij.util.concurrency.AppExecutorUtil
import java.io.File

internal data class ComponentEntry(val file:VirtualFile,val label:String,val offset:Int){
 override fun toString()=label
}
internal fun BloodContext.gallery(){
 val owner=project
 ReadAction.nonBlocking<List<ComponentEntry>>{
   FileTypeIndex.getFiles(BloodFileType,GlobalSearchScope.projectScope(owner)).asSequence().filter{it.length<1024*1024}.flatMap{vf->
      com.intellij.openapi.progress.ProgressManager.checkCanceled()
      val raw=com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf)?.text.orEmpty()
      uiTargets(raw).map{t->ComponentEntry(vf,t.model+"    ·    "+owner.relativeUi(vf),t.offset)}
   }.sortedBy{it.label}.toList()
 }.inSmartMode(owner).expireWith(owner).finishOnUiThread(ModalityState.defaultModalityState()){items->
     choose("Blood UI Components",items){launchUi(owner,it.file,it.offset)}
 }.submit(AppExecutorUtil.getAppExecutorService())
}
