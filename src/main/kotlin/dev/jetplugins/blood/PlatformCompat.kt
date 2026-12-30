package dev.jetplugins.blood

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.project.Project

// Compile against 252. Only fall back when the newer public API is absent, never when it fails.
internal fun restartBenchmarkHints(project: Project) {
    val daemon = DaemonCodeAnalyzer.getInstance(project)
    val type = DaemonCodeAnalyzer::class.java
    val restart =
        try {
            type.getMethod("restart", Any::class.java)
        } catch (_: NoSuchMethodException) {
            type.getMethod("restart").invoke(daemon)
            return
        }
    restart.invoke(daemon, "Blood benchmark comparison changed")
}
