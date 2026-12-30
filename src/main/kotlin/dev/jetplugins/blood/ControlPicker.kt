package dev.jetplugins.blood

import com.google.gson.JsonObject
import com.intellij.openapi.ui.*
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.jetplugins.blood.generated.BloodTypes as T
import java.awt.BorderLayout
import javax.swing.JPanel

internal fun labelRange(text: String, label: String): IntRange? {
    if (label.isBlank()) return null
    val lexer = BloodLexer().apply { start(text) }
    var found: IntRange? = null
    while (lexer.tokenType != null) {
        if (lexer.tokenType == T.STRING && lexer.tokenText == "\"$label\"") {
            if (found != null) return null
            found = lexer.tokenStart until lexer.tokenEnd
        }
        lexer.advance()
    }
    return found
}

internal fun labelLiteral(value: String): String {
    require(value.isNotBlank() && value.none { it.isISOControl() } && !value.contains("$" + "{")) {
        "Use a plain, single-line label."
    }
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

internal fun BloodContext.controlProperties(node: JsonObject, editable: Boolean): String? {
    val label = JBTextField(node.field("label"), 28).apply { isEditable = editable }
    val state = if (node.field("disabled") == "true") "Disabled" else "Enabled"
    val description =
        node.field("role").replaceFirstChar { it.uppercase() } +
            "  ·  $state  ·  Tab index " +
            node.field("tab") +
            "\nPosition and size    " +
            node.field("bounds") +
            "\n\n" +
            if (editable) "Edit the matching string in source. Rebuild to see the change."
            else "Read only. Editing requires a current build and one matching source string."
    val dialog =
        object : DialogWrapper(project) {
            init {
                title = "Preview Control"
                setOKButtonText(if (editable) "Update Source" else "Done")
                init()
                if (editable)
                    label.document.addDocumentListener(
                        object : com.intellij.ui.DocumentAdapter() {
                            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                                isOKActionEnabled =
                                    label.text.isNotBlank() && label.text != node.field("label")
                            }
                        }
                    )
                isOKActionEnabled = !editable
            }

            override fun createActions() =
                if (editable) super.createActions() else arrayOf(okAction)

            override fun getPreferredFocusedComponent() = label

            override fun createCenterPanel() =
                JPanel(BorderLayout(0, JBUI.scale(8))).apply {
                    add(JBLabel("Accessible label").apply { labelFor = label }, BorderLayout.NORTH)
                    add(label)
                    add(
                        JBTextArea(description, 6, 32).apply {
                            isEditable = false
                            lineWrap = true
                            wrapStyleWord = true
                            isOpaque = false
                            font = com.intellij.util.ui.UIUtil.getLabelFont()
                        },
                        BorderLayout.SOUTH,
                    )
                }
        }
    return if (dialog.showAndGet() && editable) labelLiteral(label.text) else null
}

internal fun controlQuery(pick: Boolean): String {
    val controls =
        """Array.from(document.querySelectorAll('#access [data-id],#access-overlay [data-id]')).slice(0,500).map(e=>{
      const r=e.getBoundingClientRect();
      return {id:e.dataset.id, role:e.getAttribute('role')||e.localName, label:e.getAttribute('aria-label')||e.textContent||'',bounds:[r.x,r.y,r.width,r.height].map(Math.round).join(' '),tab:e.tabIndex,disabled:e.disabled||e.getAttribute('aria-disabled')==='true',x:r.x,y:r.y,right:r.right,bottom:r.bottom};
    })"""
    if (!pick) return "JSON.stringify($controls)"
    return """new Promise(resolve=>{
      window.cancelBloodPick?.();
      const shield=document.createElement('div');
      shield.style.cssText='position:fixed;inset:0;cursor:crosshair;z-index:2147483647';
      document.body.append(shield);
      const finish=value=>{clearTimeout(timer);shield.remove();window.removeEventListener('keydown',key,true);delete window.cancelBloodPick;resolve(JSON.stringify(value))};
      const timer=setTimeout(()=>finish(null),30000);
      window.cancelBloodPick=()=>finish(null);
      const key=e=>{if(e.key==='Escape'){e.preventDefault();e.stopImmediatePropagation();finish(null)}};
      window.addEventListener('keydown',key,true);
      shield.onclick=e=>{
        e.preventDefault();e.stopImmediatePropagation();
        finish(($controls).reverse().filter(r=>e.clientX>=r.x&&e.clientX<r.right&&e.clientY>=r.y&&e.clientY<r.bottom).slice(0,1));
      };
    })"""
}
