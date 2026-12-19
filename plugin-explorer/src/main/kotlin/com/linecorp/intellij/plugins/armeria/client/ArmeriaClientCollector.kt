package com.linecorp.intellij.plugins.armeria.client

import com.intellij.ide.highlighter.JavaFileType
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.JavaRecursiveElementWalkingVisitor
import com.intellij.psi.JavaTokenType
import com.intellij.psi.PsiAssignmentExpression
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiExpressionList
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiVariable
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaReferenceFileIndex
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaRouteCacheSupport
import com.linecorp.intellij.plugins.armeria.message

object ArmeriaClientCollector {
    private val KOTLIN_PLUGIN_ID = PluginId.getId("org.jetbrains.kotlin")

    fun collect(project: Project): List<ArmeriaClientEndpoint> =
        CachedValuesManager.getManager(project).getCachedValue(project) {
            computeProjectEndpoints(project)
        }

    private fun computeProjectEndpoints(project: Project): CachedValueProvider.Result<List<ArmeriaClientEndpoint>> {
        val scope = GlobalSearchScope.projectScope(project)
        val endpoints = mutableListOf<ArmeriaClientEndpoint>()
        val seenEndpoints = mutableSetOf<String>()
        collectJava(project, scope, endpoints, seenEndpoints)
        if (isKotlinPluginAvailable()) {
            ArmeriaKotlinClientCollector.collect(project, scope, endpoints, seenEndpoints)
        }
        ArmeriaScalaClientCollector.collect(project, scope, endpoints, seenEndpoints)
        val sorted =
            endpoints.sortedWith(
                compareBy(
                    { it.clientType },
                    { it.uri },
                    { it.httpMethod },
                    { it.requestPath.orEmpty() },
                    { it.target },
                ),
            )
        return CachedValueProvider.Result.create(
            sorted,
            *ArmeriaRouteCacheSupport.invalidators(project),
        )
    }

    private fun collectJava(
        project: Project,
        scope: GlobalSearchScope,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        for (virtualFile in ArmeriaReferenceFileIndex.findFiles(project, scope)) {
            if (virtualFile.fileType != JavaFileType.INSTANCE) {
                continue
            }
            val file = PsiManager.getInstance(project).findFile(virtualFile) as? PsiJavaFile ?: continue
            file.accept(
                object : JavaRecursiveElementWalkingVisitor() {
                    override fun visitMethodCallExpression(expression: PsiMethodCallExpression) {
                        collectClientFromMethodCall(expression, endpoints, seenEndpoints)
                        super.visitMethodCallExpression(expression)
                    }
                },
            )
        }
    }

    fun collectClientFromMethodCall(
        expression: PsiMethodCallExpression,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        if (isNestedInsideClientFactoryArgument(expression) || isQualifierOfClientConversion(expression)) {
            return
        }
        if (ArmeriaGrpcClientStubSupport.isJavaQualifierOfGrpcStubBuild(expression)) {
            return
        }
        if (ArmeriaJavaClientInvocationCollector.collect(expression, endpoints, seenEndpoints)) {
            return
        }
        val methodName = expression.methodExpression.referenceName ?: return
        val resolvedClass = expression.resolveMethod()?.containingClass?.qualifiedName
        val protocol = grpcProtocol(expression, methodName, resolvedClass) ?: return
        val metadata = extractClientMetadata(expression, methodName, protocol) ?: return
        val stubClass = ArmeriaGrpcClientStubSupport.extractJavaStubClassName(expression)
        val target =
            stubClass?.substringAfterLast('.')
                ?: expression.methodExpression.qualifierExpression?.text
                ?: resolvedClass?.substringAfterLast('.').orEmpty()
        addEndpoint(
            element = expression,
            protocol = protocol,
            target = target,
            uri = metadata.uri,
            endpoints = endpoints,
            seenEndpoints = seenEndpoints,
            decorators = metadata.decorators,
            endpointGroup = metadata.endpointGroup,
            transport = metadata.transport,
        )
    }

    private data class ClientMetadata(
        val uri: String,
        val decorators: List<String> = emptyList(),
        val endpointGroup: String? = null,
        val transport: String? = null,
    )

    private fun extractClientMetadata(
        expression: PsiMethodCallExpression,
        methodName: String,
        protocol: ClientProtocol,
    ): ClientMetadata? {
        val arguments = expression.argumentList.expressions
        val decorators = ArmeriaClientDecoratorSupport.collectJavaClientDecorators(expression)
        if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES) {
            val qualifier = expression.methodExpression.qualifierExpression ?: return null
            val webClientInfo = extractWebClientTransport(qualifier) ?: return null
            return webClientInfo.toMetadata(decorators)
        }
        return when (methodName) {
            "newClient", "of" -> {
                extractFactoryMetadata(arguments, protocol, decorators)
            }

            "builder" -> {
                if (arguments.isEmpty()) {
                    null
                } else {
                    extractFactoryMetadata(arguments, protocol, decorators)
                }
            }

            "build" -> {
                val uri = ArmeriaGrpcClientStubSupport.extractJavaBuilderUri(expression) ?: return null
                ClientMetadata(uri = uri, decorators = decorators)
            }

            else -> {
                null
            }
        }
    }

    private fun grpcProtocol(
        expression: PsiMethodCallExpression,
        methodName: String,
        resolvedClass: String?,
    ): ClientProtocol? {
        if (ArmeriaGrpcClientStubSupport.isJavaGrpcStubBuild(expression)) {
            return ArmeriaClientSupport.grpcProtocolForStubClass(
                ArmeriaGrpcClientStubSupport.extractJavaStubClassName(expression),
            )
        }
        val protocol = ArmeriaClientSupport.protocolForInvocation(methodName, resolvedClass) ?: return null
        if (protocol != ClientProtocol.GRPC) {
            return protocol
        }
        return ArmeriaClientSupport.grpcProtocolForStubClass(
            ArmeriaGrpcClientStubSupport.extractJavaStubClassName(expression),
        )
    }

    private fun extractFactoryMetadata(
        arguments: Array<PsiExpression>,
        protocol: ClientProtocol,
        decorators: List<String>,
    ): ClientMetadata? {
        if (ArmeriaClientSupport.wrapsWebClientTransport(protocol)) {
            val firstArg = arguments.firstOrNull() ?: return null
            val webClientInfo = extractWebClientTransport(firstArg)
            if (webClientInfo != null) {
                return webClientInfo.toMetadata(
                    extraDecorators = decorators,
                    transport = message("client.explorer.transport.webClient"),
                )
            }
        }
        if (arguments.size >= 2 && isEndpointGroupArgument(arguments[1])) {
            val endpointGroup = ArmeriaClientEndpointGroupSupport.labelJavaEndpointGroup(arguments[1]) ?: return null
            return ClientMetadata(
                uri = ArmeriaClientEndpointGroupSupport.extractJavaEndpointGroupUri(arguments[1]) ?: endpointGroup,
                decorators = decorators,
                endpointGroup = endpointGroup,
            )
        }
        val xdsGroup = ArmeriaClientXdsSupport.labelJavaXdsFactory(arguments.firstOrNull())
        if (xdsGroup != null) {
            return ClientMetadata(
                uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(xdsGroup),
                decorators = decorators,
                endpointGroup = xdsGroup,
            )
        }
        val preprocessorGroup =
            ArmeriaClientPreprocessorSupport.labelJavaPreprocessorFactory(arguments.firstOrNull())
        if (preprocessorGroup != null) {
            return ClientMetadata(
                uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(preprocessorGroup),
                decorators = decorators,
                endpointGroup = preprocessorGroup,
            )
        }
        val uri = extractString(arguments.firstOrNull()) ?: return null
        return ClientMetadata(uri = uri, decorators = decorators)
    }

    private data class WebClientTransportInfo(
        val uri: String,
        val decorators: List<String>,
        val endpointGroup: String? = null,
    )

    private fun WebClientTransportInfo.toMetadata(
        extraDecorators: List<String> = emptyList(),
        transport: String? = null,
    ): ClientMetadata =
        ClientMetadata(
            uri = uri,
            decorators = (extraDecorators + decorators).distinct(),
            endpointGroup = endpointGroup,
            transport = transport,
        )

    private fun extractWebClientTransport(expression: PsiExpression): WebClientTransportInfo? {
        val call = expression as? PsiMethodCallExpression
        if (call != null) {
            val methodName = call.methodExpression.referenceName
            val resolvedClass = call.resolveMethod()?.containingClass?.qualifiedName
            if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES &&
                ArmeriaClientSupport.isWebClientClass(resolvedClass)
            ) {
                val qualifier = call.methodExpression.qualifierExpression ?: return null
                return extractWebClientTransport(qualifier)
            }
            if (ArmeriaClientSupport.isWebClientClass(resolvedClass) &&
                methodName in ArmeriaClientSupport.FACTORY_METHOD_NAMES
            ) {
                val arguments = call.argumentList.expressions
                val decorators = ArmeriaClientDecoratorSupport.collectJavaClientDecorators(call)
                if (arguments.size >= 2 && isEndpointGroupArgument(arguments[1])) {
                    val endpointGroup =
                        ArmeriaClientEndpointGroupSupport.labelJavaEndpointGroup(arguments[1])
                            ?: return null
                    val uri =
                        ArmeriaClientEndpointGroupSupport.extractJavaEndpointGroupUri(arguments[1])
                            ?: endpointGroup
                    return WebClientTransportInfo(uri = uri, decorators = decorators, endpointGroup = endpointGroup)
                }
                val xdsGroup = ArmeriaClientXdsSupport.labelJavaXdsFactory(arguments.firstOrNull())
                if (xdsGroup != null) {
                    return WebClientTransportInfo(
                        uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(xdsGroup),
                        decorators = decorators,
                        endpointGroup = xdsGroup,
                    )
                }
                val preprocessorGroup =
                    ArmeriaClientPreprocessorSupport.labelJavaPreprocessorFactory(arguments.firstOrNull())
                if (preprocessorGroup != null) {
                    return WebClientTransportInfo(
                        uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(preprocessorGroup),
                        decorators = decorators,
                        endpointGroup = preprocessorGroup,
                    )
                }
                val uri = extractString(arguments.firstOrNull()) ?: return null
                return WebClientTransportInfo(uri = uri, decorators = decorators)
            }
            // Unwrap fluent WebClientBuilder chains passed to Retrofit, e.g.
            // WebClient.builder(uri).decorator(...).build() or without a trailing build().
            if (isWebClientBuilderChainCall(call, resolvedClass)) {
                val factoryCall = findWebClientFactoryInQualifierChain(call) ?: return null
                return extractWebClientTransport(factoryCall)
            }
        }
        val reference = expression as? PsiReferenceExpression
        if (reference != null) {
            val resolved = reference.resolve()
            if (resolved is PsiVariable) {
                return extractWebClientTransport(resolved.initializer ?: return null)
            }
        }
        return null
    }

    private fun isWebClientBuilderChainCall(
        call: PsiMethodCallExpression,
        resolvedClass: String?,
    ): Boolean {
        if (resolvedClass?.startsWith(ArmeriaClientSupport.ARMERIA_CLIENT_PACKAGE_PREFIX) == true) {
            return true
        }
        val qualifierText = call.methodExpression.qualifierExpression?.text ?: return false
        return ArmeriaClientSupport.looksLikeClientBuilderReceiverText(qualifierText) ||
            qualifierText.contains("WebClient")
    }

    private fun findWebClientFactoryInQualifierChain(expression: PsiMethodCallExpression): PsiMethodCallExpression? {
        var current: PsiExpression? = expression.methodExpression.qualifierExpression
        while (current != null) {
            val call = current as? PsiMethodCallExpression ?: break
            val methodName = call.methodExpression.referenceName
            val resolvedClass = call.resolveMethod()?.containingClass?.qualifiedName
            if (ArmeriaClientSupport.isWebClientClass(resolvedClass) && methodName in ArmeriaClientSupport.FACTORY_METHOD_NAMES) {
                return call
            }
            current = call.methodExpression.qualifierExpression
        }
        return null
    }

    private fun isEndpointGroupArgument(expression: PsiExpression): Boolean =
        ArmeriaClientEndpointGroupSupport.labelJavaEndpointGroup(expression) != null

    fun addEndpoint(
        element: PsiElement,
        protocol: ClientProtocol,
        target: String,
        uri: String,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
        decorators: List<String> = emptyList(),
        endpointGroup: String? = null,
        transport: String? = null,
        httpMethod: String = "",
        requestPath: String? = null,
        contentType: String? = null,
        requestBody: String? = null,
        requestHeaders: List<String> = emptyList(),
        dedupeKey: String? = null,
        sourceOffset: Int? = null,
    ) {
        val virtualFile = element.containingFile?.virtualFile ?: return
        val offset =
            sourceOffset
                ?: invocationNameOffset(element)
                ?: element.textRange.startOffset
        val key = dedupeKey ?: "${virtualFile.path}:$offset:$httpMethod:${requestPath.orEmpty()}"
        if (!seenEndpoints.add(key)) {
            return
        }
        endpoints +=
            ArmeriaClientEndpoint.create(
                element = element,
                protocol = protocol,
                target = target,
                uri = uri,
                decorators = decorators,
                endpointGroup = endpointGroup,
                transport = transport,
                httpMethod = httpMethod,
                requestPath = requestPath,
                contentType = contentType,
                requestBody = requestBody,
                requestHeaders = requestHeaders,
                sourceOffset =
                    sourceOffset
                        ?: invocationNameOffset(element).takeIf { httpMethod.isNotBlank() },
                sourceFileUrl = virtualFile.url,
            )
    }

    private fun invocationNameOffset(element: PsiElement): Int? {
        val call = element as? PsiMethodCallExpression ?: return null
        return call.methodExpression
            .referenceNameElement
            ?.textRange
            ?.startOffset
    }

    /**
     * Client URI label for `WebClient.of(...)`-style arguments. Follows local-variable
     * initializers like invocation collection, then falls back to the raw expression
     * text so dynamically computed URIs still appear in the Clients explorer.
     */
    fun extractString(expression: PsiExpression?): String? {
        if (expression == null) {
            return null
        }
        extractResolvedString(expression)?.let { return it }
        if (expression is PsiLiteralExpression) {
            return expression.value as? String
        }
        return expression.text.takeIf { StringUtil.isNotEmpty(it) }
    }

    fun extractResolvedString(expression: PsiExpression?): String? = extractResolvedString(expression, mutableSetOf())

    private fun extractResolvedString(
        expression: PsiExpression?,
        visited: MutableSet<PsiElement>,
    ): String? {
        if (expression == null || !visited.add(expression)) {
            return null
        }
        return when (expression) {
            is PsiLiteralExpression -> {
                expression.value as? String
            }

            is PsiReferenceExpression -> {
                val resolved = expression.resolve() as? PsiVariable
                if (resolved != null && !visited.add(resolved)) {
                    return null
                }
                val assignment =
                    resolved
                        ?.takeIf { it is PsiLocalVariable || it is PsiParameter }
                        ?.let { latestAssignmentBefore(it, expression.textRange.startOffset) }
                (resolved?.computeConstantValue() as? String)
                    ?: if (assignment != null) {
                        if (assignment.operationTokenType == JavaTokenType.EQ) {
                            extractResolvedString(assignment.rExpression, visited)
                        } else {
                            null
                        }
                    } else {
                        extractResolvedString(resolved?.initializer, visited)
                    }
                    ?: constantString(expression)
            }

            else -> {
                constantString(expression)
            }
        }
    }

    private fun latestAssignmentBefore(
        variable: PsiVariable,
        useOffset: Int,
    ): PsiAssignmentExpression? {
        var latest: PsiAssignmentExpression? = null
        variable.containingFile?.accept(
            object : JavaRecursiveElementWalkingVisitor() {
                override fun visitAssignmentExpression(assignment: PsiAssignmentExpression) {
                    val reference = assignment.lExpression as? PsiReferenceExpression
                    val assigned = reference?.resolve() as? PsiVariable
                    if (assigned != null &&
                        (assigned == variable || assigned.isEquivalentTo(variable)) &&
                        assignment.textRange.endOffset <= useOffset &&
                        (latest == null || assignment.textRange.endOffset > latest!!.textRange.endOffset)
                    ) {
                        latest = assignment
                    }
                    super.visitAssignmentExpression(assignment)
                }
            },
        )
        return latest
    }

    private fun constantString(expression: PsiExpression): String? =
        JavaPsiFacade
            .getInstance(expression.project)
            .constantEvaluationHelper
            .computeConstantExpression(expression) as? String

    private fun isKotlinPluginAvailable(): Boolean = PluginManagerCore.isLoaded(KOTLIN_PLUGIN_ID)

    private fun isNestedInsideClientFactoryArgument(expression: PsiMethodCallExpression): Boolean {
        var element: PsiElement? = expression.parent
        while (element != null) {
            val outerCall =
                element as? PsiMethodCallExpression ?: run {
                    element = element.parent
                    continue
                }
            val methodName = outerCall.methodExpression.referenceName ?: ""
            val outerClass = outerCall.resolveMethod()?.containingClass?.qualifiedName
            if (ArmeriaClientSupport.protocolForInvocation(methodName, outerClass) != null &&
                isDescendantOfArgumentList(expression, outerCall.argumentList)
            ) {
                return true
            }
            element = element.parent
        }
        return false
    }

    private fun isQualifierOfClientConversion(expression: PsiMethodCallExpression): Boolean {
        var current: PsiExpression = expression
        while (true) {
            val parent = findEnclosingQualifierCall(current) ?: return false
            val methodName = parent.methodExpression.referenceName
            if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES) {
                val resolvedClass = parent.resolveMethod()?.containingClass?.qualifiedName
                if (ArmeriaClientSupport.isWebClientClass(resolvedClass) ||
                    resolvedClass?.startsWith(ArmeriaClientSupport.ARMERIA_CLIENT_PACKAGE_PREFIX) == true
                ) {
                    return true
                }
            }
            current = parent
        }
    }

    fun findEnclosingQualifierCall(expression: PsiExpression): PsiMethodCallExpression? {
        var element: PsiElement? = expression.parent
        while (element != null) {
            if (element is PsiMethodCallExpression &&
                element.methodExpression.qualifierExpression == expression
            ) {
                return element
            }
            element = element.parent
        }
        return null
    }

    private fun isDescendantOfArgumentList(
        expression: PsiElement,
        argumentList: PsiExpressionList,
    ): Boolean {
        var current: PsiElement? = expression
        while (current != null) {
            if (current.parent == argumentList) {
                return true
            }
            current = current.parent
        }
        return false
    }
}
