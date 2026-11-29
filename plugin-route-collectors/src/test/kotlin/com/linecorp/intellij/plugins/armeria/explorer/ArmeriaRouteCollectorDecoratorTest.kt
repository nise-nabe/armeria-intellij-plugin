package com.linecorp.intellij.plugins.armeria.explorer

import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaRouteCollectorDecoratorTest : ArmeriaFixtureTestBase() {
    override fun registerArmeriaStubs() {
        registerRouteCollectorStubs()
        registerAthenzStubs()
    }

    fun testCollectProgrammaticDecoratorOnServiceRegistration() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator(LoggingService.class)
                        .service("/api", new HelloService())
                        .build();
                }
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

    fun testCollectAthenzDecoratorWithActionAndResource() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator(AthenzService.builder(null)
                            .action("read")
                            .resource("users")
                            .newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }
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
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzService;
            import com.linecorp.armeria.server.athenz.AthenzServiceBuilder;

            public class Main {
                public static void main(String[] args) {
                    AthenzServiceBuilder builder = AthenzService.builder(null);
                    builder.resource("users");
                    Server.builder()
                        .decorator(builder.action("read").newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }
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

    fun testCollectAthenzDecoratorUsesReassignedFieldValues() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzService;

            public class Main {
                private static String action = "initial-action";
                private static String resource = "initial-resource";

                public static void main(String[] args) {
                    action = "write";
                    resource = "users-" + 1;
                    Server.builder()
                        .decorator(AthenzService.builder(null)
                            .action(action)
                            .resource(resource)
                            .newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }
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
        assertEquals(listOf("Athenz (action: write, resource: users-1)"), serviceRoute.decorators)
    }

    fun testCollectAthenzDecoratorPrefersMutationOverLaterDeclaredInitializer() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzService;
            import com.linecorp.armeria.server.athenz.AthenzServiceBuilder;

            public class Main {
                public static void main(String[] args) {
                    builder.resource("users");
                    Server.builder()
                        .decorator(builder.action("read").newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }

                private static AthenzServiceBuilder builder =
                    AthenzService.builder(null).resource("initial-resource");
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

    fun testCollectAthenzDecoratorUsesReassignedConcatenatedFieldValues() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzService;

            public class Main {
                private static String actionPart = "rea";
                private static String action = "initial-action";

                public static void main(String[] args) {
                    actionPart = "ad";
                    action = "re" + actionPart;
                    Server.builder()
                        .decorator(AthenzService.builder(null)
                            .action(action)
                            .resource("users")
                            .newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }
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

    fun testCollectAthenzDecoratorWithPathResourceProvider() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.athenz.AthenzResourceProvider;
            import com.linecorp.armeria.server.athenz.AthenzService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator(AthenzService.builder(null)
                            .action("read")
                            .resourceProvider(AthenzResourceProvider.ofPath())
                            .newDecorator())
                        .service("/api", new HelloService())
                        .build();
                }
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
        assertEquals(listOf("Athenz (action: read, resource provider: path)"), serviceRoute.decorators)
    }

    fun testCollectProgrammaticDecoratorDoesNotBleedAcrossRegistrations() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;
            import com.linecorp.armeria.server.cors.CorsService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator(LoggingService.class)
                        .service("/a", new HelloService())
                        .build();
                    Server.builder()
                        .decorator(CorsService.class)
                        .service("/b", new HelloService())
                        .build();
                }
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

        val routeA = routes.firstOrNull { it.path == "/a" }
        val routeB = routes.firstOrNull { it.path == "/b" }
        kotlinAssertNotNull(routeA)
        kotlinAssertNotNull(routeB)
        assertEquals(listOf("Logging"), routeA.decorators)
        assertEquals(listOf("CORS"), routeB.decorators)
    }

    fun testCollectPathScopedDecoratorUsesDecoratorArgument() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator("/api", LoggingService.class)
                        .service("/api", new HelloService())
                        .build();
                }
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

    fun testCollectPathScopedDecoratorFiltersByRoute() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .decorator("/api/**", LoggingService.class)
                        .service("/other", new HelloService())
                        .build();
                }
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

        val otherRoute = routes.firstOrNull { it.path == "/other" }
        kotlinAssertNotNull(otherRoute)
        assertEquals(emptyList<String>(), otherRoute.decorators)
    }

    fun testCollectPathScopedDecoratorWithStaticFinalPathPattern() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;

            public class Main {
                private static final String API_PATH = "/api/**";

                public static void main(String[] args) {
                    Server.builder()
                        .decorator(API_PATH, LoggingService.class)
                        .service("/api", new HelloService())
                        .build();
                }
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

    fun testPathScopedDecoratorWithUnresolvedPatternIsNotApplied() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.logging.LoggingService;

            public class Main {
                public static void main(String[] args) {
                    String path = dynamicPath();
                    Server.builder()
                        .decorator(path, LoggingService.class)
                        .service("/api", new HelloService())
                        .build();
                }

                private static String dynamicPath() {
                    return "/dynamic";
                }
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
        assertEquals(emptyList<String>(), serviceRoute.decorators)
    }
}
