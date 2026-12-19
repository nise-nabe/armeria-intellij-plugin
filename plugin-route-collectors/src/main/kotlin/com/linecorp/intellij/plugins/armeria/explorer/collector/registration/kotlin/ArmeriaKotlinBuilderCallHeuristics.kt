package com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.linecorp.intellij.plugins.armeria.explorer.model.ServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteCollectionMetrics
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteSupport
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

object ArmeriaKotlinBuilderCallHeuristics {
    private val IMPLICIT_RECEIVER_SCOPE_METHODS = setOf("apply", "run")
    private val EXPLICIT_PARAMETER_SCOPE_METHODS = setOf("also", "let")
    private val BUILDER_SCOPE_METHOD_NAMES = IMPLICIT_RECEIVER_SCOPE_METHODS + EXPLICIT_PARAMETER_SCOPE_METHODS

    fun looksLikeKotlinBuilderCall(call: KtCallExpression): Boolean {
        if (resolvesKotlinCallToArmeriaServerBuilder(call)) {
            return true
        }
        if (resolveKotlinRegistrationMethodClass(call) != null) {
            return false
        }
        val dotQualified =
            when (val callee = call.calleeExpression) {
                is KtDotQualifiedExpression -> callee
                else -> call.parent as? KtDotQualifiedExpression
            }
        if (dotQualified != null && isKotlinServerBuilderReceiver(dotQualified.receiverExpression)) {
            return true
        }
        val receiverText = dotQualified?.receiverExpression?.text.orEmpty()
        if (ArmeriaRouteSupport.looksLikeRouteDecoratorReceiverText(receiverText)) {
            return true
        }
        return hasKotlinServerBuilderImplicitReceiver(call)
    }

    fun looksLikeArmeriaFluentRouteBuild(call: KtCallExpression): Boolean {
        if (looksLikeKotlinBuilderCall(call)) {
            return true
        }
        var current = ArmeriaKotlinRegistrationChainSupport.parentCallExpression(call)
        while (current != null) {
            if (ArmeriaKotlinExpressionSupport.resolveCallName(current) == "route") {
                return looksLikeKotlinBuilderCall(current)
            }
            current = ArmeriaKotlinRegistrationChainSupport.parentCallExpression(current)
        }
        return false
    }

    fun isClearlyNonArmeriaKotlinRegistrationCall(call: KtCallExpression): Boolean {
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return false
        if (methodName !in ServiceRegistrationMethod.METHOD_NAMES && methodName != "build") {
            return false
        }
        if (looksLikeKotlinBuilderCall(call)) {
            return false
        }
        val resolvedClass = resolveKotlinRegistrationMethodClass(call) ?: return false
        return !resolvedClass.startsWith(ArmeriaRouteSupport.ARMERIA_SERVER_PACKAGE_PREFIX)
    }

    private fun resolveKotlinRegistrationMethodClass(call: KtCallExpression): String? {
        val dotQualified = call.parent as? KtDotQualifiedExpression
        if (dotQualified != null) {
            for (reference in dotQualified.references) {
                containingClassName(reference.resolve())?.let { return it }
            }
        }
        val callee = call.calleeExpression ?: return null
        val references =
            when (callee) {
                is KtNameReferenceExpression -> callee.references.toList()
                is KtDotQualifiedExpression -> callee.references.toList()
                else -> emptyList()
            }
        return references.firstNotNullOfOrNull { reference ->
            containingClassName(reference.resolve())
        }
    }

    private fun containingClassName(resolved: PsiElement?): String? =
        when (resolved) {
            is PsiMethod -> {
                resolved.containingClass?.qualifiedName
            }

            is KtNamedFunction -> {
                val owner = resolved.getParentOfType<KtClassOrObject>(strict = true) ?: return null
                (owner.parent as? KtClassOrObject)?.fqName?.asString() ?: owner.fqName?.asString()
            }

            else -> {
                null
            }
        }

    private fun resolvesKotlinCallToArmeriaServerBuilder(call: KtCallExpression): Boolean {
        ArmeriaRouteCollectionMetrics.current()?.resolveCount?.incrementAndGet()
        val dotQualified = call.parent as? KtDotQualifiedExpression
        if (dotQualified != null) {
            for (reference in dotQualified.references) {
                if (isArmeriaServerBuilderMethod(reference.resolve())) {
                    return true
                }
            }
        }
        val callee = call.calleeExpression ?: return false
        val references =
            when (callee) {
                is KtNameReferenceExpression -> callee.references.toList()
                is KtDotQualifiedExpression -> callee.references.toList()
                else -> emptyList()
            }
        return references.any { isArmeriaServerBuilderMethod(it.resolve()) }
    }

    private fun isArmeriaServerBuilderMethod(resolved: PsiElement?): Boolean =
        containingClassName(resolved)?.startsWith(ArmeriaRouteSupport.ARMERIA_SERVER_PACKAGE_PREFIX) == true

    private fun isKotlinServerBuilderReceiver(receiver: KtExpression): Boolean {
        val receiverExpression = unwrapKotlinReceiverExpression(receiver)
        val receiverText = receiverExpression.text
        if (ArmeriaRouteSupport.looksLikeServerBuilderReceiverText(receiverText)) {
            return true
        }
        if (receiverExpression is KtNameReferenceExpression) {
            when (val resolved = receiverExpression.references.firstOrNull()?.resolve()) {
                is PsiVariable -> {
                    if (ArmeriaRouteSupport.isServerBuilderType(resolved.type.canonicalText)) {
                        return true
                    }
                }

                is KtProperty -> {
                    val typeText = resolveKotlinTypeReferenceText(resolved.typeReference)
                    if (typeText != null && ArmeriaRouteSupport.isServerBuilderType(typeText)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun resolveKotlinTypeReferenceText(typeReference: KtTypeReference?): String? {
        if (typeReference == null) {
            return null
        }
        val userType = typeReference.typeElement as? KtUserType
        val resolved =
            userType
                ?.referenceExpression
                ?.references
                ?.firstOrNull()
                ?.resolve()
        return when (resolved) {
            is KtTypeAlias -> resolved.getTypeReference()?.text ?: typeReference.text
            is KtClassOrObject -> resolved.fqName?.asString() ?: typeReference.text
            else -> typeReference.text
        }
    }

    private fun unwrapKotlinReceiverExpression(receiver: KtExpression): KtExpression =
        when (receiver) {
            is KtUnaryExpression -> receiver.baseExpression?.let(::unwrapKotlinReceiverExpression) ?: receiver
            is KtParenthesizedExpression -> receiver.expression?.let(::unwrapKotlinReceiverExpression) ?: receiver
            else -> receiver
        }

    private fun hasKotlinServerBuilderImplicitReceiver(call: KtCallExpression): Boolean {
        val lambda = call.getParentOfType<KtLambdaExpression>(strict = true) ?: return false
        val lambdaArgument = lambda.parent as? KtValueArgument ?: return false
        val scopeCall = lambdaArgument.parent as? KtCallExpression ?: return false
        val scopeMethod = ArmeriaKotlinExpressionSupport.resolveCallName(scopeCall) ?: return false
        if (scopeMethod !in BUILDER_SCOPE_METHOD_NAMES) {
            return false
        }
        val scopeReceiver =
            when (val callee = scopeCall.calleeExpression) {
                is KtDotQualifiedExpression -> callee.receiverExpression
                else -> (scopeCall.parent as? KtDotQualifiedExpression)?.receiverExpression
            } ?: return false
        if (!isKotlinServerBuilderReceiver(scopeReceiver) && !kotlinReceiverChainContainsServerBuilder(scopeReceiver)) {
            return false
        }
        return when (scopeMethod) {
            in IMPLICIT_RECEIVER_SCOPE_METHODS -> true
            in EXPLICIT_PARAMETER_SCOPE_METHODS -> isKotlinRegistrationOnScopeLambdaParameter(call, lambda)
            else -> false
        }
    }

    private fun isKotlinRegistrationOnScopeLambdaParameter(
        call: KtCallExpression,
        scopeLambda: KtLambdaExpression,
    ): Boolean {
        val dotQualified =
            when (val callee = call.calleeExpression) {
                is KtDotQualifiedExpression -> callee
                else -> call.parent as? KtDotQualifiedExpression
            } ?: return false

        val receiver = dotQualified.receiverExpression
        if (isKotlinServerBuilderReceiver(receiver)) {
            return true
        }
        val receiverName = (receiver as? KtNameReferenceExpression)?.getReferencedName() ?: return false
        if (scopeLambda.valueParameters.any { it.name == receiverName }) {
            return true
        }
        return scopeLambda.valueParameters.isEmpty() && receiverName == "it"
    }

    private fun kotlinReceiverChainContainsServerBuilder(receiver: KtExpression): Boolean {
        var current: KtExpression? = receiver
        while (current != null) {
            if (isKotlinServerBuilderReceiver(current)) {
                return true
            }
            current =
                when (current) {
                    is KtDotQualifiedExpression -> {
                        current.receiverExpression
                    }

                    is KtCallExpression -> {
                        when (val callee = current.calleeExpression) {
                            is KtDotQualifiedExpression -> {
                                callee.receiverExpression
                            }

                            else -> {
                                (current.parent as? KtDotQualifiedExpression)
                                    ?.receiverExpression
                                    ?.takeIf { it !== current }
                            }
                        }
                    }

                    else -> {
                        null
                    }
                }
        }
        return false
    }
}
