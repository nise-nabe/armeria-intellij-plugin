package com.linecorp.intellij.plugins.armeria.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinAthenzServiceSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.message
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtVisitorVoid

class ArmeriaAthenzServiceKotlinInspection : LocalInspectionTool() {
    override fun getDisplayName(): String = message("inspection.athenz.service.kotlin.display.name")

    override fun getStaticDescription(): String = message("inspection.athenz.service.description")

    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : KtVisitorVoid() {
            override fun visitCallExpression(expression: KtCallExpression) {
                super.visitCallExpression(expression)
                if (ArmeriaKotlinExpressionSupport.resolveCallName(expression) != "newDecorator") {
                    return
                }
                val metadata = ArmeriaKotlinAthenzServiceSupport.extract(expression) ?: return
                val highlight = expression.calleeExpression ?: expression
                if (metadata.missingAction) {
                    holder.registerProblem(
                        highlight,
                        message("inspection.athenz.service.missing.action"),
                        ProblemHighlightType.WEAK_WARNING,
                    )
                }
                if (metadata.missingResource) {
                    holder.registerProblem(
                        highlight,
                        message("inspection.athenz.service.missing.resource"),
                        ProblemHighlightType.WEAK_WARNING,
                    )
                }
            }
        }
}
