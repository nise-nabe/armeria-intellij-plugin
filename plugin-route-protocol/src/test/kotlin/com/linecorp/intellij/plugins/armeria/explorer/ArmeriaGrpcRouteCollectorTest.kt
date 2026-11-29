package com.linecorp.intellij.plugins.armeria.explorer

import com.linecorp.intellij.plugins.armeria.explorer.collector.ArmeriaRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.model.ArmeriaRoute
import com.linecorp.intellij.plugins.armeria.explorer.model.GrpcRouteHint
import com.linecorp.intellij.plugins.armeria.explorer.model.RouteMatch
import com.linecorp.intellij.plugins.armeria.explorer.protocol.ArmeriaGrpcRouteCollector
import com.linecorp.intellij.plugins.armeria.explorer.protocol.ArmeriaProtocolRouteContributor
import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaGrpcRouteCollectorTest : ArmeriaFixtureTestBase() {
    override fun registerArmeriaStubs() {
        registerResolvableArmeriaServerStubs()
        registerArmeriaAnnotationStubs()
        myFixture.addClass(
            """
            package com.linecorp.armeria.server.grpc;

            public final class GrpcService {
                public static GrpcServiceBuilder builder() {
                    return null;
                }

                public static GrpcServiceBuilder builder(Object bindableService) {
                    return null;
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package com.linecorp.armeria.server.grpc;

            public final class GrpcServiceBuilder {
                public GrpcServiceBuilder addService(Object bindableService) {
                    return this;
                }

                public GrpcServiceBuilder enableUnframedRequests(boolean enabled) {
                    return this;
                }

                public com.linecorp.armeria.server.grpc.GrpcService build() {
                    return null;
                }
            }
            """.trimIndent(),
        )
    }

    fun testCollectGrpcRoutesFromProtoWithHttpsInHttpOption() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse) {
                option (google.api.http) = {
                  post: "https://api.example.com/v1/hello"
                  body: "*"
                };
              }
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )

        assertEquals(listOf("/com.example.Greeter/SayHello"), routes.map { it.path })
    }

    fun testCollectGrpcRoutesFromProto() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse);
              rpc SayGoodbye(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val protoRoutes = routes.filter { it.path.startsWith("/com.example.Greeter/") }.sortedBy { it.path }

        assertEquals(2, protoRoutes.size)
        assertEquals("/com.example.Greeter/SayGoodbye", protoRoutes[0].path)
        assertEquals("com.example.Greeter.SayGoodbye", protoRoutes[0].target)
        assertEquals(RouteMatch.NON_HTTP, protoRoutes[0].routeMatch)
        assertEquals("", protoRoutes[0].httpMethod)
        assertEquals("/com.example.Greeter/SayHello", protoRoutes[1].path)
        assertEquals("com.example.Greeter.SayHello", protoRoutes[1].target)
    }

    fun testCollectGrpcRoutesFromProtoWithoutPackage() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";

            service Greeter {
              rpc Ping(PingRequest) returns (PingResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val protoRoute = routes.single { it.path == "/Greeter/Ping" }

        assertEquals("Greeter.Ping", protoRoute.target)
        assertEquals(RouteMatch.NON_HTTP, protoRoute.routeMatch)
    }

    fun testCollectGrpcRoutesFromProtoWithNestedHttpOptions() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse) {
                option (google.api.http) = {
                  post: "/v1/hello"
                  body: "*"
                };
              }
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val protoRoute = routes.firstOrNull { it.path == "/com.example.Greeter/SayHello" }

        kotlinAssertNotNull(protoRoute)
        assertEquals("com.example.Greeter.SayHello", protoRoute.target)
    }

    fun testCollectGrpcRoutesFromMultipleServicesInOneProto() {
        myFixture.configureByText(
            "services.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse);
            }

            service Admin {
              rpc Ping(PingRequest) returns (PingResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector
                .collect(
                    project,
                    includeProtoRoutes = true,
                    contributors = listOf(ArmeriaProtocolRouteContributor),
                ).map { it.path }
                .sorted()

        assertEquals(
            listOf("/com.example.Admin/Ping", "/com.example.Greeter/SayHello"),
            routes,
        )
    }

    fun testInlineBlockCommentInPackageDoesNotBreakPackageName() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com/*c*/.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )

        assertEquals(listOf("/com.example.Greeter/SayHello"), routes.map { it.path })
    }

    fun testInlineBlockCommentBetweenTokensDoesNotMergeRpcName() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc/*inline*/SayHello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )

        assertEquals(listOf("/com.example.Greeter/SayHello"), routes.map { it.path })
    }

    fun testCommentedRpcIsIgnored() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              // rpc Deprecated(HelloRequest) returns (HelloResponse);
              rpc SayHello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )

        assertEquals(listOf("/com.example.Greeter/SayHello"), routes.map { it.path })
    }

    fun testUnbalancedBraceDoesNotSkipLaterServices() {
        val file =
            myFixture.configureByText(
                "broken.proto",
                """
                syntax = "proto3";
                package com.example;

                service Broken {
                  rpc MissingBrace(HelloRequest) returns (HelloResponse) {
                }

                service Greeter {
                  rpc SayHello(HelloRequest) returns (HelloResponse);
                }
                """.trimIndent(),
            )
        val routes = mutableListOf<ArmeriaRoute>()
        ArmeriaGrpcRouteCollector.collectFromProtoText(file.text, file, routes)

        assertEquals(listOf("/com.example.Greeter/SayHello"), routes.map { it.path })
    }

    fun testDuplicateProtoRoutesAreDeduplicated() {
        val file =
            myFixture.configureByText(
                "greeter.proto",
                """
                syntax = "proto3";
                package com.example;

                service Greeter {
                  rpc SayHello(HelloRequest) returns (HelloResponse);
                }
                """.trimIndent(),
            )
        val routes = mutableListOf<ArmeriaRoute>()
        val seenProtoRoutes = mutableSetOf<String>()
        val element = file
        ArmeriaGrpcRouteCollector.collectFromProtoText(file.text, element, routes, seenProtoRoutes)
        ArmeriaGrpcRouteCollector.collectFromProtoText(file.text, element, routes, seenProtoRoutes)

        assertEquals(1, routes.size)
        assertEquals("/com.example.Greeter/SayHello", routes.single().path)
    }

    fun testProtoRoutesCoexistWithGrpcServiceRegistration() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.grpc.GrpcService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/grpc", GrpcService.builder(new HelloGrpcService()).build())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloGrpcService {
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )

        kotlinAssertNotNull(routes.firstOrNull { it.path == "/grpc" })
        kotlinAssertNotNull(routes.firstOrNull { it.path == "/com.example.Greeter/SayHello" })
    }

    fun testHttpTranscodingPathAppearsAsContentHint() {
        myFixture.configureByText(
            "greeter.proto",
            """
            syntax = "proto3";
            package com.example;

            service Greeter {
              rpc SayHello(HelloRequest) returns (HelloResponse) {
                option (google.api.http) = {
                  post: "/v1/hello"
                  additional_bindings {
                    get: "/v1/hello/{name}"
                  }
                };
              }
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val protoRoute = routes.single { it.path == "/com.example.Greeter/SayHello" }

        assertEquals("com.example.Greeter.SayHello", protoRoute.target)
        assertTrue(
            protoRoute.contentHints.contains(message("route.explorer.hint.grpcHttpPath", "POST /v1/hello")),
        )
        assertTrue(
            protoRoute.contentHints.contains(message("route.explorer.hint.grpcHttpPath", "GET /v1/hello/{name}")),
        )
    }

    fun testUnframedGrpcServiceAnnotatesProtoRoutes() {
        myFixture.configureByText(
            "hello.proto",
            """
            syntax = "proto3";
            package grpc.hello;

            service HelloService {
              rpc Hello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "other.proto",
            """
            syntax = "proto3";
            package grpc.other;

            service OtherService {
              rpc Ping(PingRequest) returns (PingResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.grpc.GrpcService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/grpc", GrpcService.builder()
                            .addService(new HelloGrpcService())
                            .enableUnframedRequests(true)
                            .build())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloGrpcService {
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val grpcService = routes.single { it.path == "/grpc" }
        val hello = routes.single { it.path == "/grpc.hello.HelloService/Hello" }
        val ping = routes.single { it.path == "/grpc.other.OtherService/Ping" }

        assertEquals(listOf("HelloGrpcService"), grpcService.grpcServiceImplementationNames)
        assertTrue(grpcService.contentHints.contains(GrpcRouteHint.UNFRAMED))
        assertTrue(hello.contentHints.contains(GrpcRouteHint.UNFRAMED))
        assertTrue(ping.contentHints.none { it == GrpcRouteHint.UNFRAMED })
    }

    fun testFramedGrpcServiceDoesNotAnnotateProtoRoutes() {
        myFixture.configureByText(
            "hello.proto",
            """
            syntax = "proto3";
            package grpc.hello;

            service HelloService {
              rpc Hello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.grpc.GrpcService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/grpc", GrpcService.builder(new HelloGrpcService()).build())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloGrpcService {
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val hello = routes.single { it.path == "/grpc.hello.HelloService/Hello" }

        assertTrue(hello.contentHints.none { it == GrpcRouteHint.UNFRAMED })
    }

    fun testProtoReflectionServiceBadgeOnGrpcServiceNode() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.grpc.GrpcService;
            import io.grpc.protobuf.services.ProtoReflectionService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/grpc", GrpcService.builder()
                            .addService(new HelloGrpcService())
                            .addService(ProtoReflectionService.newInstance())
                            .build())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloGrpcService {
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package io.grpc.protobuf.services;

            public final class ProtoReflectionService {
                public static Object newInstance() {
                    return null;
                }
            }
            """.trimIndent(),
        )

        val routes = ArmeriaRouteCollector.collect(project)
        val grpcService = routes.single { it.path == "/grpc" }

        assertTrue(grpcService.contentHints.contains(GrpcRouteHint.REFLECTION))
    }

    fun testMixedFramedAndUnframedGrpcServicesAnnotateOnlyMatchingProtoRoutes() {
        myFixture.configureByText(
            "hello.proto",
            """
            syntax = "proto3";
            package grpc.hello;

            service HelloService {
              rpc Hello(HelloRequest) returns (HelloResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "other.proto",
            """
            syntax = "proto3";
            package grpc.other;

            service OtherService {
              rpc Ping(PingRequest) returns (PingResponse);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;
            import com.linecorp.armeria.server.grpc.GrpcService;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/unframed", GrpcService.builder()
                            .addService(new HelloGrpcService())
                            .enableUnframedRequests(true)
                            .build())
                        .service("/framed", GrpcService.builder(new OtherGrpcService()).build())
                        .build();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloGrpcService {
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class OtherGrpcService {
            }
            """.trimIndent(),
        )

        val routes =
            ArmeriaRouteCollector.collect(
                project,
                includeProtoRoutes = true,
                contributors = listOf(ArmeriaProtocolRouteContributor),
            )
        val hello = routes.single { it.path == "/grpc.hello.HelloService/Hello" }
        val ping = routes.single { it.path == "/grpc.other.OtherService/Ping" }

        assertTrue(hello.contentHints.contains(GrpcRouteHint.UNFRAMED))
        assertTrue(ping.contentHints.none { it == GrpcRouteHint.UNFRAMED })
    }
}
