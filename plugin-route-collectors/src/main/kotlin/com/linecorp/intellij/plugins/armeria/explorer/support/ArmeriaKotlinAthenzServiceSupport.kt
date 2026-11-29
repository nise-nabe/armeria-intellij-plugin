package com.linecorp.intellij.plugins.armeria.explorer.support

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.linecorp.intellij.plugins.armeria.message
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid

object ArmeriaKotlinAthenzServiceSupport {
    private const val DISPLAY_TEXT_LIMIT = 60
    private val MUTATION_METHODS = setOf("action", "resource", "resourceProvider")
    private val IMPLICIT_RECEIVER_SCOPE_METHODS = setOf("apply", "run")

    fun extract(expression: KtExpression): ArmeriaAthenzAuthorization? {
        val chain = mutableListOf<KtCallExpression>()
        collectChain(expression, chain, mutableSetOf())
        val terminalCall =
            chain.firstOrNull { ArmeriaKotlinExpressionSupport.resolveCallName(it) == "newDecorator" } ?: return null
        val builderCall =
            chain.firstOrNull { call ->
                ArmeriaKotlinExpressionSupport.resolveCallName(call) == "builder" && isAthenzServiceBuilder(call)
            } ?: return null
        val externalMutations = collectBuilderMutations(builderCall, terminalCall)
        val scopedMutations = collectScopedBuilderMutations(chain, terminalCall)
        val actionCall = latestMutation(chain, externalMutations["action"], scopedMutations["action"], "action", builderCall)
        val resourceCall = latestMutation(chain, externalMutations["resource"], scopedMutations["resource"], "resource", builderCall)
        val resourceProviderCall =
            latestMutation(
                chain,
                externalMutations["resourceProvider"],
                scopedMutations["resourceProvider"],
                "resourceProvider",
                builderCall,
            )
        val metadata =
            ArmeriaAthenzAuthorization(
                action =
                    actionCall
                        ?.valueArguments
                        ?.firstOrNull()
                        ?.getArgumentExpression()
                        ?.let { extractKotlinStringValue(it, mutableSetOf()) },
                resource =
                    resourceCall
                        ?.valueArguments
                        ?.firstOrNull()
                        ?.getArgumentExpression()
                        ?.let { extractKotlinStringValue(it, mutableSetOf()) },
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

    private fun latestMutation(
        chain: List<KtCallExpression>,
        externalMutation: KtCallExpression?,
        scopedMutation: KtCallExpression?,
        methodName: String,
        builderCall: KtCallExpression,
    ): KtCallExpression? {
        val mutationOverride = listOfNotNull(externalMutation, scopedMutation).maxByOrNull { it.textRange.endOffset }
        if (mutationOverride != null) {
            return mutationOverride
        }
        return chain
            .filter { ArmeriaKotlinExpressionSupport.resolveCallName(it) == methodName && it !== builderCall }
            .maxByOrNull { it.textRange.endOffset }
    }

    private fun collectBuilderMutations(
        builderCall: KtCallExpression,
        terminalCall: KtCallExpression,
    ): Map<String, KtCallExpression> {
        val builderProperties = findBuilderProperties(builderCall)
        if (builderProperties.isEmpty()) {
            return emptyMap()
        }
        val terminalOffset = terminalCall.textRange.startOffset
        val mutations = mutableMapOf<String, KtCallExpression>()
        builderCall.containingFile.accept(
            object : KtTreeVisitorVoid() {
                override fun visitCallExpression(expression: KtCallExpression) {
                    val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(expression)
                    if (methodName != null && expression.textRange.endOffset <= terminalOffset) {
                        if (methodName in MUTATION_METHODS && isCallOnBuilderProperty(expression, builderProperties)) {
                            val current = mutations[methodName]
                            if (current == null || current.textRange.endOffset < expression.textRange.endOffset) {
                                mutations[methodName] = expression
                            }
                        }
                        if (methodName in IMPLICIT_RECEIVER_SCOPE_METHODS &&
                            isCallOnBuilderProperty(expression, builderProperties)
                        ) {
                            collectScopedMutationCalls(expression, mutations)
                        }
                    }
                    super.visitCallExpression(expression)
                }
            },
        )
        return mutations
    }

    private fun findBuilderProperties(builderCall: KtCallExpression): Set<KtProperty> {
        val properties = mutableSetOf<KtProperty>()
        builderCall.containingFile.accept(
            object : KtTreeVisitorVoid() {
                override fun visitProperty(property: KtProperty) {
                    val initializer = property.initializer
                    if (initializer != null) {
                        val initializerChain = mutableListOf<KtCallExpression>()
                        collectChain(initializer, initializerChain, mutableSetOf())
                        if (initializerChain.any { it == builderCall || it.isEquivalentTo(builderCall) }) {
                            properties += property
                        }
                    }
                    super.visitProperty(property)
                }
            },
        )
        return properties
    }

    private fun isCallOnBuilderProperty(
        call: KtCallExpression,
        builderProperties: Set<KtProperty>,
    ): Boolean {
        var receiver = receiverForCall(call)
        while (receiver != null) {
            val unwrapped = unwrap(receiver)
            val target = referenceTarget(unwrapped)
            if (target is KtProperty && builderProperties.any { it == target || it.isEquivalentTo(target) }) {
                return true
            }
            receiver =
                when (unwrapped) {
                    is KtDotQualifiedExpression -> unwrapped.receiverExpression
                    is KtCallExpression -> receiverForCall(unwrapped)
                    else -> null
                }
        }
        return false
    }

    private fun collectScopedBuilderMutations(
        chain: List<KtCallExpression>,
        terminalCall: KtCallExpression,
    ): Map<String, KtCallExpression> {
        val mutations = mutableMapOf<String, KtCallExpression>()
        val terminalIndex = chain.indexOf(terminalCall)
        chain
            .filterIndexed { index, call ->
                index > terminalIndex &&
                    ArmeriaKotlinExpressionSupport.resolveCallName(call) in IMPLICIT_RECEIVER_SCOPE_METHODS
            }.forEach { scopeCall ->
                collectScopedMutationCalls(scopeCall, mutations)
            }
        return mutations
    }

    private fun collectScopedMutationCalls(
        scopeCall: KtCallExpression,
        mutations: MutableMap<String, KtCallExpression>,
    ) {
        val lambda = scopeLambda(scopeCall) ?: return
        lambda.bodyExpression?.accept(
            object : KtTreeVisitorVoid() {
                override fun visitCallExpression(expression: KtCallExpression) {
                    val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(expression)
                    if (methodName != null &&
                        methodName in MUTATION_METHODS && isAthenzBuilderMutation(expression)
                    ) {
                        val current = mutations[methodName]
                        if (current == null || current.textRange.endOffset < expression.textRange.endOffset) {
                            mutations[methodName] = expression
                        }
                    }
                    super.visitCallExpression(expression)
                }
            },
        )
    }

    private fun scopeLambda(call: KtCallExpression): KtLambdaExpression? =
        call.lambdaArguments.firstOrNull()?.getLambdaExpression()
            ?: (call.valueArguments.firstOrNull()?.getArgumentExpression() as? KtLambdaExpression)

    private fun isAthenzBuilderMutation(call: KtCallExpression): Boolean {
        val receiver = receiverForCall(call)
        if (receiver != null && !isImplicitReceiverChain(receiver)) {
            return false
        }
        val callee = call.calleeExpression ?: return false
        var sawResolution = false
        for (reference in callee.references) {
            val resolved = reference.resolve()
            if (resolved != null) {
                sawResolution = true
            }
            val method = resolved as? PsiMethod
            if (method?.containingClass?.qualifiedName == ArmeriaAthenzServiceSupport.ATHENZ_SERVICE_BUILDER_CLASS) {
                return true
            }
        }
        return !sawResolution
    }

    private fun isImplicitReceiverChain(expression: KtExpression): Boolean {
        var current: KtExpression? = unwrap(expression)
        while (current != null) {
            when (current) {
                is KtThisExpression -> {
                    return true
                }

                is KtCallExpression -> {
                    val receiver = receiverForCall(current)
                    if (receiver == null) {
                        val callName = ArmeriaKotlinExpressionSupport.resolveCallName(current)
                        return isTransparentImplicitScope(current) ||
                            (callName in MUTATION_METHODS && isAthenzBuilderMutation(current))
                    }
                    current = unwrap(receiver)
                }

                is KtDotQualifiedExpression -> {
                    current = unwrap(current.receiverExpression)
                }

                else -> {
                    return false
                }
            }
        }
        return false
    }

    private fun isTransparentImplicitScope(call: KtCallExpression): Boolean =
        when (ArmeriaKotlinExpressionSupport.resolveCallName(call)) {
            "apply" -> {
                true
            }

            "run" -> {
                scopeLambda(call)
                    ?.bodyExpression
                    ?.statements
                    ?.lastOrNull()
                    ?.let(::isImplicitReceiverChain) == true
            }

            else -> {
                false
            }
        }

    private fun extractKotlinStringValue(
        expression: KtExpression,
        visitedTargets: MutableSet<PsiElement>,
    ): String? {
        val unwrapped = unwrap(expression)
        if (unwrapped is KtBinaryExpression && unwrapped.operationToken == KtTokens.PLUS) {
            val left = unwrapped.left?.let { extractKotlinStringValue(it, visitedTargets.toMutableSet()) }
            val right = unwrapped.right?.let { extractKotlinStringValue(it, visitedTargets.toMutableSet()) }
            return if (left != null && right != null) left + right else null
        }
        if (unwrapped is KtNameReferenceExpression || unwrapped is KtDotQualifiedExpression) {
            val target = referenceTarget(unwrapped)
            if (target != null && visitedTargets.add(target)) {
                val assignment = findLatestAssignmentBefore(target, unwrapped.textRange.startOffset, unwrapped)
                if (assignment != null) {
                    if (assignment.operationToken != KtTokens.EQ) {
                        return null
                    }
                    val rhs = assignment.right ?: return null
                    return extractKotlinStringValue(rhs, visitedTargets)
                }
                when (target) {
                    is KtProperty -> {
                        return target.initializer?.let { extractKotlinStringValue(it, visitedTargets) }
                    }

                    is PsiVariable -> {
                        return ArmeriaRouteSupport.evaluateJavaStringConstant(target)
                    }
                }
            }
        }
        return ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(unwrapped)
    }

    private fun findLatestAssignmentBefore(
        target: PsiElement,
        useOffset: Int,
        context: KtExpression,
    ): KtBinaryExpression? {
        var latest: KtBinaryExpression? = null
        context.containingFile.accept(
            object : KtTreeVisitorVoid() {
                override fun visitBinaryExpression(expression: KtBinaryExpression) {
                    val assignedTarget = expression.left?.let(::referenceTarget)
                    if (expression.operationToken == KtTokens.EQ &&
                        assignedTarget != null &&
                        sameDeclaration(assignedTarget, target) &&
                        expression.textRange.endOffset <= useOffset &&
                        (latest == null || expression.textRange.endOffset > latest!!.textRange.endOffset)
                    ) {
                        latest = expression
                    }
                    super.visitBinaryExpression(expression)
                }
            },
        )
        return latest
    }

    private fun referenceTarget(expression: KtExpression?): PsiElement? {
        val reference =
            when (expression) {
                is KtDotQualifiedExpression -> expression.selectorExpression
                else -> expression
            } ?: return null
        return reference.references
            .mapNotNull { it.resolve() }
            .firstOrNull { it is KtProperty || it is PsiVariable }
    }

    private fun sameDeclaration(
        first: PsiElement,
        second: PsiElement,
    ): Boolean = first == second || first.isEquivalentTo(second)

    private fun receiverForCall(call: KtCallExpression): KtExpression? {
        val parent = call.parent as? KtDotQualifiedExpression
        if (parent?.selectorExpression == call) {
            return parent.receiverExpression
        }
        return (call.calleeExpression as? KtDotQualifiedExpression)?.receiverExpression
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
                            ?.let { extractKotlinStringValue(it, mutableSetOf()) }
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
                            ?.let { extractKotlinStringValue(it, mutableSetOf()) }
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
