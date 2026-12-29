package dev.jetplugins.blood

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.image.BufferedImage
import javax.swing.*

internal fun pixelChanges(before: BufferedImage, after: BufferedImage): Pair<Int, BufferedImage> {
    require(before.width == after.width && before.height == after.height) {
        "Capture at the same window and viewport size as the baseline."
    }
    val mask = BufferedImage(before.width, before.height, BufferedImage.TYPE_INT_ARGB)
    var count = 0
    for (y in 0 until before.height) for (x in 0 until before.width) {
        if (before.getRGB(x, y) != after.getRGB(x, y)) {
            mask.setRGB(x, y, 0xffff562f.toInt())
            count++
        }
    }
    return count to mask
}

internal fun BloodContext.imageReview(images: List<BufferedImage>, changes: Int) {
    object : DialogWrapper(project) {
            init {
                title = "Visual Comparison · $changes changed pixels"
                init()
            }

            override fun createActions(): Array<javax.swing.Action> = arrayOf(okAction)

            override fun createCenterPanel() =
                JBScrollPane(
                        JPanel(GridLayout(1, 0, 8, 0)).apply {
                            images.zip(listOf("Reference", "Current", "Changed pixels")).forEach {
                                (img, label) ->
                                add(
                                    JPanel(BorderLayout()).apply {
                                        add(
                                            JBLabel(label, SwingConstants.CENTER),
                                            BorderLayout.NORTH,
                                        )
                                        add(JBLabel(ImageIcon(img)))
                                    }
                                )
                            }
                        }
                    )
                    .apply { preferredSize = JBUI.size(1000, 600) }
        }
        .show()
}
