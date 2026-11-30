package com.linecorp.intellij.plugins.armeria.explorer

import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.Rectangle
import javax.swing.UIManager
import javax.swing.border.Border
import javax.swing.text.DefaultCaret

internal object ArmeriaExplorerUi {
    fun detailAreaBorder(verticalSplit: Boolean): Border {
        val separatorColor = JBUI.CurrentTheme.ToolWindow.mainBorderColor()
        val separator =
            if (verticalSplit) {
                JBUI.Borders.customLineTop(separatorColor)
            } else {
                JBUI.Borders.customLineLeft(separatorColor)
            }
        return JBUI.Borders.compound(separator, JBUI.Borders.empty(8)) ?: JBUI.Borders.empty(8)
    }

    fun footerBorder(): Border =
        JBUI.Borders.compound(
            JBUI.Borders.customLineTop(JBUI.CurrentTheme.ToolWindow.mainBorderColor()),
            JBUI.Borders.emptyTop(6),
        ) ?: JBUI.Borders.emptyTop(6)

    fun wrappingValueArea(): JBTextArea =
        JBTextArea().apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty()
            font = UIManager.getFont("Label.font")
            foreground = UIManager.getColor("Label.foreground")
            caret =
                object : DefaultCaret() {
                    // Read-only values must not move the surrounding detail scroll position.
                    override fun adjustVisibility(rect: Rectangle?) = Unit
                }
        }

    fun setWrappingText(
        area: JBTextArea,
        text: String,
        toolTip: String? = null,
    ) {
        area.text = text
        area.toolTipText = toolTip?.takeIf { it.length > 80 } ?: text.takeIf { it.length > 80 }
        area.caretPosition = 0
    }
}
