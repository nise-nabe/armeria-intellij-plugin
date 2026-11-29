package com.linecorp.intellij.plugins.armeria.explorer

import com.intellij.util.ui.JBUI
import javax.swing.border.Border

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
}
