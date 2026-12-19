package com.linecorp.intellij.plugins.armeria.marker

import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.linecorp.intellij.plugins.armeria.ArmeriaIcons
import com.linecorp.intellij.plugins.armeria.test.ArmeriaLightJavaCodeInsightFixtureTestCase
import org.jetbrains.kotlin.psi.KtNamedFunction
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull as kotlinAssertNotNull

class ArmeriaRouteLineMarkerProviderTest : ArmeriaLightJavaCodeInsightFixtureTestCase() {
    private val javaProvider = ArmeriaJavaRouteLineMarkerProvider()
    private val kotlinProvider = ArmeriaKotlinRouteLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        registerArmeriaStubs()
    }

    fun testJavaAnnotatedRouteMarker() {
        myFixture.configureByText(
            "Service.java",
            """
            package example;

            import com.linecorp.armeria.server.annotation.Get;

            public class Service {
                @Get("/hello")
                public String hello() {
                    return "hello";
                }
            }
            """.trimIndent(),
        )

        val method = PsiTreeUtil.findChildOfType(myFixture.file, PsiMethod::class.java)!!
        val marker = javaProvider.getLineMarkerInfo(method.nameIdentifier!!)

        kotlinAssertNotNull(marker)
        assertEquals(ArmeriaIcons.Armeria, marker.icon)
    }

    fun testJavaAnnotatedRouteMarkerEscapesTooltip() {
        myFixture.configureByText(
            "Service.java",
            """
            package example;

            import com.linecorp.armeria.server.annotation.Get;

            public class Service {
                @Get("/hello?<x>&y")
                public String hello() {
                    return "hello";
                }
            }
            """.trimIndent(),
        )

        val method = PsiTreeUtil.findChildOfType(myFixture.file, PsiMethod::class.java)!!
        val marker = javaProvider.getLineMarkerInfo(method.nameIdentifier!!)

        kotlinAssertNotNull(marker)
        val tooltip = marker.lineMarkerTooltip
        kotlinAssertNotNull(tooltip)
        assertEquals("GET /hello?&lt;x&gt;&amp;y", tooltip)
    }

    fun testKotlinAnnotatedRouteMarker() {
        myFixture.configureByText(
            "Service.kt",
            """
            package example

            import com.linecorp.armeria.server.annotation.Get

            class Service {
                @Get("/hello")
                fun hello(): String = "hello"
            }
            """.trimIndent(),
        )

        val function = PsiTreeUtil.findChildOfType(myFixture.file, KtNamedFunction::class.java)!!
        val marker = kotlinProvider.getLineMarkerInfo(function.nameIdentifier!!)

        kotlinAssertNotNull(marker)
        assertEquals(ArmeriaIcons.Armeria, marker.icon)
    }

    fun testServiceRegistrationMarker() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .service("/api", new Object())
                        .build();
                }
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf("service")
        val element = myFixture.file.findElementAt(serviceIndex)!!
        val marker = javaProvider.getLineMarkerInfo(element)

        kotlinAssertNotNull(marker)
        assertEquals(ArmeriaIcons.Armeria, marker.icon)
    }

    fun testJavaServiceRegistrationMarkerResolvesStringConstant() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                private static final String API_PATH = "/api";

                public static void main(String[] args) {
                    Server.builder()
                        .service(API_PATH, new Object())
                        .build();
                }
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf("service")
        val element = myFixture.file.findElementAt(serviceIndex)!!
        val serviceCall =
            PsiTreeUtil
                .findChildrenOfType(myFixture.file, PsiMethodCallExpression::class.java)
                .first { it.methodExpression.referenceName == "service" }
        val path =
            ArmeriaJavaRouteLineMarkerProvider.javaRegistrationPath(
                "service",
                serviceCall.argumentList.expressions.toList(),
            )

        assertEquals("/api", path)
        val marker = javaProvider.getLineMarkerInfo(element)

        kotlinAssertNotNull(marker)
    }

    fun testJavaServiceRegistrationMarkerSuppressedForUnresolvedPath() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    String path = dynamicPath();
                    Server.builder()
                        .service(path, new Object())
                        .build();
                }

                private static String dynamicPath() {
                    return "/dynamic";
                }
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf(".service(") + 1
        val element = myFixture.file.findElementAt(serviceIndex)!!

        assertNull(javaProvider.getLineMarkerInfo(element))
    }

    fun testKotlinServiceRegistrationMarkerSuppressedForUnresolvedPath() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                val path = dynamicPath()
                Server.builder()
                    .service(path, Any())
                    .build()
            }

            private fun dynamicPath(): String = "/dynamic"
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf(".service(") + 1
        val element = myFixture.file.findElementAt(serviceIndex)!!

        assertNull(kotlinProvider.getLineMarkerInfo(element))
    }

    fun testKotlinServiceRegistrationMarker() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .service("/api", Any())
                    .build()
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf("service")
        val element = myFixture.file.findElementAt(serviceIndex)!!
        val marker = kotlinProvider.getLineMarkerInfo(element)

        kotlinAssertNotNull(marker)
        assertEquals(ArmeriaIcons.Armeria, marker.icon)
    }

    fun testKotlinServiceRegistrationMarkerUsesNamedPathPattern() {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.Server

            fun main() {
                Server.builder()
                    .service(service = Any(), pathPattern = "/api")
                    .build()
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val serviceIndex = fileText.indexOf(".service(") + 1
        val element = myFixture.file.findElementAt(serviceIndex)!!
        val marker = kotlinProvider.getLineMarkerInfo(element)

        kotlinAssertNotNull(marker)
        assertEquals(ArmeriaIcons.Armeria, marker.icon)
    }

    fun testExtendedRegistrationMethodsDoNotGetMarkers() {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.Server;

            public class Main {
                public static void main(String[] args) {
                    Server.builder()
                        .virtualHost("example.com")
                        .build();
                }
            }
            """.trimIndent(),
        )

        val fileText = myFixture.file.text
        val virtualHostIndex = fileText.indexOf("virtualHost")
        val element = myFixture.file.findElementAt(virtualHostIndex)!!
        val marker = javaProvider.getLineMarkerInfo(element)

        assertNull(marker)
    }

    private fun registerArmeriaStubs() {
        myFixture.addClass(
            """
            package com.linecorp.armeria.server.annotation;

            public @interface Get {
                String[] value() default {};
                String[] path() default {};
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package com.linecorp.armeria.server;

            public class Server {
                public static ServerBuilder builder() {
                    return new ServerBuilder();
                }
            }
            """.trimIndent(),
        )
        myFixture.addClass(
            """
            package com.linecorp.armeria.server;

            public class ServerBuilder {
                public ServerBuilder service(String path, Object handler) {
                    return this;
                }
                public ServerBuilder virtualHost(String hostname) {
                    return this;
                }
                public Server build() {
                    return new Server();
                }
            }
            """.trimIndent(),
        )
    }
}
