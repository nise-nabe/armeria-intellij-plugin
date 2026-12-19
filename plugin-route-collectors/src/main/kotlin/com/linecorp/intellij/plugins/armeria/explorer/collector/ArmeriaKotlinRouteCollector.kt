package com.linecorp.intellij.plugins.armeria.explorer.collector
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.intellij.psi.search.GlobalSearchScope
import com.linecorp.intellij.plugins.armeria.explorer.collector.decorator.ArmeriaKotlinDecoratorChainSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin.ArmeriaKotlinBuilderCallHeuristics
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin.ArmeriaKotlinExtendedRegistrationCollector
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin.ArmeriaKotlinExtendedRegistrationCollectorFluentRoute
import com.linecorp.intellij.plugins.armeria.explorer.collector.registration.kotlin.ArmeriaKotlinRouteValueExtractor
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.CoreServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKnownHttpServiceClassifier
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinFileServiceRootSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaReferenceFileIndex
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteCollectionMetrics
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteTargetExtractor
import com.linecorp.intellij.plugins.armeria.explorer.support.KnownHttpServiceKind
import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.psi.forEachDescendant
import org.jetbrains.kotlin.idea.KotlinFileType
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtCollectionLiteralExpression
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtValueArgument

object ArmeriaKotlinRouteCollector {
    private val BUILDER_CHAIN_METHODS = setOf("build", "addService", "addServices", "enableUnframedRequests")
    private val ANNOTATED_SERVICE_PATH_PARAM_NAMES = setOf("pathPrefix", "prefix", "path", "pathPattern")
    private val SERVICE_PATH_PARAM_NAMES = listOf("path", "pathPattern")

    fun referencesArmeriaKotlinContent(file: KtFile): Boolean {
        val hasArmeriaImports =
            file.importList?.imports?.any { import ->
                import.importedFqName?.asString()?.let(ArmeriaRouteSupport::isArmeriaQualifiedName) == true
            } ?: false
        if (hasArmeriaImports) {
            return true
        }
        return ArmeriaRouteSupport.referencesArmeriaInText(file.viewProvider.contents)
    }

    fun collectServiceRegistrationsFallback(
        project: Project,
        scope: GlobalSearchScope,
        routes: MutableList<ArmeriaRoute>,
        fallbackScannedFiles: MutableSet<VirtualFile>,
        seenServiceRegistrations: MutableSet<String>,
    ) {
        for (virtualFile in ArmeriaReferenceFileIndex.findFiles(project, scope)) {
            if (virtualFile.fileType != KotlinFileType.INSTANCE || virtualFile in fallbackScannedFiles) {
                continue
            }
            ArmeriaRouteCollectionMetrics.current()?.filesScanned?.incrementAndGet()
            val ktFile = PsiManager.getInstance(project).findFile(virtualFile) as? KtFile ?: continue
            fallbackScannedFiles += virtualFile
            ArmeriaRouteCollectionMetrics.current()?.armeriaFiles?.incrementAndGet()
            collectServiceRegistrationsFromFile(ktFile, routes, seenServiceRegistrations)
        }
    }

    fun collectServiceRegistrationsInScope(
        root: PsiElement,
        routes: MutableList<ArmeriaRoute>,
        seenServiceRegistrations: MutableSet<String>,
    ) {
        root.forEachDescendant { element ->
            val call = element as? KtCallExpression ?: return@forEachDescendant
            ArmeriaRouteCollectionMetrics.current()?.methodCallsVisited?.incrementAndGet()
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return@forEachDescendant
            if (methodName !in CoreServiceRegistrationMethod.METHOD_NAMES) {
                return@forEachDescendant
            }
            if (!ArmeriaKotlinBuilderCallHeuristics.looksLikeKotlinBuilderCall(call)) {
                return@forEachDescendant
            }
            addKotlinServiceRegistration(call, methodName, routes, seenServiceRegistrations)
        }
    }

    private fun collectServiceRegistrationsFromFile(
        file: KtFile,
        routes: MutableList<ArmeriaRoute>,
        seenServiceRegistrations: MutableSet<String>,
    ) {
        collectServiceRegistrationsInScope(file, routes, seenServiceRegistrations)
        ArmeriaKotlinExtendedRegistrationCollector.collectFromFile(file, routes, seenServiceRegistrations)
    }

    fun looksLikeArmeriaBuilderCall(call: KtCallExpression): Boolean = ArmeriaKotlinBuilderCallHeuristics.looksLikeKotlinBuilderCall(call)

    fun addServiceRegistrationFromCall(
        call: KtCallExpression,
        routes: MutableList<ArmeriaRoute>,
        seenServiceRegistrations: MutableSet<String>,
    ): Boolean {
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return false
        if (methodName !in CoreServiceRegistrationMethod.METHOD_NAMES) {
            return false
        }
        val sizeBefore = routes.size
        addKotlinServiceRegistration(call, methodName, routes, seenServiceRegistrations)
        return routes.size > sizeBefore
    }

    private fun addKotlinServiceRegistration(
        call: KtCallExpression,
        methodName: String,
        routes: MutableList<ArmeriaRoute>,
        seenServiceRegistrations: MutableSet<String>,
    ) {
        val virtualFile = call.containingKtFile.virtualFile ?: return
        val registrationKey =
            ArmeriaRouteSupport.registrationKey(
                virtualFile.path,
                call.textRange,
                methodName,
            )
        val arguments = call.valueArguments
        val registrationMethod = CoreServiceRegistrationMethod.fromMethodName(methodName) ?: return
        if (registrationMethod == CoreServiceRegistrationMethod.SERVICE &&
            tryCollectServiceFluentRouteArgument(call, arguments, routes, seenServiceRegistrations)
        ) {
            return
        }
        val pathlessSaml = isPathlessSamlServiceCall(registrationMethod, arguments)
        val implementationExpression =
            if (pathlessSaml) {
                ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 0)
            } else {
                resolveServiceExpression(methodName, arguments)
            } ?: return
        val unwrappedImplementation = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(implementationExpression) ?: return
        val targetExpression = extractKotlinTargetExpression(unwrappedImplementation)
        val target = renderKotlinTarget(targetExpression)
        val targetUnresolved = isUnresolvedKotlinTarget(targetExpression, target)
        val serviceTypeHint = extractKotlinKnownServiceType(unwrappedImplementation).orEmpty()
        if (pathlessSaml) {
            val kind = ArmeriaKnownHttpServiceClassifier.classify(serviceTypeHint)
            if (!ArmeriaKnownHttpServiceClassifier.isSaml(kind)) {
                return
            }
            ArmeriaRouteCollectorServiceRegistration.addSamlDefaultPathRoutes(
                element = call,
                registrationKey = registrationKey,
                methodName = methodName,
                target = target,
                targetUnresolved = targetUnresolved,
                serviceTypeHint = serviceTypeHint,
                argumentCount = arguments.size,
                routes = routes,
                seenServiceRegistrations = seenServiceRegistrations,
                serviceExpression = unwrappedImplementation,
            )
            return
        }
        val path = extractRegistrationPath(methodName, arguments) ?: return
        val fileServiceRoot =
            if (ArmeriaKnownHttpServiceClassifier.classify(serviceTypeHint) == KnownHttpServiceKind.FILE) {
                ArmeriaKotlinFileServiceRootSupport.extractFromServiceExpression(unwrappedImplementation)
            } else {
                null
            }
        ArmeriaRouteCollectorServiceRegistration.addServiceRegistrationRoute(
            element = call,
            registrationKey = registrationKey,
            methodName = methodName,
            path = path,
            target = target,
            targetUnresolved = targetUnresolved,
            serviceTypeHint = serviceTypeHint,
            argumentCount = arguments.size,
            routes = routes,
            seenServiceRegistrations = seenServiceRegistrations,
            serviceExpression = unwrappedImplementation,
            fileServiceRoot = fileServiceRoot,
            explicitPathPrefix =
                if (registrationMethod == CoreServiceRegistrationMethod.ANNOTATED_SERVICE) {
                    annotatedServiceFirstArgIsPath(arguments)
                } else {
                    null
                },
        )
    }

    /**
     * `service(Route, HttpService)` — the first argument is a `Route`, not a path
     * string. Inline `build()` chains keep the build-call dedupe key. Other Route
     * values (`Route.of`, a local initializer, a method return) are resolved when
     * the path is constant; otherwise the registration is omitted.
     *
     * Decorators and timeouts are read from this `service()` call so a qualifier
     * chain such as `decorator(…).service(route, svc)` is visible.
     */
    private fun tryCollectServiceFluentRouteArgument(
        serviceCall: KtCallExpression,
        arguments: List<KtValueArgument>,
        routes: MutableList<ArmeriaRoute>,
        seenServiceRegistrations: MutableSet<String>,
    ): Boolean {
        val routeArgument =
            ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "route", -1)
                ?: ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, SERVICE_PATH_PARAM_NAMES, 0)
                ?: return false
        val serviceArgument =
            ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 1)
                ?: return false
        val handlerTarget =
            ArmeriaKotlinExpressionSupport
                .unwrapKotlinExpression(serviceArgument)
                ?.let(::extractKotlinTargetExpression)
                ?.let { renderKotlinTarget(it) }
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(routeArgument)
        val buildCall =
            when (unwrapped) {
                is KtDotQualifiedExpression -> unwrapped.selectorExpression as? KtCallExpression
                is KtCallExpression -> unwrapped
                else -> null
            }
        if (buildCall != null &&
            ArmeriaKotlinExpressionSupport.resolveCallName(buildCall) == "build" &&
            ArmeriaKotlinBuilderCallHeuristics.looksLikeArmeriaFluentRouteBuild(buildCall)
        ) {
            return ArmeriaKotlinExtendedRegistrationCollectorFluentRoute.addFluentRouteFromBuild(
                buildCall,
                routes,
                seenServiceRegistrations,
                requireRouteAnchor = true,
                handlerTarget = handlerTarget,
                metadataCall = serviceCall,
            )
        }
        val chainInfo =
            ArmeriaKotlinRouteValueExtractor.extractResolvedRoute(routeArgument, handlerTarget.orEmpty())
                ?: return false
        val resolved =
            if (chainInfo.target.isBlank()) {
                chainInfo.copy(target = message("route.explorer.target.fluentRoute"))
            } else {
                chainInfo
            }
        return ArmeriaKotlinExtendedRegistrationCollectorFluentRoute.addResolvedFluentRoute(
            serviceCall,
            resolved,
            routes,
            seenServiceRegistrations,
        )
    }

    private fun isPathlessSamlServiceCall(
        registrationMethod: CoreServiceRegistrationMethod,
        arguments: List<KtValueArgument>,
    ): Boolean {
        if (registrationMethod != CoreServiceRegistrationMethod.SERVICE || arguments.isEmpty()) {
            return false
        }
        if (arguments.any { argument ->
                argument.getArgumentName()?.asName?.identifier in SERVICE_PATH_PARAM_NAMES
            }
        ) {
            return false
        }
        val serviceExpression =
            ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 0) ?: return false
        if (ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(serviceExpression) != null) {
            return false
        }
        val hint = extractKotlinKnownServiceType(serviceExpression).orEmpty()
        return ArmeriaKnownHttpServiceClassifier.isSaml(ArmeriaKnownHttpServiceClassifier.classify(hint))
    }

    private fun resolveServiceExpression(
        methodName: String,
        arguments: List<KtValueArgument>,
    ): KtExpression? =
        when (CoreServiceRegistrationMethod.fromMethodName(methodName)) {
            CoreServiceRegistrationMethod.ANNOTATED_SERVICE -> {
                if (annotatedServiceFirstArgIsPath(arguments)) {
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 1)
                } else {
                    // annotatedService(service[, decorators…]) — pathless overload.
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 0)
                }
            }

            CoreServiceRegistrationMethod.SERVICE, CoreServiceRegistrationMethod.SERVICE_UNDER -> {
                ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "service", 1)
            }

            null -> {
                null
            }
        }

    private fun findPathPrefixArgument(
        arguments: List<KtValueArgument>,
        positionalIndex: Int,
    ): KtExpression? =
        ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "pathPrefix", positionalIndex)
            ?: ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, "prefix", positionalIndex)

    private fun extractRegistrationPath(
        methodName: String,
        arguments: List<KtValueArgument>,
    ): String? =
        when (CoreServiceRegistrationMethod.fromMethodName(methodName)) {
            CoreServiceRegistrationMethod.SERVICE -> {
                ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(arguments, SERVICE_PATH_PARAM_NAMES, 0),
                )
            }

            CoreServiceRegistrationMethod.SERVICE_UNDER -> {
                ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(findPathPrefixArgument(arguments, 0))
            }

            CoreServiceRegistrationMethod.ANNOTATED_SERVICE -> {
                when {
                    arguments.size <= 1 -> {
                        "/"
                    }

                    annotatedServiceFirstArgIsPath(arguments) -> {
                        ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(findPathPrefixArgument(arguments, 0))
                    }

                    else -> {
                        "/"
                    }
                }
            }

            null -> {
                null
            }
        }

    /**
     * True when the first argument selects the `annotatedService(pathPattern, …)`
     * overload — a string constant or a `String`-valued expression. A non-string
     * first argument is the service itself (`annotatedService(service, decorators…)`).
     */
    private fun annotatedServiceFirstArgIsPath(arguments: List<KtValueArgument>): Boolean {
        val named =
            arguments
                .firstOrNull { argument ->
                    argument.getArgumentName()?.asName?.identifier in ANNOTATED_SERVICE_PATH_PARAM_NAMES
                }?.getArgumentExpression()
        if (named != null) {
            return true
        }
        val first = arguments.getOrNull(0)?.getArgumentExpression() ?: return false
        if (ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(first) != null) {
            return true
        }
        return ArmeriaKotlinExpressionSupport.isStringValuedExpression(first)
    }

    fun extractKotlinStrings(expression: KtExpression?): List<String> {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: return emptyList()
        if (unwrapped is KtCollectionLiteralExpression) {
            return unwrapped.getInnerExpressions().mapNotNull(ArmeriaKotlinExpressionSupport::extractKotlinStringConstant)
        }
        return ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(unwrapped)?.let { listOf(it) }.orEmpty()
    }

    private fun extractKotlinKnownServiceType(
        expression: KtExpression,
        visitedProperties: MutableSet<KtProperty> = mutableSetOf(),
    ): String? {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: return null
        if (unwrapped is KtDotQualifiedExpression) {
            unwrapped.selectorExpression?.let { selector ->
                ArmeriaKnownHttpServiceClassifier
                    .knownServiceTypeNameOrNull(extractKotlinKnownServiceType(selector, visitedProperties))
                    ?.let { return it }
            }
            return extractKotlinKnownServiceType(unwrapped.receiverExpression, visitedProperties)
        }
        if (unwrapped is KtCallExpression) {
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(unwrapped)
            val receiver = dotQualifiedReceiver(unwrapped.calleeExpression, unwrapped)
            if (methodName in BUILDER_CHAIN_METHODS || methodName == "builder" || methodName == "of") {
                if (receiver != null) {
                    ArmeriaKnownHttpServiceClassifier
                        .knownServiceTypeNameOrNull(extractKotlinKnownServiceType(receiver, visitedProperties))
                        ?.let { return it }
                }
            }
            val callee = unwrapped.calleeExpression
            val reference =
                callee as? KtNameReferenceExpression ?: callee?.let {
                    if (it is KtDotQualifiedExpression) it.selectorExpression as? KtNameReferenceExpression else null
                }
            val resolved = reference?.references?.firstOrNull()?.resolve()
            val fromResolved =
                resolveQualifiedClassName(resolved)?.let(ArmeriaKnownHttpServiceClassifier::canonicalServiceTypeName)
            ArmeriaKnownHttpServiceClassifier.knownServiceTypeNameOrNull(fromResolved)?.let { return it }
            if (receiver != null) {
                extractKotlinKnownServiceType(receiver, visitedProperties)?.let { return it }
            }
            return fromResolved
        }
        if (unwrapped is KtNameReferenceExpression) {
            return extractKotlinKnownServiceTypeFromName(unwrapped, visitedProperties)
        }
        return null
    }

    private fun extractKotlinKnownServiceTypeFromName(
        expression: KtNameReferenceExpression,
        visitedProperties: MutableSet<KtProperty>,
    ): String? {
        when (val resolved = expression.references.firstOrNull()?.resolve()) {
            is KtParameter -> {
                return ArmeriaKotlinDecoratorChainSupport
                    .resolveKotlinTypeReferenceText(resolved.typeReference)
                    ?.let(ArmeriaKnownHttpServiceClassifier::canonicalServiceTypeName)
            }

            is KtProperty -> {
                val declaredType =
                    ArmeriaKotlinDecoratorChainSupport
                        .resolveKotlinTypeReferenceText(resolved.typeReference)
                        ?.let(ArmeriaKnownHttpServiceClassifier::canonicalServiceTypeName)
                ArmeriaKnownHttpServiceClassifier.knownServiceTypeNameOrNull(declaredType)?.let { return it }
                val initializer = resolved.initializer
                if (initializer != null && visitedProperties.add(resolved)) {
                    extractKotlinKnownServiceType(initializer, visitedProperties)
                        ?.let(ArmeriaKnownHttpServiceClassifier::knownServiceTypeNameOrNull)
                        ?.let { return it }
                }
                return declaredType
            }

            is PsiVariable -> {
                val declaredType =
                    ArmeriaKnownHttpServiceClassifier.canonicalServiceTypeName(resolved.type.canonicalText)
                ArmeriaKnownHttpServiceClassifier.knownServiceTypeNameOrNull(declaredType)?.let { return it }
                val initializer = resolved.initializer ?: return declaredType
                return ArmeriaRouteTargetExtractor
                    .extractKnownServiceType(initializer)
                    ?.let(ArmeriaKnownHttpServiceClassifier::knownServiceTypeNameOrNull)
                    ?: declaredType
            }

            else -> {
                return resolveQualifiedClassName(resolved)
            }
        }
    }

    private fun extractKotlinTargetExpression(expression: KtExpression): KtExpression {
        if (expression is KtDotQualifiedExpression) {
            val selector = expression.selectorExpression
            if (selector is KtCallExpression) {
                return extractKotlinTargetExpression(selector)
            }
        }
        if (expression is KtCallExpression) {
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(expression)
            if (methodName in BUILDER_CHAIN_METHODS) {
                val receiver = dotQualifiedReceiver(expression.calleeExpression, expression) ?: return expression
                return extractKotlinTargetExpression(receiver)
            }
            if (methodName == "builder") {
                expression.valueArguments.firstOrNull()?.getArgumentExpression()?.let { serviceArg ->
                    return extractKotlinTargetExpression(serviceArg)
                }
                val receiver = dotQualifiedReceiver(expression.calleeExpression, expression)
                if (receiver is KtNameReferenceExpression) {
                    val resolved = receiver.references.firstOrNull()?.resolve()
                    if (isResolvedKotlinClass(resolved)) {
                        return receiver
                    }
                }
            }
        }
        return expression
    }

    private fun renderKotlinTarget(
        expression: KtExpression,
        visitedProperties: MutableSet<KtProperty> = mutableSetOf(),
    ): String {
        if (expression is KtCallExpression) {
            val callee = expression.calleeExpression
            val reference =
                callee as? KtNameReferenceExpression ?: callee?.let {
                    if (it is KtDotQualifiedExpression) it.selectorExpression as? KtNameReferenceExpression else null
                }
            val resolved = reference?.references?.firstOrNull()?.resolve()
            resolveQualifiedClassName(resolved)?.let { return it }
            return reference?.getReferencedName() ?: expression.text
        }
        if (expression is KtNameReferenceExpression) {
            ArmeriaKotlinDecoratorChainSupport
                .resolveKotlinTypedNameTarget(
                    expression,
                    visitedProperties,
                    ::renderKotlinTarget,
                )?.let { return it }
            return expression.text
        }
        return expression.text
    }

    private fun isUnresolvedKotlinTarget(
        expression: KtExpression,
        extractedTarget: String,
    ): Boolean {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: return true
        val rawTarget = expression.text.trim()
        return when (unwrapped) {
            is KtCallExpression -> {
                ArmeriaRouteCollectionMetrics.current()?.resolveCount?.incrementAndGet()
                val callee = unwrapped.calleeExpression
                val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(unwrapped)
                if (methodName != null && extractedTarget == methodName) {
                    true
                } else {
                    val reference =
                        callee as? KtNameReferenceExpression ?: callee?.let {
                            if (it is KtDotQualifiedExpression) it.selectorExpression as? KtNameReferenceExpression else null
                        }
                    val resolved = reference?.references?.firstOrNull()?.resolve()
                    when {
                        isResolvedKotlinClass(resolved) -> {
                            false
                        }

                        resolved is PsiMethod -> {
                            if (resolved.isConstructor) {
                                false
                            } else {
                                extractedTarget == methodName ||
                                    extractedTarget == resolved.containingClass?.qualifiedName
                            }
                        }

                        isResolvedKotlinConstructor(resolved) -> {
                            false
                        }

                        else -> {
                            extractedTarget == rawTarget
                        }
                    }
                }
            }

            is KtNameReferenceExpression -> {
                ArmeriaRouteCollectionMetrics.current()?.resolveCount?.incrementAndGet()
                unwrapped.references.firstOrNull()?.resolve() == null
            }

            else -> {
                extractedTarget == rawTarget
            }
        }
    }

    private fun dotQualifiedReceiver(
        callee: org.jetbrains.kotlin.psi.KtExpression?,
        expression: KtCallExpression,
    ): KtExpression? =
        when (callee) {
            is KtDotQualifiedExpression -> {
                callee.receiverExpression
            }

            else -> {
                (expression.parent as? KtDotQualifiedExpression)
                    ?.receiverExpression
                    ?.takeIf { it !== expression }
            }
        }

    private fun resolveQualifiedClassName(resolved: PsiElement?): String? =
        when (resolved) {
            is com.intellij.psi.PsiClass -> resolved.qualifiedName
            is PsiMethod -> resolved.containingClass?.qualifiedName
            is KtClassOrObject -> resolved.fqName?.asString()
            is KtConstructor<*> -> resolved.getContainingClassOrObject().fqName?.asString()
            else -> null
        }

    private fun isResolvedKotlinClass(resolved: PsiElement?): Boolean = resolved is com.intellij.psi.PsiClass || resolved is KtClassOrObject

    private fun isResolvedKotlinConstructor(resolved: PsiElement?): Boolean =
        (resolved is PsiMethod && resolved.isConstructor) || resolved is KtConstructor<*>
}
