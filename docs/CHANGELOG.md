# Changelog

All notable changes to bscode are listed here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/). API packages are versioned separately with `@Version`
(see `CLAUDE.md`).

## [Unreleased]

### Added

- Desktop AI client on Java 21, Apache Felix (OSGi) and JavaFX. Every ability is a bundle that can be
  installed, updated or removed while the app runs (drop jars into `plugins/`).
- API bundle (`bscode-api`) with versioned contracts for model providers, tools, the agent, secrets and
  UI pages.
- Agent mode: the model can call tools over several steps. Tools that are not read-only need the
  user's approval. Runs can be cancelled, and survive plugins being removed mid-run.
- OpenAI-compatible model provider with streaming. Works with Ollama, LM Studio, vLLM, OpenAI and
  servers on the local network; one instance per configuration file.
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
- Unit tests (JUnit 6) for the API, the agent loop, the OpenAI-compatible provider, settings files and
  themes.
- API baselining in the build: once a release exists, changing an API without the matching version
  bump fails the build.

### Fixed

- Button text on the green, teal and orange accent colors was hard to read (white text below 3:1
  contrast). It is now dark on those accents.
