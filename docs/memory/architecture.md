# Architecture and source map

Source-reading snapshot: 2026-12-19, commit `fa5a83f`.
Paths below are repository-relative; Java classes live under each module's `src/main/java`.

## Shape of the system

The Maven reactor has 90 modules, including translation fragments. Main packages use
`dev.bscode.<area>`; Maven group is `dev.bscode`; bundle symbolic names match artifact IDs.
`bscode-api` holds model, tool, agent, UI and secret contracts. Domain-specific APIs are separate
bundles. Infrastructure is shared through library bundles/services; feature plugins do not
import each other's implementation. README has the full module inventory.

| Area | Starting points |
|---|---|
| Boot and packaging | `bscode-launcher` → `Main`; `bscode-dist/pom.xml`, `bscode-dist/src/main/dist/` |
| Agent execution | `bscode-api` → `AgentRequest`, `AgentListener`, `ToolProvider`; `bscode-core-agent` → `AgentServiceImpl`, `AgentRunImpl` |
| Chat and projects | `bscode-ui-chat` → `ChatPage`, `ChatView`, `ApprovalDialog`, `ProjectPicker`, `GitBadge`, `ToolDiffs` |
| Workspace operations | `bscode-tools-workspace` → `WorkspaceTools`, `Workspace`, `FileTools`, `FileList`, `CommandRunner` |
| Models | `bscode-provider-kit` → `HttpModelProvider`, `StreamingCall`, `openai.ChatCompletionsProvider`; concrete `bscode-provider-*` modules |
| MCP and integrations | `bscode-mcp-api`, `bscode-mcp-host` → `McpServersImpl`, `McpServerConnection`; `bscode-integration-kit`, `bscode-integration-*`, `bscode-oauth*` |
| Network / endpoint status | `bscode-net-api`, `bscode-net`, `bscode-connection-api`; `bscode-rest` → `RestClient`, `RestConnection`, `CachedAuth`, `FactoryConfigs` |
| Repository features | `bscode-git-api`, `bscode-git`; `bscode-forge-api`, `bscode-forge` → `GitHubHost`, `GitLabHost`; `bscode-ui-repository` |
| Jira | `bscode-jira-api` → `JiraSite`; `bscode-jira`; `bscode-ui-tasks` |
| Persistence | `bscode-data-api`, `bscode-data-jdbc`, `bscode-data-sqlite`; `bscode-conversation-api` / `-store`, `bscode-project-api` / `-store` |
| Shared UI | `bscode-ui-kit`, `bscode-ui-shell`, `bscode-ui-markdown`, `bscode-diff`, `bscode-ui-diff` |
| Configuration / cross-cutting | `bscode-ui-settings`, `bscode-ui-connections`, `bscode-i18n`, translation fragments, `bscode-secret-keychain`, `bscode-logging`, `bscode-audit*`, `bscode-process` |
| Plugin management / packaging | `bscode-plugin-api`, `bscode-plugin-manager`, `bscode-ui-plugins`; `dev/package.py`, `dev/sign-plugin-repository.py`; `bscode-launcher/UserHome` |

## Startup and live configuration

`bscode.sh` puts JavaFX on the JPMS module path and launcher/Felix on the class path.
`StartupScreen` starts JavaFX and displays the animated launcher window while Felix initializes.
It uses the distribution's `artwork/` directory, which also supplies the shell and jpackage
icons. The splash dismisses when the main bscode stage shows, with a timeout for failed startup.
`Main` exports JavaFX's unqualified packages through the OSGi system bundle, installs core
`bundles/`, and starts Felix. Start levels: 1 = ConfigAdmin/FileInstall/Felix Log;
2 = language service; 3 = other bundles and plugins. Fragments are installed but not started.

FileInstall watches `conf/`; its plugin configuration adds a watcher for `plugins/`.
Settings forms come from Metatype; `ConfFiles` writes configuration files, which FileInstall
feeds into ConfigAdmin. Factory filenames are `<pid>-<name>.cfg`; factory PIDs must not contain `-`.
The distribution POM's `plugin.artifacts` decides which modules go in `plugins/` rather than
`bundles/`. Adding a Maven module alone does not make it part of the runnable application.

`bscode.home` is the distribution folder. `bscode.data` defaults to `~/.bscode`, containing
`osgi-cache/`, `db/`, `logs/`, and `audit/`. The OSGi cache is cleared at each launch;
configuration files and plugin jars remain the source of truth.

## Chat → model → tools

1. `ChatPage` tracks services; `ChatView` owns chat state and builds an `AgentRequest` from
   history, selected model, workspace, mode and instructions. Limits are 10 steps for ordinary
   chat and 60 for a project. A new chat starts in Ask mode.
2. Project instructions are read asynchronously from both root `AGENTS.md` and `CLAUDE.md`,
   in that order, each at most 64 KiB. This loader is not a recursive instruction-file resolver.
   `GitBadge.forModel` contributes repository context. Files are loaded when selecting a project.
3. `AgentServiceImpl` dynamically tracks providers/tools/approval handler and starts each run
   on a virtual thread. `AgentRunImpl` refreshes available tools each model step, forwards
   streaming text, appends assistant/tool messages and executes requested tools sequentially.
4. Plan mode filters non-read-only tools and also checks risk at execution. Ask requires
   approval for non-read-only calls; Accept edits skips approval for `EDIT` only. Calls requiring
   approval are denied when no handler exists. Previews can show a diff or a command.
5. Outcomes are completed, cancelled, max steps or failed. Provider removal wakes a pending
   model call; cancellation cancels its stream and interrupts the run. `ChatView` marshals
   callbacks onto FX, avoids updating a different conversation, and keeps a consistent message
   prefix after interrupted tool sequences.

`ApprovalDialog` is a separate service component from `ChatPage` to avoid a DS dependency cycle.
`ChatMessage` / `ChatResult.providerData` carries opaque per-provider continuation data through
the loop and storage. Preserve it when changing message handling; providers must also accept
messages originating from a different provider.

## Tools and external services

Workspace tools are offered only with a workspace: `read_file`, `list_files`, `search_files`,
`edit_file`, `write_file`, and optionally `run_command`. File tools resolve paths against the
real workspace and check link targets; writes reject the top-level `.git` path. Edits produce
unified diffs. `ToolDiffs` distinguishes a reported file edit from a command merely printing a diff.

`CommandRunner` launches bash/sh or cmd.exe with the project as its working directory, closed
stdin, inherited/proxy environment, bounded output, timeout and `ProcessWatch` cleanup.
This is a shell process, not an OS filesystem sandbox: file-tool confinement does not constrain it.

Providers extend the shared kit, register `ModelProvider` and `Connection`, and use
`NetworkService` for proxy/TLS settings. OpenAI/xAI/DeepSeek/Qwen use the OpenAI-compatible
client; Anthropic uses an SDK adapter; Gemini uses a dedicated REST implementation.

Agent integrations use MCP. `McpServers` lets integrations open remote servers through the
host; the host also supports configured stdio/HTTP servers. JSON supplier services come from
`bscode-mcp-json`. Process ownership/cleanup lives in `bscode-process`.

Jira and repository pages use native REST APIs, separately from agent MCP integrations.
`RestClient` retries GET only, invalidates cached auth on 401, and classifies request errors
separately from connection failures. Account token borrowing uses ConfigAdmin; an MCP OAuth
token is not treated as a general REST token. Forge borrowing checks matching hosts.

## Repository review flow

`RepositoryPage` / `RepositoryView` select a local repository and matching `CodeHost`.
`ChangeRequestsTab`, `BranchesTab`, and `IssuesTab` implement the views/actions.
`ReviewPrompt` sends numbered diffs (120,000-character diff budget, whole-file truncation).
`Review` invokes the agent in Plan mode with 30 steps. The local checkout may be on a different
branch from the reviewed diff. The user edits and posts the draft; generating it does not post it.

`LineComments` extracts valid `## Line comments` / `### path:LINE` entries, with negative
numbers identifying removed lines. Invalid targets remain prose. `DraftComment` tracks drafts;
`Suggestions` handles suggestion blocks. GitHub and GitLab differ in review/discussion APIs,
so changes to posting must cover both host implementations and tests.

## Storage and UI

`Databases` is bundle scoped. `JdbcDatabases` manages named pools/handles, `Migrator` applies
schemas, and `Transactions` owns commit/rollback. Nested transactions on the same pool/thread
are refused. `Pool.writeLock` serializes writes per pool to avoid SQLite read-to-write upgrade
failures; SQLite defaults include WAL. SQL portability is intended, but tests use SQLite.

`SqlConversationStore` stores messages, tool calls and provider data in `conversations.db`.
Its migrations currently cover initial tables, provider data, and workspace association.
Projects have their own database/service. UI references to stores are optional so chat can
continue without persistence.

Conversation search is implemented as a paged SQL query over title and message content, with
literal wildcard escaping and workspace filtering. It deliberately remains a substring search;
full-text indexing is still a possible later optimization.

Workspace edits carry a run id through `ToolContext`. `WorkspaceHistory` records the original
and final UTF-8 file contents for a bounded number of runs, and exposes `RunEdits` to the chat.
Undo is whole-run and preflighted: if any tracked file no longer matches the agent's final
content, nothing in that run is restored. History is process-local and disappears on bundle
shutdown; commands are not undoable.

`bscode-plugin-manager` owns validation and writes only the configured `plugins/` directory;
FileInstall remains the component that loads/unloads bundles. Local JARs are inspected for
identity/version, core bundle IDs are protected, upgrades cannot downgrade, and writes are
staged before an atomic move. Signed repositories require an HTTPS URL and Ed25519 public key;
the signed catalog and each signed JAR are checked, including bundle identity and version.
`bscode-ui-plugins` exposes local and repository actions asynchronously with confirmations.

`dev/package.py` stages only the launcher/Felix jars as jpackage input and carries OSGi bundles,
plugins, configuration and JavaFX as application content. `bscode.packaged=true` makes the
launcher seed editable `conf/` and `plugins/` once under `<data>/app`; later launches preserve
user edits/removals. The script selects Linux, Windows or macOS package formats based on the
host; native installers must be built on their target OS.

The shell displays `UiContribution` services. Its manually registered `Navigator` avoids a
service cycle. The Files page (`bscode-ui-files`) accepts a `folder` navigation argument
from the chat project menu and also opens folders independently. `ProjectFiles` owns
the UTF-8 and filesystem rules. The shell consults `CloseGuard` on open views before
closing the main window so a hidden editor can protect unsaved work.

Pages consume the navigator optionally/dynamically. Shared `Fx`, `Ui`, `Styles`, `Dialogs`,
`Texts` and `Errors` live in the UI kit. Markdown renders as JavaFX nodes (no WebView), and
pictures remain links rather than automatic network fetches.
