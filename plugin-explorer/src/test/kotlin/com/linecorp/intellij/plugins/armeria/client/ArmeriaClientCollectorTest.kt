package com.linecorp.intellij.plugins.armeria.client

import com.linecorp.intellij.plugins.armeria.test.ArmeriaClientFixtureTestBase
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArmeriaClientCollectorTest : ArmeriaClientFixtureTestBase() {
    fun testCollectWebClientOf() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of("https://example.com");
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("HTTP", endpoint.clientType)
        assertEquals("https://example.com", endpoint.uri)
        assertTrue(endpoint.target.contains("WebClient"))
        assertNull(endpoint.sourceOffset)
        assertTrue(!endpoint.sourceFileUrl.isNullOrBlank())
    }

    fun testCollectWebClientBuilderWithUri() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder("https://api.example.com");
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("https://api.example.com", endpoints.single().uri)
    }

    fun testCollectWebClientOfLocalVariableInitializer() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    String uri = "https://api.example.com";
                    WebClient.of(uri);
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("https://api.example.com", endpoints.single().uri)
    }

    fun testCollectWebClientOfReassignedLocalUsesLatestUri() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    String uri = "https://old.example.com";
                    uri = "https://api.example.com";
                    WebClient.of(uri);
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("https://api.example.com", endpoints.single().uri)
    }

    fun testCollectWebClientOfIgnoresFieldAssignmentFromUnrelatedMethod() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                private static String uri = "https://api.example.com";

                private static void unused() {
                    uri = "https://other.example.com";
                }

                public static void main(String[] args) {
                    WebClient.of(uri);
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("https://api.example.com", endpoints.single().uri)
    }

    fun testCollectWebClientOfCompoundAssignmentDoesNotUseRightHandSide() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    String uri = "https://api.example.com";
                    uri += "/v1";
                    WebClient.of(uri);
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("uri", endpoints.single().uri)
    }

    fun testCollectWebClientOfReassignedParameterUsesLatestUri() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void start(String uri) {
                    uri = "https://api.example.com";
                    WebClient.of(uri);
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("https://api.example.com", endpoints.single().uri)
    }

    fun testCollectGrpcClientsNewClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.grpc.GrpcClients;

            public class Main {
                public static void main(String[] args) {
                    GrpcClients.newClient("https://grpc.example.com", MyStub.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class MyStub {
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("gRPC", endpoint.clientType)
        assertEquals("https://grpc.example.com", endpoint.uri)
    }

    fun testCollectGrpcClientsCoroutineStubFromBuilderBuild() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.grpc.GrpcClients;

            public class Main {
                public static void main(String[] args) {
                    GrpcClients.builder("https://grpc.example.com").build(FooCoroutineStub.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class FooCoroutineStub {
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("gRPC-Kotlin", endpoint.clientType)
        assertEquals("https://grpc.example.com", endpoint.uri)
        assertEquals("FooCoroutineStub", endpoint.target)
    }

    fun testCollectGrpcClientsCoroutineStubFromNewClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.grpc.GrpcClients;

            public class Main {
                public static void main(String[] args) {
                    GrpcClients.newClient("https://grpc.example.com", FooCoroutineStub.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class FooCoroutineStub {
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("gRPC-Kotlin", endpoint.clientType)
        assertEquals("https://grpc.example.com", endpoint.uri)
        assertEquals("FooCoroutineStub", endpoint.target)
    }

    fun testCollectThriftClientsNewClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.thrift.ThriftClients;

            public class Main {
                public static void main(String[] args) {
                    ThriftClients.newClient("https://thrift.example.com", MyIface.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class MyIface {
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("Thrift", endpoint.clientType)
        assertEquals("https://thrift.example.com", endpoint.uri)
    }

    fun testIgnoresNoArgWebClientBuilder() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder();
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertTrue(endpoints.isEmpty())
    }

    fun testNoFalsePositiveOnUnrelatedBuilder() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            public class Main {
                public static void main(String[] args) {
                    StringBuilder.builder();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public final class StringBuilder {
                public static StringBuilder builder() {
                    return new StringBuilder();
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertTrue(endpoints.isEmpty())
    }

    fun testCollectWebClientOfViaStaticImport() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import static com.linecorp.armeria.client.WebClient.of;

            public class Main {
                public static void main(String[] args) {
                    of("https://example.com");
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        assertEquals("WebClient", endpoints.single().target)
    }

    fun testDeduplicatesSameCallSite() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of("https://example.com");
                }
            }
            """.trimIndent(),
        )

        val first = ArmeriaClientCollector.collect(project)
        val second = ArmeriaClientCollector.collect(project)

        assertEquals(1, first.size)
        assertEquals(first, second)
    }

    fun testCollectWebClientWithDecorators() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.logging.LoggingClient;
            import com.linecorp.armeria.client.retrying.RetryingClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder("https://example.com")
                             .decorator(LoggingClient.newDecorator())
                             .decorator(RetryingClient.newDecorator())
                             .build();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("https://example.com", endpoint.uri)
        assertEquals(listOf("Logging", "Retrying"), endpoint.decorators)
    }

    fun testCollectWebClientWithEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsServiceEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder(SessionProtocol.HTTP, DnsServiceEndpointGroup.of("k8s.default.svc.cluster.local."));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("k8s.default.svc.cluster.local.", endpoint.uri)
        assertEquals("DNS (k8s.default.svc.cluster.local.)", endpoint.endpointGroup)
    }

    fun testCollectRetrofitBuilderWithWebClientTransport() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.retrofit2.ArmeriaRetrofit;

            public class Main {
                public static void main(String[] args) {
                    ArmeriaRetrofit.builder(WebClient.of("https://api.example.com")).build();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("Retrofit", endpoint.clientType)
        assertEquals("https://api.example.com", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
    }

    fun testCollectRetrofitOfWithInlineWebClientDecorators() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.brave.BraveClient;
            import com.linecorp.armeria.client.retrofit2.ArmeriaRetrofit;

            public class Main {
                public static void main(String[] args) {
                    ArmeriaRetrofit.of(
                        WebClient.builder("https://api.example.com")
                                 .decorator(BraveClient.newDecorator())
                                 .build());
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("https://api.example.com", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
        assertEquals(listOf("Brave"), endpoint.decorators)
    }

    fun testCollectRetrofitBuilderWithWebClientEndpointGroupTransport() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.EndpointGroup;
            import com.linecorp.armeria.client.retrofit2.ArmeriaRetrofit;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    ArmeriaRetrofit.builder(
                        WebClient.builder(SessionProtocol.HTTP, EndpointGroup.of("https://lb.example.com")).build()
                    ).build();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("Retrofit", endpoint.clientType)
        assertEquals("https://lb.example.com", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
        assertTrue(endpoint.endpointGroup!!.startsWith("EndpointGroup"))
    }

    fun testCollectRetrofitBuilderWithEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.endpoint.EndpointGroup;
            import com.linecorp.armeria.client.retrofit2.ArmeriaRetrofit;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    ArmeriaRetrofit.builder(SessionProtocol.HTTPS, EndpointGroup.of("https://lb.example.com"));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("Retrofit", endpoint.clientType)
        assertEquals("https://lb.example.com", endpoint.uri)
        assertTrue(endpoint.endpointGroup!!.startsWith("EndpointGroup"))
        assertNull(endpoint.transport)
    }

    fun testCollectRetrofitBuilderWithDecoratedWebClientBuilderTransport() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.logging.LoggingClient;
            import com.linecorp.armeria.client.retrofit2.ArmeriaRetrofit;

            public class Main {
                public static void main(String[] args) {
                    ArmeriaRetrofit.builder(
                        WebClient.builder("https://api.example.com")
                                 .decorator(LoggingClient.newDecorator())
                    ).build();
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("Retrofit", endpoint.clientType)
        assertEquals("https://api.example.com", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
        assertEquals(listOf("Logging"), endpoint.decorators)
    }

    fun testCollectWebClientWithCircuitBreakerDecorator() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.circuitbreaker.CircuitBreakerClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder("https://example.com")
                             .decorator(CircuitBreakerClient.newDecorator())
                             .build();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals(listOf("Circuit breaker"), endpoint.decorators)
    }

    fun testCollectRestClientOf() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.RestClient;

            public class Main {
                public static void main(String[] args) {
                    RestClient.of("https://example.com/hello");
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("RestClient", endpoint.clientType)
        assertEquals("https://example.com/hello", endpoint.uri)
        assertTrue(endpoint.target.contains("RestClient"))
    }

    fun testCollectWebClientAsRestClientConversion() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of("https://example.com/hello").asRestClient();
                }
            }
            """.trimIndent(),
        )

        val endpoints = ArmeriaClientCollector.collect(project)

        assertEquals(1, endpoints.size)
        val endpoint = endpoints.single()
        assertEquals("RestClient", endpoint.clientType)
        assertEquals("https://example.com/hello", endpoint.uri)
    }

    fun testCollectWebClientBlockingConversion() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of("https://example.com/users").blocking();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("BlockingWebClient", endpoint.clientType)
        assertEquals("https://example.com/users", endpoint.uri)
    }

    fun testCollectBlockingWebClientOf() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.BlockingWebClient;

            public class Main {
                public static void main(String[] args) {
                    BlockingWebClient.of("https://example.com");
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("BlockingWebClient", endpoint.clientType)
        assertEquals("https://example.com", endpoint.uri)
    }

    fun testCollectRestClientOfWrappedWebClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.RestClient;
            import com.linecorp.armeria.client.WebClient;

            public class Main {
                public static void main(String[] args) {
                    RestClient.of(WebClient.of("https://api.example.com/v1"));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("RestClient", endpoint.clientType)
        assertEquals("https://api.example.com/v1", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
    }

    fun testCollectOAuth2AndAuthDecorators() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.auth.oauth2.OAuth2Client;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder("https://example.com")
                             .decorator(OAuth2Client.newDecorator())
                             .auth(new Object())
                             .build();
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals(listOf("OAuth2", "Auth"), endpoint.decorators)
    }

    fun testCollectZooKeeperEndpointGroupKind() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.zookeeper.ZooKeeperEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder(SessionProtocol.HTTP, ZooKeeperEndpointGroup.of("zk://zk.example.com/armeria"));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("ZooKeeper (zk://zk.example.com/armeria)", endpoint.endpointGroup)
    }

    fun testCollectHealthCheckedDnsEndpointGroupKind() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.client.endpoint.healthcheck.HealthCheckedEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder(
                        SessionProtocol.HTTP,
                        HealthCheckedEndpointGroup.of(DnsAddressEndpointGroup.of("example.com", 8080)));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("Health-checked (DNS (example.com))", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
    }

    fun testCollectXdsEndpointGroupKind() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.common.SessionProtocol;
            import com.linecorp.armeria.xds.XdsBootstrap;
            import com.linecorp.armeria.xds.client.endpoint.XdsEndpointGroup;

            public class Main {
                public static void main(String[] args) {
                    XdsBootstrap bootstrap = null;
                    WebClient.builder(SessionProtocol.HTTP, XdsEndpointGroup.of("my-listener", bootstrap));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("xDS (my-listener)", endpoint.endpointGroup)
        assertEquals("my-listener", endpoint.uri)
        assertTrue(!ArmeriaClientEndpointsSupport.isVisible(endpoint))
    }

    fun testCollectXdsHttpPreprocessorClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.xds.XdsBootstrap;
            import com.linecorp.armeria.xds.client.endpoint.XdsHttpPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    XdsBootstrap bootstrap = null;
                    WebClient.of(XdsHttpPreprocessor.ofListener("my-listener", bootstrap));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("HTTP", endpoint.clientType)
        assertEquals("xDS (my-listener)", endpoint.endpointGroup)
        assertEquals("my-listener", endpoint.uri)
        assertTrue(!ArmeriaClientEndpointsSupport.isVisible(endpoint))
    }

    fun testCollectXdsHttpPreprocessorWithBootstrapName() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.xds.client.endpoint.XdsHttpPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(XdsHttpPreprocessor.ofListener("my-bootstrap", "my-listener"));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("xDS (my-listener)", endpoint.endpointGroup)
        assertEquals("my-listener", endpoint.uri)
    }

    fun testCollectXdsRpcPreprocessorThriftClient() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.thrift.ThriftClients;
            import com.linecorp.armeria.xds.XdsBootstrap;
            import com.linecorp.armeria.xds.client.endpoint.XdsRpcPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    XdsBootstrap bootstrap = null;
                    ThriftClients.newClient(XdsRpcPreprocessor.ofListener("my-listener", bootstrap), HelloService.Iface.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public class HelloService {
                public interface Iface {
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("Thrift", endpoint.clientType)
        assertEquals("xDS (my-listener)", endpoint.endpointGroup)
        assertEquals("my-listener", endpoint.uri)
    }

    fun testDoesNotLabelUserDefinedXdsEndpointGroupAsXds() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.common.SessionProtocol;
            import example.other.XdsEndpointGroup;

            public class Main {
                public static void main(String[] args) {
                    WebClient.builder(SessionProtocol.HTTP, XdsEndpointGroup.of("my-listener"));
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example.other;

            public final class XdsEndpointGroup implements com.linecorp.armeria.client.endpoint.EndpointGroup {
                public static XdsEndpointGroup of(String name) {
                    return null;
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("XdsEndpointGroup (my-listener)", endpoint.endpointGroup)
    }

    fun testCollectXdsHttpPreprocessorViaVariable() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.xds.XdsBootstrap;
            import com.linecorp.armeria.xds.client.endpoint.XdsHttpPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    XdsBootstrap bootstrap = null;
                    XdsHttpPreprocessor preprocessor = XdsHttpPreprocessor.ofListener("my-listener", bootstrap);
                    WebClient.of(preprocessor);
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("xDS (my-listener)", endpoint.endpointGroup)
        assertEquals("my-listener", endpoint.uri)
        assertTrue(!ArmeriaClientEndpointsSupport.isVisible(endpoint))
    }

    fun testDoesNotLabelUserDefinedXdsHttpPreprocessorAsXds() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import example.other.XdsHttpPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(XdsHttpPreprocessor.ofListener("my-listener"));
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example.other;

            public final class XdsHttpPreprocessor {
                public static XdsHttpPreprocessor ofListener(String listenerName) {
                    return null;
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertNull(endpoint.endpointGroup)
    }

    fun testCollectHttpPreprocessorEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.HttpPreprocessor;
            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(HttpPreprocessor.of(
                        SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080)));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("DNS (example.com)", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
    }

    fun testCollectRpcPreprocessorEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.RpcPreprocessor;
            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(RpcPreprocessor.of(
                        SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080)));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("DNS (example.com)", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
    }

    fun testCollectHttpPreprocessorEndpointGroupViaVariable() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.HttpPreprocessor;
            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    HttpPreprocessor preprocessor = HttpPreprocessor.of(
                        SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080));
                    WebClient.of(preprocessor);
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("DNS (example.com)", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
    }

    fun testDoesNotLabelNonPreprocessorFactoryAsEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import example.other.CustomFactory;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(CustomFactory.of("https://example.com"));
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example.other;

            public final class CustomFactory {
                public static CustomFactory of(String uri) {
                    return null;
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertNull(endpoint.endpointGroup)
    }

    fun testCollectHttpPreprocessorEndpointGroupViaWebClientTransport() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.HttpPreprocessor;
            import com.linecorp.armeria.client.RestClient;
            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    RestClient.of(WebClient.of(HttpPreprocessor.of(
                        SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080))));
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("DNS (example.com)", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
        assertEquals("WebClient transport", endpoint.transport)
    }

    fun testCollectRpcPreprocessorEndpointGroupWithClientTypeArgument() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.RpcPreprocessor;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.client.thrift.ThriftClients;
            import com.linecorp.armeria.common.SessionProtocol;

            public class Main {
                public static void main(String[] args) {
                    ThriftClients.newClient(
                        RpcPreprocessor.of(
                            SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080)),
                        MyIface.class);
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example;

            public interface MyIface {
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertEquals("DNS (example.com)", endpoint.endpointGroup)
        assertEquals("example.com", endpoint.uri)
    }

    fun testDoesNotLabelUserDefinedHttpPreprocessorAsEndpointGroup() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.client.WebClient;
            import com.linecorp.armeria.client.endpoint.dns.DnsAddressEndpointGroup;
            import com.linecorp.armeria.common.SessionProtocol;
            import example.other.HttpPreprocessor;

            public class Main {
                public static void main(String[] args) {
                    WebClient.of(HttpPreprocessor.of(
                        SessionProtocol.HTTP, DnsAddressEndpointGroup.of("example.com", 8080)));
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package example.other;

            public final class HttpPreprocessor {
                public static HttpPreprocessor of(
                        com.linecorp.armeria.common.SessionProtocol protocol,
                        com.linecorp.armeria.client.endpoint.EndpointGroup endpointGroup) {
                    return null;
                }
            }
            """.trimIndent(),
        )

        val endpoint = ArmeriaClientCollector.collect(project).single()

        assertNull(endpoint.endpointGroup)
    }
}
