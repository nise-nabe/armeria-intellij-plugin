package com.linecorp.intellij.plugins.armeria.marker

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.linecorp.intellij.plugins.armeria.editor.ArmeriaRouteNavigationSupport
import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaKotlinRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.ServiceRegistrationMethod
import com.linecorp.intellij.plugins.armeria.explorer.support.ArmeriaKotlinExpressionSupport
import com.linecorp.intellij.plugins.armeria.message
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtValueArgument

internal class ArmeriaKotlinRouteLineMarkerProvider : LineMarkerProvider {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        if (element.firstChild != null) {
            return null
        }
        if (DumbService.isDumb(element.project)) {
            return null
        }
        return try {
            annotatedKotlinMarker(element) ?: kotlinServiceRegistrationMarker(element)
        } catch (_: IndexNotReadyException) {
            null
        }
    }

    private fun annotatedKotlinMarker(element: PsiElement): LineMarkerInfo<*>? {
        val function = element.parent as? KtNamedFunction ?: return null
        if (element != function.nameIdentifier) {
            return null
        }
        val httpMethod = ArmeriaRouteNavigationSupport.httpMethod(function) ?: return null
        val path = ArmeriaRouteNavigationSupport.routePath(function)
        return ArmeriaRouteLineMarkerSupport.createMarker(
            function.nameIdentifier ?: function,
            message(
                "marker.route.annotated",
                ArmeriaRouteLineMarkerSupport.escapeTooltip(httpMethod),
                ArmeriaRouteLineMarkerSupport.escapeTooltip(path),
            ),
        )
    }

    private fun kotlinServiceRegistrationMarker(element: PsiElement): LineMarkerInfo<*>? {
        val call = PsiTreeUtil.getParentOfType(element, KtCallExpression::class.java, false) ?: return null
        val referenceNameElement = kotlinCallReferenceNameElement(call) ?: return null
        if (!isOnReferenceName(element, referenceNameElement)) {
            return null
        }
        val methodName = ArmeriaKotlinExpressionSupport.resolveCallName(call) ?: return null
        if (methodName !in ArmeriaRouteLineMarkerSupport.SERVICE_REGISTRATION_METHODS) {
            return null
        }
        if (!ArmeriaKotlinRouteCollector.looksLikeArmeriaBuilderCall(call)) {
            return null
        }
        // A present-but-unresolvable path argument must not display a fabricated "/" marker.
        val path = kotlinRegistrationPath(methodName, call.valueArguments) ?: return null
        return ArmeriaRouteLineMarkerSupport.createMarker(
            element,
            message(
                "marker.route.registration",
                ArmeriaRouteLineMarkerSupport.escapeTooltip(methodName),
                ArmeriaRouteLineMarkerSupport.escapeTooltip(path),
            ),
        )
    }

    private fun isOnReferenceName(
        element: PsiElement,
        referenceName: PsiElement,
    ): Boolean = element == referenceName || element.parent == referenceName

    private fun kotlinCallReferenceNameElement(call: KtCallExpression): PsiElement? =
        when (val callee = call.calleeExpression) {
            is KtDotQualifiedExpression -> callee.selectorExpression
            is KtNameReferenceExpression -> callee
            else -> null
        }

    private fun kotlinRegistrationPath(
        methodName: String,
        arguments: List<KtValueArgument>,
    ): String? =
        when (ServiceRegistrationMethod.fromMethodName(methodName)) {
            ServiceRegistrationMethod.SERVICE -> {
                ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(
                        arguments,
                        listOf("path", "pathPattern"),
                        0,
                    ),
                )
            }

            ServiceRegistrationMethod.SERVICE_UNDER -> {
                ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(
                    ArmeriaKotlinExpressionSupport.findArgumentExpression(
                        arguments,
                        listOf("pathPrefix", "prefix"),
                        0,
                    ),
                )
            }

            ServiceRegistrationMethod.ANNOTATED_SERVICE -> {
                when {
                    arguments.size <= 1 -> {
                        "/"
                    }

                    else -> {
                        val pathExpression =
                            ArmeriaKotlinExpressionSupport.findArgumentExpression(
                                arguments,
                                listOf("pathPrefix", "prefix", "path", "pathPattern"),
                                0,
                            )
                        if (pathExpression != null &&
                            ArmeriaKotlinExpressionSupport.isStringValuedExpression(pathExpression)
                        ) {
                            ArmeriaKotlinExpressionSupport.extractKotlinStringConstant(pathExpression)
                        } else {
                            // annotatedService(service, decorators…) is pathless.
                            "/"
                        }
                    }
                }
            }

            else -> {
                null
            }
        }
}
