package com.linecorp.intellij.plugins.armeria.explorer.support

import com.intellij.psi.JavaRecursiveElementWalkingVisitor
import com.intellij.psi.JavaTokenType
import com.intellij.psi.PsiAssignmentExpression
import com.intellij.psi.PsiBinaryExpression
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiModifier
import com.intellij.psi.PsiParenthesizedExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiTypeCastExpression
import com.intellij.psi.PsiVariable
import com.linecorp.intellij.plugins.armeria.message

data class ArmeriaAthenzAuthorization(
    val action: String?,
    val resource: String?,
    val resourceProvider: String?,
    val hasAction: Boolean,
    val hasResource: Boolean,
) {
    val missingAction: Boolean
        get() = !hasAction

    val missingResource: Boolean
        get() = !hasResource
}

object ArmeriaAthenzServiceSupport {
    const val ATHENZ_SERVICE_CLASS = "com.linecorp.armeria.server.athenz.AthenzService"
    const val ATHENZ_SERVICE_BUILDER_CLASS = "com.linecorp.armeria.server.athenz.AthenzServiceBuilder"
    private const val DISPLAY_TEXT_LIMIT = 60
    private val MUTATION_METHODS = setOf("action", "resource", "resourceProvider")

    fun extract(expression: PsiExpression): ArmeriaAthenzAuthorization? {
        val chain = mutableListOf<PsiMethodCallExpression>()
        var current: PsiExpression? = unwrapAndFollow(expression)
        val visited = mutableSetOf<PsiExpression>()
        while (current is PsiMethodCallExpression && visited.add(current)) {
            chain += current
            current = unwrapAndFollow(current.methodExpression.qualifierExpression)
        }
        val terminalCall = chain.firstOrNull { it.methodExpression.referenceName == "newDecorator" } ?: return null
        val builderCall =
            chain.firstOrNull { call ->
                call.methodExpression.referenceName == "builder" && isAthenzServiceBuilder(call)
            } ?: return null
        val externalMutations = collectBuilderMutations(builderCall, terminalCall)
        val actionCall = latestMutation(chain, externalMutations["action"], "action", builderCall)
        val resourceCall = latestMutation(chain, externalMutations["resource"], "resource", builderCall)
        val resourceProviderCall = latestMutation(chain, externalMutations["resourceProvider"], "resourceProvider", builderCall)
        val metadata =
            ArmeriaAthenzAuthorization(
                action =
                    actionCall
                        ?.argumentList
                        ?.expressions
                        ?.firstOrNull()
                        ?.let { extractJavaStringValue(it, mutableSetOf()) },
                resource =
                    resourceCall
                        ?.argumentList
                        ?.expressions
                        ?.firstOrNull()
                        ?.let { extractJavaStringValue(it, mutableSetOf()) },
                resourceProvider =
                    resourceProviderCall
                        ?.argumentList
                        ?.expressions
                        ?.firstOrNull()
                        ?.let(::extractJavaResourceProvider),
                hasAction = actionCall != null,
                hasResource = resourceCall != null || resourceProviderCall != null,
            )
        if ((metadata.missingAction || metadata.missingResource) && usesIntermediateBuilderReference(expression)) {
            return null
        }
        return metadata
    }

    fun label(metadata: ArmeriaAthenzAuthorization): String {
        val details =
            buildList {
                metadata.action?.let { add(message("route.explorer.decorator.athenz.action", it)) }
                metadata.resource?.let { add(message("route.explorer.decorator.athenz.resource", it)) }
                metadata.resourceProvider?.let { add(message("route.explorer.decorator.athenz.resourceProvider", it)) }
            }
        if (details.isEmpty()) {
            return message("route.explorer.decorator.athenz")
        }
        return message("route.explorer.decorator.athenz.details", details.joinToString(", "))
    }

    private fun isAthenzServiceBuilder(call: PsiMethodCallExpression): Boolean =
        call.resolveMethod()?.containingClass?.qualifiedName == ATHENZ_SERVICE_CLASS

    private fun latestMutation(
        chain: List<PsiMethodCallExpression>,
        externalMutation: PsiMethodCallExpression?,
        methodName: String,
        builderCall: PsiMethodCallExpression,
    ): PsiMethodCallExpression? {
        if (externalMutation != null) {
            return externalMutation
        }
        return chain
            .filter { it.methodExpression.referenceName == methodName && it !== builderCall }
            .maxByOrNull { it.textRange.endOffset }
    }

    private fun collectBuilderMutations(
        builderCall: PsiMethodCallExpression,
        terminalCall: PsiMethodCallExpression,
    ): Map<String, PsiMethodCallExpression> {
        val builderVariables = findBuilderVariables(builderCall)
        if (builderVariables.isEmpty()) {
            return emptyMap()
        }
        val terminalOffset = methodNameOffset(terminalCall)
        val mutations = mutableMapOf<String, PsiMethodCallExpression>()
        builderCall.containingFile.accept(
            object : JavaRecursiveElementWalkingVisitor() {
                override fun visitMethodCallExpression(expression: PsiMethodCallExpression) {
                    val methodName = expression.methodExpression.referenceName
                    if (methodName != null &&
                        methodName in MUTATION_METHODS &&
                        expression.textRange.endOffset <= terminalOffset &&
                        isCallOnBuilderVariable(expression, builderVariables)
                    ) {
                        val current = mutations[methodName]
                        if (current == null || current.textRange.endOffset < expression.textRange.endOffset) {
                            mutations[methodName] = expression
                        }
                    }
                    super.visitMethodCallExpression(expression)
                }
            },
        )
        return mutations
    }

    private fun findBuilderVariables(builderCall: PsiMethodCallExpression): Set<PsiVariable> {
        val variables = mutableSetOf<PsiVariable>()
        builderCall.containingFile.accept(
            object : JavaRecursiveElementWalkingVisitor() {
                override fun visitVariable(variable: PsiVariable) {
                    val initializer = variable.initializer
                    if (initializer != null && containsCall(initializer, builderCall, mutableSetOf())) {
                        variables += variable
                    }
                    super.visitVariable(variable)
                }
            },
        )
        return variables
    }

    private fun containsCall(
        expression: PsiExpression,
        target: PsiMethodCallExpression,
        visited: MutableSet<PsiExpression>,
    ): Boolean {
        var current: PsiExpression? = unwrapAndFollow(expression)
        while (current is PsiMethodCallExpression && visited.add(current)) {
            if (current == target || current.isEquivalentTo(target)) {
                return true
            }
            current = unwrapAndFollow(current.methodExpression.qualifierExpression)
        }
        return false
    }

    private fun isCallOnBuilderVariable(
        call: PsiMethodCallExpression,
        builderVariables: Set<PsiVariable>,
    ): Boolean {
        var qualifier = call.methodExpression.qualifierExpression
        while (qualifier != null) {
            val unwrapped = unwrap(qualifier)
            if (unwrapped is PsiReferenceExpression) {
                val resolved = unwrapped.resolve() as? PsiVariable
                if (resolved != null && builderVariables.any { it == resolved || it.isEquivalentTo(resolved) }) {
                    return true
                }
            }
            qualifier =
                (unwrapped as? PsiMethodCallExpression)
                    ?.methodExpression
                    ?.qualifierExpression
        }
        return false
    }

    private fun extractJavaStringValue(
        expression: PsiExpression,
        visitedVariables: MutableSet<PsiVariable>,
    ): String? {
        val unwrapped = unwrap(expression)
        if (unwrapped is PsiBinaryExpression && unwrapped.operationTokenType == JavaTokenType.PLUS) {
            val left = extractJavaStringValue(unwrapped.lOperand, visitedVariables.toMutableSet())
            val right = unwrapped.rOperand?.let { extractJavaStringValue(it, visitedVariables.toMutableSet()) }
            if (left != null && right != null) {
                return left + right
            }
            return ArmeriaRouteSupport.extractJavaStringConstant(unwrapped)
        }
        if (unwrapped is PsiReferenceExpression) {
            val variable = unwrapped.resolve() as? PsiVariable
            if (variable != null && visitedVariables.add(variable)) {
                if (!variable.hasModifierProperty(PsiModifier.FINAL)) {
                    val assignment = findLatestAssignmentBefore(variable, unwrapped.textRange.startOffset)
                    if (assignment != null) {
                        if (assignment.operationSign.text != "=") {
                            return null
                        }
                        val rhs = assignment.rExpression ?: return null
                        return extractJavaStringValue(rhs, visitedVariables)
                    }
                }
                return ArmeriaRouteSupport.evaluateJavaStringConstant(variable)
            }
        }
        return ArmeriaRouteSupport.extractJavaStringConstant(unwrapped)
    }

    private fun findLatestAssignmentBefore(
        variable: PsiVariable,
        useOffset: Int,
    ): PsiAssignmentExpression? {
        var latest: PsiAssignmentExpression? = null
        variable.containingFile?.accept(
            object : JavaRecursiveElementWalkingVisitor() {
                override fun visitAssignmentExpression(expression: PsiAssignmentExpression) {
                    val reference = expression.lExpression as? PsiReferenceExpression
                    val resolved = reference?.resolve() as? PsiVariable
                    if (resolved != null &&
                        (resolved == variable || resolved.isEquivalentTo(variable)) &&
                        expression.textRange.endOffset <= useOffset &&
                        (latest == null || expression.textRange.endOffset > latest!!.textRange.endOffset)
                    ) {
                        latest = expression
                    }
                    super.visitAssignmentExpression(expression)
                }
            },
        )
        return latest
    }

    private fun usesIntermediateBuilderReference(expression: PsiExpression): Boolean {
        val terminal = unwrapAndFollow(expression) as? PsiMethodCallExpression ?: return false
        val qualifier = terminal.methodExpression.qualifierExpression?.let(::unwrap) as? PsiReferenceExpression ?: return false
        val variable = qualifier.resolve() as? PsiVariable ?: return false
        val initializer = variable.initializer ?: return false
        return !containsNewDecorator(initializer, mutableSetOf())
    }

    private fun containsNewDecorator(
        expression: PsiExpression,
        visited: MutableSet<PsiExpression>,
    ): Boolean {
        var current: PsiExpression? = unwrapAndFollow(expression)
        while (current is PsiMethodCallExpression && visited.add(current)) {
            if (current.methodExpression.referenceName == "newDecorator") {
                return true
            }
            current = current.methodExpression.qualifierExpression?.let(::unwrap)
        }
        return false
    }

    private fun extractJavaResourceProvider(expression: PsiExpression): String {
        val unwrapped = unwrap(expression)
        if (unwrapped is PsiMethodCallExpression) {
            when (unwrapped.methodExpression.referenceName) {
                "ofPath" -> {
                    return message("route.explorer.decorator.athenz.resourceProvider.path")
                }

                "ofHeader" -> {
                    val header =
                        unwrapped.argumentList.expressions
                            .firstOrNull()
                            ?.let { extractJavaStringValue(it, mutableSetOf()) }
                    return if (header != null) {
                        message("route.explorer.decorator.athenz.resourceProvider.headerValue", header)
                    } else {
                        message("route.explorer.decorator.athenz.resourceProvider.header")
                    }
                }
            }
        }
        return displayText(unwrapped.text)
    }

    private fun methodNameOffset(call: PsiMethodCallExpression): Int =
        call.methodExpression.referenceNameElement
            ?.textRange
            ?.startOffset ?: call.textRange.endOffset

    private fun unwrapAndFollow(expression: PsiExpression?): PsiExpression? {
        var current = expression?.let(::unwrap) ?: return null
        val visited = mutableSetOf<PsiExpression>()
        while (current is PsiReferenceExpression && visited.add(current)) {
            val resolved = current.resolve() as? PsiVariable ?: return current
            current = resolved.initializer?.let(::unwrap) ?: return current
        }
        return current
    }

    private fun unwrap(expression: PsiExpression): PsiExpression {
        var current = expression
        while (true) {
            current =
                when (current) {
                    is PsiParenthesizedExpression -> current.expression ?: return current
                    is PsiTypeCastExpression -> current.operand ?: return current
                    else -> return current
                }
        }
    }

    private fun displayText(text: String): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.length <= DISPLAY_TEXT_LIMIT) {
            return normalized
        }
        return normalized.take(DISPLAY_TEXT_LIMIT) + "…"
    }
}
