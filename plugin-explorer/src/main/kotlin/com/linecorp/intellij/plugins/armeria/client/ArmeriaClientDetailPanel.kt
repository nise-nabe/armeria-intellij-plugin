package com.linecorp.intellij.plugins.armeria.client

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.linecorp.intellij.plugins.armeria.message
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Rectangle
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.UIManager
import javax.swing.text.DefaultCaret

class ArmeriaClientDetailPanel(
    private val openMatchingRoute: (ArmeriaClientEndpoint) -> Unit = {},
) : JPanel(BorderLayout()) {
    private var currentEndpoint: ArmeriaClientEndpoint? = null
    private val goToMatchingRouteLink =
        ActionLink(message("client.explorer.action.gotoRoute")) {
            currentEndpoint?.let(openMatchingRoute)
        }

    private val detailClientType = JBLabel()
    private val detailUri = wrappingValueLabel()
    private val detailHttpMethod = JBLabel()
    private val detailRequestPath = wrappingValueLabel()
    private val detailTarget = wrappingValueLabel()
    private val detailModule = JBLabel()
    private val detailTransport = JBLabel()
    private val detailEndpointGroup = wrappingValueLabel()
    private val detailDecorators = wrappingValueArea()

    private val httpMethodRow: JPanel
    private val requestPathRow: JPanel
    private val transportRow: JPanel
    private val endpointGroupRow: JPanel
    private val metadataBlock: JPanel
    private val decoratorsBlock: JPanel

    init {
        httpMethodRow = labeledField(message("client.explorer.detail.httpMethod"), detailHttpMethod)
        requestPathRow = labeledField(message("client.explorer.detail.requestPath"), detailRequestPath)
        val overviewBody =
            formBody(
                labeledField(message("client.explorer.detail.clientType"), detailClientType),
                labeledField(message("client.explorer.detail.uri"), detailUri),
                httpMethodRow,
                requestPathRow,
                labeledField(message("client.explorer.detail.target"), detailTarget),
                labeledField(message("client.explorer.detail.module"), detailModule),
            )
        transportRow = labeledField(message("client.explorer.detail.transport"), detailTransport)
        endpointGroupRow = labeledField(message("client.explorer.detail.endpointGroup"), detailEndpointGroup)
        metadataBlock = formBody(transportRow, endpointGroupRow)
        decoratorsBlock = stackedField(message("client.explorer.detail.decorators"), detailDecorators)

        val actionRow =
            JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                border = JBUI.Borders.emptyBottom(8)
                goToMatchingRouteLink.autoHideOnDisable = true
                add(goToMatchingRouteLink)
            }
        val sectionsPanel =
            JPanel(
                com.intellij.ui.components.panels
                    .VerticalLayout(JBUI.scale(12)),
            ).apply {
                add(detailSection(message("client.explorer.detail.block.overview"), overviewBody))
                add(metadataBlock)
                add(decoratorsBlock)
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

    fun setEndpoint(endpoint: ArmeriaClientEndpoint?) {
        currentEndpoint = endpoint
        goToMatchingRouteLink.isEnabled = endpoint != null
        if (endpoint == null) {
            clear()
            return
        }
        detailClientType.text = endpoint.clientType
        setWrappingText(detailUri, endpoint.uri)
        detailHttpMethod.text = endpoint.httpMethod
        httpMethodRow.isVisible = endpoint.httpMethod.isNotBlank()
        setWrappingText(detailRequestPath, endpoint.requestPath.orEmpty())
        requestPathRow.isVisible = !endpoint.requestPath.isNullOrBlank()
        setWrappingText(detailTarget, endpoint.target)
        detailModule.text = endpoint.moduleName

        val transport = endpoint.transport
        detailTransport.text = transport.orEmpty()
        transportRow.isVisible = !transport.isNullOrEmpty()

        val endpointGroup = endpoint.endpointGroup
        setWrappingText(detailEndpointGroup, endpointGroup.orEmpty())
        endpointGroupRow.isVisible = !endpointGroup.isNullOrEmpty()
        metadataBlock.isVisible = transportRow.isVisible || endpointGroupRow.isVisible

        val decoratorsText = endpoint.decorators.joinToString()
        setWrappingText(detailDecorators, decoratorsText)
        decoratorsBlock.isVisible = endpoint.decorators.isNotEmpty()
    }

    fun clear() {
        currentEndpoint = null
        goToMatchingRouteLink.isEnabled = false
        detailClientType.text = ""
        setWrappingText(detailUri, "")
        detailHttpMethod.text = ""
        setWrappingText(detailRequestPath, "")
        setWrappingText(detailTarget, "")
        detailModule.text = ""
        detailTransport.text = ""
        setWrappingText(detailEndpointGroup, "")
        setWrappingText(detailDecorators, "")
        httpMethodRow.isVisible = false
        requestPathRow.isVisible = false
        transportRow.isVisible = false
        endpointGroupRow.isVisible = false
        metadataBlock.isVisible = false
        decoratorsBlock.isVisible = false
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
    ): JPanel =
        FormBuilder
            .createFormBuilder()
            .addLabeledComponent(JBLabel(label), value, 1, false)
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
    ) {
        if (text.isEmpty()) {
            label.text = ""
            label.toolTipText = null
            return
        }
        label.text = "<html><body width='${detailWrapWidth()}'>${escapeHtml(text)}</body></html>"
        label.toolTipText = text.takeIf { it.length > 80 }
    }

    private fun setWrappingText(
        area: JBTextArea,
        text: String,
    ) {
        area.text = text
        area.toolTipText = text.takeIf { it.length > 80 }
        area.caretPosition = 0
    }

    private fun escapeHtml(text: String): String = StringUtil.escapeXmlEntities(text).replace("\n", "<br/>")
}
