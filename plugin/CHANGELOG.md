# Changelog

## [Unreleased]

### Added

- Route Explorer labels Armeria `AthenzService` decorators with their static action/resource or resource provider, includes decorator metadata in route search, and reports Java/Kotlin Athenz decorator builders missing an action or resource.

### Changed

- Register Endpoints tool window contributions only when the Endpoints plugin is enabled.

### Deprecated

### Removed

### Fixed

- Spring MVC omits mappings whose path arguments cannot be resolved, including `${...}` placeholders, Java client factories follow local URI initializers and later simple assignments, Kotlin registrations honor named arguments including Armeria parameter names such as `pathPattern` and `hostnamePattern`, unresolved virtual-host names are not replaced with a placeholder and their scoped registrations are omitted, GraphQL parsing keeps every field on a compact type body, ignores description strings, preserves `//` and `#` inside those strings, and keeps block-string descriptions open across escaped `\"""` quotes, and resolved non-Armeria decorator owners are not treated as Armeria builders.
- Athenz decorator analysis follows same-file builder mutation statements and Kotlin `apply` scopes, and uses reassigned Java/Kotlin string values when labeling routes.
- Avoid read-action threading errors when Endpoints rows provide PSI data.

### Security

## [0.5.2] - 2026-11-28

### Added

- Armeria Explorer Services tab supports route search, method/protocol/source filters, adaptive detail layout, route context menus, copy path/URL/cURL actions, runtime route badges, and runtime/static comparison counts with runtime-only/static-only filters.
- Armeria Explorer Clients tab supports client search, module/type grouping, richer detail state, and direct navigation to matching service routes.
- DocService runtime sync and Open DocService use detected Armeria listen ports and offer a port chooser when multiple HTTP/HTTPS ports are registered.

### Changed

- Extract test-support production code into the `plugin-test-support` composed module.
- Extract Route/Client Explorer and client analysis production code into the `plugin-explorer` composed module.
- Extract inspection production code into the `plugin-inspections` composed module.
- Reduce route, DocService, reference-index, and JUnit server-extension rescans in large projects.
- Target IntelliJ IDEA Ultimate 2026.2.4.

### Fixed

- Route detection handles `exact:` paths as literals, canonicalizes equivalent route shapes for duplicate detection, keeps empty Spring mappings at their class prefix, matches wildcardless glob routes as exact routes, and collects Route-valued fluent service registrations.
- Generate HTTP Request, OpenAPI export, Generate Test Method, and test insertion handle exact/regex/glob paths, numeric path segments, query/header escaping, empty test classes, runtime routes, and asynchronous PSI access more safely.
- Armeria server startup detection handles output split across chunks and strips ANSI control sequences.
- Spring Boot multi-document YAML profile handling no longer applies inactive `armeria` configuration.
- HTTP client environment generation merges existing `http-client.env.json` content with JSON PSI instead of duplicating nested `armeria` environments or breaking trailing comments.
- Route Explorer method filtering includes method-agnostic HTTP service registrations, and editor/module filtering refreshes when the selected editor changes.

## [0.5.1] - 2026-09-22

### Added

- Java debugger renders Armeria `ServiceRequestContext` and `ClientRequestContext` with method, path, and request id in the label, plus expandable children for id, remote address, and timeout (evaluated in the debuggee; Armeria classes are not loaded at plugin start).
- Missing-`@Blocking` inspection offers a quick-fix on `GraphqlService.builder()` that inserts `useBlockingTaskExecutor(true)` when blocking DataFetchers are registered without it (Java and Kotlin).
- Route Explorer can export an OpenAPI 3 document (`Export OpenAPI`) from annotated HTTP routes and unframed gRPC JSON to `.idea/armeria-openapi.yaml`, mapping path variables, `@Consumes` / `@Produces`, and `@StatusCode`. Thrift and framed gRPC are omitted with a comment. DocService remains the first-class UI.
- Route Explorer classifies Armeria SAML registrations (`SamlService` / `SamlServiceProvider.newSamlService()`). Path-less `Server.builder().service(ssp.newSamlService())` shows the default ACS, SLO, and metadata paths. Spring Boot Config warns when `armeria.athenz.*` is set without `zts-uri`, lists `ZtsBaseClient` and `AthenzServiceDecoratorFactory` beans, and shows a Dropwizard detected row with a docs link when `armeria-dropwizard2` is on the classpath (Dropwizard YAML is not parsed).

### Fixed

- Generate HTTP Request for gRPC methods uses the same DocService base as Open DocService debug form (static mount such as `/internal/docs`, or the last synced runtime docs URL) instead of always commenting `# Invoke via DocService: …/docs/#/methods/…`.

## [0.5.0] - 2026-09-05

### Added

- Route Explorer groups services by virtual host (default host vs `virtualHost("foo.com")`) and lists listen ports from `Server.builder().http` / `.https` / `.port` and Spring `armeria.ports` (including HTTP+HTTPS and PROXY unification). Double-click a virtual-host group to jump to the `virtualHost(...)` call.
- Kotlin live templates for coroutine `RestClient.get(path).execute<T>()` (the `armeria-kotlin` extension, for use in an existing coroutine scope) and `Server.builder().annotatedService().decorator(CoroutineContextService.newDecorator { … })`. A weak warning highlights `suspend` annotated service methods when `armeria-kotlin` is not on the module classpath (`CoroutineContextService`, with the internal `ArmeriaKotlinUtil` marker as a fallback).
- Route Explorer shows gRPC `enableUnframedRequests` and `ProtoReflectionService` badges on `GrpcService` registrations, copies unframed onto discovered proto RPCs, and shows `google.api.http` transcoding paths next to the RPC name. Generate HTTP Request emits `POST /{package.Service}/{Method}` with `Content-Type: application/json` when unframed is enabled (otherwise the existing gRPC placeholder). Clients explorer labels `GrpcClients` factories that build a `*CoroutineStub` as gRPC-Kotlin.
- Spring Boot `ArmeriaSettings` inspections warn when `application.yml` / `application.yaml` / `.properties` (including `application-*` profiles) would bind both Spring's embedded server and Armeria (`server.port` is a positive port, `armeria.ports` or `armeria.server-enabled: true`, and `spring.main.web-application-type` is not `none`). `server.port: -1` stays silent. A weak warning flags `internal-services.include` of `docs` / `health` / `metrics` without a matching `docs-path` / `health-check-path` / `metrics-path` or configurator bean (`DocServiceConfigurator` / `HealthCheckServiceConfigurator` / `MetricCollectingServiceConfigurator`). Duplicate keys and kebab/camel aliases use the last occurrence in the file. The Spring Boot Config explorer also lists `Consumer<ServerBuilder>` beans (applied after `ArmeriaServerConfigurator`) and `ArmeriaClientConfigurator` beans.
- Missing-`@Blocking` inspection covers GraphQL `DataFetcher` methods and lambdas registered through a `GraphqlService` builder chain (suppressed when the same builder calls `useBlockingTaskExecutor(true)`), plus `HttpService` / `AbstractHttpService` handler overrides. `@Blocking` is a real mitigation only for annotated and gRPC methods; GraphQL and HttpService warnings stay when that annotation is present and instead point at `useBlockingTaskExecutor(true)` or a blocking executor. A quick-fix adds `@Blocking` on annotated or gRPC methods, or on the class when every inspected annotated/gRPC method is blocking. `GraphqlService.builder()` gets a weak warning when blocking fetchers are registered without `useBlockingTaskExecutor(true)`.
- Optional information-level production-checklist inspections (off by default, group **Armeria production checklist**): `Server.builder()` without `maxNumConnections` / `requestTimeout` / `maxRequestLength`; `WebClient.builder` without `RetryingClient` or `CircuitBreakerClient` (test sources skipped); `ClientFactory.builder().build()` in a method that also builds a client; Dns / ZooKeeper / Eureka / Consul `EndpointGroup` fields or locals without `close()` or try-with-resources; and `FlagsProvider` implementations missing `META-INF/services` registration.
- Weak warnings for server decorator pitfalls: decorating `GrpcService` / `HttpServiceWithRoutes` with `decorate()` and then calling path-less `ServerBuilder.service()`, registering `GrpcService` without `CorsService` (gRPC-Web preflight `OPTIONS` / `GrpcHeaderNames`), and applying `AuthService` after `LoggingService` (including path-scoped `decorator(path, …)` / `decoratorUnder`) so auth failures may not be logged. The inspection does not reorder decorators.
- Route Explorer can open (and copy) a DocService debug-form URL for the selected annotated, gRPC, or Thrift route (`/docs/#/methods/{service}/{method}`), using a static DocService mount or the last synced runtime URL. Example requests and headers from `DocServiceBuilder` (and DocService `specification.json`) appear in the route detail panel and Generate HTTP Request files. An optional information-level inspection, off by default, reminds you when `Server.builder()` registers annotated or RPC services without DocService.
- Clients explorer and the Endpoints tool window collect `RestClient` / `WebClient` / `BlockingWebClient` call sites (`get` / `post` / `put` / `delete` / `patch`, plus `execute` when the path is a string or constant) and can Generate HTTP Request from them. Factories without call sites still appear as before.
- Route Explorer classifies `WebSocketService`, `ServerSentEvents`, and `HealthCheckService` as first-class protocols. `sb.service("/chat", WebSocketService.of(…))` shows WebSocket (Generate HTTP Request is disabled). Health-check registrations and Spring `armeria.health-check-path` show a Health check protocol with GET. Annotated `@ProducesEventStream` methods show SSE.
- Armeria run configurations resolve the listen port from `Server.builder().http` / `.https` / `.port` in the selected main class, or from Spring `armeria.ports` in `application.properties` / `application.yml` / `application.yaml` when the main has no programmatic bind. After start they print DocService / health / metrics URLs (`http(s)://127.0.0.1:<port>/…`) and write an `armeria` entry in `.idea/httpRequests/http-client.env.json` (`scheme` / `host` / `port`) so Generate HTTP Request can use `{{scheme}}://{{host}}:{{port}}`. Optional checkboxes add `-Dcom.linecorp.armeria.verboseResponses=true` and `-Dcom.linecorp.armeria.reportBlockedEventLoop=true`, and can open DocService in the browser once the process logs that it is serving HTTP or HTTPS. Missing ports skip URL hints and browser open instead of failing the run.

### Changed

- Target IntelliJ IDEA Ultimate 2026.2.2.

### Fixed

- Route Explorer listen-port detail text uses `Listen port {0} ({1})` instead of attributing Spring `armeria.ports` to `Server.builder()`.
- Kotlin Route Explorer gutter icons for `service()` / `serviceUnder()` / `annotatedService()` attach to the method-name identifier, matching Java and avoiding a platform warning when highlighting Kotlin server builders.
- Missing-DocService inspection only treats DocService as present when it is mounted with `service` / `serviceUnder`, including local assignments such as `val docs = DocService.builder().build()`. Cyclic local assignments are not followed indefinitely.
- GraphQL missing-blocking detection no longer treats unrelated fluent APIs named `runtimeWiring` / `graphql` as `GraphqlService` builders, and still follows an outer `GraphqlService` chain when a nested call uses the same method names.
- Version-catalog mentions of `armeria-annotation-processor` in the root `gradle/libs.versions.toml` are found from submodules.
- Generate HTTP Request accepts RFC 7230 token characters in `@MatchesHeader` names (for example `x~foo=bar` and `x!foo=bar`) and still ignores `name!=value` inequalities.
- Blocking-client inspection recognizes Kotlin class-qualified `ServerExtension` factory calls on the test class or a superclass (`SlowServiceTest.server()`).
- Spring Boot config summary counts application files and properties separately from synthetic configurator-bean rows.
- `.properties` completion treats leading whitespace as part of the key, matching `Properties.load`.
- Built-in HTTP service classification requires an Armeria package boundary, so types under `com.linecorp.armeriafoo` are not treated as Armeria services.
- Scala client conversion (`.blocking()` / `.asRestClient()`) applies only to `WebClient` factories.

## [0.4.0] - 2026-08-17

### Added

- Annotated-service editor support for remaining annotations: Ctrl/Cmd-click and implementor completion for `@ExceptionHandler` / `@RequestConverter` / `@ResponseConverter` / `@Decorator` (qualified class literals resolve to the named type), media-type completion for `@Produces` / `@Consumes` (including `application/json`, `text/plain`, and `application/binary`), Route Explorer distinction and Generate HTTP Request query params for method- and class-level `@MatchesParam`, `@ProducesBinary` as `application/binary`, `@Description` comments in generated `.http` files, `@Default` explorer hints, `@Attribute` name completion, and a weak warning when annotated-service Javadoc/KDoc contains `@param` / `@return` / `@throws` without `armeria-annotation-processor` (including a version-catalog mention in `libs.versions.toml`).
- Generate HTTP Request fills `.http` files from route metadata: `Content-Type` / `Accept` from `@Consumes` / `@Produces` (including `@ConsumesJson` / `@ProducesJson`), `@MatchesHeader` request headers, a JSON body for JSON consumes, and `{id}` path placeholders. GraphQL operations get a POST `/graphql` stub; gRPC method files include a JSON body placeholder.
- Inspections for annotated/gRPC methods that call known blocking APIs without `@Blocking`, client decorator order of `LoggingClient` / `RetryingClient` / `CircuitBreakerClient`, and unnamed `@Param` when javac `-parameters` (or Kotlin `javaParameters`) is missing.
- Plugin install, update, enable, and disable no longer require an IDE restart.
- New Project Wizard generates a REST blog sample, Spring Boot `ArmeriaServerConfigurator` + `application.yml` when a Spring starter is selected, a gRPC `.proto` and service stub when gRPC is selected, and a Scala `Main` sample. The library catalog includes Consul, OAuth 2.0, Resilience4j, RESTEasy, Reactor, and Spring Boot 3 Actuator starter.

### Fixed

- Glob annotated paths (`glob:/*/hello/**`) bind `*` / `**` as `@Param("0")`, `@Param("1")`, … for the path-variable inspection, `@Param` completion, and path-side references. Those names are positional, so rename leaves the glob pattern and `@Param` indices unchanged.
- Generate Route Method (Kotlin) treats `armeria-kotlin` as present when the published `CoroutineContextService` type resolves, and still accepts the internal `ArmeriaKotlinUtil` marker as a fallback.
- Endpoints tool window Framework filter lists Armeria server routes and Armeria client factories as distinct entries (`Armeria` vs `Armeria Client`) instead of two identical Armeria items.

## [0.3.0] - 2026-08-15

### Added

- Armeria annotated HTTP routes and `Server.builder()` registrations appear in the Endpoints tool window (Framework = Armeria, Type = HTTP Server), including HTTP Client URL targets. Prefix and `serviceUnder` paths are prefix URL targets; glob `*` / `**` segments are wildcards. Armeria client factories (`WebClient`, `RestClient`, `BlockingWebClient`, gRPC, Thrift, Retrofit) with HTTP-like request URIs appear as Type = HTTP Client; EndpointGroup-backed clients and discovery URIs such as `zk://` are omitted. Spring MVC mappings stay on Spring’s provider.
- Armeria Clients explorer discovers `RestClient` and `BlockingWebClient` factories and conversions (`WebClient.asRestClient()`, `WebClient.blocking()`, including Kotlin `!!` / `?.` chains), labels additional client decorators (`OAuth2Client`, Auth, Throttling, Decoding/Encoding), surfaces EndpointGroup kinds (DNS, ZooKeeper, Eureka, Consul, health-checked, including nested group URIs), and jumps to overlapping Armeria Services routes (toolbar and gutter; reverse jump from Route Explorer). Matching uses HTTP-like request URIs and does not treat discovery connection strings such as `zk://` as request paths.
- Spring Boot `ArmeriaSettings` completion for YAML and `application.properties` (including `docs-path` / `health-check-path` / `metrics-path` and `internal-services.include` values, YAML nested keys before a colon is typed, and `.properties` whitespace delimiters), plus jump from the Spring Boot Config explorer to `ArmeriaServerConfigurator` / `DocServiceConfigurator` / `HealthCheckServiceConfigurator` / `MetricCollectingServiceConfigurator` beans.
- Annotated-service editor support: path-variable / `@Param` mismatch inspection (Java and Kotlin), `@Param` completion and rename against route path variables, `@Header` / `@Cookie` value completion, Generate Route Method in Kotlin (including `suspend` when `armeria-kotlin` is on the classpath), POST JSON route stubs (`@Post` + `@ConsumesJson` + `@ProducesJson`), and Route Explorer labels that distinguish same-path methods that differ only by `@MatchesHeader`.
- Route Explorer classifies `Server.builder().service()` / `serviceUnder()` targets from resolved Armeria types (`com.linecorp.armeria`), walking constructors, builder/`addService` chains, typed variables, `.decorate()` receivers, and Kotlin `as` casts. User types outside that package stay HTTP even when the display name matches a built-in. `DocService`, `PrometheusExpositionService`, `GrpcService`, `FileService`, and servlet mounts show the correct protocol and Open DocService / duplicate-index behavior.
- `@RegisterExtension` factory methods on Java static/instance methods and Kotlin class, named-object, or `@JvmStatic` companion methods are discovered for gutter run markers, blocking-client inspection scoping, and Generate Test Method.
- PSI fixture regression tests for duplicate annotated route and duplicate route registration inspections (Java route highlighting, Java/Kotlin registration inspection scenarios).
- ktlint via `com.linecorp.intellij.ktlint` convention (`ktlint_official` style); `ktlintCheck` runs as part of `check` / `build`.
- gRPC Route Explorer discovery uses Proto Editor PSI when `idea.plugin.protoeditor` is available (RPC-level navigation), with fallback to the existing `.proto` text parser.
- IDE support for Armeria JUnit 5 integration tests: `@RegisterExtension` `ServerExtension` gutter markers, blocking-route inspection in tests, and Generate Test Method from Route Explorer.
- gRPC gutter icons on `rpc` keywords in `.proto` files (when Proto Editor is installed), showing the resolved gRPC path in the tooltip.
- Scala sources in Route Explorer and Clients Explorer (annotated services, `Server.builder()` registrations, and WebClient/gRPC/Thrift factories).
- Route Explorer expands Spring MVC controller mappings under Armeria `serviceUnder` prefix mounts as delegated children (exact `.service()` Tomcat mounts stay badge-only).

### Changed

- Combine the Armeria Services and Armeria Clients explorers into one Armeria tool window with Services and Clients tabs. Go to Matching Route/Client and DocService runtime sync switch to the matching tab.
- Plugin ID is `com.linecorp.armeria` (was `com.linecorp.intellij.armeria-intellij-plugin`) so the descriptor no longer includes the word `intellij`. Existing installs are treated as a different plugin.
- Kotlin PSI helpers for call names, named or positional arguments, and string extraction live on `ArmeriaKotlinExpressionSupport` and are reused by route collectors, client collectors, navigation, and line markers. Virtual-host annotation of a registration-key set lives on `ArmeriaRouteVirtualHostAnnotator`.
- Route Explorer caches proto route merging so Refresh no longer re-scans `.proto` files on every collect.
- Route Explorer reads Spring Boot `application.yml` / `.yaml` via IntelliJ YAML PSI (key-level navigation); `.properties` parsing is unchanged. YAML config is skipped when the YAML plugin is unavailable.
- Split `plugin-route-analysis` `explorer` sources into focused packages (`model`, `collector`, `spring`, `protocol`, `docservice`, `support`, `duplicate`, `navigation`, `ui`).
- Split the route-analysis codebase into five acyclic Gradle modules: `plugin-route-model` (leaf domain types), `plugin-route-collectors` (annotated / service-registration collectors, decorator/timeout support, `RouteContributor` SPI, public `ArmeriaRouteCollector`, shared test fixtures), `plugin-route-spring` (Spring MVC / Boot / config collectors), `plugin-route-protocol` (GraphQL / gRPC / Thrift), and `plugin-route-analysis` (UI helpers, DocService, navigation, duplicate index, `ArmeriaRouteAnalysisCollector`). `plugin-route-analysis` `api`-exports the other route modules for compile; `plugin` composes `plugin-shared`, `plugin-wizard`, and all `plugin-route-*` modules into the main plugin JAR. Test fixtures are consumed from `plugin-route-collectors`.
- Move DocService runtime route pointer/factory from `explorer.navigation` to `explorer.model.runtime` in `plugin-route-model` so `navigation` is jump-to-source only.

### Fixed

- Stop packaging Kotlin stdlib and JetBrains annotations into the plugin ZIP so a real IntelliJ IDEA install no longer hits a stdlib classloader conflict at plugin load. Sibling modules (`plugin-wizard`, `plugin-route-*`) are composed into the main plugin JAR, and `plugin.xml` now includes the required description.
- Blocking-client inspection resolves compile-time path constants (Java `static final`, Kotlin `const val`, and const-interpolated Kotlin string templates) instead of only string literals.
- Test helper resolution and blocking-client inspection no longer guess which `ServerExtension` applies when multiple `@RegisterExtension` fields are in scope.
- Spring MVC Route Explorer discovery finds mappings declared on generic base types/interfaces when the concrete controller substitutes type parameters (e.g. `Handler<T>` → `StringHandler`), including multi-level unannotated overrides and interface mappings satisfied by an inherited superclass method.
- Bundle `plugin-shared` (including `ArmeriaBundle`) into the main plugin JAR so installing only `plugin-*.jar` no longer fails inspection-profile saves with `ClassNotFoundException: ArmeriaBundleKt`.
- Route Explorer deduplicates GraphQL and Thrift IDL routes per module when the same operation appears in multiple schema or `.thrift` files.
- DocService runtime route sync activates the Armeria Services tool window when needed so routes apply even if it was closed before the fetch completed.
- Route Explorer Refresh no longer clears DocService-synced runtime routes; synced routes stay until the next sync replaces them.
- Generate Test Method inserts into Kotlin `object` declarations and does not guess a module when more than one is in scope.
- Blocking-client inspection skips `*Test` files that live in main sources rather than test sources.

## [0.2.0] - 2026-07-18

### Added

- Extended Armeria Clients explorer with Retrofit/WebClient transport detection, client decorator collection, EndpointGroup usage, and a structured detail panel.
- Live templates for annotated route methods, `Server.builder()`, and `WebClient` decorator chains (Java/Kotlin).
- Intention action to generate `@Get` route method stubs in annotated Java service classes.

### Fixed

- Armeria run configuration discovery now resolves Kotlin top-level `fun main()` via the file facade (`MainKt`), matching New Project Wizard Kotlin templates.

## [0.1.0] - 2026-07-04

### Added

- Implemented Armeria run configuration with module classpath and main class selection.
- Added project-wide duplicate route registration inspection for ServerBuilder and annotated routes, with module-scoped caching and cross-registration conflict detection.
- Added programmatic `ServerBuilder.decorator()` detection in Route Explorer.
- Added HTTP Request file generation from Route Explorer routes, with method-aware filenames and toolbar enablement tied to the current tree selection.
- Added Spring Boot `@Bean` Server registration discovery for Java and Kotlin sources.
- Added timeout and blocking annotation hints in Route Explorer details.
- Added Armeria Clients tool window for WebClient, GrpcClient, and ThriftClient discovery.
- Added GraphQL schema and Thrift IDL route discovery with classpath gating and operation-level targets.
- Added gRPC route discovery from `.proto` service definitions with brace-aware parsing and a registry kill-switch.
- Added New Project Wizard sample `Main` and `logback.xml` generation.
- Added JUnit 5 Armeria service test template generation in New Project Wizard.
- Added DocService runtime route sync action in Route Explorer.
- Added Kotlin source support to Route Explorer for annotated services and Server.builder registrations.
- Added Velocity-based regression tests for New Project Wizard file templates.
- Added `plugin-wizard/src/test/resources/wizard-verification-matrix.md` documenting representative wizard scenarios.
- Added an Armeria Route Explorer tool window for discovering annotated services and registered routes.
- Added a duplicate annotated route inspection for Armeria HTTP services.
- Added DocService URL detection in console output.

### Fixed

- Fixed Armeria Clients explorer listing no-arg `builder()` calls and non-Armeria `WebClient` false positives in Kotlin fallback resolution.
- Fixed Kotlin client URI extraction, `GrpcClients`/`ThriftClients.newClient` discovery, and async PSI collection in Armeria Clients explorer.
- Fixed duplicate Kotlin annotated routes and false-positive service registrations in Route Explorer.
- Fixed false-positive route detection for unqualified `service` calls inside `also`/`let` blocks on `Server.builder()`.
- Fixed FQCN `com.linecorp.armeria.server.Server.builder()` detection in Kotlin fallback scanning.
- Fixed potential NPE when building Kotlin service registration keys for non-physical PSI files.
- Fixed unresolved-target detection for Kotlin `build()`/`builder()` wrapper expressions.
- Fixed Kotlin `ServerBuilder?` and generic type spellings not recognized as server-builder receivers.
- Fixed Kotlin path extraction for Java `static final` constants and `ServerBuilder` extension functions.
- Fixed Kotlin `ServerBuilder` typealias variables not recognized as server-builder receivers.
- Aligned Kotlin service registration discovery with the Java collector via shared PSI delegation.
- New Project Wizard: emit `armeria-tomcat8` in Gradle and Maven templates when selected.
- New Project Wizard: align Scala optional dependencies and Scala build setup in Gradle (Groovy) and Maven templates with Gradle (Kotlin DSL).
