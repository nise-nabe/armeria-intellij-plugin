package com.linecorp.intellij.plugins.armeria.explorer

import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaKotlinExtendedRegistrationCollectorVirtualHostTest : ArmeriaFixtureTestBase() {
    override fun registerArmeriaStubs() {
        registerKotlinExtendedRegistrationCollectorStubs()
    }

    fun testCollectKotlinChainedVirtualHostDoesNotAnnotatePrecedingServiceRoute() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .service("/api", ApiService())
                    .virtualHost("api.example.com")
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("/api", serviceRoute.path)
        assertEquals("", serviceRoute.virtualHostName)
    }

    fun testCollectKotlinVirtualHostThenServiceAnnotatesServiceRoute() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost("api.example.com")
                    .service("/api", ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("/api", serviceRoute.path)
        assertEquals("api.example.com", serviceRoute.virtualHostName)
    }

    fun testCollectKotlinNestedVirtualHostLambdaUsesInnerHostname() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost("outer.example.com") { outer ->
                        outer.virtualHost("inner.example.com") { inner ->
                            inner.service("/api", ApiService())
                        }
                    }
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("/api", serviceRoute.path)
        assertEquals("inner.example.com", serviceRoute.virtualHostName)
    }

    fun testCollectKotlinVirtualHostRegistration() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost("api.example.com")
                    .build()
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        val virtualHostRoute = routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST }
        kotlinAssertNotNull(virtualHostRoute)
        assertEquals("api.example.com", virtualHostRoute.virtualHostName)
    }

    fun testCollectKotlinVirtualHostLambdaAnnotatesFileService() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import java.io.File

            fun main() {
                Server.builder()
                    .virtualHost("api.example.com") { sb ->
                        sb.fileService("/files/", File("/tmp"))
                    }
                    .build()
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        val fileRoute = routes.firstOrNull { it.routeMatch == RouteMatch.FILE_SERVICE }
        kotlinAssertNotNull(fileRoute)
        assertEquals("/files/", fileRoute.path)
        assertEquals("api.example.com", fileRoute.virtualHostName)
    }

    fun testCollectKotlinVirtualHostWithReversedNamedArguments() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost(customizer = { sb -> sb.service("/api", ApiService()) }, hostname = "api.example.com")
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val virtualHostRoute = routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST }
        kotlinAssertNotNull(virtualHostRoute)
        assertEquals("api.example.com", virtualHostRoute.virtualHostName)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("api.example.com", serviceRoute.virtualHostName)
    }

    fun testUnresolvedKotlinVirtualHostDoesNotUsePlaceholder() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .service("/default", ApiService())
                    .virtualHost(host())
                    .service("/api", ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST })
        val defaultRoute = routes.firstOrNull { it.path == "/default" }
        kotlinAssertNotNull(defaultRoute)
        assertEquals("", defaultRoute.virtualHostName)
        assertEquals(null, routes.firstOrNull { it.path == "/api" })
    }

    fun testUnresolvedKotlinVirtualHostOmitsChainedFluentRouteService() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Route
            import com.linecorp.armeria.server.Server

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .service("/default", ApiService())
                    .virtualHost(host())
                    .service(Route.builder().path("/fluent").build(), ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST })
        val defaultRoute = routes.firstOrNull { it.path == "/default" }
        kotlinAssertNotNull(defaultRoute)
        assertEquals("", defaultRoute.virtualHostName)
        assertEquals(null, routes.firstOrNull { it.path == "/fluent" })
    }

    fun testUnresolvedKotlinVirtualHostLambdaOmitsNestedService() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .service("/default", ApiService())
                    .virtualHost(host()) { sb ->
                        sb.service("/api", ApiService())
                    }
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST })
        val defaultRoute = routes.firstOrNull { it.path == "/default" }
        kotlinAssertNotNull(defaultRoute)
        assertEquals("", defaultRoute.virtualHostName)
        assertEquals(null, routes.firstOrNull { it.path == "/api" })
    }

    fun testUnresolvedKotlinVirtualHostLambdaDoesNotCollectNestedFileServiceAsDefaultHost() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import java.io.File

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .virtualHost(host()) { sb ->
                        sb.fileService("/files/", File("/tmp"))
                    }
                    .build()
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST })
        assertEquals(null, routes.firstOrNull { it.path == "/files/" })
    }

    fun testUnresolvedKotlinOuterVirtualHostStillCollectsResolvedInnerHost() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .virtualHost(host()) { outer ->
                        outer.virtualHost("inner.example.com") { inner ->
                            inner.service("/api", ApiService())
                        }
                    }
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("/api", serviceRoute.path)
        assertEquals("inner.example.com", serviceRoute.virtualHostName)
    }

    fun testCollectKotlinVirtualHostWithHostnamePatternNamedArgument() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost(hostnamePattern = "api.example.com")
                    .service("/api", ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val virtualHostRoute = routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST }
        kotlinAssertNotNull(virtualHostRoute)
        assertEquals("api.example.com", virtualHostRoute.virtualHostName)
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("api.example.com", serviceRoute.virtualHostName)
    }

    fun testUnresolvedKotlinVirtualHostDoesNotOmitLaterResolvedHostServices() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun host(): String = System.getenv("HOST")

            fun main() {
                Server.builder()
                    .service("/default", ApiService())
                    .virtualHost(host())
                    .service("/hidden", ApiService())
                    .virtualHost("ok.example.com")
                    .service("/visible", ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals("", routes.firstOrNull { it.path == "/default" }?.virtualHostName)
        assertEquals(null, routes.firstOrNull { it.path == "/hidden" })
        val visibleRoute = routes.firstOrNull { it.path == "/visible" }
        kotlinAssertNotNull(visibleRoute)
        assertEquals("ok.example.com", visibleRoute.virtualHostName)
    }

    fun testChainedKotlinResolvedVirtualHostsKeepSeparateHostnames() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .virtualHost("a.example.com")
                    .service("/hosted-a", ApiService())
                    .virtualHost("b.example.com")
                    .service("/hosted-b", ApiService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals("a.example.com", routes.firstOrNull { it.path == "/hosted-a" }?.virtualHostName)
        assertEquals("b.example.com", routes.firstOrNull { it.path == "/hosted-b" }?.virtualHostName)
    }
}
