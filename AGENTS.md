# bscode: working memory

bscode is a Java 21 / JavaFX desktop AI client built as Apache Felix OSGi bundles.
Live plugin installation, replacement and removal are architectural requirements.
The project was initially developed with Claude Code; preserve its established design.

## Read first

- [Architecture and source map](docs/memory/architecture.md): runtime flows and where to change things.
- [Development guide](docs/memory/development.md): build, tests, conventions and known pitfalls.
- [Project state](docs/memory/state.md): dated observations, limitations and documentation discrepancies.
- [CLAUDE.md](CLAUDE.md): existing detailed decisions, historical gotchas and test recipes.
- [README.md](README.md): product overview and module catalog.

Read the relevant memory file before working in an unfamiliar area. These notes are a
navigation aid, not a substitute for inspecting current sources. If prose conflicts with
code, establish the actual behavior and distinguish it from the intended design.

## Constraints to preserve

- Depend on API/shared library bundles, not another plugin's implementation. Version exported
  API packages in `package-info.java`; check `@ConsumerType` / `@ProviderType` compatibility.
- Plugin service references normally use DS `DYNAMIC` binding. Handle services disappearing
  during work. `NetworkService` is deliberately static so network changes restart consumers.
- On deactivation, cancel streams/runs, stop owned processes, unsubscribe listeners and release UI.
  Keep network, database, keychain and process work off the JavaFX thread.
- Use the UI kit, theme colors, owned dialogs, `Errors.describe`, and `MarkdownView` for model text.
- Localize human-facing text with `Messages`; update English and all four translation fragments.
  Model prompts/tool descriptions and results stay in English.
- Build network clients through `NetworkService`. Keep secrets as `secret:` / `env:` references.
- Keep agent modes and approval enforcement intact. `PLAN` offers only read-only tools;
  `ACCEPT_EDITS` bypasses approval only for `EDIT`; commands still require approval.
- Add database migrations rather than rewriting released ones. Use each feature's storage API.
- Conversation search is SQL substring search with project scoping; keep wildcard escaping and
  pagination correct if changing it.
- Undo is whole-run, session-local and conservative: file tools only, no shell-command undo;
  refuse restoration when any tracked file changed after the run.
- FileInstall owns plugin lifecycle. Plugin manager writes only `plugins/`, validates bundle
  identity/version and signed repository content, and must not load bundles directly.
- Packaged launches may have read-only installation files. Keep writable user `conf/` and
  `plugins/` seeding idempotent and preserve user removals.

## Working commands

```sh
mvn clean verify
mvn -pl bscode-core-agent -am verify
bscode-dist/target/bscode/bscode.sh
```

See the development guide before manual runs: the built distribution may be in use, and
normal launches use the user's `~/.bscode` data. Test from a copy with isolated data.

## Maintaining this memory

Update the relevant note when a task changes architecture, workflows or verified limitations.
Keep this entry point short; put detail under `docs/memory/`. Record dates and verification
scope, separate facts from plans, and never save credentials or private runtime data here.
