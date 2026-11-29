package com.linecorp.intellij.plugins.armeria.explorer.support

import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.linecorp.intellij.plugins.armeria.message
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty

object ArmeriaKotlinAthenzServiceSupport {
    private const val DISPLAY_TEXT_LIMIT = 60

    fun extract(expression: KtExpression): ArmeriaAthenzAuthorization? {
        val chain = mutableListOf<KtCallExpression>()
        collectChain(expression, chain, mutableSetOf())
        if (chain.none { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "newDecorator" }) {
            return null
        }
        val builderCall =
            chain.firstOrNull { call ->
                ArmeriaKotlinExpressionSupport.resolveCallName(call) == "builder" && isAthenzServiceBuilder(call)
            } ?: return null
        val actionCall = chain.firstOrNull { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "action" && it !== builderCall }
        val resourceCall = chain.firstOrNull { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "resource" && it !== builderCall }
        val resourceProviderCall =
            chain.firstOrNull {
                ArmeriaKotlinExpressionSupport.resolveCallName(it) == "resourceProvider" &&
                    it !== builderCall
            }
        val metadata =
            ArmeriaAthenzAuthorization(
                action =
                    actionCall
                        ?.valueArguments
                        ?.firstOrNull()
                        ?.getArgumentExpression()
                        ?.let(ArmeriaKotlinExpressionSupport::extractKotlinStringConstant),
                resource =
                    resourceCall
                        ?.valueArguments
                        ?.firstOrNull()
                        ?.getArgumentExpression()
                        ?.let(ArmeriaKotlinExpressionSupport::extractKotlinStringConstant),
                resourceProvider =
                    resourceProviderCall?.valueArguments?.firstOrNull()?.getArgumentExpression()?.let(
                        ::extractKotlinResourceProvider,
                    ),
                hasAction = actionCall != null,
                hasResource = resourceCall != null || resourceProviderCall != null,
            )
        if ((metadata.missingAction || metadata.missingResource) && usesIntermediateBuilderReference(chain)) {
            return null
        }
        return metadata
    }

    private fun collectChain(
        expression: KtExpression,
        chain: MutableList<KtCallExpression>,
        visited: MutableSet<KtExpression>,
    ) {
        val unwrapped = unwrapAndFollow(expression, visited) ?: return
        if (!visited.add(unwrapped)) {
            return
        }
        when (unwrapped) {
            is KtDotQualifiedExpression -> {
                (unwrapped.selectorExpression as? KtCallExpression)?.let { selector ->
                    if (selector !in chain) {
                        chain += selector
                    }
                }
                collectChain(unwrapped.receiverExpression, chain, visited)
            }

            is KtCallExpression -> {
                if (unwrapped !in chain) {
                    chain += unwrapped
                }
                val parent = unwrapped.parent as? KtDotQualifiedExpression
                if (parent?.selectorExpression == unwrapped) {
                    collectChain(parent.receiverExpression, chain, visited)
                } else {
                    (unwrapped.calleeExpression as? KtDotQualifiedExpression)?.let { callee ->
                        collectChain(callee.receiverExpression, chain, visited)
                    }
                }
            }

            else -> {
            }
        }
    }

    private fun unwrapAndFollow(
        expression: KtExpression,
        visited: MutableSet<KtExpression>,
    ): KtExpression? {
        var current = unwrap(expression)
        while (current is KtNameReferenceExpression) {
            if (!visited.add(current)) {
                return current
            }
            when (val resolved = current.references.firstOrNull()?.resolve()) {
                is KtProperty -> {
                    current = resolved.initializer?.let(::unwrap) ?: return current
                }

                is PsiVariable -> {
                    val initializer = resolved.initializer
                    if (initializer is KtExpression) {
                        current = unwrap(initializer)
                    } else {
                        return current
                    }
                }

                else -> {
                    return current
                }
            }
        }
        return current
    }

    private fun usesIntermediateBuilderReference(chain: List<KtCallExpression>): Boolean {
        val terminal =
            chain.firstOrNull { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "newDecorator" } ?: return false
        val parent = terminal.parent as? KtDotQualifiedExpression
        val receiver =
            when {
                parent?.selectorExpression == terminal -> parent.receiverExpression
                else -> (terminal.calleeExpression as? KtDotQualifiedExpression)?.receiverExpression
            } ?: return false
        val reference = unwrap(receiver) as? KtNameReferenceExpression ?: return false
        val initializer =
            when (val resolved = reference.references.firstOrNull()?.resolve()) {
                is KtProperty -> resolved.initializer
                is PsiVariable -> resolved.initializer as? KtExpression
                else -> null
            } ?: return false
        val initializerChain = mutableListOf<KtCallExpression>()
        collectChain(initializer, initializerChain, mutableSetOf())
        return initializerChain.none { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "newDecorator" }
    }

    private fun isAthenzServiceBuilder(call: KtCallExpression): Boolean {
        val resolved =
            call.calleeExpression
                ?.references
                ?.firstOrNull()
                ?.resolve() as? PsiMethod
        return resolved?.containingClass?.qualifiedName == ArmeriaAthenzServiceSupport.ATHENZ_SERVICE_CLASS
    }

    private fun extractKotlinResourceProvider(expression: KtExpression): String {
        val unwrapped = unwrap(expression)
        if (unwrapped is KtDotQualifiedExpression) {
            val selector = unwrapped.selectorExpression as? KtCallExpression
            when (ArmeriaKotlinExpressionSupport.resolveCallName(selector ?: return displayText(unwrapped.text))) {
                "ofPath" -> {
                    return message("route.explorer.decorator.athenz.resourceProvider.path")
                }

                "ofHeader" -> {
                    val header =
                        selector.valueArguments
                            .firstOrNull()
                            ?.getArgumentExpression()
                            ?.let(ArmeriaKotlinExpressionSupport::extractKotlinStringConstant)
                    return athenzHeaderProviderLabel(header)
                }
            }
        }
        if (unwrapped is KtCallExpression) {
            when (ArmeriaKotlinExpressionSupport.resolveCallName(unwrapped)) {
                "ofPath" -> {
                    return message("route.explorer.decorator.athenz.resourceProvider.path")
                }

                "ofHeader" -> {
                    val header =
                        unwrapped.valueArguments
                            .firstOrNull()
                            ?.getArgumentExpression()
                            ?.let(ArmeriaKotlinExpressionSupport::extractKotlinStringConstant)
                    return athenzHeaderProviderLabel(header)
                }
            }
        }
        return displayText(unwrapped.text)
    }

    private fun athenzHeaderProviderLabel(header: String?): String =
        if (header != null) {
            message("route.explorer.decorator.athenz.resourceProvider.headerValue", header)
        } else {
            message("route.explorer.decorator.athenz.resourceProvider.header")
        }

    private fun unwrap(expression: KtExpression): KtExpression {
        var current = expression
        while (current is KtParenthesizedExpression) {
            current = current.expression ?: return current
        }
        return current
    }

    private fun displayText(text: String): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.length <= DISPLAY_TEXT_LIMIT) {
            return normalized
        }
        return normalized.take(DISPLAY_TEXT_LIMIT) + "…"
    }
}
