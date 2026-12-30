package dev.jetplugins.blood.engine.refactoring

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Computable

// Planning must finish before the processor enters its write command.
internal fun <T> readPlan(action: Computable<T>): T =
    ApplicationManager.getApplication().runReadAction(action)
