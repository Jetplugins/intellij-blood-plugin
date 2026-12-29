package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.util.Key

internal fun BloodContext.profile(){
 val modes=linkedMapOf("CPU samples" to "--sample","Source lines" to "--lines","Allocations" to "--alloc","Live heap" to "--heap-live","Bounds and trap checks" to "--prove","Static analysis" to "--static")
 choose("Profile Active Package",modes.keys.toList()){mode->
    cli(listOf("profile",modes.getValue(mode)),acceptFailure=true){show("$mode.txt",it)}
 }
}
