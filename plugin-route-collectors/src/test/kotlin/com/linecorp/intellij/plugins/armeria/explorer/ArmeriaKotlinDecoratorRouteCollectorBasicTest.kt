package com.linecorp.intellij.plugins.armeria.explorer

import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaKotlinDecoratorRouteCollectorBasicTest : ArmeriaFixtureTestBase() {
    override fun registerArmeriaStubs() {
        registerKotlinRouteCollectorStubs()
        registerAthenzStubs()
    }

    fun testCollectProgrammaticDecoratorOnKotlinServiceRegistration() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.cors.CorsService
            import com.linecorp.armeria.server.logging.LoggingService

            fun main() {
                Server.builder()
                    .decorator(LoggingService::class.java)
                    .decorator(CorsService::class.java)
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("CORS", "Logging"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorWithActionAndResource() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                Server.builder()
                    .decorator(
                        AthenzService.builder(null)
                            .action("read")
                            .resource("users")
                            .newDecorator(),
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorConfiguredAcrossStatements() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                val builder = AthenzService.builder(null)
                builder.resource("users")
                Server.builder()
                    .decorator(builder.action("read").newDecorator())
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorConfiguredInApplyScope() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                Server.builder()
                    .decorator(
                        AthenzService.builder(null).apply {
                            action("read")
                            resource("users")
                        }.newDecorator(),
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorUsesReassignedVariableValues() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                var action = "initial-action"
                var resource = "initial-resource"
                action = "write"
                resource = "users"
                Server.builder()
                    .decorator(
                        AthenzService.builder(null)
                            .action(action)
                            .resource(resource)
                            .newDecorator(),
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: write, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorPrefersMutationOverLaterDeclaredInitializer() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                builder.resource("users")
                Server.builder()
                    .decorator(builder.action("read").newDecorator())
                    .service("/api", HelloService())
                    .build()
            }

            val builder = AthenzService.builder(null).resource("initial-resource")
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorUsesRepeatedReferencesInReassignedConcatenation() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                var actionPart = "rea"
                var action = "initial-action"
                actionPart = "ad"
                action = "re" + actionPart + actionPart
                Server.builder()
                    .decorator(
                        AthenzService.builder(null)
                            .action(action)
                            .resource("users")
                            .newDecorator(),
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: readad, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorIgnoresApplyScopeAfterNewDecorator() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                Server.builder()
                    .decorator(
                        AthenzService.builder(null)
                            .action("read")
                            .resource("users")
                            .newDecorator()
                            .apply {
                                action("write")
                            },
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource: users)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorWithHeaderResourceProvider() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.athenz.AthenzResourceProvider
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                Server.builder()
                    .decorator(
                        AthenzService.builder(null)
                            .action("read")
                            .resourceProvider(AthenzResourceProvider.ofHeader("X-Resource-Id"))
                            .newDecorator(),
                    )
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Athenz (action: read, resource provider: header: X-Resource-Id)"), serviceRoute.decorators)
    }

    fun testCollectProgrammaticDecoratorWithNewDecoratorFactory() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.logging.LoggingService

            fun main() {
                Server.builder()
                    .decorator(LoggingService.newDecorator())
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Logging"), serviceRoute.decorators)
    }

    fun testCollectProgrammaticDecoratorWithBuilderNewDecoratorFactory() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.logging.LoggingService

            fun main() {
                Server.builder()
                    .decorator(LoggingService.builder().newDecorator())
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Logging"), serviceRoute.decorators)
    }

    fun testCollectProgrammaticDecoratorOnKotlinBuilderVariable() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.logging.LoggingService

            fun main() {
                val sb = Server.builder()
                sb.decorator(LoggingService::class.java)
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Logging"), serviceRoute.decorators)
    }

    fun testCollectProgrammaticDecoratorFromLocalVariable() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server
            import com.linecorp.armeria.server.logging.LoggingService

            fun main() {
                val logging = LoggingService.newDecorator()
                Server.builder()
                    .decorator(logging)
                    .service("/api", HelloService())
                    .build()
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)

        val serviceRoute = routes.firstOrNull { it.path == "/api" && it.routeMatch == RouteMatch.SERVICE }
        kotlinAssertNotNull(serviceRoute)
        assertEquals(listOf("Logging"), serviceRoute.decorators)
    }
}
