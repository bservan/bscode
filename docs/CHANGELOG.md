# Changelog

All notable changes to bscode are listed here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/). API packages are versioned separately with `@Version`
(see `CLAUDE.md`).

The tag `v0.1.0` marks the API baseline only: no release was published for it (jpackage can't build a macOS
app whose version starts with 0), so its changes are listed under the first release.

## [Unreleased]

## [1.0.0] - 2026-12-22

### Added

- Continuous integration: GitHub Actions builds and tests every push to `main` and every pull request on
  Linux, Windows and macOS (the optional plugins too, when present).
- Releases: `dev/release.py prepare <version>` sets the version, moves the `[Unreleased]` changelog entries
  under it, commits, tags and starts the next version. A pushed tag builds the installers on each OS
  (`.deb`, `.rpm`, `.msi`, `.dmg`) and drafts a GitHub release with them, checksums and the changelog entries.
  `dev/package.py` takes its default version from the POM.
- API baselining now has something to compare with: `dev/install-baseline.py` installs the last release's API
  bundles from its tag into the local Maven repository (CI runs it before every Linux build).
- Test coverage: `mvn verify -Pcoverage` runs every module's tests with JaCoCo, and `bscode-coverage` combines
  them into one report of bscode's own classes; `dev/coverage.py` prints it per module. CI shows the totals
  and keeps the report.
- Linux installers recommend secret-tool, which keeps secrets in the keyring: the `.deb` recommends
  `libsecret-tools`, the `.rpm` the file `/usr/bin/secret-tool`. apt and dnf install it by default; it can
  be left out (then secrets come from `env:NAME` only).
- Tasks page: a project picker (the search is limited to that project); a Queries menu with built-in
  searches (assigned to me, reported, watched, recently updated or created, unassigned, current sprint),
  the filters starred in Jira, and queries saved in bscode per site (Save…, delete); JQL completion
  while typing (fields, the field's own operators, keywords such as `DESC` only where they fit,
  functions of the field's type, and values from Jira), with Ctrl+Space to ask for it.
  `bscode-jira-api` 1.1: `projects()`, `favouriteFilters()`, `jqlReference()`, `jqlValues()`.
- bscode is licensed under the Apache License, Version 2.0 (`LICENSE`, `NOTICE`). Installers carry the
  licenses and notices of everything they ship (`THIRD-PARTY-NOTICES.md` and `third-party/`, made by
  `dev/third_party.py` from `dev/packaging/third-party.json`, which every third-party jar must be in);
  the bundled Java runtime keeps its own `legal/` folder.
- A desktop and window icon and an animated startup screen that closes when the main window opens.

- Files page with a project tree, new files and folders, tabbed UTF-8 editing, find next,
  keyboard save, unsaved-change prompts and checks for external modifications.

- Conversation search in the history panel, project-scoped and paged across titles and message text.
- A conservative Undo action for the file edits of agent runs. Each press undoes the most recent run
  that still has edits, so pressing again goes back one more run; files the run created are deleted,
  and so are the folders it created when nothing else was put in them. It restores only when every
  tracked file still contains the agent's final content; commands are not undoable. The next request
  tells the model its earlier file results no longer hold (the conversation itself gets no message).
- Plugin manager bundles and page: local JAR install/update/removal, plus HTTPS Ed25519-signed
  repository catalogs and bundle downloads. FileInstall remains responsible for loading plugins.
  Plugins are listed by name ("Integration · GitHub", never the bundle name), without their
  translation packs, which are removed together with their plugin; the list follows each plugin's
  state as it loads. A jar in `plugins/` that isn't a plugin is skipped (and logged) instead of
  hiding the others. Signed catalogs may name their plugins (`dev/sign-plugin-repository.py` writes
  each jar's name). Plugins that ship with the app are marked "Built in" and can be updated but not
  removed (the distribution lists them in `lib/shipped-plugins.txt`). `dev.bscode.plugin` 1.1
  (`Plugin.host`, `Plugin.shipped`, `PluginRelease.name`).
- `dev/package.py` for jpackage app images and native installers on the target OS. Packaged apps
  run from a per-user copy of their configuration and plugin folders (`<data>/app`), brought up to
  date on every upgrade: shipped plugins are replaced (unless the user installed a newer version),
  plugins no longer shipped are removed, new default settings are added, and the user's own settings
  and plugins are kept. The package carries its own trimmed Java runtime (the modules and languages
  bscode uses, without Java Sound), no start scripts, and a menu entry that docks match to its
  windows (`StartupWMClass=bscode`); the package names its maintainer, homepage and
  license.

- Desktop AI client on Java 21, Apache Felix (OSGi) and JavaFX. Every ability is a bundle that can be
  installed, updated or removed while the app runs (drop jars into `plugins/`).
- API bundle (`bscode-api`) with versioned contracts for model providers, tools, the agent, secrets and
  UI pages.
- Agent mode: the model can call tools over several steps. Tools that are not read-only need the
  user's approval. Runs can be cancelled, and survive plugins being removed mid-run.
- OpenAI-compatible model provider with streaming. Works with Ollama, LM Studio, vLLM, OpenAI and
  servers on the local network; one instance per configuration file.
- Model providers for Claude (Anthropic, on the official Java SDK), Gemini (Google), Grok (xAI),
  DeepSeek and Qwen (Alibaba Cloud, with a region setting), each a plugin with its own settings page and
  Connections card. Thinking that a model must see again (Claude's thinking blocks, Gemini's thought
  signatures, DeepSeek's reasoning) is kept with the answer, saved with the conversation and sent back
  in the tool loop. A missing or wrong key shows as "sign-in failed" without anything being sent.
- Answers are shown as formatted Markdown instead of raw text: headings, bold, italic, strikethrough,
  inline code, lists (nested, numbered, task lists), quotes, tables, rules, links and code blocks with
  a copy button. Long answers stay smooth while they stream in. Text in messages can be selected with
  the mouse (double click: a word, triple click: a paragraph) and copied with Ctrl+C or the context
  menu (selection, all text, or the original Markdown). Links open in the browser (web and mail links
  only); pictures are shown as links and never downloaded (`bscode-ui-markdown`).
- Provider kit (`bscode-provider-kit`): the shared base for model providers (model list, connection
  status, API key, proxy, retries, streaming, cancel, an OpenAI chat-completions client).
- Example tool `get_current_time`.
- Settings page, built from each plugin's own settings description. Settings are saved as `.cfg` files
  in `conf/`; files edited by hand work too.
- API keys and tokens are kept in the OS keychain (Linux Secret Service; macOS Keychain and Windows
  Credential Manager are written but not tested yet), or read from environment variables (`env:NAME`).
  Configuration files only ever hold a reference.
- UI kit bundle (`bscode-ui-kit`): buttons, text styles, cards, badges, icons, an on/off switch and
  dialogs that always open on top of the main window.
- Themes: Light, Dark, Nord, Solarized Light, High Contrast and System (follows the OS light/dark
  setting), plus seven accent colors and four text sizes. Changes apply immediately. Plugins can add
  their own themes.
- Redesigned main window, chat page (message bubbles, tool cards, suggested prompts) and settings page.
- MCP host plugin (`bscode-mcp-host`): connects to MCP servers and offers their tools to the agent. Local
  programs (stdio) and remote servers (Streamable HTTP, legacy HTTP+SSE); access tokens from the
  keychain, sent as a header or passed in an environment variable. Tools are named `<server>__<tool>`
  and need approval unless you trust the server's read-only marks. Tools the server adds later
  appear without a restart. Changing a server's settings or stopping the plugin stops the server and
  every process it started. Built on the MCP Java SDK 2.2.1, which runs as its own bundles.
- Logging bundle (`bscode-logging`): SLF4J, `java.util.logging`, `System.Logger` and OSGi log messages
  all go to the console and to `logs/bscode.log` in the data folder (rotated by size). The level, per
  component levels, console and file output are set in Settings → Logging.
- Audit log (`bscode-audit-api`, `bscode-audit`): a tamper-evident record of tool calls and how they
  were approved, keychain access (which key, by which bundle; never the secret), settings and plugin
  changes, which model answered (never prompts or answers) and MCP server connections. Daily JSON Lines
  files in `audit/` in the data folder; each line carries the hash of the one before, so changed,
  removed or reordered lines are detected at start-up. Kept 90 days by default (Settings → Audit log).
- Reusable library bundles split out of the MCP host: `bscode-process` (command lines, stopping process
  trees) and `bscode-mcp-json` (JSON for the MCP SDK).
- Conversations are saved as they go (titled from the first message) and listed beside the chat,
  newest first; open one to continue it, rename or delete it from its context menu. Without the
  storage bundles the chat still works, it just doesn't save.
- Data layer for plugins: each bundle gets its own database with versioned schema migrations,
  transactions and pooled connections (`bscode-data-api`, `bscode-data-jdbc`). SQLite by default
  (`<data>/db/<name>.db`, `bscode-data-sqlite`); another JDBC driver can be plugged in.
- Network settings (Settings → Network): the system's proxy settings (or the `https_proxy`/`no_proxy`
  variables), no proxy, or a manual HTTP proxy, with addresses that connect directly; local addresses
  never use a proxy. Trusts the operating system's certificates (where companies add their own) and
  extra certificate files, besides Java's. Proxies that ask for a user name and password: set them in
  Settings → Network (the password is kept in the keychain) or in the `https_proxy` URL; they are sent
  to the proxy only. Model servers and MCP servers use all this, MCP servers started as programs get the
  proxy variables, and a change applies at once (`bscode-net-api`, `bscode-net`).
- Model servers retry when busy or unreachable (HTTP 408, 409, 429, 5xx; `retry-after` is honoured)
  before an answer starts streaming.
- Connections page: every model server and MCP server with its status (connected, sign-in failed,
  unreachable, certificate not trusted…), a hint on what to check, its models or tools, and Test /
  Test all. Unchecked connections are tested when the page opens; Settings opens on the right entry.
  Plugins add their endpoints by registering a `Connection` (`bscode-connection-api`).
- Languages: English, Turkish, German, French and Spanish, for the UI, the Settings forms and the logs
  (Settings → Language, or the system language; changes apply immediately, an open chat is kept). Each bundle's
  translations are in its own `<bundle>-i18n` fragment, which can be added, updated or removed while
  the app runs. Text sent to the model stays in English.
- Unit tests (JUnit 6) for the API, the agent loop, every model provider (against local fake servers), settings files,
  themes, the MCP host, logging, the audit log and the keychain service.
- Projects: choose a folder in the chat's project menu and the agent works in it, like a coding
  agent. It can read, list (following `.gitignore`), search, edit and write the files there (never
  outside the folder, nor in `.git`) and run commands with a time limit. Every chat chooses how freely
  it acts: Ask before changes (the default; each edit shows its diff, each command its command line),
  Accept edits (file changes run without asking, commands still ask) or Plan (read only). Tool cards
  show the diff of each change, and a summary lists the files a run changed. The project's `AGENTS.md`
  or `CLAUDE.md` is passed to the model. Recent projects are remembered, and each project has its own
  list of chats (`bscode-project-api`, `bscode-project-store`, `bscode-tools-workspace`).
- Git awareness: in a project that is a git repository, the chat shows the branch, changed files and
  commits to push or pull (details and remotes in its tooltip), and the agent is told the same.
  bscode only reads repositories, never takes git's lock, and doesn't run programs a repository's
  configuration names (`bscode-git-api`, `bscode-git`).
- Tasks page: the Jira issues assigned to you (or any JQL search), with their description, comments
  and status; change an issue's status along its workflow, comment on it, or open it in the browser.
  Works with Jira Cloud (Atlassian email + API token, or the Atlassian integration's when it signs in with
  an API token) and Jira Data Center or Server (personal access token), over their REST APIs. Each site
  has its own settings and Connections card; a refused sign-in says where to fix it (`bscode-jira-api`,
  `bscode-jira`, `bscode-ui-tasks`).
- Repository page: for a project whose git remote is on GitHub (or GitHub Enterprise) or GitLab, its
  pull or merge requests (description, comments and reviews, the changed files as a diff), branches
  (default, protected, the one checked out) and issues. Review a pull request with the agent: it reads
  the changes, and the project's code if it needs to, without changing anything, and drafts a review that
  you edit and post as a comment, approval or change request (after a confirmation). Comments on lines:
  those already posted show under their lines in the diff; click a line to add one, and the agent
  suggests its own on the lines it means. They are posted with the review. Accounts are set up in
  Settings (a token, or the GitHub/GitLab integration's); the page offers to add one when a repository's
  host has none. Clicking the chat's git badge opens it (`bscode-forge-api`, `bscode-forge`,
  `bscode-ui-repository`, on the new REST library `bscode-rest`, which the Jira plugin now uses too).
- Repository page: reply in a thread of line comments; suggest a change on a line (a `suggestion` block
  the author applies with one click; the agent may write them too, and posted ones show as "Suggested
  change"); merge an open pull/merge request (merge commit, squash, or rebase on GitHub) after a
  confirmation; open new issues and pull/merge requests (branches offered, draft option). `CodeHost`
  1.1 (`reply`, `merge`, `createChangeRequest`, `createIssue`), `RestClient.put`.
- Tab panes follow the theme (an accent line under the chosen tab).
- The main window's navigation is a narrow bar of page icons (their names in tooltips, the page shown
  marked by an accent line), with the light/dark switch at the bottom: the pages get the room the
  labelled sidebar took. The chat's Conversations panel can be closed (its × button, the panel button
  in the chat's top bar, or Ctrl+B / Cmd+B).
- Settings no longer shows which plugin (bundle) an entry comes from; the GitHub, GitLab and Atlassian
  integrations' entries are named "… (agent tools)" to tell them apart from the repository pages' accounts.
- Errors are shown in plain words, never as a Java class name: "Couldn't connect to the server." instead
  of "ConnectException" (Connections, chat, repository, tasks and settings pages; `Errors` in the UI kit).
- Diff view (`bscode-ui-diff`, on the `bscode-diff` library): line numbers, added and removed lines,
  hunks, several files, in the theme's colors; the context menu copies the diff.
- Integrations with GitHub, GitLab and Atlassian Cloud (Jira, Confluence) through their MCP servers,
  with tokens or OAuth sign-in (discovery, client registration, PKCE, refresh), each a plugin with its
  own Connections card and Sign in / Sign out (`bscode-integration-*`, `bscode-oauth`).
- API baselining in the build: once a release exists, changing an API without the matching version
  bump fails the build.

### Fixed

- Files page: a project opened through another form of its folder's path (a link above it, such as macOS's
  `/var` → `/private/var`, or a Windows short name like `RUNNER~1`) refused every file as outside the project.
- Agent workspace tools: an absolute path in the form the project folder was opened with (for example under
  macOS's `/tmp`, a link to `/private/tmp`, or a Windows short name) was refused as outside the project.
- Linux: when no keyring service is running (GNOME Keyring, KWallet, KeePassXC…), saving or reading a
  secret says so and suggests `env:NAME`, instead of showing secret-tool's raw D-Bus error.
- Linux: a background check (at most 10 s, no unlock prompt) finds out whether a keyring service answers.
  When none does, Settings shows "No keychain" instead of "Secrets in Secret Service" and refuses to save a
  secret at once instead of after D-Bus's 25 s wait; a keyring that starts later is picked up within 30 s.
- Settings: a long error no longer squeezes the Save and Revert buttons to "…"; it wraps beside them.
- Stopping a chat could switch the audit log off until the app restarted: the run's thread was
  interrupted while writing an entry, which closed the audit file for good ("Cannot write to the audit
  log" for every later event). Entries are now written in a way an interrupt can't break.
- The Plugins page said "Done. The list updates as the plugin loads." as soon as it opened, and after
  Refresh or loading the repository; it now says so only after installing, updating or removing a plugin.
- Tables in answers: a column no longer shrinks to one letter when the table is wider than the chat
  (each column keeps at least its longest word, and short text stays on one line). Tool output in the
  chat keeps its lines (file contents with line numbers, command output), with long lines scrolling
  sideways instead of wrapping under the line numbers; tabs show as spaces.
- A model server's base URL that names a website (such as a model's page on build.nvidia.com) now says
  so on the Connections page instead of showing a JSON parser error, and a chat sent there fails
  instead of showing an empty answer. A 404 or 405 says to check the base URL (it should end where
  the API starts, e.g. at `/v1`), and an error without a message says the server gave no details.
- An MCP server program that stopped while starting was reported only after the 60 s initialization
  timeout; it now fails at once, with its exit code and output. One that stops later shows as failed
  (Test starts it again) instead of looking connected.
- Programs started by an MCP server that crashed (helpers, downloads) kept running; bscode now keeps
  track of them while the server runs and stops them.
- Settings didn't highlight the instance whose form it showed (e.g. the first one when a section
  opened).

- Settings could be applied after the bundles that read them had already started (configuration and
  bundles started in file-name order). The launcher now starts configuration first.
- Button text on the green, teal and orange accent colors was hard to read (white text below 3:1
  contrast). It is now dark on those accents.
