package com.linecorp.intellij.plugins.armeria.explorer

import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaExtendedRegistrationCollectorVirtualHostTest : ArmeriaFixtureTestBase() {
    override fun registerArmeriaStubs() {
        registerExtendedRegistrationCollectorStubs()
    }

    fun testCollectVirtualHostRegistration() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("api.example.com")
                        .build();
                }
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        val virtualHostRoute = routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST }
        kotlinAssertNotNull(virtualHostRoute)
        assertEquals("api.example.com", virtualHostRoute.target)
        assertEquals("api.example.com", virtualHostRoute.virtualHostName)
    }

    fun testCollectChainedVirtualHostDoesNotAnnotatePrecedingServiceRoute() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/api", new ApiService())
                        .virtualHost("api.example.com")
                        .build();
                }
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

    fun testCollectVirtualHostThenServiceAnnotatesServiceRoute() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("api.example.com")
                        .service("/api", new ApiService())
                        .build();
                }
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

    fun testCollectVirtualHostChainAnnotatesOnlyPostVirtualHostService() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/default", new ApiService())
                        .virtualHost("api.example.com")
                        .service("/hosted", new ApiService())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        val defaultRoute = routes.firstOrNull { it.path == "/default" }
        val hostedRoute = routes.firstOrNull { it.path == "/hosted" }
        kotlinAssertNotNull(defaultRoute)
        kotlinAssertNotNull(hostedRoute)
        assertEquals("", defaultRoute.virtualHostName)
        assertEquals("api.example.com", hostedRoute.virtualHostName)
    }

    fun testCollectNestedVirtualHostLambdaUsesInnerHostname() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("outer.example.com", outer -> outer
                            .virtualHost("inner.example.com", inner -> inner
                                .service("/api", new ApiService())))
                        .build();
                }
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

    fun testCollectVirtualHostLambdaAnnotatesFileService() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import java.io.File;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("api.example.com", sb -> sb.fileService("/files/", new File("/tmp")))
                        .build();
                }
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        val fileRoute = routes.firstOrNull { it.routeMatch == RouteMatch.FILE_SERVICE }
        kotlinAssertNotNull(fileRoute)
        assertEquals("/files/", fileRoute.path)
        assertEquals("api.example.com", fileRoute.virtualHostName)
    }

    fun testUnresolvedVirtualHostDoesNotUsePlaceholder() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/default", new ApiService())
                        .virtualHost(System.getenv("HOST"))
                        .service("/api", new ApiService())
                        .build();
                }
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

    fun testUnresolvedVirtualHostOmitsChainedFluentRouteService() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Route;
            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/default", new ApiService())
                        .virtualHost(System.getenv("HOST"))
                        .service(Route.builder().path("/fluent").build(), new ApiService())
                        .build();
                }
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

    fun testUnresolvedVirtualHostLambdaOmitsNestedService() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/default", new ApiService())
                        .virtualHost(System.getenv("HOST"), sb -> sb.service("/api", new ApiService()))
                        .build();
                }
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

    fun testUnresolvedVirtualHostLambdaDoesNotCollectNestedFileServiceAsDefaultHost() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import java.io.File;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost(System.getenv("HOST"), sb -> sb.fileService("/files/", new File("/tmp")))
                        .build();
                }
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST })
        assertEquals(null, routes.firstOrNull { it.path == "/files/" })
    }

    fun testUnresolvedOuterVirtualHostStillCollectsResolvedInnerHost() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost(System.getenv("HOST"), outer -> outer
                            .virtualHost("inner.example.com", inner -> inner
                                .service("/api", new ApiService())))
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals(null, routes.firstOrNull { it.routeMatch == RouteMatch.VIRTUAL_HOST && it.virtualHostName.isEmpty() })
        val serviceRoute = routes.firstOrNull { it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals("/api", serviceRoute.path)
        assertEquals("inner.example.com", serviceRoute.virtualHostName)
    }

    fun testUnresolvedVirtualHostDoesNotOmitLaterResolvedHostServices() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/default", new ApiService())
                        .virtualHost(System.getenv("HOST"))
                        .service("/hidden", new ApiService())
                        .virtualHost("ok.example.com")
                        .service("/visible", new ApiService())
                        .build();
                }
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

    fun testChainedResolvedVirtualHostsKeepSeparateHostnames() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("a.example.com")
                        .service("/hosted-a", new ApiService())
                        .virtualHost("b.example.com")
                        .service("/hosted-b", new ApiService())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass("package example; public class ApiService {}")

        val routes = ArmeriaRouteCollector.collect(project)
        assertEquals("a.example.com", routes.firstOrNull { it.path == "/hosted-a" }?.virtualHostName)
        assertEquals("b.example.com", routes.firstOrNull { it.path == "/hosted-b" }?.virtualHostName)
    }
}
