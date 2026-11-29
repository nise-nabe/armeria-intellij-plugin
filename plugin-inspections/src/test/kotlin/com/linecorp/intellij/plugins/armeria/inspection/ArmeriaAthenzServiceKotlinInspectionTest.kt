package com.linecorp.intellij.plugins.armeria.inspection

import com.linecorp.intellij.plugins.armeria.message
import com.linecorp.intellij.plugins.armeria.test.ArmeriaFixtureTestBase5
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ArmeriaAthenzServiceKotlinInspectionTest : ArmeriaFixtureTestBase5() {
    override fun registerArmeriaStubs() {
        myFixture.registerServerDecoratorInspectionStubs()
        registerAthenzStubs()
    }

    override fun onFixtureSetUp() {
        super.onFixtureSetUp()
        myFixture.enableInspections(ArmeriaAthenzServiceKotlinInspection())
    }

    @Test
    fun highlightsMissingActionAndResource() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 1)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun highlightsMissingAction() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).resource("users").newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 1)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun highlightsMissingResource() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).action("read").newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun allowsCompleteStaticResourceConfiguration() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).action("read").resource("users").newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsResourceProviderConfiguration() {
        configureMain(
            """
            val decorator = AthenzService.builder(null)
                .action("read")
                .resourceProvider(AthenzResourceProvider.ofHeader("X-Resource-Id"))
                .newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsBuilderConfigurationSplitAcrossStatements() {
        configureMain(
            """
            val builder = AthenzService.builder(null)
            builder.resource("users")
            val decorator = builder.action("read").newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsBuilderConfigurationInApplyScope() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).apply {
                action("read")
                resource("users")
            }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun highlightsMissingResourceWhenApplyConfiguresAnotherBuilder() {
        configureMain(
            """
            val decorator = AthenzService.builder(null)
                .action("read")
                .apply {
                    AthenzService.builder(null).resource("users")
                }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun allowsBuilderConfigurationInSeparateApplyStatement() {
        configureMain(
            """
            val builder = AthenzService.builder(null)
            builder.apply {
                resource("users")
            }
            val decorator = builder.action("read").newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun allowsChainedBuilderConfigurationInApplyScope() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).apply {
                action("read").resource("users")
            }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun highlightsMissingResourceWhenApplyBuildsAnotherBuilderThroughFunction() {
        configureMain(
            """
            fun newBuilder() = AthenzService.builder(null)
            val decorator = AthenzService.builder(null)
                .action("read")
                .apply {
                    newBuilder().resource("users")
                }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    @Test
    fun allowsChainedConfigurationAfterNestedApplyScope() {
        configureMain(
            """
            val decorator = AthenzService.builder(null).apply {
                apply {
                    action("read")
                }.resource("users")
            }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 0)
    }

    @Test
    fun highlightsMissingResourceWhenRunReturnsAnotherBuilder() {
        configureMain(
            """
            val decorator = AthenzService.builder(null)
                .action("read")
                .apply {
                    run {
                        AthenzService.builder(null)
                    }.resource("users")
                }.newDecorator()
            """.trimIndent(),
        )

        assertHighlights(message("inspection.athenz.service.missing.action"), 0)
        assertHighlights(message("inspection.athenz.service.missing.resource"), 1)
    }

    private fun configureMain(body: String) {
        myFixture.configureByText(
            "Main.kt",
            """
            package example

            import com.linecorp.armeria.server.athenz.AthenzResourceProvider
            import com.linecorp.armeria.server.athenz.AthenzService

            fun main() {
                $body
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
