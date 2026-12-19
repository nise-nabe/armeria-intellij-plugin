package com.linecorp.intellij.plugins.armeria.explorer.protocol
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRouteMetadata
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteProtocol

internal data class GraphqlOperation(
    val operationType: String,
    val fieldName: String,
)

object ArmeriaGraphqlRouteCollector {
    private val TYPE_HEADER_PATTERN =
        Regex("""(?:extend\s+)?type\s+(Query|Mutation|Subscription)\s*\{""")

    fun collect(
        project: Project,
        scope: GlobalSearchScope,
        routes: MutableList<ArmeriaRoute>,
    ) {
        if (!ArmeriaIdlRouteSupport.isGraphqlOnClasspath(project)) {
            return
        }
        val seenGraphqlRoutes = mutableSetOf<String>()
        // FilenameIndex iteration order is unstable; sort so first-wins dedupe is deterministic.
        val virtualFiles =
            GRAPHQL_EXTENSIONS
                .flatMap { extension -> FilenameIndex.getAllFilesByExt(project, extension, scope) }
                .sortedWith(compareBy({ it.path }, { it.name }))
        val psiManager = PsiManager.getInstance(project)
        for (virtualFile in virtualFiles) {
            val psiFile = psiManager.findFile(virtualFile) ?: continue
            val moduleName = ArmeriaRouteMetadata.moduleName(psiFile)
            for (operation in parseOperations(psiFile.text)) {
                val target = "${operation.operationType}.${operation.fieldName}"
                val dedupeKey =
                    "$moduleName:${ArmeriaIdlRouteSupport.DEFAULT_GRAPHQL_MOUNT_PATH}:$target"
                if (!seenGraphqlRoutes.add(dedupeKey)) {
                    continue
                }
                routes +=
                    ArmeriaRoute.create(
                        element = psiFile,
                        protocol = RouteProtocol.GRAPHQL.presentableName(),
                        protocolType = RouteProtocol.GRAPHQL,
                        httpMethod = "",
                        path = ArmeriaIdlRouteSupport.DEFAULT_GRAPHQL_MOUNT_PATH,
                        target = target,
                        routeMatch = RouteMatch.NON_HTTP,
                    )
            }
        }
    }

    internal fun parseOperations(schemaText: String): List<GraphqlOperation> {
        val normalized = stripGraphqlComments(schemaText)
        val operations = mutableListOf<GraphqlOperation>()
        var searchFrom = 0
        while (searchFrom < normalized.length) {
            val match = TYPE_HEADER_PATTERN.find(normalized, searchFrom) ?: break
            if (isInsideGraphqlString(normalized, match.range.first)) {
                searchFrom = match.range.first + 1
                continue
            }
            val operationType = match.groupValues[1]
            val openBraceIndex = normalized.indexOf('{', match.range.first)
            val body = extractGraphqlBracedBody(normalized, openBraceIndex)
            if (body != null) {
                operations += parseFields(operationType, body)
            }
            searchFrom = match.range.last + 1
        }
        return operations
    }

    private fun parseFields(
        operationType: String,
        body: String,
    ): List<GraphqlOperation> {
        val fields = mutableListOf<GraphqlOperation>()
        var index = 0
        var parenthesisDepth = 0
        while (index < body.length) {
            val character = body[index]
            when {
                character == '"' -> {
                    index = skipGraphqlString(body, index)
                }

                character == '(' -> {
                    parenthesisDepth++
                    index++
                }

                character == ')' -> {
                    if (parenthesisDepth > 0) {
                        parenthesisDepth--
                    }
                    index++
                }

                parenthesisDepth == 0 && isFieldNameStart(character) -> {
                    val match = FIELD_PATTERN.find(body, index)
                    if (match != null && match.range.first == index) {
                        fields += GraphqlOperation(operationType, match.groupValues[1])
                        index = match.range.last + 1
                    } else {
                        index++
                    }
                }

                else -> {
                    index++
                }
            }
        }
        return fields
    }

    private fun extractGraphqlBracedBody(
        text: String,
        openBraceIndex: Int,
    ): String? {
        if (openBraceIndex !in text.indices || text[openBraceIndex] != '{') {
            return null
        }
        var depth = 0
        val start = openBraceIndex + 1
        var index = openBraceIndex
        while (index < text.length) {
            when (text[index]) {
                '"' -> {
                    index = skipGraphqlString(text, index)
                    continue
                }

                '{' -> {
                    depth++
                }

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return text.substring(start, index)
                    }
                }
            }
            index++
        }
        return null
    }

    private fun stripGraphqlComments(text: String): String {
        val stripped = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            when {
                text[index] == '"' -> {
                    val end = skipGraphqlString(text, index)
                    stripped.append(text, index, end)
                    index = end
                }

                text[index] == '#' -> {
                    while (index < text.length && text[index] != '\n') {
                        index++
                    }
                }

                else -> {
                    stripped.append(text[index])
                    index++
                }
            }
        }
        return stripped.toString()
    }

    private fun isInsideGraphqlString(
        text: String,
        offset: Int,
    ): Boolean {
        var index = 0
        while (index < offset) {
            if (text[index] == '"') {
                val end = skipGraphqlString(text, index)
                if (offset < end) {
                    return true
                }
                index = end
            } else {
                index++
            }
        }
        return false
    }

    private fun skipGraphqlString(
        text: String,
        start: Int,
    ): Int {
        if (text.startsWith("\"\"\"", start)) {
            var index = start + 3
            while (index < text.length) {
                // GraphQL block strings escape a triple quote as \""".
                if (text.startsWith("\\\"\"\"", index)) {
                    index += 4
                    continue
                }
                if (text.startsWith("\"\"\"", index)) {
                    return index + 3
                }
                index++
            }
            return text.length
        }
        var index = start + 1
        while (index < text.length) {
            when (text[index]) {
                '\\' -> {
                    index += 2
                }

                '"' -> {
                    return index + 1
                }

                else -> {
                    index++
                }
            }
        }
        return text.length
    }

    private fun isFieldNameStart(character: Char): Boolean = character == '_' || character.isLetter()

    private val FIELD_PATTERN = Regex("""(\w+)\s*(?:\((?:[^()]|\([^()]*\))*\))?\s*:""")
    private val GRAPHQL_EXTENSIONS = listOf("graphql", "graphqls")
}
