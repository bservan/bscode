# bscode

A cross-platform desktop AI client: chat, agent mode with tools, local or remote models,
and plugins you can install, update or remove while the app runs.

- **Chat** with any model: local runtimes, servers on your network, or the cloud (Claude, Gemini, Grok,
  DeepSeek, Qwen, anything OpenAI-compatible). Answers render as Markdown; conversations are saved.
- **Projects:** choose a folder and the agent works in it like a coding agent: it reads, searches and
  edits files and runs commands. You decide how freely: ask before each change (with its diff), accept
  edits, or plan (read only). In a git repository it knows the branch and changes.
- **Repository page:** the project's pull or merge requests on GitHub or GitLab, with their discussion
  and diff, branches and issues. Review a pull request with the agent: it drafts the review and comments
  on lines; you edit, add your own line comments and post.
- **Tasks page:** your Jira issues (Cloud or Data Center): details, comments, status changes.
- **Tools from MCP servers** (local or remote), with ready-made integrations for GitHub, GitLab and
  Atlassian, and an approval for every action that changes something.
- **Conversation search** across saved titles and messages, scoped to the current project.
- **Undo** for a run's tracked file edits when the files have not changed since that run.
- **Plugin manager** for local JARs and verified HTTPS repositories with signed bundles.

Java 21 · OSGi (Apache Felix) · Declarative Services · JavaFX · Maven + bnd

Open **Files → Open folder** to browse a project, or choose **Explore project files** in
the chat project menu. Double-click a file or press Enter to open a tab. Use Ctrl+S
(Cmd+S on macOS) to save and Ctrl+F / Cmd+F to find text. New files and folders are
created inside the selected folder. Reload reads the latest copy from disk.
The editor supports UTF-8 text up to 4 MiB with consistent line endings.

## Build and run

```sh
mvn clean verify                           # build, unit tests, API baselining
bscode-dist/target/bscode/bscode.sh        # Windows: bscode.cmd
python3 dev/package.py                     # native package for this build OS (Linux: .deb by default)
mvn clean verify -Pcoverage                # the same, plus one test coverage report for all modules
python3 dev/coverage.py                    # coverage per module (report: bscode-coverage/target/site/jacoco-aggregate)
```

`verify` also runs API baselining: the build fails when an API package changes without the right
`@Version` bump (the report is in `<module>/target/baseline/`). It compares with the last release,
which `python3 dev/install-baseline.py` builds from its tag into the local Maven repository (CI does
this on every build); without one the check is skipped.

By default it talks to Ollama on `http://localhost:11434/v1`. To use other servers, see `conf/` below.

## Layout of the built app

```
bscode/
  lib/            launcher + Felix framework (class path), lib/javafx (module path)
  bundles/        core bundles, started at launch
  plugins/        hot-swappable plugins: drop a jar in to install, replace to update, delete to remove
  conf/           .cfg files loaded into Config Admin; edits apply live
~/.bscode/        per-user data (OSGi cache)
```

### Projects, repositories and tasks

In the chat, the project menu (left of the model list) opens a folder; the mode next to the send button
says how freely the agent may act there. The branch badge beside the menu opens the **Repository** page.
It needs an account for the repository's host: **Settings → GitHub (repository pages)** or **GitLab
(repository pages)**, with a personal access token (or none, when the GitHub/GitLab integration for the
same host has one). For **Tasks**, add a site in **Settings → Jira**: the Atlassian email and an API token
for Cloud (or the Atlassian integration's), a personal access token for Data Center.

### Adding a model server

Cloud models have their own entries in Settings: **Claude (Anthropic)**, **Gemini (Google)**,
**Grok (xAI)**, **DeepSeek** and **Qwen (Alibaba Cloud)**. Paste an API key and save; the models
appear in the chat's model list.

For anything else, open **Settings → OpenAI-compatible model provider → Add…**, or copy a file in `conf/` to
`dev.bscode.provider.openai-<name>.cfg`. Any server that speaks the OpenAI chat completions API works:
OpenAI, Ollama, LM Studio, vLLM, llama.cpp server, or a gateway on your network.

API keys never go into `.cfg` files. Settings stores a key you type in the OS keychain
(macOS Keychain, Windows Credential Manager, Secret Service on Linux via `secret-tool`) and writes
only a reference (`secret:…`). You can also write `env:NAME` to read it from an environment variable.

## Modules

| Module | Kind | What it does |
|---|---|---|
| `bscode-api` | core bundle | Service interfaces: `model`, `tool`, `agent`, `ui`, `secret`. Each package is semantically versioned. |
| `bscode-ui-kit` | core bundle | UI components (buttons, text styles, cards, badges, icons, switch, dialogs) and the theme system |
| `bscode-i18n` | library bundle | `Messages` (each bundle's texts from `OSGI-INF/l10n/bundle*.properties`) and the language setting |
| `<bundle>-i18n` | fragments | Turkish, German, French and Spanish texts of their host bundle, attached to it at run time |
| `bscode-logging` | library bundle | One log for everything: SLF4J (it exports `org.slf4j`), `java.util.logging`, `System.Logger` and the OSGi Log Service, to the console and `<data>/logs/bscode.log` |
| `bscode-audit-api` | library bundle | `AuditLog` service and `AuditEvent`: how bundles report security-relevant actions |
| `bscode-audit` | core bundle | Writes the audit log (`<data>/audit/audit-<date>.jsonl`, hash-chained); records settings and plugin changes itself |
| `bscode-data-api` | library bundle | Data access: `Databases` → `Database` → `Session` transactions, `Schema`/`Migration`, `Row`, `Page` |
| `bscode-data-jdbc` | library bundle | `Databases` over any JDBC driver's OSGi `DataSourceFactory`: connection pools, transactions, migrations |
| `bscode-data-sqlite` | library bundle | The SQLite driver as a `DataSourceFactory`: one file per database in `<data>/db/` |
| `bscode-conversation-api` | library bundle | `ConversationStore` service and the records it exchanges |
| `bscode-conversation-store` | core bundle | Keeps conversations in the `conversations` database |
| `bscode-plugin-api`, `bscode-plugin-manager` | library, core bundle | Validates, installs and removes local plugins; verifies signed remote catalogs and bundles |
| `bscode-ui-plugins` | core bundle | Plugin manager page for local plugins and signed repositories |
| `bscode-process` | library bundle | Command-line splitting, stopping a whole process tree, watching what a process starts (`ProcessWatch`), opening web links in the browser (`Browser`) |
| `bscode-net-api` | library bundle | `NetworkService` (proxy, trusted certificates, connect timeout) and HTTP helpers: retries, server-sent events, status errors |
| `bscode-net` | library bundle | The `NetworkService` and Settings → Network: system/none/manual proxy, the OS's certificates and extra files |
| `bscode-connection-api` | library bundle | `Connection`: a configured endpoint's status, test and resources (models, tools), and a link to its settings |
| `bscode-mcp-json` | library bundle | JSON mapper and schema validator services for the MCP Java SDK |
| `bscode-mcp-host` | plugin | Connects to MCP servers (local programs over stdio, remote servers over HTTP) and offers their tools to the agent |
| `bscode-core-agent` | core bundle | `AgentService`: the model → tools → model loop, approvals, cancellation |
| `bscode-ui-shell` | core bundle | Main window; shows every `UiContribution` service in the navigation |
| `bscode-ui-markdown` | library bundle | `MarkdownView`: Markdown as JavaFX nodes (headings, lists, code blocks with copy, tables, task lists, links), streaming, selectable text. On commonmark-java, deployed as its own bundles |
| `bscode-ui-chat` | core bundle | Chat page with the saved conversations, answers shown as Markdown, and the tool-approval dialog |
| `bscode-ui-settings` | core bundle | Settings page: forms generated from each bundle's Metatype; writes `conf/*.cfg` |
| `bscode-ui-connections` | core bundle | Connections page: every model server and MCP server with its status, Test, models or tools, and its settings |
| `bscode-secret-keychain` | core bundle | `SecretStore` backed by the OS keychain (registered only if one exists) |
| `bscode-provider-kit` | library bundle | What model providers build on: `HttpModelProvider` (models, connection status, API key, proxy headers), `StreamingCall`, and an OpenAI chat-completions client (`kit.openai`) |
| `bscode-kotlin`, `bscode-anthropic-sdk` | library bundles | The Kotlin runtime and the Anthropic Java SDK, repackaged as bundles (neither is one) |
| `bscode-provider-openai` | plugin | `ModelProvider` for OpenAI-compatible servers (one per factory config) |
| `bscode-provider-anthropic` | plugin | Claude, on the official Anthropic Java SDK; thinking kept across tool calls |
| `bscode-provider-gemini` | plugin | Gemini over its own REST API (hand-written); thought signatures kept across tool calls |
| `bscode-provider-xai`, `-deepseek`, `-qwen` | plugins | Grok, DeepSeek and Qwen, on the kit's OpenAI client (Qwen: region setting) |
| `bscode-tools-basic` | plugin | `ToolProvider` with `get_current_time` |
| `bscode-diff` | library bundle | Line diffs: compute (Myers), format and parse unified diffs |
| `bscode-ui-diff` | library bundle | `DiffView`: line diffs as JavaFX nodes (numbers, added and removed lines, hunks), lines that can be clicked and get comments under them |
| `bscode-project-api`, `bscode-project-store` | library, core bundle | `ProjectStore`: the project folders the agent works in, kept in the `projects` database |
| `bscode-tools-workspace` | plugin | The agent's tools in a project folder: read, list, search, edit and write files (never outside it) and run commands |
| `bscode-git-api`, `bscode-git` | library bundles | `GitService`: a folder's branch, upstream, changes and remotes, read with the git program (never written) |
| `bscode-rest` | library bundle | `RestClient` for JSON services with a token: retries for reads only, sign-in cached and dropped on 401, errors in the service's words, a `Connection` kept current |
| `bscode-jira-api`, `bscode-jira` | library bundle, plugin | `JiraSite`: Jira Cloud or Data Center over REST (search, details, transitions, comments) |
| `bscode-ui-tasks` | plugin | Tasks page: your Jira issues, their details and comments, status changes |
| `bscode-forge-api`, `bscode-forge` | library bundle, plugin | `CodeHost`: GitHub (and Enterprise) and GitLab over REST: pull/merge requests, their changes and line comments, reviews, branches, issues |
| `bscode-ui-repository` | plugin | Repository page: the project's pull requests (with an agent-drafted review and line comments), branches and issues |
| `bscode-mcp-api` | library bundle | `McpServers`: plugins hand remote MCP servers to the MCP host |
| `bscode-oauth-api`, `bscode-oauth` | library bundles | OAuth 2.1 sign-in through the browser for plugins: discovery, client registration, PKCE, refresh |
| `bscode-integration-kit` | library bundle | What integrations share: a remote MCP server opened through the host, signed in with OAuth or a token |
| `bscode-integration-github`, `-gitlab`, `-atlassian` | plugins | The GitHub, GitLab and Atlassian (Jira, Confluence) MCP servers for the agent |
| `bscode-launcher` | plain jar | Starts Felix, exports JavaFX packages, installs `bundles/` |
| `bscode-dist` | assembly | Builds the runnable folder above |

### Packaging

After `mvn clean verify`, run `python3 dev/package.py`. The script builds an app image or the
native installer supported by the host operating system (`deb`/`rpm` on Linux, `msi`/`exe` on
Windows, `dmg`/`pkg` on macOS). Packaged launches keep editable configuration and plugins under
the user's bscode data directory. Build a native installer on its target OS.

### CI and releases

GitHub Actions (`.github/workflows/ci.yml`) builds and tests every push to `main` and every pull
request on Linux, Windows and macOS; the Linux run also checks API versions against the last release
and attaches the coverage report (summary on the run's page).

To release, on an up-to-date `main` with the changes listed under `[Unreleased]` in
`docs/CHANGELOG.md`:

```sh
python3 dev/release.py prepare 1.0.0       # version 1.0.0, changelog, commit, tag v1.0.0, then 1.1.0-SNAPSHOT
git push origin main v1.0.0                # after checking the two commits
```

A release may skip ahead of the current snapshot (from `0.2.0-SNAPSHOT` to `1.0.0`). Versions start at
1.0: jpackage refuses to build a macOS app whose version starts with 0.

Pushing the tag starts `.github/workflows/release.yml`: each OS builds its installers (`.deb` and
`.rpm`, `.msi`, `.dmg` for Apple silicon), and a draft GitHub release collects them with
`SHA256SUMS` and the version's changelog entries. Publish the draft after checking it. The
installers are not code-signed yet, so Windows SmartScreen and macOS Gatekeeper warn about them.

## Rules for bundles (hot-swap)

1. Depend only on `bscode-api` (and `bscode-ui-kit` for UI), never on another plugin's code.
2. Use DS references with `policy = DYNAMIC`. Any service can disappear at any time.
3. On `@Deactivate`, stop everything: cancel streams, kill child processes, release UI nodes.
   Anything left running keeps the old bundle in memory.
4. Never block the FX thread. Never call `ModelProvider.listModels()` or `ToolProvider.invoke()` on it.
5. Embed third-party SDKs privately in a plugin unless they are shared library bundles (e.g. Jackson).
6. Describe settings with Metatype annotations; secrets are `PASSWORD` attributes holding a reference.
7. Build UI from `bscode-ui-kit` components and style classes; never hard-code colors.

## MCP servers

Add a server in Settings → MCP server, or put a file `conf/dev.bscode.mcp.server-<name>.cfg` (see the
`.example` file in `conf/`):

- **Local program (stdio):** a command line such as `npx -y @modelcontextprotocol/server-everything`.
  A token can be passed in an environment variable (`tokenEnvVar`). Stopping the server also stops
  every process it started.
- **Remote server:** a URL using Streamable HTTP (or the legacy HTTP+SSE). The token is sent as
  `Authorization: Bearer …` or in another header (`tokenHeader`).

Tokens are kept in the keychain (or come from `env:NAME`). Tools appear as `<name>__<tool>`. By default
every MCP tool call needs approval; you can let tools the server marks read-only run without asking.

## Themes

Light, Dark, Nord, Solarized Light, High Contrast, or System (follows the OS light/dark setting),
plus an accent color and a text size: Settings → Appearance, or the toggle at the bottom of the sidebar.
Plugins can add themes by registering a `dev.bscode.ui.kit.theme.Theme` service.

## License

bscode is licensed under the [Apache License, Version 2.0](LICENSE). Installers also contain third-party
software (libraries, JavaFX and an OpenJDK runtime) under their own licenses; each installer lists them in
`THIRD-PARTY-NOTICES.md`.
