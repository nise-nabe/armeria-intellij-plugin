# Agent instructions

## Cursor Cloud specific instructions

IntelliJ Platform plugin for Armeria. Gradle multi-project build (`build-logic`, `plugin-shared`, `plugin-route-model`, `plugin-route-collectors`, `plugin-route-spring`, `plugin-route-protocol`, `plugin-route-analysis`, `plugin-wizard`, `plugin-test-support`, `plugin-explorer`, `plugin-inspections`, `plugin`). No web UI or Docker services.

### Agent primitives (Microsoft APM)

- Canonical skills live in `.apm/skills/`. APM generates `.agents/skills/`, `.agents/plugins/`, `.cursor/mcp.json`, and `.github/copilot/settings.json` during environment bootstrap; these generated files are intentionally not committed. Devin is served by the shared `.agents/skills/` layout rather than a separate APM target.
- Edit skills only under `.apm/skills/`. Do not edit generated `.agents/skills/` copies directly. After editing, run `apm install` and commit only canonical files plus `apm.yml` / `apm.lock.yaml` changes.
- The external `gradle-tapi-mcp` Agent Plugin is declared in `apm.yml` and deployed to `.agents/plugins/gradle-tapi-mcp/` for GitHub Copilot. Cursor uses the generated `.cursor/mcp.json` entry, which launches the same external plugin script. Devin uses the matching plugin from `nise-nabe/gradle-tapi-mcp-server#plugins/gradle-tapi-mcp`. Do not edit generated files directly.
- APM v0.39.1 is installed by `bash .github/scripts/install-apm.sh`. Bootstrap and validation use `apm install --frozen`; audit with `apm audit --ci`. In Devin sessions, prefix those commands with `GIT_CONFIG_GLOBAL=/dev/null` if APM rejects the session's GitHub `insteadOf` rewrite; the external Gradle plugin repository is public.

### Prerequisites

- **Cursor Cloud setup**: `mise.toml` pins Java 25 and defines the `cloud:install` task (gh CLI setup and IntelliJ Platform warm). `.cursor/install.sh` bootstraps mise when needed, installs the APM CLI first (no Java dependency), generates locked agent primitives with `apm install --frozen`, then runs `mise run cloud:install`. Locally, reproduce the same steps with `mise run cloud:install` after `mise install`.
- **Gradle daemon JVM**: Adoptium 25 (pinned in `gradle/gradle-daemon-jvm.properties`; Foojay resolver downloads it). The running daemon may report a different Java until it restarts and applies the pin — see `gradle_get_build_environment`.
- **Compile toolchain**: Java 21 JetBrains (configured in `build-logic/src/main/kotlin/com.linecorp.intellij.platform-plugin.gradle.kts` and inherited by `plugin/`).
- Gradle wrapper (`./gradlew`) remains available as a **fallback** when MCP is unavailable.
- **IntelliJ Platform prefetch**: `cloud:install` runs `compileTestKotlin` on plugin modules so IPGP downloads Ultimate into the Gradle cache. Cursor checkpoints that disk state after a long `install`, so later cloud agents usually skip the cold IDE download. Bumping `idea-platform` in `gradle/libs.versions.toml` triggers a fresh download on the next install.

### MCP: Gradle Tooling API (default for Gradle tasks)

The `gradle` MCP server comes from the external [`nise-nabe/gradle-tapi-mcp-server`](https://github.com/nise-nabe/gradle-tapi-mcp-server) Agent Plugin declared in `apm.yml`. APM deploys the pinned plugin to `.agents/plugins/gradle-tapi-mcp/` during bootstrap; Copilot loads it as a native plugin, while the generated `.cursor/mcp.json` entry for Cursor launches `.agents/plugins/gradle-tapi-mcp/scripts/run-mcp.sh`. Devin uses the same upstream plugin through its Devin plugin packaging. The external script downloads and checksum-verifies the release JAR lazily under `~/.local/share/gradle-tapi-mcp-server/`.

**Use MCP for all Gradle task execution and verification** unless MCP is unresponsive or returns `BUILD_QUEUE_FULL` that cannot be cancelled. See `.cursor/rules/gradle-mcp.mdc` and `.agents/plugins/gradle-tapi-mcp/skills/gradle-tapi-mcp/SKILL.md`. Do **not** treat `BUILD_ALREADY_RUNNING` as a reason to shell out — retry with `background: true` to enqueue, or poll/cancel `error.activeBuildId`.

Default workflow:

1. `gradle_connection_status` — confirm connected (`connectedAny: true`)
2. `gradle_get_build_environment` for resolved Gradle/Java versions
3. `gradle_get_project_overview` for module hierarchy
4. `gradle_run_tasks` / `gradle_run_tests` for verification (`background: true`, poll `gradle_get_build_status` when a run may exceed ~30s; `queueIfBusy` defaults true with `background`)

Shell `./gradlew` is fallback only: MCP server unresponsive, or final CI parity before merge — **not** to read compile/test output from an MCP build that already failed (read default `problems` on `GRADLE_TASK` failure, or re-poll with `includeProblems` / `includeTestDetails`; see `gradle-mcp.mdc`). Do not run MCP `gradle_run_tests` and shell `./gradlew :plugin:test` at the same time (sandbox contention). Selected tests (including `:plugin:test`) use `gradle_run_tests` with `taskPath` + selectors. Whole suites use `gradle_run_tasks`, not selector-less `gradle_run_tests`. If MCP stops responding, poll with `gradle_get_build_status` or `gradle_list_builds` (reconciles disk records), then fall back to shell. Task discovery: `gradle_get_build_invocations` / `gradle_get_project_model` (see `gradle-tapi-mcp` skill).

### GitHub and pull requests (Cursor Cloud)

Do not rely on bare `gh` commands without checking availability. `.cursor/install.sh` symlinks
`/exec-daemon/gh` into `~/.local/bin/gh` and, when `/usr/local/bin` is writable, into
`/usr/local/bin/gh`. When `gh auth status` is unauthenticated, it logs in with `GH_TOKEN` or
`GITHUB_TOKEN` if set.

| Goal | Preferred approach |
|------|-------------------|
| Create or update a PR | Built-in **ManagePullRequest** (`create_pr` / `update_pr`); body format in `.cursor/rules/pr-description-format.mdc` |
| Post or reply to PR comments | **ManagePullRequest** (`post_comment`; use `in_reply_to` for review-thread replies) |
| Resolve review threads | **ManagePullRequest** (`resolve_comment`) |
| PR check status | **ManagePullRequest** (`get_ci_status`); fallback `gh pr checks` per `cloud-github` |
| CI failure logs | Follow failing check URLs from `get_ci_status` (or `gh pr checks` fallback); or `gh run view <run-id> --log-failed` / `gh run view --job <job-id> --log-failed` with IDs from those URLs (after `gh auth status` succeeds) |
| Open or close a PR | **ManagePullRequest** (`set_pr_status`) |
| Edit PR labels | **EditPullRequestLabels** |
| Verify changes locally | **Gradle MCP** (`gradle_run_tasks` / `gradle_run_tests`); shell `./gradlew build` for CI parity fallback — see `gradle-tapi-mcp` skill |
| Fetch review threads / PR metadata / create GitHub Release | `gh` only after `gh auth status` succeeds — no built-in tool (see `.agents/skills/cloud-github/SKILL.md`) |

If `gh` is not found or auth fails, use ManagePullRequest and EditPullRequestLabels for PR work
and Gradle MCP for build verification instead of retrying `gh`. Set `GH_TOKEN` in Cursor Cloud
Secrets when the GitHub App token lacks required scopes.

### Plugin releases

GitHub Releases distribution is documented in `.agents/skills/plugin-release/SKILL.md`. Version lives in
`gradle.properties` (`pluginVersion`); changelog in `plugin/CHANGELOG.md`. There is no automated
release workflow — tag and publish with `gh release create` after merging a version-bump PR to
`main` (no built-in release tool; see `plugin-release` skill).

### Build, test, lint

Prefer **Gradle MCP** for the tasks below. Use `background: true`, then poll `gradle_get_build_status` for long runs (`queueIfBusy` defaults true). Fall back to shell `./gradlew` only when MCP is unavailable or for CI parity — not to read errors from a failed MCP build (read default `problems` / re-poll with `includeProblems` / `includeTestDetails`; see `gradle-mcp.mdc`).

| Goal | MCP (preferred) | Shell fallback |
|------|---------------|----------------|
| Full verify | `gradle_run_tasks` `["build"]` + background/poll | `./gradlew build` |
| Lint Kotlin (commit-time when Kotlin/`.editorconfig` staged; also in `build`/`check`) | `gradle_run_tasks` `["ktlintCheck"]` + background/poll — see **Commit workflow** below | `./gradlew ktlintCheck` |
| Format Kotlin | `gradle_run_tasks` `["ktlintFormat"]` + background/poll | `./gradlew ktlintFormat` |
| Compile plugin | `gradle_run_tasks` `[":plugin:compileKotlin"]` | `./gradlew :plugin:compileKotlin` |
| Plugin fixture tests | `gradle_run_tasks` `[":plugin:test"]` (`background: true`); selected classes via `gradle_run_tests` `{ "taskPath": ":plugin:test", "testClasses": ["FQCN"] }` | `./gradlew :plugin:test` |
| Test-support fixture tests | `gradle_run_tasks` `[":plugin-test-support:test"]` + background/poll | `./gradlew :plugin-test-support:test` |
| Explorer/client fixture tests | `gradle_run_tasks` `[":plugin-explorer:test"]` + background/poll | `./gradlew :plugin-explorer:test` |
| Inspection fixture tests | `gradle_run_tasks` `[":plugin-inspections:test"]` + background/poll | `./gradlew :plugin-inspections:test` |
| Route collectors fixture tests | `gradle_run_tasks` `[":plugin-route-collectors:test"]` + background/poll | `./gradlew :plugin-route-collectors:test` |
| Route spring fixture tests | `gradle_run_tasks` `[":plugin-route-spring:test"]` + background/poll | `./gradlew :plugin-route-spring:test` |
| Route protocol fixture tests | `gradle_run_tasks` `[":plugin-route-protocol:test"]` + background/poll | `./gradlew :plugin-route-protocol:test` |
| Route analysis fixture tests | `gradle_run_tasks` `[":plugin-route-analysis:test"]` + background/poll | `./gradlew :plugin-route-analysis:test` |
| Pure unit tests per module | `gradle_run_tasks` `[":plugin-route-<sub>:fastTest"]` + background/poll | `./gradlew :plugin-route-<sub>:fastTest` |
| All route tests (fixture + fast, every route module) | `gradle_run_tasks` `[":plugin-route-model:check", ":plugin-route-collectors:check", ":plugin-route-spring:check", ":plugin-route-protocol:check", ":plugin-route-analysis:check"]` + background/poll | `./gradlew :plugin-route-model:check :plugin-route-collectors:check :plugin-route-spring:check :plugin-route-protocol:check :plugin-route-analysis:check` |
| Run IDE sandbox | `gradle_run_tasks` `[":plugin:runIde"]` | `./gradlew :plugin:runIde` |
| Fix stale test sandbox | — | `.cursor/clean-test-sandbox.sh` |

`:plugin:test` and each `:plugin-route-*:test` run platform PSI fixture tests under their module's `src/test`. Each route submodule (collectors, spring, protocol, analysis) also has a `fastTest` suite under `src/fastTest` for pure unit tests that run on the IntelliJ Platform test runtime without PSI fixtures. Use `build` to run the full suite across all modules.

**PSI fixture tests** in `plugin-route-collectors` (and other modules as migrated) place user source under `src/test/testData/` and load it with `configureFixture("relative/path")` on `ArmeriaLightJavaCodeInsightFixtureTestCase` / `ArmeriaFixtureTestBase`. Assert routes with `collectRoutes().also { it.singleRoute() }.assertRoute(...)` from `ArmeriaRouteTestSupport` in testFixtures. See `.agents/skills/armeria-route-psi-analysis/SKILL.md` for the full convention.

**JUnit 5** is enabled on every module `test` suite via `platform-library` / `platform-plugin` conventions (`useJUnitJupiter()` with JUnit Vintage for legacy `fun test*()` cases). New table-driven PSI tests should extend `ArmeriaFixtureTestBase5` / `ArmeriaLightJavaCodeInsightFixtureTestCase5` and use `@ParameterizedTest` where cases differ only by inputs. Route-module `fastTest` suites remain on JUnit 4 (`useJUnit`); use the `test` suite for Jupiter `@ParameterizedTest` with PSI fixtures.

**Cloud Agent self-verification:** **commit implementation** on the feature branch first.
After Gradle compile/tests when Kotlin/plugin code changed, run `thermo-nuclear-review`
self-verification (Phases 1–5) before the final push that opens or updates the PR. Fix P0–P2
on branch; file or fix every P3; closure pass is mandatory. See
`.agents/skills/thermo-nuclear-review/SKILL.md` and `.cursor/rules/agent-workflow.mdc`.

Kotlin style is enforced by ktlint (`com.linecorp.intellij.ktlint` convention, `ktlint_official`). `ktlintCheck` is part of `check` / `build`.

### Commit workflow (coding agents)

Detect staged Kotlin or style config:

```bash
git diff --cached --name-only -- '*.kt' '*.kts' '.editorconfig'
```

When that output is non-empty, before `git commit` run `ktlintCheck` via Gradle MCP (`gradle_run_tasks` with `["ktlintCheck"]`, `background: true` + poll `gradle_get_build_status` until terminal success; `queueIfBusy` defaults true). If it fails, fix violations with `gradle_run_tasks` `["ktlintFormat"]` (same poll pattern) or manual edits, `git add` the changed files, re-run `ktlintCheck`, and only commit once it passes. Wait for any in-flight MCP build to finish or cancel it (`gradle_cancel_build`) before starting commit-time ktlint — the repo allows only one MCP build per project directory. Shell fallback: `./gradlew ktlintCheck` / `./gradlew ktlintFormat` (then `git add` formatted files). Omit ktlint when the staged index contains none of `*.kt`, `*.kts`, or `.editorconfig` (e.g. only `.md`, YAML, or properties). Do not skip based on commit message or PR title alone.

`ktlintFormat` runs project-wide across all ktlint-enabled subprojects, not only staged files. Re-stage only the intended commit paths after format; if format touched other files, leave them unstaged or restore them — do not broaden `git add`.

Root `ktlintCheck` does not cover the `includeBuild("build-logic")` composite or root-level `settings.gradle.kts`; neither root `build` nor `compileKotlin` runs ktlint on those sources. When **all** staged `*.kt` / `*.kts` paths are under `build-logic/` or are only `settings.gradle.kts`, a passing root `ktlintCheck` does not validate them — manually review style (no automated gate today) or extend ktlint to those locations in a follow-up. When a commit **mixes** those paths with plugin-module Kotlin, still manually review the `build-logic/` and `settings.gradle.kts` portions even if `ktlintCheck` passes.

Commit-time ktlint catches style regressions early; pre-PR `build` remains the final gate (CI runs `build -x test`, which includes ktlint).

**Isolated Projects status**: production modules except `plugin-test-support`, `plugin-explorer`, and `plugin-inspections` have been verified to compile cleanly under `-Dorg.gradle.unsafe.isolated-projects=true` (via `./gradlew compileKotlin -Dorg.gradle.unsafe.isolated-projects=true`); the newer modules have not yet been verified in that mode. Enabling it as a CI default (e.g. in `gradle.properties`) is a follow-up once test-task configuration-time access is also confirmed; see the commented line in `gradle.properties`.

### Project layout

| Path | Role |
|------|------|
| `plugin-shared/` | Shared bundle, icons, and starters used by other modules |
| `plugin-route-model/` | Leaf module with `ArmeriaRoute`, `RouteMatch`, `RouteProtocol`, `DelegationKind`, etc., plus runtime route helpers (`ArmeriaRuntimeRoutePointer`, `ArmeriaRuntimeRouteFactory` in `explorer.model.runtime`; no collector code) |
| `plugin-route-collectors/` | Core annotated + service-registration collectors, decorator/timeout/annotation helpers, support utilities, PSI traversal, `RouteContributor`/`RouteCollectContext` SPI, `ArmeriaKotlinRouteCollector`, and shared test fixtures |
| `plugin-route-spring/` | Spring MVC / Spring Boot / Spring config collectors and `ArmeriaDelegatedRouteCollector` |
| `plugin-route-protocol/` | GraphQL / gRPC / Thrift / IDL / proto-text collectors |
| `plugin-route-analysis/` | Route Explorer UI helpers, DocService support, jump-to-source navigation (`navigation/ArmeriaRouteNavigation` only), duplicate index, and `ArmeriaRouteAnalysisCollector` (production façade that always supplies Spring/protocol contributors) |
| `plugin-wizard/` | New Project Wizard templates and verification |
| `plugin-test-support/` | Armeria test-support inspections, JUnit `ServerExtension` analysis, generated test-method insertion, and related line markers |
| `plugin-explorer/` | Route/Client Explorer UI, client endpoint analysis, OpenAPI/HTTP request generation, DocService actions, and runtime route sync |
| `plugin-inspections/` | Java/Kotlin/Scala production inspections (excluding test-support inspections), quick fixes, and inspection support logic |
| `plugin/` | Aggregating plugin module, run config, inspection registration, resources, `CHANGELOG.md` |
| `build-logic/` | Shared IntelliJ Platform Gradle conventions |
| `gradle/libs.versions.toml` | Version pins (Kotlin, IPGP, IDEA platform) |

Main Kotlin packages live under each module's `src/main/kotlin/com/linecorp/intellij/plugins/armeria/`. User-visible strings go through `message(...)` and `ArmeriaBundle.properties`. CI (`.github/workflows/main.yml`) runs per-module test tasks (`:plugin-wizard:test`, `:plugin-test-support:test`, `:plugin-explorer:test`, `:plugin-inspections:test`, `:plugin-route-collectors:fastTest`/`test`, `:plugin-route-spring:fastTest`/`test`, `:plugin-route-protocol:fastTest`/`test`, `:plugin-route-analysis:fastTest`/`test`, `:plugin:test`) then `./gradlew build -x test` on Java 25.

### Running the plugin (headless cloud caveat)

`:plugin:runIde` launches **IntelliJ IDEA Ultimate** (`plugin/build.gradle.kts`) on the VNC display (`DISPLAY=:1`). In the offline cloud sandbox it hangs during startup awaiting `LicensingFacade` (AI-promo / Ultimate licensing) and never reaches the Welcome screen without a JetBrains license and network to JetBrains services. Disabling `org.jetbrains.completion.full.line` in the sandbox `config/disabled_plugins.txt` clears one promo stall but startup still blocks. For headless verification, exercise the plugin through the platform test suites (they run the real plugin code, e.g. `ArmeriaRouteCollector.collect` discovering routes from Java/Kotlin PSI) instead of the GUI.
