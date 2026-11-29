package com.linecorp.intellij.plugins.armeria.inspection

import com.intellij.codeInspection.AbstractBaseJavaLocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.JavaElementVisitor
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiMethodCallExpression
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaAthenzServiceSupport
import com.linecorp.intellij.plugins.armeria.message

class ArmeriaAthenzServiceInspection : AbstractBaseJavaLocalInspectionTool() {
    override fun getDisplayName(): String = message("inspection.athenz.service.display.name")

    override fun getStaticDescription(): String = message("inspection.athenz.service.description")

    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : JavaElementVisitor() {
            override fun visitMethodCallExpression(expression: PsiMethodCallExpression) {
                if (expression.methodExpression.referenceName != "newDecorator") {
                    return
                }
                val metadata = ArmeriaAthenzServiceSupport.extract(expression) ?: return
                val highlight = expression.methodExpression.referenceNameElement ?: expression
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
