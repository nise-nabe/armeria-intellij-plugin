package com.linecorp.intellij.plugins.armeria.explorer.support

import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiMethodCallExpression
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
    private const val DISPLAY_TEXT_LIMIT = 60

    fun extract(expression: PsiExpression): ArmeriaAthenzAuthorization? {
        val chain = mutableListOf<PsiMethodCallExpression>()
        var current: PsiExpression? = unwrapAndFollow(expression)
        val visited = mutableSetOf<PsiExpression>()
        while (current is PsiMethodCallExpression && visited.add(current)) {
            chain += current
            current = unwrapAndFollow(current.methodExpression.qualifierExpression)
        }
        val builderCall =
            chain.firstOrNull { call ->
                call.methodExpression.referenceName == "builder" && isAthenzServiceBuilder(call)
            } ?: return null
        if (!chain.any { it.methodExpression.referenceName == "newDecorator" }) {
            return null
        }
        val actionCall = chain.firstOrNull { it.methodExpression.referenceName == "action" && it !== builderCall }
        val resourceCall = chain.firstOrNull { it.methodExpression.referenceName == "resource" && it !== builderCall }
        val resourceProviderCall = chain.firstOrNull { it.methodExpression.referenceName == "resourceProvider" && it !== builderCall }
        val metadata =
            ArmeriaAthenzAuthorization(
                action =
                    actionCall
                        ?.argumentList
                        ?.expressions
                        ?.firstOrNull()
                        ?.let(ArmeriaRouteSupport::extractJavaStringConstant),
                resource =
                    resourceCall
                        ?.argumentList
                        ?.expressions
                        ?.firstOrNull()
                        ?.let(ArmeriaRouteSupport::extractJavaStringConstant),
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
                            ?.let(ArmeriaRouteSupport::extractJavaStringConstant)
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
