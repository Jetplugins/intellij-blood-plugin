package dev.jetplugins.blood

import com.intellij.xdebugger.frame.presentation.*
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterVariableSupport
import org.eclipse.lsp4j.debug.Variable

class Renderers : DebugAdapterVariableSupport() {
    override fun getValuePresentation(variable: Variable): XValuePresentation {
        val type =
            variable.type?.substringAfterLast("::")?.substringBefore('<')?.substringBefore('_')
                ?: return super.getValuePresentation(variable)
        val value = formatValue(variable).take(2048)
        return when (type) {
            "str",
            "String" -> XStringValuePresentation(value.removeSurrounding("\""))
            "bool" -> XKeywordValuePresentation(value)
            "unsigned long",
            "long",
            "unsigned int",
            "int",
            "unsigned char",
            "signed char",
            "float",
            "double" -> XNumericValuePresentation(value)
            "buf",
            "Vec",
            "Map",
            "Box",
            "Option",
            "Result" -> XRegularValuePresentation(value, variable.type)
            in primitives -> XNumericValuePresentation(value)
            else -> super.getValuePresentation(variable)
        }
    }
}
