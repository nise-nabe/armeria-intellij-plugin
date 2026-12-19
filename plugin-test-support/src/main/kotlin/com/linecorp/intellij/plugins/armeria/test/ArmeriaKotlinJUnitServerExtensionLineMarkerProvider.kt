package com.linecorp.intellij.plugins.armeria.test

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProviderDescriptor
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.linecorp.intellij.plugins.armeria.message
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty

class ArmeriaKotlinJUnitServerExtensionLineMarkerProvider : LineMarkerProviderDescriptor() {
    override fun getName(): String = message("test.support.lineMarker.name")

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        val containingFile = element.containingFile
        if (containingFile == null || !ArmeriaJUnitServerExtensionSupport.isInTestSourceContent(containingFile)) {
            return null
        }
        val property = element.parent as? KtProperty
        if (property != null && element == property.nameIdentifier) {
            if (ArmeriaKotlinJUnitServerExtensionSupport.serverExtensionFromKotlinProperty(property) != null) {
                return markerFor(property.nameIdentifier ?: property, property.textRange, property.name)
            }
            return null
        }
        val function = element.parent as? KtNamedFunction
        if (function != null && element.node.elementType == KtTokens.IDENTIFIER && element.text == function.name) {
            if (ArmeriaKotlinJUnitServerExtensionSupport.serverExtensionFromKotlinFunction(function) != null) {
                return markerFor(function.nameIdentifier ?: function, function.textRange, function.name)
            }
        }
        return null
    }

    private fun markerFor(
        anchor: PsiElement,
        range: com.intellij.openapi.util.TextRange,
        name: String?,
    ): LineMarkerInfo<*> =
        LineMarkerInfo(
            anchor,
            range,
            AllIcons.RunConfigurations.Junit,
            { message("test.support.lineMarker.tooltip", StringUtil.escapeXmlEntities(name.orEmpty())) },
            null,
            GutterIconRenderer.Alignment.CENTER,
            { message("test.support.lineMarker.name") },
        )
}
