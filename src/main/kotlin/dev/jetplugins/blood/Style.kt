package dev.jetplugins.blood

import com.intellij.application.options.SmartIndentOptionsEditor
import com.intellij.psi.codeStyle.*

class BloodStyle : LanguageCodeStyleSettingsProvider() {
    override fun getLanguage() = Blood

    override fun getIndentOptionsEditor() = SmartIndentOptionsEditor()

    override fun getCodeSample(settingsType: SettingsType) =
        """
        namespace shop

        pub fn total(price: u64, quantity: u64) -> u64 {
            let subtotal = price * quantity
            subtotal + 1
        }

        test "order" {
            assert total(10, 2) == 21
        }
        """
            .trimIndent()

    override fun customizeDefaults(
        common: CommonCodeStyleSettings,
        indent: CommonCodeStyleSettings.IndentOptions,
    ) {
        indent.INDENT_SIZE = 4
        indent.TAB_SIZE = 4
        common.KEEP_BLANK_LINES_IN_CODE = 2
        common.SPACE_AFTER_COMMA = true
        common.SPACE_AROUND_ASSIGNMENT_OPERATORS = true
        common.SPACE_AROUND_ADDITIVE_OPERATORS = true
        common.SPACE_AROUND_MULTIPLICATIVE_OPERATORS = true
    }

    override fun customizeSettings(consumer: CodeStyleSettingsCustomizable, type: SettingsType) {
        when (type) {
            SettingsType.SPACING_SETTINGS ->
                consumer.showStandardOptions(
                    "SPACE_AFTER_COMMA",
                    "SPACE_AROUND_ASSIGNMENT_OPERATORS",
                    "SPACE_AROUND_ADDITIVE_OPERATORS",
                    "SPACE_AROUND_MULTIPLICATIVE_OPERATORS",
                )
            SettingsType.BLANK_LINES_SETTINGS ->
                consumer.showStandardOptions("KEEP_BLANK_LINES_IN_CODE")
            else -> consumer.showStandardOptions("INDENT_SIZE", "TAB_SIZE", "USE_TAB_CHARACTER")
        }
    }
}
