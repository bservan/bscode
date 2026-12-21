# Project state and confidence

## Snapshot

Initial memory written 2026-12-19 against `fa5a83f` (`feat(repository): replies, suggestions,
merging, new issues and pull requests`). Version is `0.1.0-SNAPSHOT`; the changelog is unreleased.
The working tree was clean before adding memory. Inventory: 90 Maven modules, 316 main Java
files and 148 test Java files (includes helpers, not a count of test cases).

This pass read README, the existing Claude notes, changelog, reactor/distribution setup,
and representative implementation/test paths, with deeper tracing of startup, agent execution,
workspace tools, chat instructions, provider infrastructure, persistence, REST and review drafts.
It was not a line-by-line audit of every module. No build, test suite, desktop app or real
external service was run; existing target artifacts are not evidence of fresh verification.

## Implemented feature baseline

- Streaming multi-provider chat, saved conversations, native Markdown rendering and themes.
- Project folders, workspace tools, Ask / Accept edits / Plan modes, edit previews and git context.
- Dynamic OSGi plugins, live configuration, Metatype settings, keychain references and translations.
- MCP host and GitHub/GitLab/Atlassian agent integrations; network/connection infrastructure.
- Jira Cloud/Data Center task pages and GitHub/GitLab repository pages.
- Agent-assisted review drafts, inline comments, replies, suggestion blocks, merge actions,
  new issues and new pull/merge requests. These latest features already exist; do not plan
  them as new work based on older roadmap entries.

## Work implemented on `feat/projects-codex`

As of 2026-12-21, the four agreed work areas have initial implementations on this branch.
They are not merged into another branch.

- Conversation search: title/message substring search scoped to the selected project, with
  pagination and a debounced chat history field.
- Undoing a run's edits: in-memory, bounded per-run snapshots for workspace file tools; undo
  refuses if a tracked file changed after the run. Shell commands and remote tools are excluded.
- Plugin manager: a local plugin page, safe FileInstall-staged JAR install/update/removal,
  and an HTTPS Ed25519-signed repository catalog/download path. The repository format is
  `index.json` plus `index.json.sig`; `dev/sign-plugin-repository.py` creates publications.
- Installers: `dev/package.py` builds app images and native packages on the target OS through
  jpackage. Linux `.deb`/`.rpm` and app-image are supported here; Windows/macOS require their
  target build environments. Packaged installs seed writable `conf/` and `plugins/` under
  the user's data directory once, so upgrades preserve local changes.

The implementation is validated by focused Maven tests and a full `mvn -o verify` run on
2026-12-19/21. A Linux app-image was generated and its launcher contents inspected. A desktop
smoke launch was attempted under the nested display but the display was unavailable in that
shell, so no successful JavaFX rendering run is claimed.

## Known gaps recorded in existing notes

Treat these as dated project reports and recheck before starting work:

- Remote plugin repository/manager with signed bundles and per-OS jpackage installers remain future work.
  Current JavaFX distribution dependencies match the build platform.
- Vendor model APIs and integrations were tested against fakes, not the real services.
  macOS/Windows keychain implementations and Windows MCP behavior lack recorded manual validation.
- Conversation search/export, per-project settings UI and undo of a run's edits remain open.
  Conversation history does not preserve a structured tool-error flag or transient UI notes.
- Attachments/images, token usage, prompt caching and provider server tools remain open.
- Markdown syntax highlighting, color emoji, cross-message selection, selection autoscroll and
  Markdown tool-result rendering remain open. System theme preference is sampled, not live-followed.
- NTLM/Kerberos proxy authentication is not supported in the recorded implementation.
- Repository suggestion blocks can be posted/displayed; applying suggestions from bscode remains open.
- Automated JavaFX rendering/end-to-end coverage remains absent in the documented test strategy.

The numbered roadmap in `CLAUDE.md` includes historical branch names and overlapping entries;
use current source and the latest changelog to establish what is actually missing.

## Clarifications from the source reading

- README's shorthand "depend only on bscode-api" means avoid cross-plugin implementation coupling.
  The actual design has many legitimate shared library and domain API dependencies.
- `bscode-dist/pom.xml` has an old comment near the MCP host dependency claiming SDK/Reactor/SLF4J
  are embedded in that plugin. Other dependency declarations and the host POM reflect the newer
  shared-bundle design. Follow the actual wiring and inspect manifests when changing packaging.
- REST request errors that leave a connection classified as reachable include 405/406 in addition
  to 400/404/409/422; older prose lists only the latter set. See `RestClient.isAboutTheRequest`.
- File-tool path checks do not make `run_command` a sandbox. It launches an ordinary shell in
  the project directory; the agent's approval policy is a separate control.
- The app reads both root instruction files into project context, not just one fallback file.
  Adding this root `AGENTS.md` therefore also makes it visible to bscode when opening this repo.

## How to refresh

Record a new date/commit when rechecking these notes. Replace resolved limitations instead of
accumulating stale warnings. Keep commands and entry points tied to actual files. Label tests
as run only after executing them, and distinguish fake-service coverage from real-service testing.
