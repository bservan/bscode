# bscode: notes for Claude

A cross-platform desktop AI client: chat, agent mode with tools, local or remote models
(local runtimes, servers on the LAN, cloud APIs), and extensions via MCP and integrations
(GitLab, Jira, Confluence… using access tokens). See README.md for the build, run and folder layout.

## Decisions (2026-12-14) and why

- **Java 21 + OSGi (Apache Felix), each ability is a bundle.** Hot-swap plugins (install, update,
  remove while running) are a hard requirement. That is why OSGi was chosen over PF4J or JPMS, and
  why Electron/TypeScript and Tauri were rejected.
- **JavaFX UI with pure JavaFX nodes.** No WebView/JCEF for chat messages; Markdown will be rendered to nodes.
- **Maven + bnd-maven-plugin** for building (not Gradle/Bndtools workspace).
- **Plugin distribution:** both a local `plugins/` folder (Felix FileInstall, done) and a remote
  repository with signed bundles (not built yet).
- **Integrations go through MCP servers where one exists**; write a native bundle only for deep features.
- **(2026-12-17) Projects, task and repository pages.** The agent can work in a project folder (read, edit,
  search files, run commands) like Claude Code or Codex. Approval modes per chat: Ask (default; a diff or
  the command for each change), Accept edits (`RiskLevel.EDIT` runs without asking, commands still ask),
  Plan (read-only tools only). Pages for Jira tasks and for GitLab/GitHub repositories (merge requests,
  branches, issues, PR review with a diff view and an agent review the user edits before posting) use the
  services' **REST APIs with tokens**, not MCP: an OAuth token made for an MCP server is accepted only
  there. The agent keeps using the MCP servers.

## Architecture rules

- Every bundle depends only on `bscode-api`, never on another plugin's implementation.
  UI bundles also depend on `bscode-ui-kit` (a core library bundle like the API: keep it stable,
  changing it restarts every UI bundle).
- API packages are versioned with `@Version` in `package-info.java`. Interfaces that plugins
  implement are `@ConsumerType`; interfaces only core implements are `@ProviderType`.
  Changing `bscode-api` restarts everything, so keep it small and stable.
  `bnd-baseline-maven-plugin` (on `bscode-api` and `bscode-ui-kit`, `mvn verify`) enforces the versions
  against the last release: a method added to a `@ProviderType` interface needs a minor bump, to a
  `@ConsumerType` interface a major bump. The last release comes from its tag: `dev/install-baseline.py`
  builds it into the local Maven repository (CI does on every Linux build); without one the check skips.
- DS references to plugin services use `policy = DYNAMIC` (usually `GREEDY`). Any service can vanish mid-call.
- `@Deactivate` must stop everything the bundle started (streams, threads, child processes, FX nodes);
  anything left running keeps the old class loader alive.
- Never block the FX thread; `listModels()`, `chat()`, `ToolProvider.invoke()` run off it.
  Use `dev.bscode.ui.kit.Fx`: `startToolkit()` (idempotent), `run(...)`, and `runAndWait(...)` in
  `@Deactivate` (runs directly when already on the FX thread, e.g. a bundle stopped from the UI).
- **Reusable, single-responsibility bundles.** Infrastructure (JSON binding, logging, process handling,
  third-party SDKs) lives in its own bundle and is reached through services; a feature bundle does not
  embed libraries or `new` up infrastructure. Third-party libraries that are OSGi bundles (MCP SDK,
  Reactor, Jackson) are deployed to `bundles/` as they are. Prefer a library's own OSGi service
  mechanism over bypassing it (the MCP SDK's `McpJsonMapperSupplier` / `JsonSchemaValidatorSupplier`
  come from `bscode-mcp-json`). Library bundles: `bscode-logging`, `bscode-process`, `bscode-mcp-json`,
  `bscode-audit-api`, `bscode-data-api`, `bscode-data-jdbc`, `bscode-data-sqlite`, `bscode-net-api`,
  `bscode-net`, `bscode-connection-api`, `bscode-provider-kit`, `bscode-kotlin`, `bscode-anthropic-sdk`, `bscode-ui-markdown`, `bscode-diff`,
  `bscode-ui-diff`, `bscode-git-api`/`bscode-git`, `bscode-jira-api`, `bscode-rest`, `bscode-forge-api`.
- **Going online.** Build HTTP clients from the `NetworkService` (`bscode-net-api`), never
  `HttpClient.newBuilder()` alone: `newHttpClient()`, or `configure(builder)` for a builder an SDK made;
  other client libraries (OkHttp…) take `proxySelector()`, `sslContext()`/`trustManager()`,
  `connectTimeout()`, `proxyCredentials(proxy)`. Add `proxyHeaders(uri)` to **every request** (the proxy's
  sign-in; the JDK sends it to the proxy only). Child processes that go online get `proxyEnvironment()`
  (their own variables win).
  Take it as a **static** reference: Settings → Network re-registers the service, so consumers restart
  with the new settings. For hand-written HTTP APIs use `dev.bscode.net.http`: `Retries.send` with a
  `RetryPolicy` (only before a stream starts), `ServerSentEvents.read`, and throw `HttpStatusException`
  for error statuses (401/403 then show as "sign-in failed").
- **REST services with tokens** (Jira, GitHub, GitLab pages) use `bscode-rest`: `RestClient` (GET retried,
  POST never; 401 forgets a cached sign-in via `CachedAuth`; 400/404/409/422 don't mark the connection
  failed; `encode()` for path segments), `RestConnection` (status, `whoAmI` for "signed in as"), and
  `FactoryConfigs` to borrow another bundle's settings (an integration's token) through ConfigAdmin.
  No sign-in set up = `MissingSignInException` (`dev.bscode.net.http`), shown as its own text.
- **Connections.** A component that holds a configured endpoint (model server, MCP server, GitLab…) also
  registers a `Connection` (`bscode-connection-api`): `status()` is cheap and never blocks (keep it
  current from real calls), `check()` tests now (blocks), `resourcesTitle()` + `status().resources()`
  list what it offers, `settings()` = `SettingsRef.ofFactoryInstance(PID, componentProperties)`.
  `ConnectionStatus.failed(e, latency)` classifies errors. The Connections page lists them all.
- **Model providers** build on `bscode-provider-kit` (a library bundle in `bundles/`; plugins import it,
  never each other). Extend `HttpModelProvider`: DS annotations stay on the concrete component, which calls
  `open(endpoint, network, secretStore, settings)` in `@Activate` and `close()` in `@Deactivate`, and
  implements `fetchModels()` and `newCall(...)` (a `StreamingCall`). The kit does the rest: `Connection`,
  API key (`MissingApiKeyException` = sign-in failed, nothing sent), `request(...)` with proxy headers and
  `authorize(...)`, retries, status errors, the stream thread, cancel. OpenAI-compatible services extend
  `kit.openai.ChatCompletionsProvider` (hooks: `isChatModel`, `knownModels`, `customize`,
  `reasoningKey`); singleton PID `dev.bscode.provider.<name>`. An SDK that makes its own HTTP calls gets
  an adapter over `provider.request(uri)` (see `JdkHttpClient` in the Anthropic provider) and stops its
  stream in `StreamingCall.onCancel()`.
  **`providerData`** (`ChatMessage`/`ChatResult`, saved by the conversation store) carries what the model
  must get back unchanged in the next request: Claude's thinking blocks (signatures), Gemini's
  `thoughtSignature`s, DeepSeek's `reasoning_content` (a 400 without it once tools are used). Key it by
  provider (`anthropic`, `gemini`, `deepseek`); a provider ignores other providers' keys and must accept
  assistant messages that have none (the user switched models mid-conversation).
- **Opening another page.** The shell registers `Navigator` (`dev.bscode.api.ui`) by hand (a DS service
  would form a cycle with the pages it consumes); take it OPTIONAL DYNAMIC and call
  `open(pageId, args)`. A page reads its arguments in `UiContribution.open(Map)`; Settings takes
  `Pages.PID`, `Pages.CONFIG`, `Pages.ACTION=Pages.ADD`.
- **Storing data.** A bundle gets its own database from the bundle-scoped `Databases` service
  (`bscode-data-api`): `open(name, Schema)` returns a `Database`; work runs in a transaction through
  `read`/`write`/`execute` and a `Session` (query, update, batch, execute; `Row`, `RowMapper`). One
  database per area of data, named after it (`conversations` → `<bscode.data>/db/conversations.db`);
  never open another bundle's database. A `Schema` is `Migration`s 1, 2, 3…: never change a released
  one, add the next. Write plain SQL that SQLite, PostgreSQL, MySQL and H2 all accept: the driver is
  swappable (`bscode-data-jdbc` takes any `DataSourceFactory`; `factory.target` in
  `conf/dev.bscode.data.jdbc.cfg`), and only `bscode-data-sqlite` knows SQLite. `Instant`s are stored as
  epoch milliseconds, enums by name; ids are UUID strings (no generated keys). Every call blocks (never
  on the FX thread), and a transaction must not start another on the same database. A feature's store
  is its own API + implementation pair (`bscode-conversation-api` / `-store`); UI bundles take it as an
  OPTIONAL DYNAMIC reference and keep working without it. `Page`/`PageRequest` for long lists.
- **Logging:** use `System.Logger` (or SLF4J); `bscode-logging` routes everything (JUL, SLF4J, OSGi Log
  Service) to the console and `<bscode.data>/logs/bscode.log`; levels in `conf/dev.bscode.logging.cfg`.
- **Translations (i18n).** Every text a person reads (UI, Settings forms, INFO/WARN/ERROR logs, errors
  shown in the UI) comes from the bundle's `OSGI-INF/l10n/bundle.properties` (English) through
  `private static final Messages MSG = Messages.of(X.class)` and `MSG.get("key", args)` (bscode-i18n).
  Metatype annotations use `localization = I18n.LOCALIZATION` and `"%key"`. Each such bundle has a
  `<bundle>-i18n` **fragment** (`Fragment-Host`) holding only `bundle_{tr,de,fr,es}.properties`; it is
  deployed next to its host (`bundles/` or `plugins/`). The one exception to the name: bscode-i18n's own
  fragment is `bscode-i18n-l10n`. Not translated: text sent to the model (tool
  descriptions and results, system prompt), DEBUG logs, programmer errors, audit details. Patterns are
  `MessageFormat`: write an apostrophe as `''` or `\u2019`; files are ASCII, other characters as `\uXXXX`
  escapes (Felix Metatype reads them as ISO-8859-1); use `{0,choice,…}` for plurals. Tests: each bundle
  runs `TranslationCheck.checkBundle()` (keys used = keys defined), each fragment
  `TranslationCheck.checkFragment(host)` (same keys and placeholders in every language); both come from
  the bscode-i18n test-jar. A key chosen at run time (`"prefix." + id`) is passed as a dynamic prefix;
  don't put a ternary inside `MSG.get(...)`. New fragment module: copy one (pom + test) and add it to
  the root POM, its dependencyManagement, `bscode-dist` and `bscode-coverage`.
- **Auditing:** security-relevant actions are reported to the bundle-scoped `AuditLog` service
  (`bscode-audit-api`) through an OPTIONAL DYNAMIC reference; reporting must never throw or block the FX
  thread. Never put secret values, prompts or answers in audit details. `bscode-audit` records
  settings and plugin changes itself (ConfigurationListener/BundleListener), so other bundles needn't.
  Files: `<bscode.data>/audit/audit-<UTC date>.jsonl`, each line hash-chained to the one before.
- Avoid DS reference cycles: a component must not both consume `AgentService` and provide a service
  `AgentService` consumes. (`ApprovalDialog` is separate from `ChatPage` for this reason.)
- Tools that are not `READ_ONLY` need user approval via `ApprovalHandler`; with no handler they are denied.
- **Settings and secrets.** Bundles describe their settings with Metatype annotations
  (`@ObjectClassDefinition` + `@Designate`, PIDs start with `dev.bscode.` or Settings ignores them).
  Settings writes `.cfg` files into `conf/`; FileInstall loads them, so `conf/` stays the source of truth.
  Secrets are `AttributeType.PASSWORD` attributes whose value is a reference, never the secret:
  `secret:<configName>/<attrId>` (OS keychain via the `SecretStore` service) or `env:<NAME>`.
  Resolve them with `SecretRefs.resolve(value, secretStore)`, off the FX thread (the keychain may prompt).
  `SecretStore` is registered only when a keychain exists: always treat it as optional.
- **Running git.** Read repositories through `GitService` (`bscode-git-api`), never by running git in a
  feature bundle. Any git command bscode runs passes `-c core.fsmonitor=false`: a folder from elsewhere
  can name a program in its config that `git status`/`ls-files` would otherwise run. Remote URLs can hold
  tokens (`https://user:token@host/...`): `GitRemote` drops them; never show or store a URL from git's
  config without going through it.
- **Errors shown to people** go through the kit's `Errors.describe(e)`: the message without Java class
  names, or a translated sentence for the kind of error. Never `getClass().getSimpleName()` in the UI.
- Every JavaFX dialog/Alert needs an owner: use `Dialogs.confirm/prompt/own` from the kit. Without an
  owner a modal dialog can open **behind** the main window, which then silently ignores all clicks.
- **UI look.** Build views from the kit (`Ui.primary/secondary/ghost/danger/iconButton`, `Ui.title/heading/
  caption/text/mono`, `Ui.card`, `Ui.badge`, `Icons.icon`, `ToggleSwitch`) and its style classes
  (`Styles`). Never hard-code colors: the stylesheet (`bscode-ui-kit/.../internal/base.css`) uses
  only theme colors (`-bs-bg`, `-bs-surface`, `-bs-accent`…), so every theme works. `ThemeManager`
  adds the stylesheet to every window automatically (dialogs and popups too); nothing to do per view.
  Themes: built-ins in `BuiltInThemes`; a plugin can add one by registering a `Theme` service.
  The selection lives in `conf/dev.bscode.ui.appearance.cfg` (Settings → Appearance, or the sidebar
  light/dark toggle; FileInstall writes changes back to the file).
- **Showing model text.** Text a model wrote (answers, later tool output) is Markdown: show it with
  `MarkdownView` (`bscode-ui-markdown`), never a `Label`. `setMarkdown` for stored text, `append(delta)`
  while it streams (renders once per frame, only the blocks that changed), `setPlainText` for what the
  user typed. Text in it can be selected and copied. Links go to `setOnLink`; open them only through
  `dev.bscode.process.Browser` (http, https and mailto; never files or programs), off the FX thread.
  Pictures are shown as links and never fetched. Its styles (`bs-md-*`) are in the kit's `base.css`.
- **Licenses.** bscode is Apache-2.0. A new third-party jar in the distribution must be added to
  `dev/packaging/third-party.json` after checking its license (packaging fails until then); when the jar
  carries no license text, store one under `dev/packaging/third-party/<name>/` with a `SOURCE` line.
  Only add dependencies whose licenses allow shipping them with an Apache-2.0 app (no GPL without the
  Classpath Exception, no AGPL).
- Java packages: `dev.bscode.<area>`; Maven groupId `dev.bscode`; module and bundle symbolic name = artifactId.

## Gotchas already solved (don't rediscover)

- `MarkdownView` selection: each selectable piece is a `TextFlow` holding **only** `Text` nodes (its
  `hitTest`/`rangeShape` indexes count characters; any other child shifts them), marked with a
  `Renderer.FlowInfo`, and without padding (`rangeShape` ignores insets: pad a wrapper instead).
  Highlights and inline-code backgrounds are `Path`s in an unmanaged layer behind the text, redrawn
  after the layout pulse (`Scene.addPostLayoutPulseListener`): positions are final only then. The view
  never calls `requestFocus()`: focusing a message taller than the chat makes the `ScrollPane` jump
  (the drag then selected the wrong lines). Ctrl+C and "click elsewhere clears" are scene event
  filters, active for the view that owns the selection.
- Emoji in answers show as boxes or outlines: JavaFX 21 has no color-emoji fonts. Not solved yet.

- JavaFX is on the **module path**, not a bundle. The launcher exports every unqualified `javafx.*`
  package from the boot layer via `org.osgi.framework.system.packages.extra`.
- `Platform.startup` may run only once per JVM; `Fx.startToolkit()` catches `IllegalStateException`
  so bundles survive their own restart. `Platform.setImplicitExit(false)`; the launcher calls `System.exit`
  after the framework stops.
- Felix SCR 2.2.x and Metatype don't include their APIs: `org.osgi.service.component` must be
  deployed as a bundle; `org.osgi.service.log` comes from Felix Log (`org.apache.felix.log`), which
  also implements the Log Service that SCR writes to. `bscode-logging` reads it via `LogReaderService`;
  OSGi's framework/bundle/service events arrive as loggers named `Events.*` (WARN by default).
- Felix bundles in `bscode-dist` use `<exclusions>*</exclusions>`, otherwise non-bundle jars
  (kxml2, xmlpull…) end up in `bundles/`. The Felix framework's `animal-sniffer-annotations`
  dependency is excluded in the parent POM for the same reason.
- Keychain backends: Linux uses `secret-tool` (libsecret-tools; secret via stdin; lookup exits 1 with
  empty stderr when not found). Installers only *recommend* it (deb: `libsecret-tools`; rpm: the file
  `/usr/bin/secret-tool`, added to jpackage's own spec template by `dev/package.py`, which takes it from the JDK
  so OpenJDK's file stays out of the repo). With secret-tool but no keyring daemon, its D-Bus errors (no bus;
  `org.freedesktop.secrets` not activatable, after a ~25 s activation timeout) become "no keyring service".
  `KeychainWatch` checks in the background (`dbus-send` reading the service's `Collections`: no unlock, no
  prompt, 10 s limit) and unregisters the `SecretStore` while nothing answers, re-checking every 30 s. The
  store is registered at once and only taken away, so startup never waits; without `dbus-send` nothing changes.
  macOS (Security.framework) and Windows (Credential Manager) use JNA
  with our own small mappings (jna-platform has no Credential Manager API); **both are untested so far**.
  JNA is imported with `resolution:=optional`, so the bundle resolves without it.
- The parent POM makes `maven-jar-plugin` use the bnd manifest; `bscode-launcher` (not a bundle)
  overrides it with `combine.self="override"`.
- FileInstall: the main watcher reads `conf/`; `conf/org.apache.felix.fileinstall-plugins.cfg` adds
  the `plugins/` watcher. `${bscode.home}` is interpolated in .cfg files. Factory configs are
  named `<pid>-<name>.cfg`, so a factory PID must not contain `-`.
- **Start levels** (launcher): 1 = ConfigAdmin, FileInstall, Felix Log (`conf/` is loaded first);
  2 = bscode-i18n (its activator reads the language from ConfigAdmin once); 3 = everything else,
  including plugins (`felix.fileinstall.start.level=3`).
- **Language changes while the app runs.** `I18n.locale()` changes when Settings → Language is saved
  (`I18n.addListener`, called off the FX thread). In views, bind fixed texts with the kit's `Texts`
  (`Texts.bind(node, MSG, "key")`, `Texts.prompt`, `Texts.tooltip`); for text built in code, use
  `Texts.localeProperty().subscribe((before, now) -> …)` and unsubscribe in dispose
  (`subscribe(Runnable)` is an invalidation listener and fires only once). Keep state (the chat)
  across a change; Settings rebuilds its view (forms come from Metatype in one language), but only
  once the form has no unsaved changes. Texts already shown in history (notes, statuses) stay as they were.
  JavaFX's own built-in texts (e.g. a text field's context menu) follow the OS language; bscode doesn't
  change the JVM default locale (Turkish `toLowerCase()` would break code).
- The OSGi cache (`~/.bscode/osgi-cache`) is cleaned on every launch; `conf/` and `plugins/` are the
  source of truth.
- Killing the app with SIGTERM while the mouse is over the window can print JavaFX
  `GraphicsPipeline` NPEs (JavaFX's own shutdown hook races ours). Harmless. SIGTERM shutdown also
  takes ~10 s: JavaFX's hook stops the FX thread first, so each `Fx.runAndWait` in a `@Deactivate`
  times out (5 s). Closing the window (the normal path) is not affected.
- The stylesheet is passed as a `data:text/css;base64,…` URI (JavaFX 17+), so it needs no file or
  `bundle:` URL handler and is regenerated on every theme change.
- Appearance settings come from a `MetaTypeProvider` service (`metatype.pid` property), not annotations,
  because the theme list changes with plugins. Felix Metatype merges it into the bundle's information.
- MCP Java SDK (2.2.x): use the classic `io.modelcontextprotocol.client` API. The `modern.client`
  package speaks only protocol 2026-07-28 (no initialize handshake, no fallback), which most servers
  don't support yet. `mcp-core` is a bundle whose DS component `McpJsonDefaults` needs
  `McpJsonMapperSupplier` and `JsonSchemaValidatorSupplier` services: `bscode-mcp-json` provides them
  (Jackson 2; validation deliberately off). Don't use `mcp-json-jackson2`: it pulls in networknt's
  validator with YAML and more. Consumers take the suppliers as `@Reference`s and pass them explicitly.
- `slf4j-api` 2.x as its own bundle **requires** an OSGi Service Loader Mediator (SPI Fly) to resolve.
  So it is never deployed: `bscode-logging` exports `org.slf4j.*` itself, with its own
  `SLF4JServiceProvider` and `META-INF/services` in the same class space. Exclude `slf4j-api` from
  dependencies in `bscode-dist`.
- The SDK's stdio transport destroys only the process it started; servers run through npx/uvx/docker
  live in child processes. `ProcessTree` lists the descendants *before* closing (afterwards they are
  re-parented) and stops them all (`bscode-process`). `SdkProcess` reads the SDK's private `process`
  field; the import range pins the SDK minor version, and a test fails if the field moves.
- "System" theme reads the OS light/dark preference once (gsettings / `defaults` / registry):
  JavaFX 21 has no live color-scheme API (that needs JavaFX 22+).
- sqlite-jdbc (3.55) is an OSGi bundle with native libraries for every desktop OS (extracted to
  `java.io.tmpdir` on first use), but registers no OSGi `DataSourceFactory`: `bscode-data-sqlite`
  does, with WAL, `foreign_keys`, `synchronous=NORMAL` and a 10 s busy timeout. `org.osgi.service.jdbc`
  is deployed as a bundle. sqlite-jdbc's optional `org.slf4j [1.7,2)` import stays unwired (we export 2.x).
- DS records only the activate method's **name**: with two methods called `activate`, SCR may call the
  other one (the component properties were silently missing). Keep one `activate`; give test helpers
  another name (`start(...)`).
- An IDE (Eclipse JDT / VS Code Java) building into the same `target/classes` can leave classes with
  "Unresolved compilation problems" that Maven then treats as up to date. Use `mvn clean install` before
  trusting a green build.
- The launcher sets `java.net.useSystemProxies=true` (unless given): the JDK reads it once, so the
  "system" proxy mode follows the OS settings. `bscode-net` reads `https_proxy`/`no_proxy` first.
- Proxy sign-in: never give a JDK `HttpClient` an `Authenticator`. With one, a server's own 401 becomes
  an `IOException` ("WWW-Authenticate header missing", "No credentials provided"), so "sign-in failed"
  can't be shown. A `Proxy-Authorization` request header is sent to the proxy only (CONNECT or plain
  HTTP through it) and stripped otherwise; a Basic one survives on tunnels only with
  `jdk.http.auth.tunneling.disabledSchemes` empty (launcher; `bscode-net` as a fallback). Without a
  sign-in the proxy's 407 comes back as a normal response.
- A program whose parent dies is re-parented by the OS, and `ProcessTree.of` can no longer find it.
  `ProcessWatch` (`bscode-process`) samples a process's descendants while it runs (100 ms for the first
  15 s, then every 2 s) and stops all it saw; the MCP host watches every stdio server with it. The SDK
  starts the process inside `initialize()` and never reports its exit (it waits out the whole
  initialization timeout), so `McpServerConnection` finds the process as soon as it exists and closes
  the client when it exits, which makes `initialize()` fail at once.
- `Messages` tests run on a flat class path where every jar has an `OSGI-INF/l10n/bundle.properties`:
  `Messages.of` finds its own first, and when a key is missing searches all of them (the kit's texts
  in a provider's tests). In OSGi each bundle sees only its own (plus fragments); nothing changes there.
- Neither Kotlin nor the Anthropic Java SDK is an OSGi bundle: `bscode-kotlin` and `bscode-anthropic-sdk`
  unpack the jars and re-export them with bnd (`-noimport:=true`; the SDK's optional extras are
  `resolution:=optional`). jackson-module-kotlin, jackson-datatype-jdk8/jsr310 and the OpenTelemetry API
  are bundles and go to `bundles/` as they are; the Kotlin jars that jackson-module-kotlin pulls in are
  excluded. Bump `kotlin.version`/`anthropic.version` together with what the SDK's POM asks for. The
  first build after a version change needs Maven online.
- Gemini answers a wrong API key with **400** `API_KEY_INVALID`, not 401; `GeminiProvider` maps it to
  401 so it shows as "sign-in failed". The key goes in the `x-goog-api-key` header, never the URL (logs).
  Assistant turns from another provider have no thought signature: the first function call of such a
  turn gets the placeholder `skip_thought_signature_validator` (unverified against the real API).
- A JDK `HttpClient` drops a `Proxy-Authorization` header on a direct connection: a test that checks
  proxy headers must route through a proxy (the fake server can play it for plain HTTP).
- SQLite has one writer: two transactions that both read, then write, fail with `SQLITE_BUSY`
  immediately (the busy timeout doesn't help a lock upgrade). `bscode-data-jdbc` therefore lets one
  write transaction per database run at a time (`Pool.writeLock`); reads run alongside (WAL).
  `concurrentWritesDoNotLoseUpdates` fails without the lock.

## Testing

- CI (`.github/workflows/ci.yml`): `mvn install` on Linux, Windows and macOS for every push to `main` and pull
  request, then the optional plugins. Tests must pass on all three (paths, line endings, process handling).
  Coverage: `mvn verify -Pcoverage` adds the JaCoCo agent everywhere and the `bscode-coverage` module (only in
  that profile) combines the results, `dev/bscode/**` only; **a new module is added to its dependencies too**
  (`dev/coverage.py --check`, run by CI, fails otherwise). `dev/coverage.py` prints the totals per module.
- Releases: `dev/release.py prepare X.Y.Z` (version in every POM, changelog section, commit, tag `vX.Y.Z`, next
  `-SNAPSHOT`; may skip ahead of the snapshot); never pushes. The pushed tag runs `release.yml`: installers on
  each OS and a draft release. Versions are 1.0 or higher (jpackage refuses `0.x` on macOS); `v0.1.0` is a tag
  only, the first API baseline, with no published release.
- Unit tests: JUnit 6, `mvn verify`. Fast, no UI, no network beyond 127.0.0.1, no keychain:
  - `bscode-core-agent`: the agent loop with scripted fake providers/tools (`Fakes`): tool calls,
    approvals, max steps, cancel, provider or tools removed mid-run (hot-swap).
  - `bscode-provider-openai`: the provider against a JDK `HttpServer` playing an OpenAI server (SSE
    parsing, request JSON, API key header, errors, cancel, retries, connection status). The Metatype config
    is a `Proxy` that falls back to the declared defaults; `DirectNetwork` stands in for the network.
  - `bscode-provider-kit`: the OpenAI chat-completions client and tool-call assembly; its test-jar
    (`dev.bscode.provider.kit.testing`: `FakeServer`, `DirectNetwork`, `Configs`, `Answer`) is what every
    provider's tests use. `bscode-provider-anthropic`, `-gemini`, `-xai`, `-deepseek`, `-qwen`: each
    against a `FakeServer` playing that API (streams, tool loop with `providerData` coming back, model
    lists, wrong/missing key, proxy sign-in, cancel of a hanging stream).
  - `bscode-net-api`: SSE parsing, retries against a JDK `HttpServer` (busy, failing, refused, cancelled,
    `retry-after`). `bscode-net`: proxy rules, a manual proxy (a JDK `HttpServer` as the proxy), a
    `keytool`-made self-signed certificate on an `HttpsServer` (refused, then trusted from a file),
    proxy variables, an HTTPS proxy that wants a sign-in (`TunnelProxy`, CONNECT over raw sockets), the
    sign-in never reaching servers. `bscode-connection-api`: error classification, settings references.
  - `bscode-ui-settings`: `ConfFiles` output is read back with FileInstall's own parser
    (`TypedProperties`, test dependency on the FileInstall jar).
  - `bscode-mcp-host`: a real SDK MCP server (`TestMcpServer`) in a child JVM over stdio, which starts a
    helper process like npx does (tool calls, approvals, token/env/folder, tool-list changes, the whole
    process tree stopped, audit events, proxy variables, connection status and Test reconnecting, a
    server that dies while starting (fails at once) or later, and the helper it leaves behind); a JDK
    `HttpServer` as a Streamable HTTP server (Bearer token).
  - `bscode-logging`: levels, rules, rotation, JUL bridge. `bscode-process`: command lines, process trees,
    a crashed launcher's orphan stopped by `ProcessWatch`.
  - `bscode-secret-keychain`: secret-tool's errors when no keyring answers, the reachability check against a
    stand-in `dbus-send`, `KeychainWatch` (taken away, brought back, closed mid-wait).
  - `bscode-audit`: hash chain (edited, removed, reordered, forged lines), restart, crash mid-write,
    retention. Agent and keychain audit events with fakes (`AgentAuditTest`, `AuditedSecretStoreTest`).
  - `bscode-ui-kit`: themes, stylesheet rules (no `#hex` colors in `base.css`, every `-bs-*` color it
    uses is defined), WCAG contrast of every built-in theme and accent.
  - `bscode-data-jdbc`: migrations (once, in order, failed ones roll back, newer databases refused),
    commit/rollback, parameter and column types, concurrent writes, pool limit and timeout, handles
    and release, all against real SQLite files. `bscode-data-sqlite`: file location, pragmas, names.
    `bscode-conversation-store`: on the real stack (data-jdbc over data-sqlite): messages with tool
    calls round-trip, paging, rename, delete, restart, listing by project folder, a database from before
    projects. `bscode-project-store`: reopening, find/rename/remove, restart.
  - `bscode-tools-workspace`: confinement (`..`, absolute paths, links out, `.git`), reading, listing
    with and without git, search, edits (unique, ambiguous, CRLF, new files), previews, commands (exit
    code, time limit and cancel stop the whole tree, output cut, proxy variables). `bscode-diff`: Myers
    diff, hunks, unified format both ways. `bscode-ui-diff`: the rows a diff is shown as.
    `bscode-ui-chat`: `ToolDiffs` (a diff a tool reports making vs. one a command printed), what the model
    hears about the repository. `bscode-git-api`: remote URLs (every form, credentials dropped).
    `bscode-git`: real repositories (upstream, ahead, renames, detached, a repository's fsmonitor not run).
  - `bscode-jira`: a `FakeServer` playing Jira Cloud and Data Center (search endpoints, auth headers,
    details, Atlassian documents both ways, transitions never retried, comments, bad keys refused before
    sending, errors in Jira's words, a bad search not marking the connection failed), the sign-in chosen
    (own token, borrowed from an Atlassian integration with an API token, never for Data Center).
    `bscode-ui-tasks`: status colors, meta line, error texts, JQL completion (what fits where: fields,
    a field's operators, values, keywords, `ORDER BY`/`DESC` only at the top level), the project put in
    front of a query, saved queries on the real SQLite stack. Jira: projects (Cloud paged), starred
    filters, the JQL reference, value suggestions without their markup.
  - `bscode-rest`: retries (GET only), auth caching and refusal, which statuses mark the connection.
    `bscode-forge`: a `FakeServer` playing GitHub (and Enterprise's `/api/v3`) and GitLab: lists, details
    with reviews/notes merged by date, paged files, GitLab's `/diffs` falling back to `/changes`, reviews
    posted (GitLab: note, then approve), repository paths checked before sending, tokens borrowed from
    an integration only for the same host, line comments read (outdated ones dropped, GitLab DiffNotes
    out of the discussion) and posted (GitHub sides, GitLab positions with both numbers on unchanged
    lines). `bscode-ui-repository`: the review prompt (numbered diff, cut by whole files, the rest named),
    which host serves a remote, the agent's line comments taken out of its review (code blocks, lines
    not in the diff), which diff line a comment belongs on. `bscode-ui-diff`: line rows carry their line.
  - `bscode-ui-markdown`: inline styles, links and pictures, block structure (the screenshot's answer,
    code, tables, task lists), block keys while text streams in, copied text (list markers, table
    tabs), word boundaries. The JavaFX rendering itself is checked by hand.
    `bscode-process`: `Browser` refuses everything but http/https/mailto and builds each OS's command.
  - Not unit-tested: JavaFX views, keychain backends, the launcher; test those by hand as below.
- A test that passed on its first run proves little: break the code on purpose once and see it fail.
- For manual end-to-end tests, run `python3 dev/fake-openai-server.py 18080 /tmp/requests.log`
  and add `conf/dev.bscode.provider.openai-fake.cfg` (in the built app) with
  `providerId=fake`, `displayName=Fake server`, `baseUrl=http://127.0.0.1:18080/v1`.
  The fake server always asks for `get_current_time` (or, for a message `/call <tool> <json>`, that tool),
  then answers with the tool result, and logs every request (check the `tools` array to verify hot-swap).
- MCP without downloading anything: run the test server from the build as a stdio server
  (`command="<java>" -cp "<mcp-host test classpath>" dev.bscode.mcp.host.TestMcpServer`; the classpath comes
  from `mvn dependency:build-classpath -pl bscode-mcp-host -Dmdep.includeScope=test` plus `target/classes`
  and `target/test-classes`). Ask the user before running servers from npm/PyPI (`npx -y`, `uvx`).
- Set `BSCODE_JAVA_OPTS=-Dbscode.data=<tmp dir>` to keep test runs out of `~/.bscode`.
- To click and type in the app without touching the user's desktop, run the copy on a nested X server:
  `Xephyr :5 -screen 1280x860 -ac -nolisten tcp &`, then start it with
  `env -u WAYLAND_DISPLAY DISPLAY=:5 GDK_BACKEND=x11 ./bscode.sh`; screenshot with
  `DISPLAY=:5 import -window root x.png`, send input with XTest on `:5`. Wait until the window is up
  before typing (keys sent earlier hit the navigation). Popups show white corners there (no compositor).
  Inspect the data read-only: `sqlite3 "file:<data>/db/conversations.db?mode=ro" "SELECT …"`.
- The user may run the app from `bscode-dist/target/bscode`: run manual tests from a **copy** of it, and
  stop only the process IDs you started (never `pkill`/pattern kills).
- Tests that store secrets write to the real OS keychain (service `bscode`). Clean up afterwards:
  `secret-tool search --all service bscode` should list nothing.

## Roadmap (next steps, in order)

1. ~~Settings page with Metatype forms + keychain secrets~~ (done 2026-12-14; macOS/Windows keychains untested;
   multi-value attributes are shown as one comma-separated text field).
2. ~~UI kit + themes (light, dark, Nord, Solarized Light, High Contrast; accent; text size)~~ (done 2026-12-14).
3. ~~`mcp.host` bundle (MCP Java SDK): one `ToolProvider` per configured MCP server~~ (done 2026-12-15; stdio,
   Streamable HTTP, legacy SSE; Windows untested; no OAuth yet, tokens only). Next: ready-made GitLab/Jira/
   Confluence entries, "always allow" in the approval dialog.
4. ~~Conversation storage (SQLite)~~ (done 2026-12-15: data layer, conversation store, list beside the chat
   with open, rename, delete). Not kept yet: whether a tool result was an error, notes ("Stopped.").
   Next: search (SQLite full-text search), export.
4b. ~~Network + Connections~~ (done 2026-12-15: `bscode-net` proxy/certificates/timeouts, retries and SSE
   helpers, proxy sign-in (Basic), Connections page; proxies with NTLM/Kerberos not supported).
4c. ~~Model providers~~ (done 2026-12-15: provider kit; Claude via the official Java SDK, Gemini hand-written
   REST, Grok, DeepSeek, Qwen on the kit's OpenAI client). Tested against fakes only, never the real APIs.
   Not yet: images/attachments, token usage, prompt caching, Gemini/Claude server tools. Next, in order:
   Atlassian tools, GitLab, GitHub. Each registers a `Connection`.
5. ~~Markdown and code blocks rendered as JavaFX nodes; selectable message text~~ (done 2026-12-16:
   `bscode-ui-markdown` on commonmark-java with GitHub tables, task lists, strikethrough, autolinks).
   Not yet: syntax highlighting in code blocks, color emoji, auto-scroll while dragging a selection,
   selection across two messages, Markdown in tool results.
6. Plugin manager page + remote repository with signed bundles.
6b. Integrations (2026-12-17, branch `feat/integrations`): `bscode-mcp-api` (plugins open remote MCP servers
   through the host), `bscode-oauth` (MCP-spec OAuth: discovery, DCR, PKCE, loopback, refresh),
   `bscode-integration-kit`, GitHub (token), GitLab and Atlassian Cloud (OAuth or tokens). Tested against
   fakes only. Not yet: Jira/Confluence Data Center (native REST + PAT).
8. Projects (branch `feat/projects`), in order: ~~agent modes, tool context, previews~~; ~~workspace tools
   plugin~~; ~~project store + conversations tied to a project folder~~; ~~UI: project picker in the chat,
   mode switch (per chat, Ask on every new one), approval with a diff view, diffs in tool cards,
   changed-files summary, `AGENTS.md`/`CLAUDE.md` as instructions~~ (all done 2026-12-17); ~~git awareness:
   `GitService` (status, branch, upstream, remotes), `RepositoryRef` (host + path of a remote), a badge in
   the chat, the repository in the model's instructions~~ (done 2026-12-19). Not yet: the project folder's own settings (rename from the UI), undo of a run's edits.
   A result counts as a change when it is one summary line followed by a unified diff (`ToolDiffs`).
9. ~~Jira tasks page~~ (done 2026-12-19: `bscode-jira-api` (`JiraSite`), `bscode-jira` (one site per
   configuration, REST v3 for Cloud with Atlassian documents converted to Markdown, v2 for Data Center;
   Cloud borrows the Atlassian integration's email + API token when it has none), `bscode-ui-tasks`:
   the issues a JQL search finds, details, status changes, comments). Tested against fakes only.
   Project picker, built-in / starred-in-Jira / saved queries (`jira-queries` database), JQL completion
   from Jira's `jql/autocompletedata` (done 2026-12-22; checked by hand against a fake Jira only).
10. ~~Repository page~~ (done 2026-12-19: `bscode-forge-api` (`CodeHost`), `bscode-forge` (GitHub and
   GitHub Enterprise, GitLab; REST with a token of their own or borrowed from the GitHub/GitLab
   integration), `bscode-ui-repository`: the project's pull/merge requests with conversation, a diff view
   and a review the agent drafts in Plan mode and the user edits and posts (comment, approve, request
   changes); branches; issues. The chat's git badge opens it). Tested against fakes only.
   Line comments (done 2026-12-19): shown under their lines in the diff, added by clicking a line, and
   suggested by the agent (the prompt numbers every diff line; the model writes `## Line comments` /
   `### path:LINE`, `-LINE` for a removed line, and entries naming no diff line stay in the text). GitHub
   posts them in the one review; GitLab as a discussion each, placed with the MR's `diff_refs`.
   Replies, suggestions, merging, new issues and PRs (done 2026-12-19). Not yet: applying a suggestion from bscode.
7. ~~Unit tests + API baselining~~ (done 2026-12-15; no UI tests yet). ~~CI, release workflow with installers
   built on each OS, coverage~~ (2026-12-22; Windows and macOS runs and installers not seen passing yet;
   installers unsigned; macOS Apple silicon only).
