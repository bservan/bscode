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

## Architecture rules

- Every bundle depends only on `bscode-api`, never on another plugin's implementation.
  UI bundles also depend on `bscode-ui-kit` (a core library bundle like the API: keep it stable,
  changing it restarts every UI bundle).
- API packages are versioned with `@Version` in `package-info.java`. Interfaces that plugins
  implement are `@ConsumerType`; interfaces only core implements are `@ProviderType`.
  Changing `bscode-api` restarts everything, so keep it small and stable.
  `bnd-baseline-maven-plugin` (on `bscode-api` and `bscode-ui-kit`, `mvn verify`) enforces the versions
  against the last release: a method added to a `@ProviderType` interface needs a minor bump, to a
  `@ConsumerType` interface a major bump. It skips with a warning until the first release exists.
- DS references to plugin services use `policy = DYNAMIC` (usually `GREEDY`). Any service can vanish mid-call.
- `@Deactivate` must stop everything the bundle started (streams, threads, child processes, FX nodes);
  anything left running keeps the old class loader alive.
- Never block the FX thread; `listModels()`, `chat()`, `ToolProvider.invoke()` run off it.
  Use `dev.bscode.ui.kit.Fx`: `startToolkit()` (idempotent), `run(...)`, and `runAndWait(...)` in
  `@Deactivate` (runs directly when already on the FX thread, e.g. a bundle stopped from the UI).
- **Third-party libraries a plugin alone needs are embedded in it** (bnd `-includeresource …;lib:=true`,
  i.e. `Bundle-ClassPath`), not deployed to `bundles/`: e.g. `bscode-mcp-host` embeds the MCP SDK,
  Reactor and SLF4J. Exclude them (`<exclusions>*`) on the plugin's dependency in `bscode-dist`.
  Libraries shared by many bundles (Jackson) stay in `bundles/`.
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
- Java packages: `dev.bscode.<area>`; Maven groupId `dev.bscode`; module and bundle symbolic name = artifactId.

## Gotchas already solved (don't rediscover)

- JavaFX is on the **module path**, not a bundle. The launcher exports every unqualified `javafx.*`
  package from the boot layer via `org.osgi.framework.system.packages.extra`.
- `Platform.startup` may run only once per JVM; `Fx.startToolkit()` catches `IllegalStateException`
  so bundles survive their own restart. `Platform.setImplicitExit(false)`; the launcher calls `System.exit`
  after the framework stops.
- Felix SCR 2.2.x and Metatype don't include their APIs: `org.osgi.service.component` and
  `org.osgi.service.log` must be deployed as bundles (they're in `bscode-dist`).
- Felix bundles in `bscode-dist` use `<exclusions>*</exclusions>`, otherwise non-bundle jars
  (kxml2, xmlpull…) end up in `bundles/`. The Felix framework's `animal-sniffer-annotations`
  dependency is excluded in the parent POM for the same reason.
- Keychain backends: Linux uses `secret-tool` (libsecret-tools; secret via stdin; lookup exits 1 with
  empty stderr when not found). macOS (Security.framework) and Windows (Credential Manager) use JNA
  with our own small mappings (jna-platform has no Credential Manager API); **both are untested so far**.
  JNA is imported with `resolution:=optional`, so the bundle resolves without it.
- The parent POM makes `maven-jar-plugin` use the bnd manifest; `bscode-launcher` (not a bundle)
  overrides it with `combine.self="override"`.
- FileInstall: the main watcher reads `conf/`; `conf/org.apache.felix.fileinstall-plugins.cfg` adds
  the `plugins/` watcher. `${bscode.home}` is interpolated in .cfg files. Factory configs are
  named `<pid>-<name>.cfg`, so a factory PID must not contain `-`.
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
  don't support yet. Pass the JSON mapper and schema validator explicitly (`Jackson2JsonMapper`,
  `AcceptingSchemaValidator`): the SDK's defaults use ServiceLoader, and `mcp-json-jackson2` pulls in
  networknt's validator with YAML and more.
- `slf4j-api` 2.x **requires** an OSGi Service Loader Mediator (SPI Fly) to resolve. That is why the MCP
  SDK and SLF4J (+ `slf4j-jdk14`, so its logs go to java.util.logging) are embedded in one class space.
- The SDK's stdio transport destroys only the process it started; servers run through npx/uvx/docker
  live in child processes. `ProcessTree` lists the descendants *before* closing (afterwards they are
  re-parented) and stops them all. It reads the SDK's private `process` field (embedded, so the
  version is fixed; a test fails if the field moves).
- "System" theme reads the OS light/dark preference once (gsettings / `defaults` / registry):
  JavaFX 21 has no live color-scheme API (that needs JavaFX 22+).

## Testing

- Unit tests: JUnit 6, `mvn verify`. Fast, no UI, no network beyond 127.0.0.1, no keychain:
  - `bscode-core-agent`: the agent loop with scripted fake providers/tools (`Fakes`): tool calls,
    approvals, max steps, cancel, provider or tools removed mid-run (hot-swap).
  - `bscode-provider-openai`: the provider against a JDK `HttpServer` playing an OpenAI server (SSE
    parsing, request JSON, API key header, errors, cancel). The Metatype config is a `Proxy` that falls
    back to the declared defaults.
  - `bscode-ui-settings`: `ConfFiles` output is read back with FileInstall's own parser
    (`TypedProperties`, test dependency on the FileInstall jar).
  - `bscode-mcp-host`: a real SDK MCP server (`TestMcpServer`) in a child JVM over stdio, which starts a
    helper process like npx does (tool calls, approvals, token/env/folder, tool-list changes, the whole
    process tree stopped); a JDK `HttpServer` as a Streamable HTTP server (Bearer token).
  - `bscode-ui-kit`: themes, stylesheet rules (no `#hex` colors in `base.css`, every `-bs-*` color it
    uses is defined), WCAG contrast of every built-in theme and accent.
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
- Tests that store secrets write to the real OS keychain (service `bscode`). Clean up afterwards:
  `secret-tool search --all service bscode` should list nothing.

## Roadmap (next steps, in order)

1. ~~Settings page with Metatype forms + keychain secrets~~ (done 2026-12-14; macOS/Windows keychains untested;
   multi-value attributes are shown as one comma-separated text field).
2. ~~UI kit + themes (light, dark, Nord, Solarized Light, High Contrast; accent; text size)~~ (done 2026-12-14).
3. ~~`mcp.host` bundle (MCP Java SDK): one `ToolProvider` per configured MCP server~~ (done 2026-12-15; stdio,
   Streamable HTTP, legacy SSE; Windows untested; no OAuth yet, tokens only). Next: ready-made GitLab/Jira/
   Confluence entries, "always allow" in the approval dialog, connection status visible in the UI.
4. Conversation storage (SQLite).
5. Markdown and code blocks rendered as JavaFX nodes; selectable message text.
6. Plugin manager page + remote repository with signed bundles.
7. ~~Unit tests + API baselining~~ (done 2026-12-15; no UI tests yet). jpackage installers for each OS (JavaFX jars currently match the build OS only).
