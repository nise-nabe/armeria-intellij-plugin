package com.linecorp.intellij.plugins.armeria.client

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaReferenceFileIndex
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaScalaTextSupport

internal object ArmeriaScalaClientCollector {
    private val CLIENT_SIMPLE_NAMES_PATTERN =
        ArmeriaClientSupport.clientSimpleNames().joinToString("|") { Regex.escape(it) }
    private val FACTORY_METHODS_PATTERN =
        ArmeriaClientSupport.FACTORY_METHOD_NAMES.joinToString("|") { Regex.escape(it) }
    private val QUALIFIED_CLIENT_ENDPOINT_PATTERN =
        Regex(
            """\b(com\.linecorp\.armeria(?:\.[A-Za-z_][\w]*)*)\.($CLIENT_SIMPLE_NAMES_PATTERN)\s*\.\s*($FACTORY_METHODS_PATTERN)\s*\(\s*"([^"]+)"\s*\)""",
        )
    private val SIMPLE_CLIENT_ENDPOINT_PATTERN =
        Regex(
            """\b([A-Za-z_]\w*)\s*\.\s*($FACTORY_METHODS_PATTERN)\s*\(\s*"([^"]+)"\s*\)""",
        )

    fun collect(
        project: Project,
        scope: GlobalSearchScope,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        for (virtualFile in ArmeriaReferenceFileIndex.findFiles(project, scope)) {
            if (!virtualFile.extension.equals("scala", ignoreCase = true)) {
                continue
            }
            val psiFile = PsiManager.getInstance(project).findFile(virtualFile) ?: continue
            val contents = psiFile.text
            collectFromFile(psiFile, contents, endpoints, seenEndpoints)
        }
    }

    private fun collectFromFile(
        file: PsiFile,
        contents: String,
        endpoints: MutableList<ArmeriaClientEndpoint>,
        seenEndpoints: MutableSet<String>,
    ) {
        val scan = ArmeriaScalaTextSupport.scanScalaText(contents)
        val filePath = file.virtualFile?.path ?: return
        val importedClientClasses = parseScalaArmeriaClientImports(scan.textWithoutComments)
        val matches = mutableListOf<ClientEndpointMatch>()
        val qualifiedFactoryOpenParens = mutableSetOf<Int>()
        for (match in QUALIFIED_CLIENT_ENDPOINT_PATTERN.findAll(scan.textWithoutComments)) {
            val offset = match.range.first
            if (scan.isInsideLiteral(offset)) {
                continue
            }
            val fqcn = "${match.groupValues[1]}.${match.groupValues[2]}"
            val factoryOpenParen = scan.textWithoutComments.indexOf('(', offset)
            if (factoryOpenParen < 0) {
                continue
            }
            val factoryCloseParen = findMatchingCloseParen(scan.textWithoutComments, factoryOpenParen)
            val protocol =
                conversionProtocolAfterFactory(scan.textWithoutComments, factoryCloseParen, fqcn)
                    ?: ArmeriaClientSupport.protocolForClass(fqcn)
                    ?: continue
            qualifiedFactoryOpenParens += factoryOpenParen
            matches +=
                ClientEndpointMatch(
                    offset = offset,
                    factoryOpenParenOffset = factoryOpenParen,
                    protocol = protocol,
                    target = match.groupValues[2],
                    uri = match.groupValues[4],
                )
        }
        for (match in SIMPLE_CLIENT_ENDPOINT_PATTERN.findAll(scan.textWithoutComments)) {
            val offset = match.range.first
            if (scan.isInsideLiteral(offset)) {
                continue
            }
            val factoryOpenParen = scan.textWithoutComments.indexOf('(', offset)
            if (factoryOpenParen < 0 || factoryOpenParen in qualifiedFactoryOpenParens) {
                continue
            }
            val simpleName = match.groupValues[1]
            val fqcn = importedClientClasses[simpleName] ?: continue
            val factoryCloseParen = findMatchingCloseParen(scan.textWithoutComments, factoryOpenParen)
            val protocol =
                conversionProtocolAfterFactory(scan.textWithoutComments, factoryCloseParen, fqcn)
                    ?: ArmeriaClientSupport.protocolForClass(fqcn)
                    ?: continue
            matches +=
                ClientEndpointMatch(
                    offset = offset,
                    factoryOpenParenOffset = factoryOpenParen,
                    protocol = protocol,
                    target = fqcn.substringAfterLast('.'),
                    uri = match.groupValues[3],
                )
        }
        for (match in matches.sortedBy { it.offset }) {
            if (isNestedInsideScalaClientFactoryArgument(scan.textWithoutComments, match.factoryOpenParenOffset, matches)) {
                continue
            }
            val element = file.findElementAt(match.offset) ?: file
            ArmeriaClientCollector.addEndpoint(
                element = element,
                protocol = match.protocol,
                target = match.target,
                uri = match.uri,
                endpoints = endpoints,
                seenEndpoints = seenEndpoints,
                dedupeKey = "$filePath:${match.factoryOpenParenOffset}",
                sourceOffset = match.offset,
            )
        }
    }

    private data class ClientEndpointMatch(
        val offset: Int,
        val factoryOpenParenOffset: Int,
        val protocol: ClientProtocol,
        val target: String,
        val uri: String,
    )

    private fun parseScalaArmeriaClientImports(contents: String): Map<String, String> {
        val imports = mutableMapOf<String, String>()
        val groupedImportPattern = Regex("""\bimport\s+([\w.]+)\.\{([^}]+)}""")
        for (match in groupedImportPattern.findAll(contents)) {
            val packageName = match.groupValues[1]
            for (selector in match.groupValues[2].split(',')) {
                addGroupedImportSelector(imports, packageName, selector.trim())
            }
        }
        val importPattern = Regex("""\bimport\s+([\w.]+)""")
        for (match in importPattern.findAll(contents)) {
            val fqcn = match.groupValues[1].trimEnd('.')
            if (fqcn.endsWith("._")) {
                addWildcardImport(imports, fqcn.removeSuffix("._"))
                continue
            }
            addImportIfArmeriaClient(imports, fqcn.substringAfterLast('.'), fqcn)
        }
        return imports
    }

    private fun addGroupedImportSelector(
        imports: MutableMap<String, String>,
        packageName: String,
        selector: String,
    ) {
        if (selector.isEmpty()) {
            return
        }
        if (selector == "_") {
            addWildcardImport(imports, packageName)
            return
        }
        val renameMatch = Regex("""^([\w.]+)\s*(?:=>|\bas\b)\s*([\w_]+)$""").find(selector)
        if (renameMatch != null) {
            val importedName = renameMatch.groupValues[1]
            val alias = renameMatch.groupValues[2]
            if (alias != "_") {
                addImportIfArmeriaClient(imports, alias, "$packageName.$importedName")
            }
            return
        }
        addImportIfArmeriaClient(imports, selector.substringAfterLast('.'), "$packageName.$selector")
    }

    private fun addWildcardImport(
        imports: MutableMap<String, String>,
        packageName: String,
    ) {
        for (simpleName in ArmeriaClientSupport.clientSimpleNames()) {
            addImportIfArmeriaClient(imports, simpleName, "$packageName.$simpleName")
        }
    }

    private fun addImportIfArmeriaClient(
        imports: MutableMap<String, String>,
        referenceName: String,
        fqcn: String,
    ) {
        if (referenceName.isBlank() ||
            !fqcn.startsWith(ArmeriaClientSupport.ARMERIA_CLIENT_PACKAGE_PREFIX) ||
            ArmeriaClientSupport.protocolForClass(fqcn) == null
        ) {
            return
        }
        imports[referenceName] = fqcn
    }

    private fun conversionProtocolAfterFactory(
        text: String,
        factoryCloseParen: Int?,
        factoryFqcn: String,
    ): ClientProtocol? {
        if (ArmeriaClientSupport.protocolForClass(factoryFqcn) != ClientProtocol.HTTP) {
            return null
        }
        factoryCloseParen ?: return null
        var index = factoryCloseParen + 1
        while (index < text.length && text[index].isWhitespace()) {
            index++
        }
        if (index >= text.length || text[index] != '.') {
            return null
        }
        val rest = text.substring(index + 1)
        return when {
            startsWithConversionCall(rest, "blocking") -> ClientProtocol.BLOCKING
            startsWithConversionCall(rest, "asRestClient") -> ClientProtocol.REST
            else -> null
        }
    }

    private fun startsWithConversionCall(
        rest: String,
        methodName: String,
    ): Boolean {
        if (!rest.startsWith(methodName)) {
            return false
        }
        var afterName = methodName.length
        while (afterName < rest.length && rest[afterName].isWhitespace()) {
            afterName++
        }
        return afterName < rest.length && rest[afterName] == '('
    }

    private fun isNestedInsideScalaClientFactoryArgument(
        text: String,
        factoryOpenParenOffset: Int,
        allMatches: List<ClientEndpointMatch>,
    ): Boolean {
        for (outer in allMatches) {
            if (outer.factoryOpenParenOffset >= factoryOpenParenOffset) {
                break
            }
            val outerCloseParen = findMatchingCloseParen(text, outer.factoryOpenParenOffset) ?: continue
            if (factoryOpenParenOffset > outer.factoryOpenParenOffset && factoryOpenParenOffset < outerCloseParen) {
                return true
            }
        }
        return false
    }

    private fun findMatchingCloseParen(
        text: String,
        openParenOffset: Int,
    ): Int? {
        var depth = 0
        var index = openParenOffset
        while (index < text.length) {
            when (text[index]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    depth--
                    if (depth == 0) {
                        return index
                    }
                }
            }
            index++
        }
        return null
    }
}
