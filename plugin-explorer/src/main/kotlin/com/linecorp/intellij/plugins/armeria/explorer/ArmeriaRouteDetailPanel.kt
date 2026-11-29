package com.linecorp.intellij.plugins.armeria.explorer

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.linecorp.intellij.plugins.armeria.explorer.docservice.ArmeriaDocServiceSupport
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.explorer.navigation.ArmeriaFileServiceRootResolver
import com.linecorp.intellij.plugins.armeria.explorer.navigation.ArmeriaRouteNavigation
import com.linecorp.intellij.plugins.armeria.explorer.ui.ArmeriaHttpRequestGenerator
import com.linecorp.intellij.plugins.armeria.explorer.ui.ArmeriaRouteDetailFormatter
import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.pluginUnloadDisposable
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Rectangle
import java.awt.datatransfer.StringSelection
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.UIManager
import javax.swing.text.DefaultCaret

/**
 * Structured detail view for a single selected [ArmeriaRoute].
 */
class ArmeriaRouteDetailPanel(
    private val project: Project,
    private val routesProvider: () -> List<ArmeriaRoute> = { emptyList() },
    private val staticRoutesProvider: () -> List<ArmeriaRoute> = { emptyList() },
    private val lastSyncedDocsBaseUrlProvider: () -> String? = { null },
) : JPanel(BorderLayout()) {
    private var routeGeneration = 0
    private var currentRoute: ArmeriaRoute? = null

    private val jumpToSourceLink =
        ActionLink(message("route.explorer.action.jumpToSource")) {
            val route = currentRoute ?: return@ActionLink
            ArmeriaRouteNavigation.navigateToRoute(project, route)
        }
    private val copyCurlLink =
        ActionLink(message("route.explorer.action.copyCurl")) {
            val route = currentRoute ?: return@ActionLink
            val command =
                ArmeriaRouteCurlSupport.curlText(
                    route = route,
                    staticRoutes = staticRoutesProvider(),
                    lastSyncedDocsBaseUrl = lastSyncedDocsBaseUrlProvider(),
                ) ?: return@ActionLink
            CopyPasteManager.getInstance().setContents(StringSelection(command))
        }
    private val copyUrlLink =
        ActionLink(message("route.explorer.action.copyUrl")) {
            val route = currentRoute ?: return@ActionLink
            val url =
                ArmeriaRouteCurlSupport.urlText(
                    route = route,
                    staticRoutes = staticRoutesProvider(),
                    lastSyncedDocsBaseUrl = lastSyncedDocsBaseUrlProvider(),
                ) ?: return@ActionLink
            CopyPasteManager.getInstance().setContents(StringSelection(url))
        }
    private val generateHttpLink =
        ActionLink(message("route.explorer.action.generateHttpRequest")) {
            val route = currentRoute ?: return@ActionLink
            ArmeriaHttpRequestFileWriter.createOrUpdate(
                project = project,
                route = route,
                routes = routesProvider(),
                lastSyncedDocsBaseUrl = lastSyncedDocsBaseUrlProvider(),
            )
        }
    private val openDebugFormLink =
        ActionLink(message("route.explorer.action.openDocServiceDebugForm")) {
            val route = currentRoute ?: return@ActionLink
            val url =
                ArmeriaDocServiceSupport.debugFormUrl(
                    route = route,
                    routes = routesProvider(),
                    lastSyncedBaseUrl = lastSyncedDocsBaseUrlProvider(),
                ) ?: return@ActionLink
            BrowserUtil.browse(url)
        }

    private val detailStatus = wrappingValueLabel()
    private val detailMethod = JBLabel()
    private val detailProtocol = JBLabel()
    private val detailPath = JBLabel()
    private val detailModule = JBLabel()
    private val detailRegistration = wrappingValueLabel()
    private val detailRegisteredIn = wrappingValueLabel()
    private val detailHandler = wrappingValueLabel()
    private val detailDefinition = wrappingValueLabel()
    private val detailAttachments = wrappingValueArea()
    private val handlerFieldLabel = JBLabel(message("route.explorer.detail.handler"))

    private val registeredInRow: JPanel
    private val definitionRow: JPanel
    private val attachmentsBlock: JPanel

    init {
        val overviewBody =
            formBody(
                labeledField(message("route.explorer.detail.status"), detailStatus),
                labeledField(message("route.explorer.detail.method"), detailMethod),
                labeledField(message("route.explorer.detail.protocol"), detailProtocol),
                labeledField(message("route.explorer.detail.path"), detailPath),
                labeledField(message("route.explorer.detail.module"), detailModule),
            )
        registeredInRow = labeledField(message("route.explorer.detail.registeredIn"), detailRegisteredIn)
        definitionRow = labeledField(message("route.explorer.detail.definition"), detailDefinition)
        val registrationBody =
            formBody(
                labeledField(message("route.explorer.detail.registration"), detailRegistration),
                registeredInRow,
            )
        val implementationBody =
            formBody(
                labeledField(handlerFieldLabel, detailHandler),
                definitionRow,
            )
        attachmentsBlock = stackedField(message("route.explorer.detail.attachments"), detailAttachments)

        val actionRow =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                border = JBUI.Borders.emptyBottom(8)
                for (link in listOf(jumpToSourceLink, copyUrlLink, copyCurlLink, generateHttpLink, openDebugFormLink)) {
                    link.autoHideOnDisable = true
                    add(link)
                }
            }

        val sectionsPanel =
            JPanel(
                com.intellij.ui.components.panels
                    .VerticalLayout(JBUI.scale(12)),
            ).apply {
                add(detailSection(message("route.explorer.detail.block.overview"), overviewBody))
                add(registrationBody)
                add(implementationBody)
                add(attachmentsBlock)
            }
        add(
            JPanel(BorderLayout()).apply {
                add(actionRow, BorderLayout.NORTH)
                add(sectionsPanel, BorderLayout.CENTER)
            },
            BorderLayout.CENTER,
        )
        clear()
    }

    fun setRoute(route: ArmeriaRoute?) {
        val generation = ++routeGeneration
        currentRoute = route
        updateActionState()
        if (route == null) {
            clear()
            return
        }
        handlerFieldLabel.text = route.detailHandlerLabel
        detailMethod.text = route.methodLabel
        detailProtocol.text = route.protocol
        detailPath.text = route.path
        detailModule.text = route.moduleName
        setWrappingText(detailHandler, route.target, route.target)
        setWrappingText(detailStatus, ArmeriaRouteDetailFormatter.statusLine(route))
        updateFileServiceRootStatus(route, generation)
        WriteIntentReadAction.run {
            setWrappingText(detailRegistration, ArmeriaRouteDetailFormatter.registrationSummary(route))
            val registeredInHint = route.resolveRegisteredInHint()
            setWrappingText(detailRegisteredIn, registeredInHint)
            registeredInRow.isVisible = registeredInHint.isNotEmpty()

            val definitionHint = route.resolveSourceHint()
            setWrappingText(detailDefinition, definitionHint)
            definitionRow.isVisible = definitionHint.isNotEmpty()

            val attachmentsText = ArmeriaRouteDetailFormatter.attachmentsLine(route)
            setWrappingText(detailAttachments, attachmentsText)
            attachmentsBlock.isVisible = attachmentsText.isNotEmpty()
        }
    }

    private fun updateActionState() {
        val route = currentRoute
        jumpToSourceLink.isEnabled = route != null
        copyUrlLink.isEnabled =
            route != null &&
            ArmeriaRouteCurlSupport.urlText(
                route = route,
                staticRoutes = staticRoutesProvider(),
                lastSyncedDocsBaseUrl = lastSyncedDocsBaseUrlProvider(),
            ) != null
        copyCurlLink.isEnabled =
            route != null &&
            ArmeriaRouteCurlSupport.curlText(
                route = route,
                staticRoutes = staticRoutesProvider(),
                lastSyncedDocsBaseUrl = lastSyncedDocsBaseUrlProvider(),
            ) != null
        generateHttpLink.isEnabled = route != null && ArmeriaHttpRequestGenerator.supports(route)
        openDebugFormLink.isEnabled =
            route != null &&
            ArmeriaDocServiceSupport.debugFormUrl(
                route = route,
                routes = routesProvider(),
                lastSyncedBaseUrl = lastSyncedDocsBaseUrlProvider(),
            ) != null
    }

    private fun updateFileServiceRootStatus(
        route: ArmeriaRoute,
        generation: Int,
    ) {
        val root = route.fileServiceRoot ?: return
        if (route.routeMatch != RouteMatch.FILE_SERVICE) {
            return
        }
        ReadAction
            .nonBlocking<Boolean> {
                ArmeriaFileServiceRootResolver.resolve(project, root) != null
            }.inSmartMode(project)
            .expireWith(project)
            .expireWhen { pluginUnloadDisposable().isDisposed }
            .finishOnUiThread(ModalityState.any()) { resolved ->
                if (generation != routeGeneration || resolved) {
                    return@finishOnUiThread
                }
                val status = ArmeriaRouteDetailFormatter.statusLine(route)
                val badge = message("route.explorer.badge.unresolvedStaticRoot")
                setWrappingText(detailStatus, if (status.isEmpty()) badge else "$status · $badge")
            }.submit(AppExecutorUtil.getAppExecutorService())
    }

    fun clear() {
        ++routeGeneration
        currentRoute = null
        handlerFieldLabel.text = message("route.explorer.detail.handler")
        setWrappingText(detailStatus, "")
        setWrappingText(detailRegistration, "")
        setWrappingText(detailRegisteredIn, "")
        detailMethod.text = ""
        detailProtocol.text = ""
        detailPath.text = ""
        detailModule.text = ""
        setWrappingText(detailHandler, "")
        setWrappingText(detailDefinition, "")
        setWrappingText(detailAttachments, "")
        registeredInRow.isVisible = false
        definitionRow.isVisible = false
        attachmentsBlock.isVisible = false
        updateActionState()
    }

    private fun detailSection(
        title: String,
        body: JComponent,
    ): JPanel =
        JPanel(BorderLayout()).apply {
            add(TitledSeparator(title), BorderLayout.NORTH)
            add(body, BorderLayout.CENTER)
        }

    private fun formBody(vararg rows: JComponent): JPanel {
        val builder = FormBuilder.createFormBuilder()
        rows.forEach { builder.addComponent(it) }
        return builder.panel
    }

    private fun labeledField(
        label: String,
        value: JComponent,
    ): JPanel = labeledField(JBLabel(label), value)

    private fun labeledField(
        label: JBLabel,
        value: JComponent,
    ): JPanel =
        FormBuilder
            .createFormBuilder()
            .addLabeledComponent(label, value, 1, false)
            .panel

    private fun stackedField(
        label: String,
        value: JComponent,
    ): JPanel =
        JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JBLabel(label), BorderLayout.NORTH)
            add(value, BorderLayout.CENTER)
        }

    private fun wrappingValueArea(): JBTextArea =
        JBTextArea().apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = false
            border = JBUI.Borders.empty()
            font = UIManager.getFont("Label.font")
            foreground = UIManager.getColor("Label.foreground")
            caret =
                object : DefaultCaret() {
                    // Read-only values must not move the surrounding detail scroll position.
                    override fun adjustVisibility(rect: Rectangle?) = Unit
                }
        }

    private fun wrappingValueLabel(): JBLabel =
        JBLabel().apply {
            putClientProperty("html.disable", false)
        }

    private fun detailWrapWidth(): Int = JBUI.scale(280)

    private fun setWrappingText(
        label: JBLabel,
        text: String,
        toolTip: String? = null,
    ) {
        if (text.isEmpty()) {
            label.text = ""
            label.toolTipText = null
            return
        }
        label.text = "<html><body width='${detailWrapWidth()}'>${escapeHtml(text)}</body></html>"
        label.toolTipText = toolTip?.takeIf { it.length > 80 } ?: text.takeIf { it.length > 80 }
    }

    private fun setWrappingText(
        area: JBTextArea,
        text: String,
        toolTip: String? = null,
    ) {
        area.text = text
        area.toolTipText = toolTip?.takeIf { it.length > 80 } ?: text.takeIf { it.length > 80 }
        area.caretPosition = 0
    }

    private fun escapeHtml(text: String): String = StringUtil.escapeXmlEntities(text).replace("\n", "<br/>")
}
