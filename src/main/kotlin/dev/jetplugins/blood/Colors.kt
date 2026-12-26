package dev.jetplugins.blood

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.options.colors.*

class BloodColors : ColorSettingsPage {
    override fun getDisplayName() = "Blood"

    override fun getIcon() = BloodFileType.icon

    override fun getHighlighter() = BloodHighlighting()

    override fun getColorDescriptors() = ColorDescriptor.EMPTY_ARRAY

    override fun getAttributeDescriptors() =
        palette.map { AttributesDescriptor(it.key, it.value) }.toTypedArray()

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> =
        palette

    override fun getDemoText() =
        """
        namespace <Namespace>shop</Namespace>

        /// Price in cents
        pub struct <Type>Item</Type> { <Field>price</Field>: <Type>u64</Type> }

        pub fn <Function>total</Function>(<Parameter>item</Parameter>: <Type>Item</Type>) -> <Type>u64</Type> {
            let <Local>count</Local> = 2
            <Parameter>item</Parameter>.<Field>price</Field> * <Local>count</Local>
        }

        test "total" {
            assert <Call>total</Call>(<Type>Item</Type> { <Field>price</Field>: 5 }) == 10
        }
        """
            .trimIndent()

    companion object {
        private val defaults: Map<String, TextAttributesKey> =
            linkedMapOf(
                "Keyword" to C.KEYWORD,
                "Comment" to C.LINE_COMMENT,
                "String" to C.STRING,
                "Number" to C.NUMBER,
                "Attribute" to C.METADATA,
                "Type" to C.CLASS_NAME,
                "Function" to C.FUNCTION_DECLARATION,
                "Call" to C.FUNCTION_CALL,
                "Parameter" to C.PARAMETER,
                "Field" to C.INSTANCE_FIELD,
                "Local" to C.LOCAL_VARIABLE,
                "Constant" to C.CONSTANT,
                "Namespace" to C.STATIC_FIELD,
                "Operator" to C.OPERATION_SIGN,
            )
        val palette: Map<String, TextAttributesKey> = defaults.mapValues {
            TextAttributesKey.createTextAttributesKey("BLOOD_" + it.key.uppercase(), it.value)
        }
        private val keys: Map<TextAttributesKey, TextAttributesKey> =
            defaults.entries.associate { it.value to palette.getValue(it.key) }

        fun forKey(key: TextAttributesKey): TextAttributesKey = keys[key] ?: key
    }
}
