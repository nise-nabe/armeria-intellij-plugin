package com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.RegistrationChainStep
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteSupport
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

internal object ArmeriaKotlinRegistrationChainSupport {
    fun registrationKey(call: KtCallExpression): String? {
        val virtualFile = call.containingKtFile.virtualFile ?: return null
        val methodName = resolveCallName(call) ?: return null
        return ArmeriaRouteSupport.registrationKey(
            virtualFile.path,
            call.textRange,
            methodName,
        )
    }

    fun resolveCallName(call: KtCallExpression): String? = ArmeriaKotlinExpressionSupport.resolveCallName(call)

    fun toChainStep(call: KtCallExpression): RegistrationChainStep {
        val methodName = resolveCallName(call).orEmpty()
        val arguments = call.valueArguments
        val firstArg =
            when (methodName) {
                "path" -> {
                    if (arguments.size >= 2 || arguments.any { it.getArgumentName()?.asName?.identifier == "prefix" }) {
                        ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "prefix", 0)
                    } else {
                        ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "pathPattern", 0)
                    }
                }

                "pathPrefix" -> {
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, listOf("pathPrefix", "prefix"), 0)
                }

                else -> {
                    arguments.firstOrNull { it.getArgumentName() == null }?.getArgumentExpression()
                        ?: arguments.firstOrNull()?.getArgumentExpression()
                }
            }
        val secondArg =
            if (methodName == "path") {
                ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "pathPattern", 1)
            } else {
                arguments.filter { it.getArgumentName() == null }.getOrNull(1)?.getArgumentExpression()
                    ?: arguments.getOrNull(1)?.getArgumentExpression()
            }
        return RegistrationChainStep(
            methodName = methodName,
            firstStringArg = ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(firstArg),
            rawMethodArgs = arguments.mapNotNull { it.getArgumentExpression()?.text },
            secondStringArg = ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(secondArg),
        )
    }

    fun methodCallsBetweenInStatement(
        start: KtCallExpression,
        stopExclusive: KtCallExpression?,
    ): List<KtCallExpression> {
        val calls = mutableListOf(start)
        var current = start
        while (true) {
            val next = findNextChainedCall(current) ?: break
            if (next === stopExclusive) {
                break
            }
            calls += next
            current = next
        }
        return calls
    }

    fun parentCallExpression(call: KtCallExpression): KtCallExpression? {
        val parent = call.parent
        return when (parent) {
            is KtDotQualifiedExpression -> {
                when (val receiver = parent.receiverExpression) {
                    is KtCallExpression -> receiver.takeIf { it !== call }
                    is KtDotQualifiedExpression -> receiver.selectorExpression as? KtCallExpression
                    else -> null
                }
            }

            else -> {
                null
            }
        }
    }

    fun findForwardChainedCall(
        start: KtCallExpression,
        predicate: (KtCallExpression) -> Boolean,
    ): KtCallExpression? {
        var current: KtCallExpression? = start
        while (current != null) {
            if (predicate(current)) {
                return current
            }
            current = findNextChainedCall(current)
        }
        return null
    }

    fun findNextChainedCall(call: KtCallExpression): KtCallExpression? {
        val parent = call.parent
        if (parent is KtDotQualifiedExpression && parent.receiverExpression == call) {
            return parent.selectorExpression as? KtCallExpression
        }
        if (parent is KtDotQualifiedExpression) {
            val grandParent = parent.parent as? KtDotQualifiedExpression
            if (grandParent != null && grandParent.receiverExpression == parent) {
                return grandParent.selectorExpression as? KtCallExpression
            }
        }
        return null
    }
}
