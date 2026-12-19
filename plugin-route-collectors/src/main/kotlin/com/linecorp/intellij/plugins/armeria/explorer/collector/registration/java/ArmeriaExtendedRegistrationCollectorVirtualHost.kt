package com.linecorp.intellij.plugins.armeria.explorer.collector.registration.java
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLambdaExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollectorServiceRegistration
import com.linecorp.intellij.plugins.armeria.explorer.collector.annotation.ArmeriaTimeoutSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.decorator.ArmeriaDecoratorSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.ArmeriaBuilderCallHeuristics
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.ArmeriaRouteVirtualHostAnnotator
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.CoreServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteProtocol
import com.linecorp.intellij.plugins.armeria.explorer.model.ServiceRegistrationMethod

internal object ArmeriaExtendedRegistrationCollectorVirtualHost {
    fun addVirtualHost(
        expression: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
    ) {
        val key = ArmeriaJavaRegistrationChainSupport.registrationKey(expression) ?: return
        val hostname =
            ArmeriaJavaRegistrationChainSupport.extractString(expression.argumentList.expressions.firstOrNull())
        if (hostname == null) {
            // Scoped registrations after an unresolved hostname must not appear as
            // default-host routes. Inner virtualHost calls with a resolved hostname
            // are still collected.
            seenRegistrations.add(key)
            suppressUnresolvedVirtualHostScope(expression, routes, seenRegistrations)
            return
        }
        if (seenRegistrations.add(key)) {
            routes +=
                ArmeriaRoute.create(
                    element = expression,
                    protocol = RouteProtocol.HTTP.presentableName(),
                    protocolType = RouteProtocol.HTTP,
                    httpMethod = "",
                    path = "/",
                    target = hostname,
                    routeMatch = RouteMatch.VIRTUAL_HOST,
                    virtualHostName = hostname,
                    decorators = ArmeriaDecoratorSupport.collectProgrammaticDecorators(expression, "/"),
                    timeoutHints = ArmeriaTimeoutSupport.collectBuilderTimeoutHints(expression),
                )
        }
        collectVirtualHostScopedRegistrations(expression, routes, seenRegistrations, hostname)
    }

    private fun collectVirtualHostScopedRegistrations(
        virtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
    ) {
        val scopedKeys = linkedSetOf<String>()
        collectForwardChainedRegistrations(virtualHostCall, routes, seenRegistrations, hostname, scopedKeys)
        for (argument in virtualHostCall.argumentList.expressions) {
            val lambdaBody = (argument as? PsiLambdaExpression)?.body ?: continue
            collectRegistrationsInVirtualHostScope(
                lambdaBody,
                virtualHostCall,
                routes,
                seenRegistrations,
                hostname,
                scopedKeys,
            )
        }
        ArmeriaRouteVirtualHostAnnotator.annotateMatchingKeys(routes, scopedKeys, hostname) { route ->
            val element = route.pointer.element as? PsiMethodCallExpression ?: return@annotateMatchingKeys null
            ArmeriaJavaRegistrationChainSupport.registrationKey(element)
        }
    }

    private fun collectForwardChainedRegistrations(
        virtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        var current = ArmeriaJavaRegistrationChainSupport.findImmediateNextChainedCall(virtualHostCall)
        while (current != null) {
            val methodName = current.methodExpression.referenceName
            if ((methodName == "build" && current.argumentList.expressionCount == 0) ||
                methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName
            ) {
                break
            }
            processVirtualHostScopedCall(current, routes, seenRegistrations, hostname, scopedKeys)
            current = ArmeriaJavaRegistrationChainSupport.findImmediateNextChainedCall(current)
        }
    }

    private fun collectRegistrationsInVirtualHostScope(
        root: PsiElement,
        outerVirtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        val methodCalls =
            buildList {
                if (root is PsiMethodCallExpression) {
                    add(root)
                }
                addAll(PsiTreeUtil.findChildrenOfType(root, PsiMethodCallExpression::class.java))
            }
        methodCalls.forEach { nested ->
            if (nested == outerVirtualHostCall || isInsideInnerVirtualHost(nested, outerVirtualHostCall)) {
                return@forEach
            }
            processVirtualHostScopedCall(nested, routes, seenRegistrations, hostname, scopedKeys)
        }
    }

    private fun suppressUnresolvedVirtualHostScope(
        virtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
    ) {
        val scopedKeys = linkedSetOf<String>()
        suppressForwardChainedRegistrations(virtualHostCall, routes, seenRegistrations, scopedKeys)
        for (argument in virtualHostCall.argumentList.expressions) {
            val lambdaBody = (argument as? PsiLambdaExpression)?.body ?: continue
            suppressRegistrationsInVirtualHostScope(
                lambdaBody,
                virtualHostCall,
                routes,
                seenRegistrations,
                scopedKeys,
            )
        }
        if (scopedKeys.isEmpty()) {
            return
        }
        routes.removeAll { route ->
            val element = route.pointer.element as? PsiMethodCallExpression ?: return@removeAll false
            val routeKey = ArmeriaJavaRegistrationChainSupport.registrationKey(element) ?: return@removeAll false
            routeKey in scopedKeys
        }
    }

    private fun suppressForwardChainedRegistrations(
        virtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        var current = ArmeriaJavaRegistrationChainSupport.findImmediateNextChainedCall(virtualHostCall)
        while (current != null) {
            val methodName = current.methodExpression.referenceName
            if ((methodName == "build" && current.argumentList.expressionCount == 0) ||
                methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName
            ) {
                break
            }
            suppressVirtualHostScopedCall(current, routes, seenRegistrations, scopedKeys)
            current = ArmeriaJavaRegistrationChainSupport.findImmediateNextChainedCall(current)
        }
    }

    private fun suppressRegistrationsInVirtualHostScope(
        root: PsiElement,
        outerVirtualHostCall: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        val methodCalls =
            buildList {
                if (root is PsiMethodCallExpression) {
                    add(root)
                }
                addAll(PsiTreeUtil.findChildrenOfType(root, PsiMethodCallExpression::class.java))
            }
        methodCalls.forEach { nested ->
            if (nested == outerVirtualHostCall || isInsideInnerVirtualHost(nested, outerVirtualHostCall)) {
                return@forEach
            }
            suppressVirtualHostScopedCall(nested, routes, seenRegistrations, scopedKeys)
        }
    }

    private fun suppressVirtualHostScopedCall(
        call: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        val methodName = call.methodExpression.referenceName ?: return
        when {
            methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName -> {
                if (ArmeriaBuilderCallHeuristics.isClearlyNonArmeriaJavaRegistrationCall(call)) {
                    return
                }
                addVirtualHost(call, routes, seenRegistrations)
            }

            methodName == "build" ||
                methodName in CoreServiceRegistrationMethod.METHOD_NAMES ||
                methodName in ServiceRegistrationMethod.EXTENDED_METHOD_NAMES -> {
                if (methodName != "build" &&
                    ArmeriaBuilderCallHeuristics.isClearlyNonArmeriaJavaRegistrationCall(call)
                ) {
                    return
                }
                recordScopedCallAndDescendants(call, scopedKeys, seenRegistrations)
            }
        }
    }

    private fun recordScopedCallAndDescendants(
        call: PsiMethodCallExpression,
        scopedKeys: MutableSet<String>,
        seenRegistrations: MutableSet<String>,
    ) {
        recordCallKey(call, scopedKeys, seenRegistrations)
        // Java method-call PSI includes the qualifier chain, so only argument
        // subtrees belong to this registration (e.g. Route.builder()...build()).
        for (argument in call.argumentList.expressions) {
            if (argument is PsiMethodCallExpression) {
                recordCallKey(argument, scopedKeys, seenRegistrations)
            }
            for (nested in PsiTreeUtil.findChildrenOfType(argument, PsiMethodCallExpression::class.java)) {
                recordCallKey(nested, scopedKeys, seenRegistrations)
            }
        }
    }

    private fun recordCallKey(
        call: PsiMethodCallExpression,
        scopedKeys: MutableSet<String>,
        seenRegistrations: MutableSet<String>,
    ) {
        ArmeriaJavaRegistrationChainSupport.registrationKey(call)?.let { scopedKey ->
            scopedKeys += scopedKey
            seenRegistrations += scopedKey
        }
    }

    private fun isInsideInnerVirtualHost(
        element: PsiElement,
        outerVirtualHostCall: PsiMethodCallExpression,
    ): Boolean {
        var parent = element.parent
        while (parent != null && parent != outerVirtualHostCall) {
            if (parent is PsiMethodCallExpression &&
                parent.methodExpression.referenceName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName &&
                parent != outerVirtualHostCall
            ) {
                return true
            }
            parent = parent.parent
        }
        var qualifier = (element as? PsiMethodCallExpression)?.methodExpression?.qualifierExpression
        while (qualifier != null && qualifier != outerVirtualHostCall) {
            if (qualifier is PsiMethodCallExpression &&
                qualifier.methodExpression.referenceName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName &&
                qualifier != outerVirtualHostCall
            ) {
                return true
            }
            qualifier = (qualifier as? PsiMethodCallExpression)?.methodExpression?.qualifierExpression
        }
        return false
    }

    private fun processVirtualHostScopedCall(
        call: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        val methodName = call.methodExpression.referenceName ?: return
        when {
            methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName -> {
                if (ArmeriaBuilderCallHeuristics.isClearlyNonArmeriaJavaRegistrationCall(call)) {
                    return
                }
                addVirtualHost(call, routes, seenRegistrations)
            }

            methodName == "build" -> {
                val sizeBefore = routes.size
                if (ArmeriaBuilderCallHeuristics.looksLikeArmeriaFluentRouteBuild(call)) {
                    ArmeriaExtendedRegistrationCollectorFluentRoute.tryCollectFluentRoute(
                        call,
                        routes,
                        seenRegistrations,
                        requireBuilderCall = true,
                    )
                }
                ArmeriaJavaRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }

            methodName in CoreServiceRegistrationMethod.METHOD_NAMES -> {
                if (ArmeriaBuilderCallHeuristics.isClearlyNonArmeriaJavaRegistrationCall(call)) {
                    return
                }
                val sizeBefore = routes.size
                ArmeriaRouteCollectorServiceRegistration.addServiceRegistrationFromCall(call, routes, seenRegistrations)
                ArmeriaJavaRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }

            methodName in ServiceRegistrationMethod.EXTENDED_METHOD_NAMES -> {
                if (ArmeriaBuilderCallHeuristics.isClearlyNonArmeriaJavaRegistrationCall(call)) {
                    return
                }
                val sizeBefore = routes.size
                ArmeriaExtendedRegistrationCollector.collectFromMethodCall(call, routes, seenRegistrations, requireBuilderCall = false)
                ArmeriaJavaRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }
        }
    }

    private fun annotateVirtualHostForCall(
        call: PsiMethodCallExpression,
        routes: MutableList<ArmeriaRoute>,
        sizeBefore: Int,
        hostname: String,
    ) {
        val key = ArmeriaJavaRegistrationChainSupport.registrationKey(call)
        if (key != null) {
            ArmeriaRouteVirtualHostAnnotator.annotateByKey(routes, key, hostname) { route ->
                val element = route.pointer.element as? PsiMethodCallExpression ?: return@annotateByKey null
                ArmeriaJavaRegistrationChainSupport.registrationKey(element)
            }
        } else {
            ArmeriaRouteVirtualHostAnnotator.annotateRoutesAddedSince(routes, sizeBefore, hostname)
        }
    }
}
