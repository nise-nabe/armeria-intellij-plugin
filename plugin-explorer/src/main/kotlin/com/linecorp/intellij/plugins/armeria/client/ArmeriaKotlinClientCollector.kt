package com.linecorp.intellij.plugins.armeria.client

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaReferenceFileIndex
import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.psi.forEachDescendant
import org.jetbrains.kotlin.idea.KotlinFileType
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassLiteralExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtUnaryExpression

object ArmeriaKotlinClientCollector {
    fun collect(
        project: Project,
        scope: GlobalSearchScope,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        for (virtualFile in ArmeriaReferenceFileIndex.findFiles(project, scope)) {
            if (virtualFile.fileType != KotlinFileType.INSTANCE) {
                continue
            }
            val file = PsiManager.getInstance(project).findFile(virtualFile) as? KtFile ?: continue
            file.forEachDescendant { element ->
                val call = element as? KtCallExpression ?: return@forEachDescendant
                collectClientFromCall(call, endpoints, seenEndpoints)
            }
        }
    }

    fun protocolForCall(call: KtCallExpression): ClientProtocol? {
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return null
        if (methodName in ArmeriaClientSupport.HTTP_INVOCATION_METHOD_NAMES &&
            ArmeriaKotlinClientInvocationCollector.isHttpClientInvocation(call, methodName)
        ) {
            return ArmeriaClientSupport.protocolForClass(resolveContainingClass(call))
                ?: ClientProtocol.HTTP
        }
        if (methodName !in ArmeriaClientSupport.FACTORY_METHOD_NAMES &&
            methodName !in ArmeriaClientSupport.CONVERSION_METHOD_NAMES &&
            methodName != "build"
        ) {
            return null
        }
        return grpcProtocol(call, methodName, resolveContainingClass(call))
            ?: ArmeriaClientSupport.protocolForInvocation(methodName, resolveContainingClass(call))
    }

    fun endpointForCall(element: PsiElement): ArmeriaClientEndpoint? {
        val call = element as? KtCallExpression ?: return null
        val endpoints = mutableListOf<ArmeriaClientEndpoint>()
        collectClientFromCall(call, endpoints, mutableSetOf())
        return endpoints.firstOrNull()
    }

    private fun collectClientFromCall(
        call: KtCallExpression,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        if (isNestedInsideClientFactoryArgument(call) || isQualifierOfClientConversion(call)) {
            return
        }
        if (isQualifierOfGrpcStubBuild(call)) {
            return
        }
        if (ArmeriaKotlinClientInvocationCollector.collect(call, endpoints, seenEndpoints)) {
            return
        }
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return
        val resolvedClass = resolveContainingClass(call)
        val protocol = grpcProtocol(call, methodName, resolvedClass) ?: return
        val metadata = extractClientMetadata(call, methodName, protocol) ?: return
        val stubClass = extractKotlinStubClassName(call)
        val target =
            stubClass?.substringAfterLast('.')
                ?: resolveTargetName(call)
                ?: resolvedClass?.substringAfterLast('.').orEmpty()
        ArmeriaClientCollector.addEndpoint(
            element = call,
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
        call: KtCallExpression,
        methodName: String,
        protocol: ClientProtocol,
    ): ClientMetadata? {
        val arguments = call.valueArguments.mapNotNull { it.getArgumentExpression() }
        val decorators = ArmeriaKotlinClientDecoratorSupport.collectKotlinClientDecorators(call)
        if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES) {
            val receiver = qualifierReceiver(call) ?: return null
            val webClientInfo = extractWebClientTransport(receiver) ?: return null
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
                val uri = extractKotlinBuilderUri(call) ?: return null
                ClientMetadata(uri = uri, decorators = decorators)
            }

            else -> {
                null
            }
        }
    }

    private fun grpcProtocol(
        call: KtCallExpression,
        methodName: String,
        resolvedClass: String?,
    ): ClientProtocol? {
        if (isKotlinGrpcStubBuild(call)) {
            return ArmeriaClientSupport.grpcProtocolForStubClass(extractKotlinStubClassName(call))
        }
        val protocol = ArmeriaClientSupport.protocolForInvocation(methodName, resolvedClass) ?: return null
        if (protocol != ClientProtocol.GRPC) {
            return protocol
        }
        return ArmeriaClientSupport.grpcProtocolForStubClass(extractKotlinStubClassName(call))
    }

    private fun isKotlinGrpcStubBuild(call: KtCallExpression): Boolean {
        if (ArmeriaKotlinExpressionSupport.resolveCallName(call) != "build") {
            return false
        }
        if (call.valueArguments.isEmpty()) {
            return false
        }
        val resolvedClass = resolveContainingClass(call)
        if (ArmeriaClientSupport.isGrpcClientBuilderClass(resolvedClass)) {
            return true
        }
        val receiverText = qualifierReceiver(call)?.text.orEmpty()
        return receiverText.contains("GrpcClients") || receiverText.contains("GrpcClientBuilder")
    }

    private fun isQualifierOfGrpcStubBuild(call: KtCallExpression): Boolean {
        val next = findNextChainedCall(call) ?: return false
        return isKotlinGrpcStubBuild(next)
    }

    private fun extractKotlinStubClassName(call: KtCallExpression): String? =
        call.valueArguments.firstNotNullOfOrNull { argument ->
            extractKotlinClassName(argument.getArgumentExpression())
        }

    private fun extractKotlinClassName(expression: KtExpression?): String? {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: return null
        if (unwrapped is KtQualifiedExpression) {
            val selector = unwrapped.selectorExpression as? KtNameReferenceExpression
            if (selector?.getReferencedName() == "java") {
                val receiver = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(unwrapped.receiverExpression)
                if (receiver is KtClassLiteralExpression) {
                    return resolveKotlinClassLiteral(receiver)
                }
            }
        }
        if (unwrapped is KtClassLiteralExpression) {
            return resolveKotlinClassLiteral(unwrapped)
        }
        return null
    }

    private fun resolveKotlinClassLiteral(literal: KtClassLiteralExpression): String? {
        val typeExpression = literal.receiverExpression ?: return null
        val resolved = typeExpression.references.firstOrNull()?.resolve()
        when (resolved) {
            is PsiClass -> resolved.qualifiedName?.let { return it }
            is KtClassOrObject -> resolved.fqName?.asString()?.let { return it }
        }
        return typeExpression.text.trim().takeIf { it.isNotEmpty() }
    }

    private fun extractKotlinBuilderUri(call: KtCallExpression): String? {
        var current: KtExpression? = call
        while (current != null) {
            val factoryCall = callExpressionInChain(current)
            if (factoryCall != null) {
                val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(factoryCall)
                if (methodName in ArmeriaClientSupport.FACTORY_METHOD_NAMES) {
                    val uri =
                        ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(
                            factoryCall.valueArguments.firstOrNull()?.getArgumentExpression(),
                        )
                    if (uri != null) {
                        return uri
                    }
                }
            }
            current = qualifierReceiver(current)
        }
        return uriLabel(call.valueArguments.firstOrNull()?.getArgumentExpression())
    }

    /**
     * Client URI label — resolves constants, then falls back to the raw expression
     * text so dynamically computed URIs still appear in the Clients explorer.
     */
    private fun uriLabel(expression: KtExpression?): String? {
        expression ?: return null
        return ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(expression)
            ?: expression.text.takeIf { it.isNotBlank() }
    }

    private fun extractFactoryMetadata(
        arguments: List<KtExpression>,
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
            val endpointGroup =
                ArmeriaKotlinClientEndpointGroupSupport.labelKotlinEndpointGroup(arguments[1]) ?: return null
            return ClientMetadata(
                uri =
                    ArmeriaKotlinClientEndpointGroupSupport.extractKotlinEndpointGroupUri(arguments[1])
                        ?: endpointGroup,
                decorators = decorators,
                endpointGroup = endpointGroup,
            )
        }
        val xdsGroup = ArmeriaKotlinClientXdsSupport.labelKotlinXdsFactory(arguments.firstOrNull())
        if (xdsGroup != null) {
            return ClientMetadata(
                uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(xdsGroup),
                decorators = decorators,
                endpointGroup = xdsGroup,
            )
        }
        val preprocessorGroup =
            ArmeriaKotlinClientPreprocessorSupport.labelKotlinPreprocessorFactory(arguments.firstOrNull())
        if (preprocessorGroup != null) {
            return ClientMetadata(
                uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(preprocessorGroup),
                decorators = decorators,
                endpointGroup = preprocessorGroup,
            )
        }
        val uri = uriLabel(arguments.firstOrNull()) ?: return null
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

    private fun extractWebClientTransport(expression: KtExpression): WebClientTransportInfo? {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: return null
        val call = callExpressionInChain(unwrapped)
        if (call != null) {
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call)
            val resolvedClass = resolveContainingClass(call)
            if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES &&
                (
                    ArmeriaClientSupport.isWebClientClass(resolvedClass) ||
                        looksLikeWebClientFactoryReceiver(call)
                )
            ) {
                val receiver = qualifierReceiver(call) ?: return null
                return extractWebClientTransport(receiver)
            }
            if (methodName in ArmeriaClientSupport.FACTORY_METHOD_NAMES &&
                (ArmeriaClientSupport.isWebClientClass(resolvedClass) || looksLikeWebClientFactoryReceiver(call))
            ) {
                val arguments = call.valueArguments.mapNotNull { it.getArgumentExpression() }
                val decorators = ArmeriaKotlinClientDecoratorSupport.collectKotlinClientDecorators(call)
                if (arguments.size >= 2 && isEndpointGroupArgument(arguments[1])) {
                    val endpointGroup =
                        ArmeriaKotlinClientEndpointGroupSupport.labelKotlinEndpointGroup(arguments[1])
                            ?: return null
                    val uri =
                        ArmeriaKotlinClientEndpointGroupSupport.extractKotlinEndpointGroupUri(arguments[1])
                            ?: endpointGroup
                    return WebClientTransportInfo(uri = uri, decorators = decorators, endpointGroup = endpointGroup)
                }
                val xdsGroup = ArmeriaKotlinClientXdsSupport.labelKotlinXdsFactory(arguments.firstOrNull())
                if (xdsGroup != null) {
                    return WebClientTransportInfo(
                        uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(xdsGroup),
                        decorators = decorators,
                        endpointGroup = xdsGroup,
                    )
                }
                val preprocessorGroup =
                    ArmeriaKotlinClientPreprocessorSupport.labelKotlinPreprocessorFactory(arguments.firstOrNull())
                if (preprocessorGroup != null) {
                    return WebClientTransportInfo(
                        uri = ArmeriaClientEndpointGroupSupport.extractUriFromLabel(preprocessorGroup),
                        decorators = decorators,
                        endpointGroup = preprocessorGroup,
                    )
                }
                val uri = uriLabel(arguments.firstOrNull()) ?: return null
                return WebClientTransportInfo(uri = uri, decorators = decorators)
            }
            // Unwrap fluent WebClientBuilder chains passed to Retrofit, e.g.
            // WebClient.builder(uri).decorator(...).build() or without a trailing build().
            if (isWebClientBuilderChainCall(call, resolvedClass)) {
                val factoryCall = findWebClientFactoryInQualifierChain(call) ?: return null
                return extractWebClientTransport(factoryCall)
            }
        }
        if (unwrapped is KtNameReferenceExpression) {
            val resolved = unwrapped.references.firstOrNull()?.resolve()
            if (resolved is KtProperty) {
                return extractWebClientTransport(resolved.initializer ?: return null)
            }
            if (resolved is PsiVariable) {
                return extractWebClientTransport(resolved.initializer as? KtExpression ?: return null)
            }
        }
        return null
    }

    private fun isWebClientBuilderChainCall(
        call: KtCallExpression,
        resolvedClass: String?,
    ): Boolean {
        if (resolvedClass?.startsWith(ArmeriaClientSupport.ARMERIA_CLIENT_PACKAGE_PREFIX) == true) {
            return true
        }
        val receiverText =
            when (val callee = call.calleeExpression) {
                is KtQualifiedExpression -> callee.receiverExpression.text
                else -> (call.parent as? KtQualifiedExpression)?.receiverExpression?.text
            }.orEmpty()
        return ArmeriaClientSupport.looksLikeClientBuilderReceiverText(receiverText) ||
            receiverText.contains("WebClient")
    }

    private fun isEndpointGroupArgument(expression: KtExpression): Boolean =
        ArmeriaKotlinClientEndpointGroupSupport.labelKotlinEndpointGroup(expression) != null

    private fun findWebClientFactoryInQualifierChain(call: KtCallExpression): KtCallExpression? {
        var current: KtExpression? = qualifierReceiver(call)
        while (current != null) {
            val factoryCall = callExpressionInChain(current)
            if (factoryCall != null) {
                val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(factoryCall)
                val resolvedClass = resolveContainingClass(factoryCall)
                if (methodName in ArmeriaClientSupport.FACTORY_METHOD_NAMES &&
                    (
                        ArmeriaClientSupport.isWebClientClass(resolvedClass) ||
                            looksLikeWebClientFactoryReceiver(factoryCall)
                    )
                ) {
                    return factoryCall
                }
            }
            current = qualifierReceiver(current)
        }
        return null
    }

    private fun looksLikeWebClientFactoryReceiver(call: KtCallExpression): Boolean {
        val receiverText =
            when (val callee = call.calleeExpression) {
                is KtQualifiedExpression -> callee.receiverExpression.text
                else -> (call.parent as? KtQualifiedExpression)?.receiverExpression?.text
            }.orEmpty()
        val simpleName = receiverText.substringAfterLast('.')
        return simpleName == "WebClient" || receiverText.endsWith(".WebClient")
    }

    fun callExpressionInChain(expression: KtExpression): KtCallExpression? =
        when (val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(expression) ?: expression) {
            is KtCallExpression -> unwrapped
            is KtQualifiedExpression -> unwrapped.selectorExpression as? KtCallExpression
            else -> null
        }

    fun qualifierReceiver(expression: KtExpression): KtExpression? =
        when (expression) {
            is KtCallExpression -> {
                when (val callee = expression.calleeExpression) {
                    is KtQualifiedExpression -> callee.receiverExpression
                    else -> (expression.parent as? KtQualifiedExpression)?.receiverExpression
                }
            }

            is KtQualifiedExpression -> {
                expression.receiverExpression
            }

            else -> {
                null
            }
        }

    private fun isNestedInsideClientFactoryArgument(call: KtCallExpression): Boolean {
        var element: PsiElement? = call.parent
        while (element != null) {
            val outerCall =
                element as? KtCallExpression ?: run {
                    element = element.parent
                    continue
                }
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(outerCall) ?: ""
            val outerClass = resolveContainingClass(outerCall)
            if (ArmeriaClientSupport.protocolForInvocation(methodName, outerClass) != null &&
                isDescendantOfValueArgument(call, outerCall)
            ) {
                return true
            }
            element = element.parent
        }
        return false
    }

    private fun isQualifierOfClientConversion(call: KtCallExpression): Boolean {
        var current: KtCallExpression = call
        while (true) {
            val next = findNextChainedCall(current) ?: return false
            val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(next)
            if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES) {
                val resolvedClass = resolveContainingClass(next)
                if (ArmeriaClientSupport.isWebClientClass(resolvedClass) ||
                    looksLikeWebClientFactoryReceiver(next) ||
                    findWebClientFactoryInQualifierChain(next) != null ||
                    resolvedClass?.startsWith(ArmeriaClientSupport.ARMERIA_CLIENT_PACKAGE_PREFIX) == true
                ) {
                    return true
                }
            }
            if (next === current) {
                return false
            }
            current = next
        }
    }

    fun findNextChainedCall(call: KtCallExpression): KtCallExpression? {
        var current: PsiElement = call
        while (true) {
            val parent = current.parent ?: return null
            when {
                parent is KtParenthesizedExpression -> {
                    current = parent
                }

                parent is KtUnaryExpression && parent.operationToken == KtTokens.EXCLEXCL -> {
                    current = parent
                }

                parent is KtQualifiedExpression -> {
                    val receiver = parent.receiverExpression
                    if (receiver == current || PsiTreeUtil.isAncestor(receiver, current, false)) {
                        val selector = parent.selectorExpression ?: return null
                        return selector as? KtCallExpression ?: callExpressionInChain(selector)
                    }
                    current = parent
                }

                else -> {
                    return null
                }
            }
        }
    }

    private fun isDescendantOfValueArgument(
        call: KtCallExpression,
        outerCall: KtCallExpression,
    ): Boolean =
        outerCall.valueArguments.mapNotNull { it.getArgumentExpression() }.any { argument ->
            PsiTreeUtil.isAncestor(argument, call, false)
        }

    private fun resolveTargetName(call: KtCallExpression): String? {
        val callee = call.calleeExpression ?: return null
        val receiver =
            when (callee) {
                is KtQualifiedExpression -> callee.receiverExpression
                else -> (call.parent as? KtQualifiedExpression)?.receiverExpression
            }
        return receiver?.text
    }

    fun resolvedOwnerClassName(call: KtCallExpression): String? = ArmeriaKotlinClientInvocationCollector.resolvedOwnerClassName(call)

    /**
     * Owner class for Kotlin client line markers. Prefers a resolved method owner, then
     * the same import/FQCN lookup client collection uses, then the receiver factory or
     * typed variable. Unresolved simple names without an import are rejected.
     */
    fun clientOwnerClassNameForMarker(call: KtCallExpression): String? {
        resolvedOwnerClassName(call)?.let { return it }
        resolveContainingClass(call)?.let { return it }
        return clientOwnerFromReceiver(qualifierReceiver(call), mutableSetOf(), hops = 0)
    }

    private fun clientOwnerFromReceiver(
        receiver: KtExpression?,
        visited: MutableSet<KtExpression>,
        hops: Int,
    ): String? {
        val unwrapped = ArmeriaKotlinExpressionSupport.unwrapKotlinExpression(receiver) ?: return null
        if (hops > 4 || !visited.add(unwrapped)) {
            return null
        }
        return when (unwrapped) {
            is KtCallExpression -> {
                resolvedOwnerClassName(unwrapped)
                    ?: resolveContainingClass(unwrapped)
                    ?: clientOwnerFromReceiver(qualifierReceiver(unwrapped), visited, hops + 1)
            }

            is KtNameReferenceExpression -> {
                when (val resolved = unwrapped.references.firstOrNull()?.resolve()) {
                    is PsiClass -> {
                        resolved.qualifiedName
                    }

                    is KtClassOrObject -> {
                        resolved.fqName?.asString()
                    }

                    is KtProperty -> {
                        clientOwnerFromTypeText(
                            resolved.typeReference?.text,
                            unwrapped.containingFile as? KtFile,
                        )
                    }

                    is PsiVariable -> {
                        resolved.type.canonicalText.takeIf { ArmeriaClientSupport.protocolForClass(it) != null }
                    }

                    else -> {
                        protocolForClassBySimpleName(
                            unwrapped.getReferencedName(),
                            unwrapped.containingFile as? KtFile,
                        )
                    }
                }
            }

            is KtQualifiedExpression -> {
                clientOwnerFromReceiver(unwrapped.selectorExpression, visited, hops + 1)
                    ?: clientOwnerFromReceiver(unwrapped.receiverExpression, visited, hops + 1)
            }

            else -> {
                null
            }
        }
    }

    private fun clientOwnerFromTypeText(
        typeText: String?,
        file: KtFile?,
    ): String? {
        if (typeText.isNullOrBlank()) {
            return null
        }
        val normalized = typeText.substringBefore('<').trim()
        ArmeriaClientSupport.protocolForClass(normalized)?.let { return normalized }
        return protocolForClassBySimpleName(normalized.substringAfterLast('.'), file)
    }

    fun resolveContainingClass(call: KtCallExpression): String? {
        val callee = call.calleeExpression ?: return null
        val references =
            when (callee) {
                is KtNameReferenceExpression -> callee.references.toList()
                is KtQualifiedExpression -> callee.references.toList()
                else -> emptyList()
            }
        for (reference in references) {
            val resolved = reference.resolve()
            val qualifiedName =
                when (resolved) {
                    is PsiMethod -> resolved.containingClass?.qualifiedName
                    is PsiClass -> resolved.qualifiedName
                    else -> null
                }
            if (ArmeriaClientSupport.protocolForClass(qualifiedName) != null) {
                return qualifiedName
            }
        }
        val qualifierText =
            when (callee) {
                is KtQualifiedExpression -> callee.receiverExpression.text
                else -> (call.parent as? KtQualifiedExpression)?.receiverExpression?.text
            }.orEmpty()
        val fromSimpleName = protocolForClassBySimpleName(qualifierText, call.containingFile as? KtFile)
        if (fromSimpleName != null) {
            return fromSimpleName
        }
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call)
        if (methodName in ArmeriaClientSupport.CONVERSION_METHOD_NAMES &&
            findWebClientFactoryInQualifierChain(call) != null
        ) {
            return "com.linecorp.armeria.client.WebClient"
        }
        return null
    }

    private fun protocolForClassBySimpleName(
        qualifierText: String,
        file: KtFile?,
    ): String? {
        if (qualifierText.isBlank()) {
            return null
        }
        if (qualifierText.startsWith("com.linecorp.armeria")) {
            return qualifierText.takeIf { ArmeriaClientSupport.protocolForClass(it) != null }
        }
        val simpleName = qualifierText.substringAfterLast('.')
        val importFqcn =
            file
                ?.importList
                ?.imports
                ?.firstOrNull { import ->
                    import.importedFqName?.shortName()?.asString() == simpleName
                }?.importedFqName
                ?.asString()
        return importFqcn?.takeIf { ArmeriaClientSupport.protocolForClass(it) != null }
    }
}
