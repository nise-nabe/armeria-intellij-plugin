package com.linecorp.intellij.plugins.armeria.inspection

import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase5
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ArmeriaAthenzServiceInspectionTest : ArmeriaFixtureTestBase5() {
    override fun registerArmeriaStubs() {
        myFixture.registerServerDecoratorInspectionStubs()
        registerAthenzStubs()
    }

    override fun onFixtureSetUp() {
        super.onFixtureSetUp()
        myFixture.enableInspections(ArmeriaAthenzServiceInspection())
    }

    @Test
    fun highlightsMissingActionAndResource() {
        configureMain(
            """
            Object decorator = AthenzService.builder(null).newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 1)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun highlightsMissingAction() {
        configureMain(
            """
            Object decorator = AthenzService.builder(null).resource("users").newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 1)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun highlightsMissingResource() {
        configureMain(
            """
            Object decorator = AthenzService.builder(null).action("read").newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun allowsCompleteStaticResourceConfiguration() {
        configureMain(
            """
            Object decorator = AthenzService.builder(null).action("read").resource("users").newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsResourceProviderConfiguration() {
        configureMain(
            """
            Object decorator = AthenzService.builder(null)
                .action("read")
                .resourceProvider(AthenzResourceProvider.ofPath())
                .newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsBuilderConfigurationSplitAcrossStatements() {
        configureMain(
            """
            AthenzServiceBuilder builder = AthenzService.builder(null);
            builder.resource("users");
            Object decorator = builder.action("read").newDecorator();
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    private fun configureMain(body: String) {
        myFixture.configureByText(
            "Main.java",
            """
            package example;

            import com.linecorp.armeria.server.athenz.AthenzResourceProvider;
            import com.linecorp.armeria.server.athenz.AthenzService;
            import com.linecorp.armeria.server.athenz.AthenzServiceBuilder;

            public class Main {
                public static void main(String[] args) {
                    $body
                }
            }
            """.trimIndent(),
        )
    }

    private fun assertHighlights(
        expected: String,
        count: Int,
    ) {
        val highlights = myFixture.doHighlighting().filter { it.description == expected }
        assertEquals(count, highlights.size, highlights.joinToString { it.description.orEmpty() })
    }
}
