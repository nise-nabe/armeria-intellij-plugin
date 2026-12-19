package com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin
import com.intellij.psi.PsiElement
import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaKotlinRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.collector.annotation.ArmeriaKotlinTimeoutSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.decorator.ArmeriaKotlinDecoratorSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.ArmeriaRouteVirtualHostAnnotator
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.CoreServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteProtocol
import com.linecorp.intellij.plugins.armeria.explorer.model.ServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.psi.forEachDescendant
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

internal object ArmeriaKotlinExtendedRegistrationCollectorVirtualHost {
    fun addVirtualHost(
        call: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
    ) {
        val key = ArmeriaKotlinRegistrationChainSupport.registrationKey(call) ?: return
        val hostnameArg =
            ArmeriaKotlinExpressionSupport.findArgumentExpression(
                call.valueArguments,
                listOf("hostname", "hostnamePattern"),
                0,
            )
        val hostname = ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(hostnameArg)
        if (hostname == null) {
            // Scoped registrations after an unresolved hostname must not appear as
            // default-host routes. Inner virtualHost calls with a resolved hostname
            // are still collected.
            seenRegistrations.add(key)
            suppressUnresolvedVirtualHostScope(call, routes, seenRegistrations)
            return
        }
        if (seenRegistrations.add(key)) {
            routes +=
                ArmeriaRoute.create(
                    element = call,
                    protocol = RouteProtocol.HTTP.presentableName(),
                    protocolType = RouteProtocol.HTTP,
                    httpMethod = "",
                    path = "/",
                    target = hostname,
                    routeMatch = RouteMatch.VIRTUAL_HOST,
                    virtualHostName = hostname,
                    decorators = ArmeriaKotlinDecoratorSupport.collectProgrammaticDecorators(call, "/"),
                    timeoutHints = ArmeriaKotlinTimeoutSupport.collectBuilderTimeoutHints(call),
                )
        }
        collectVirtualHostScopedRegistrations(call, routes, seenRegistrations, hostname)
    }

    private fun collectVirtualHostScopedRegistrations(
        virtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
    ) {
        val scopedKeys = linkedSetOf<String>()
        collectForwardChainedRegistrations(virtualHostCall, routes, seenRegistrations, hostname, scopedKeys)
        for (argument in virtualHostCall.valueArguments) {
            val argumentExpression = argument.getArgumentExpression() ?: continue
            val lambdaBody =
                (
                    argumentExpression as? KtLambdaExpression
                        ?: argumentExpression.getParentOfType<KtLambdaExpression>(strict = false)
                )?.bodyExpression
                    ?: continue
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
            val element = route.pointer.element as? KtCallExpression ?: return@annotateMatchingKeys null
            ArmeriaKotlinRegistrationChainSupport.registrationKey(element)
        }
    }

    private fun collectForwardChainedRegistrations(
        virtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        var current = ArmeriaKotlinRegistrationChainSupport.findNextChainedCall(virtualHostCall)
        while (current != null) {
            val methodName = ArmeriaKotlinRegistrationChainSupport.resolveCallName(current)
            if ((methodName == "build" && current.valueArguments.isEmpty()) ||
                methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName
            ) {
                break
            }
            processVirtualHostScopedCall(current, routes, seenRegistrations, hostname, scopedKeys)
            current = ArmeriaKotlinRegistrationChainSupport.findNextChainedCall(current)
        }
    }

    private fun collectRegistrationsInVirtualHostScope(
        root: KtExpression,
        outerVirtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        val calls =
            buildList {
                if (root is KtCallExpression) {
                    add(root)
                }
                root.forEachDescendant { element ->
                    (element as? KtCallExpression)?.let(::add)
                }
            }
        calls.forEach { nested ->
            if (nested == outerVirtualHostCall || isInsideInnerVirtualHost(nested, outerVirtualHostCall)) {
                return@forEach
            }
            processVirtualHostScopedCall(nested, routes, seenRegistrations, hostname, scopedKeys)
        }
    }

    private fun suppressUnresolvedVirtualHostScope(
        virtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
    ) {
        val scopedKeys = linkedSetOf<String>()
        suppressForwardChainedRegistrations(virtualHostCall, routes, seenRegistrations, scopedKeys)
        for (argument in virtualHostCall.valueArguments) {
            val argumentExpression = argument.getArgumentExpression() ?: continue
            val lambdaBody =
                (
                    argumentExpression as? KtLambdaExpression
                        ?: argumentExpression.getParentOfType<KtLambdaExpression>(strict = false)
                )?.bodyExpression
                    ?: continue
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
            val element = route.pointer.element as? KtCallExpression ?: return@removeAll false
            val routeKey = ArmeriaKotlinRegistrationChainSupport.registrationKey(element) ?: return@removeAll false
            routeKey in scopedKeys
        }
    }

    private fun suppressForwardChainedRegistrations(
        virtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        var current = ArmeriaKotlinRegistrationChainSupport.findNextChainedCall(virtualHostCall)
        while (current != null) {
            val methodName = ArmeriaKotlinRegistrationChainSupport.resolveCallName(current)
            if ((methodName == "build" && current.valueArguments.isEmpty()) ||
                methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName
            ) {
                break
            }
            suppressVirtualHostScopedCall(current, routes, seenRegistrations, scopedKeys)
            current = ArmeriaKotlinRegistrationChainSupport.findNextChainedCall(current)
        }
    }

    private fun suppressRegistrationsInVirtualHostScope(
        root: KtExpression,
        outerVirtualHostCall: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        val calls =
            buildList {
                if (root is KtCallExpression) {
                    add(root)
                }
                root.forEachDescendant { element ->
                    (element as? KtCallExpression)?.let(::add)
                }
            }
        calls.forEach { nested ->
            if (nested == outerVirtualHostCall || isInsideInnerVirtualHost(nested, outerVirtualHostCall)) {
                return@forEach
            }
            suppressVirtualHostScopedCall(nested, routes, seenRegistrations, scopedKeys)
        }
    }

    private fun suppressVirtualHostScopedCall(
        call: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        scopedKeys: MutableSet<String>,
    ) {
        val methodName = ArmeriaKotlinRegistrationChainSupport.resolveCallName(call) ?: return
        when {
            methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName -> {
                if (ArmeriaKotlinBuilderCallHeuristics.isClearlyNonArmeriaKotlinRegistrationCall(call)) {
                    return
                }
                addVirtualHost(call, routes, seenRegistrations)
            }

            methodName == "build" ||
                methodName in CoreServiceRegistrationMethod.METHOD_NAMES ||
                methodName in ServiceRegistrationMethod.EXTENDED_METHOD_NAMES -> {
                if (methodName != "build" &&
                    ArmeriaKotlinBuilderCallHeuristics.isClearlyNonArmeriaKotlinRegistrationCall(call)
                ) {
                    return
                }
                recordScopedCallAndDescendants(call, scopedKeys, seenRegistrations)
            }
        }
    }

    private fun recordScopedCallAndDescendants(
        call: KtCallExpression,
        scopedKeys: MutableSet<String>,
        seenRegistrations: MutableSet<String>,
    ) {
        recordCallKey(call, scopedKeys, seenRegistrations)
        for (argument in call.valueArguments) {
            val argumentExpression = argument.getArgumentExpression() ?: continue
            if (argumentExpression is KtCallExpression) {
                recordCallKey(argumentExpression, scopedKeys, seenRegistrations)
            }
            argumentExpression.forEachDescendant { element ->
                (element as? KtCallExpression)?.let { nested ->
                    recordCallKey(nested, scopedKeys, seenRegistrations)
                }
            }
        }
    }

    private fun recordCallKey(
        call: KtCallExpression,
        scopedKeys: MutableSet<String>,
        seenRegistrations: MutableSet<String>,
    ) {
        ArmeriaKotlinRegistrationChainSupport.registrationKey(call)?.let { scopedKey ->
            scopedKeys += scopedKey
            seenRegistrations += scopedKey
        }
    }

    private fun isInsideInnerVirtualHost(
        element: PsiElement,
        outerVirtualHostCall: KtCallExpression,
    ): Boolean {
        var parent = element.parent
        while (parent != null && parent != outerVirtualHostCall) {
            if (parent is KtCallExpression &&
                ArmeriaKotlinRegistrationChainSupport.resolveCallName(parent) == ServiceRegistrationMethod.VIRTUAL_HOST.methodName &&
                parent != outerVirtualHostCall
            ) {
                return true
            }
            parent = parent.parent
        }
        var receiver =
            ((element as? KtCallExpression)?.parent as? KtDotQualifiedExpression)?.receiverExpression
        while (receiver != null && receiver != outerVirtualHostCall) {
            val receiverCall = receiver as? KtCallExpression
            if (receiverCall != null &&
                ArmeriaKotlinRegistrationChainSupport.resolveCallName(receiverCall) ==
                ServiceRegistrationMethod.VIRTUAL_HOST.methodName &&
                receiverCall != outerVirtualHostCall
            ) {
                return true
            }
            receiver =
                when (receiver) {
                    is KtDotQualifiedExpression -> receiver.receiverExpression
                    is KtCallExpression -> (receiver.parent as? KtDotQualifiedExpression)?.receiverExpression
                    else -> null
                }
        }
        return false
    }

    private fun processVirtualHostScopedCall(
        call: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenRegistrations: MutableSet<String>,
        hostname: String,
        scopedKeys: MutableSet<String>,
    ) {
        val methodName = ArmeriaKotlinRegistrationChainSupport.resolveCallName(call) ?: return
        when {
            methodName == ServiceRegistrationMethod.VIRTUAL_HOST.methodName -> {
                if (ArmeriaKotlinBuilderCallHeuristics.isClearlyNonArmeriaKotlinRegistrationCall(call)) {
                    return
                }
                addVirtualHost(call, routes, seenRegistrations)
            }

            methodName == "build" -> {
                val sizeBefore = routes.size
                if (ArmeriaKotlinBuilderCallHeuristics.looksLikeArmeriaFluentRouteBuild(call)) {
                    ArmeriaKotlinExtendedRegistrationCollectorFluentRoute.tryCollectFluentRoute(
                        call,
                        routes,
                        seenRegistrations,
                        requireBuilderCall = true,
                    )
                }
                ArmeriaKotlinRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }

            methodName in CoreServiceRegistrationMethod.METHOD_NAMES -> {
                if (ArmeriaKotlinBuilderCallHeuristics.isClearlyNonArmeriaKotlinRegistrationCall(call)) {
                    return
                }
                val sizeBefore = routes.size
                ArmeriaKotlinRouteCollector.addServiceRegistrationFromCall(call, routes, seenRegistrations)
                ArmeriaKotlinRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }

            methodName in ServiceRegistrationMethod.EXTENDED_METHOD_NAMES -> {
                if (ArmeriaKotlinBuilderCallHeuristics.isClearlyNonArmeriaKotlinRegistrationCall(call)) {
                    return
                }
                val sizeBefore = routes.size
                ArmeriaKotlinExtendedRegistrationCollector.collectFromKotlinCall(call, methodName, routes, seenRegistrations)
                ArmeriaKotlinRegistrationChainSupport.registrationKey(call)?.let(scopedKeys::add)
                annotateVirtualHostForCall(call, routes, sizeBefore, hostname)
            }
        }
    }

    private fun annotateVirtualHostForCall(
        call: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        sizeBefore: Int,
        hostname: String,
    ) {
        val key = ArmeriaKotlinRegistrationChainSupport.registrationKey(call)
        if (key != null) {
            ArmeriaRouteVirtualHostAnnotator.annotateByKey(routes, key, hostname) { route ->
                val element = route.pointer.element as? KtCallExpression ?: return@annotateByKey null
                ArmeriaKotlinRegistrationChainSupport.registrationKey(element)
            }
        } else {
            ArmeriaRouteVirtualHostAnnotator.annotateRoutesAddedSince(routes, sizeBefore, hostname)
        }
    }
}
