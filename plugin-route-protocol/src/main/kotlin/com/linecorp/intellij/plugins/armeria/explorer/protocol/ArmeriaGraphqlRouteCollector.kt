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
        val normalized = ArmeriaIdlRouteSupport.stripComments(schemaText)
        val operations = mutableListOf<GraphqlOperation>()
        for (match in TYPE_HEADER_PATTERN.findAll(normalized)) {
            val operationType = match.groupValues[1]
            val openBraceIndex = normalized.indexOf('{', match.range.first)
            val body = ArmeriaIdlRouteSupport.extractBracedBody(normalized, openBraceIndex) ?: continue
            operations += parseFields(operationType, body)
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

    private fun isFieldNameStart(character: Char): Boolean = character == '_' || character.isLetter()

    private val FIELD_PATTERN = Regex("""(\w+)\s*(?:\((?:[^()]|\([^()]*\))*\))?\s*:""")
    private val GRAPHQL_EXTENSIONS = listOf("graphql", "graphqls")
}
