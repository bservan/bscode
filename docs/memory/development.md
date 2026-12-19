# Development guide

Recorded from repository sources and existing project notes on 2026-12-19.

## Build and validation

Use JDK 21 and Maven; there is no Maven wrapper in this snapshot. Dependency/plugin versions
are centralized in root `pom.xml`. Maven + bnd generates bundle manifests and DS metadata.

```sh
# Full build, JUnit tests, configured API baselines, runnable distribution
mvn clean verify

# An affected module and its reactor dependencies (replace module as needed)
mvn -pl bscode-core-agent -am verify

# Populate the local Maven repository for later isolated module builds
mvn clean install

# Launch after building
bscode-dist/target/bscode/bscode.sh
```

Use `verify`/`install` for reactor builds involving shared test-jars (provider kit and i18n).
Bare `test` does not reach the package phase that attaches them. If selecting one test with
`-Dtest=...` across `-am`, upstream modules may need `-Dsurefire.failIfNoSpecifiedTests=false`.
Do not skip unrelated failing tests without investigating/reporting them.

API baseline checks are configured in participating modules and skip a missing prior release
with a warning. A successful baseline before the first release is not compatibility proof.
IDE compilation into `target/classes` can leave broken classes that look current to Maven;
use a clean build when this is suspected. Build output under `target/` is generated/ignored.

## Test map

JUnit 6 tests are mostly plain Java, without a running Felix framework or JavaFX display.
They use fake services, loopback HTTP servers, temporary files, real SQLite and child processes.
Do not infer desktop rendering or real vendor interoperability from those tests.

| Change | Useful existing tests / patterns |
|---|---|
| Agent modes, cancellation, hot-swap | `bscode-core-agent`: `AgentServiceImplTest`, `AgentModesTest`, `Fakes` |
| Providers / HTTP | `bscode-provider-kit` test-jar: `FakeServer`, `DirectNetwork`, `Configs`, `Answer`; provider-specific tests |
| Workspace edits / processes | `WorkspaceToolsTest`; `bscode-process` process-tree/watch tests |
| Database / migrations | `bscode-data-jdbc` tests and conversation/project store tests on real SQLite |
| REST / repositories | `RestClientTest`; `GitHubHostTest`, `GitLabHostTest`, `LendersTest` |
| Agent review formatting | `ReviewPromptTest`, `LineCommentsTest`, `SuggestionsTest` |
| Translations | Host `MessagesTest` and fragment translation tests using `bscode-i18n` test-jar |
| Settings files | `bscode-ui-settings` tests parse generated files with FileInstall's parser |
| UI helpers | Theme/contrast, Markdown model/selection, diff-row and chat `ToolDiffs` tests; rendering checked manually |
| MCP | `bscode-mcp-host` tests launch `TestMcpServer` in a child JVM and use loopback HTTP |

Manual testing: copy the built distribution, then launch the copy with
`BSCODE_JAVA_OPTS=-Dbscode.data=<temporary-directory>`. The user may be running the original
`bscode-dist/target/bscode`; do not overwrite its runtime configuration for a test or kill
processes by name/pattern. Stop only owned test process IDs. `CLAUDE.md` has the nested-X-server
recipe for isolated UI interaction. Real keychain tests require cleanup of the test entries.

`dev/fake-openai-server.py` supports manual model/tool tests on loopback; its `/call` command
selects a tool. The MCP test server can be launched from the test classpath without downloading
an npm/PyPI server. Existing project guidance asks before running downloaded servers via npx/uvx.

## Change conventions

- Follow existing Java formatting, records, package layout and DS annotation patterns.
- Keep API changes small; exported packages have semantic `@Version` annotations.
  Adding a method to a consumer-implemented interface can require a major version bump;
  provider-implemented interfaces have different compatibility rules.
- New modules need root `<modules>`, dependency management, and distribution wiring. Plugins
  and their fragments also need `plugin.artifacts`; verify actual OSGi imports/exports.
- Keep one DS lifecycle method named `activate`; test setup helpers should use another name.
  SCR records method names, so overloaded activation methods can select the wrong method.
- Network clients use `NetworkService`, including proxy headers for each request and proxy
  environment for child processes. Do not add a JDK `Authenticator` to solve proxy auth;
  existing handling deliberately preserves ordinary server 401 responses.
- Settings PIDs start with `dev.bscode.`. Password attributes hold secret references,
  resolved with `SecretRefs` off FX; `SecretStore` can be absent.
- Human-facing text goes in `OSGI-INF/l10n/bundle.properties` and the host's `-i18n` fragment
  for `tr`, `de`, `fr`, `es` (`bscode-i18n-l10n` is the naming exception). Properties use ASCII
  with Unicode escapes; `MessageFormat` apostrophes need doubling or a Unicode apostrophe.
  Keep dynamic message-key prefixes visible to `TranslationCheck`.
- Bind live UI text with `Texts`; dispose subscriptions. Do not change the JVM default locale.
  Use theme `-bs-*` colors, owned dialogs, and `Errors.describe` for human-readable errors.
- For data changes, add migrations; use portable SQL, UUID strings, epoch-millisecond times
  and enum names. Feature code should use its store service rather than another feature's DB.
- Use `GitService` for application repository reads. Existing git invocations disable
  `core.fsmonitor`; remote display/storage uses sanitized `GitRemote` values.
- Audit via the optional service without breaking the caller; do not add secret values or
  conversational content to audit details. Preserve cancellation and deactivation cleanup.

## Packaging and lifecycle traps

- JavaFX belongs on the module path, not in OSGi. `Fx.startToolkit()` tolerates restarts;
  `Platform.setImplicitExit(false)` lets bundles restart without losing the toolkit.
- `bscode-logging` exports SLF4J itself. Do not deploy a second `slf4j-api` bundle.
- MCP uses the classic SDK client API and JSON supplier services from `bscode-mcp-json`.
  `SdkProcess` relies on an SDK private field; its compatibility test and version range matter.
- Kotlin and the Anthropic SDK are repackaged in their own library bundles. Upgrade those
  versions together with the SDK's dependency requirements, checking distribution contents.
- Descendants can be reparented when a launcher dies: preserve `ProcessWatch`, not merely a
  one-time process-tree lookup at shutdown.
- Markdown selection depends on Text-only `TextFlow` children and post-layout geometry.
  Read the detailed `CLAUDE.md` gotcha before changing selection/rendering.
