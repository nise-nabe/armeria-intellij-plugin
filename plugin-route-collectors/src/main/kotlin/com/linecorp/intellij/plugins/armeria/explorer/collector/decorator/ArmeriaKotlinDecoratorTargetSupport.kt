package com.linecorp.intellij.plugins.armeria.explorer.collector.decorator
import com.intellij.psi.PsiVariable
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaAthenzServiceSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinAthenzServiceSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteCollectionMetrics
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteTargetExtractor
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassLiteralExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty

internal object ArmeriaKotlinDecoratorTargetSupport {
    private val DECORATOR_PATH_PARAM_NAMES = listOf("pathPattern", "path", "prefix")

    fun extractKotlinDecoratorCandidate(call: KtCallExpression): ArmeriaDecoratorSupport.DecoratorCandidate? {
        val arguments = call.valueArguments
        val hasNamedPathArgument =
            arguments.any { argument ->
                argument.getArgumentName()?.asName?.identifier in DECORATOR_PATH_PARAM_NAMES
            }
        val pathPatternExpression =
            if (arguments.size >= 2 || hasNamedPathArgument) {
                ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, DECORATOR_PATH_PARAM_NAMES, 0)
            } else {
                null
            }
        val pathPattern =
            if (pathPatternExpression != null) {
                // An unresolvable path argument means unknown scope — do not treat
                // the decorator as global.
                extractKotlinPathPattern(pathPatternExpression) ?: return null
            } else {
                null
            }
        val decoratorArgument =
            ArmeriaKotlinExpressionSupport.findArgumentExpression(
                arguments,
                listOf("decorator", "decoratingHttpServiceFunction"),
                if (pathPatternExpression != null) 1 else 0,
            ) ?: return null
        val athenzLabel =
            ArmeriaKotlinAthenzServiceSupport
                .extract(decoratorArgument)
                ?.let(ArmeriaAthenzServiceSupport::label)
        return ArmeriaDecoratorSupport.DecoratorCandidate(
            athenzLabel ?: ArmeriaDecoratorSupport.labelDecorator(extractKotlinDecoratorTarget(decoratorArgument)),
            pathPattern,
        )
    }

    fun extractKotlinDecoratorTarget(expression: KtExpression): String {
        val unwrapped = unwrapKotlinDecoratorExpression(expression) ?: return expression.text
        if (unwrapped is KtClassLiteralExpression) {
            val classReceiver = unwrapped.receiverExpression
            if (classReceiver is KtNameReferenceExpression) {
                ArmeriaKotlinDecoratorChainSupport
                    .resolveQualifiedClassName(classReceiver.references.firstOrNull()?.resolve())
                    ?.let { return it }
            }
            return unwrapped.text.removeSuffix("::class")
        }
        if (unwrapped is KtDotQualifiedExpression) {
            val receiver = unwrapped.receiverExpression
            if (receiver is KtClassLiteralExpression) {
                val classReceiver = receiver.receiverExpression
                if (classReceiver is KtNameReferenceExpression) {
                    ArmeriaKotlinDecoratorChainSupport
                        .resolveQualifiedClassName(classReceiver.references.firstOrNull()?.resolve())
                        ?.let { return it }
                }
                return receiver.text.removeSuffix("::class")
            }
            val selector = unwrapped.selectorExpression
            if (selector is KtCallExpression) {
                return extractKotlinDecoratorTargetFromCall(selector, expression)
            }
            ArmeriaKotlinDecoratorChainSupport
                .resolveQualifiedClassName(receiver.references.firstOrNull()?.resolve())
                ?.let { return it }
        }
        if (unwrapped is KtCallExpression) {
            return extractKotlinDecoratorTargetFromCall(unwrapped, expression)
        }
        if (unwrapped is KtNameReferenceExpression) {
            when (val resolved = unwrapped.references.firstOrNull()?.resolve()) {
                is KtProperty -> {
                    resolved.initializer?.let { return extractKotlinDecoratorTarget(it) }
                    ArmeriaKotlinDecoratorChainSupport.resolveKotlinTypeReferenceText(resolved.typeReference)?.let { return it }
                }

                is PsiVariable -> {
                    resolved.initializer?.let { initializer ->
                        if (initializer is KtExpression) {
                            return extractKotlinDecoratorTarget(initializer)
                        }
                        return ArmeriaRouteTargetExtractor.extractTarget(initializer)
                    }
                    return resolved.type.presentableText
                }
            }
            ArmeriaKotlinDecoratorChainSupport
                .resolveQualifiedClassName(unwrapped.references.firstOrNull()?.resolve())
                ?.let { return it }
        }
        return expression.text
    }

    private fun extractKotlinDecoratorTargetFromCall(
        call: KtCallExpression,
        fallback: KtExpression,
    ): String {
        val callee = call.calleeExpression
        val methodName =
            when (callee) {
                is KtDotQualifiedExpression -> callee.selectorExpression?.text
                else -> callee?.text
            }
        if (methodName == "build") {
            ArmeriaKotlinDecoratorChainSupport.kotlinChainReceiver(call)?.let { receiver ->
                return extractKotlinDecoratorTarget(receiver)
            }
        }
        if (methodName == "builder" || methodName == "newDecorator") {
            ArmeriaKotlinDecoratorChainSupport.kotlinChainReceiver(call)?.let { receiver ->
                val fromReceiver = extractKotlinDecoratorTarget(receiver)
                if (fromReceiver != methodName && fromReceiver != receiver.text) {
                    return fromReceiver
                }
            }
            ArmeriaRouteCollectionMetrics.current()?.resolveCount?.incrementAndGet()
            val references =
                when (callee) {
                    is KtDotQualifiedExpression -> callee.references.toList()
                    is KtNameReferenceExpression -> callee.references.toList()
                    else -> emptyList()
                }
            references.firstOrNull()?.resolve()?.let { resolved ->
                ArmeriaKotlinDecoratorChainSupport.resolveQualifiedClassName(resolved)?.let { return it }
            }
        }
        ArmeriaKotlinDecoratorChainSupport.kotlinChainReceiver(call)?.let { receiver ->
            val fromReceiver = extractKotlinDecoratorTarget(receiver)
            if (fromReceiver != methodName && fromReceiver != "build" && fromReceiver != receiver.text) {
                return fromReceiver
            }
        }
        return methodName ?: fallback.text
    }

    private fun unwrapKotlinDecoratorExpression(expression: KtExpression?): KtExpression? {
        var current = expression ?: return null
        while (true) {
            current =
                when (current) {
                    is KtParenthesizedExpression -> current.expression ?: return null
                    else -> return current
                }
        }
    }

    private fun extractKotlinPathPattern(expression: KtExpression?): String? =
        ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(expression)
}
