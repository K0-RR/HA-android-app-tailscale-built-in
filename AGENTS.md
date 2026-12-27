# Home Assistant Companion for Android Agent Guide

You are helping develop the Home Assistant Companion for Android, the official Android app for the Home Assistant home automation platform. The app centers around a WebView for Home Assistant's frontend, enhanced with native features like background sensors, notifications, widgets, Wear OS, and Android Automotive. The project is entirely written in Kotlin and must stay that way.

Detailed developer documentation lives at https://contributors.home-assistant.io/companion/android/ (sources at https://github.com/home-assistant/contributors.home-assistant.io).

## Essential Commands

```bash
./gradlew assembleDebug                                    # Debug build (full and minimal flavors)
./gradlew test                                             # Unit tests (:common:test for one module)
./gradlew :build-logic:convention:ktlintFormat ktlintFormat  # Format code, run before committing
./gradlew ktlintCheck :build-logic:convention:ktlintCheck --continue  # Check code style
./gradlew detektMain :build-logic:convention:detektMain --continue  # Detekt static analysis (same as CI)
./gradlew lint --continue                                  # Android linter
./gradlew testDebugScreenshotTestDefaultTestSuite testFullDebugScreenshotTestDefaultTestSuite  # Screenshot tests
./gradlew alldependencies --write-locks                    # Update dependency locks after any dependency change
```

## Architecture

- Gradle modules: `:app` (mobile), `:automotive` (reuses `:app` sources), `:wear`, `:common` (shared data layer, sensors, WebSocket, REST API), `:testing-unit` (shared test utilities, independent from `:common`), `:lint` (custom lint rules), and `build-logic` (convention plugins via `includeBuild`).
- `:app` and `:automotive` have two flavors: `full` (Google Play Services) and `minimal` (FOSS). Keep code in the `main` source set flavor-agnostic whenever possible.
- Key technologies: Jetpack Compose (all new UI), Hilt (DI), Kotlin Coroutines and Flow (all concurrency), Room, Retrofit + OkHttp, Kotlinx.serialization, Timber (logging).
- Source lives under `src/main/kotlin/io/homeassistant/companion/android/`, packaged by feature (`sensors/`, `notifications/`, `settings/`, `onboarding/`, `widgets/`, `frontend/`, ...). `frontend/` hosts the frontend screen (the WebView rendering the Home Assistant frontend) and the external bus that communicates with it; `webview/` is the legacy implementation being removed.
- Min SDK versions are defined in `gradle/libs.versions.toml` (`androidSdk-min`, `androidSdk-automotive-min`, `androidSdk-wear-min`).

## Development Standards

- Kotlin only, all code and comments in English.
- Use named constants instead of magic numbers or strings, and sealed classes/interfaces instead of strings or enums for logic control.
- Use immutable data classes; produce changes through `copy()` or functions returning new instances.
- Keep functions small (under 50 lines) with meaningful names; default to `private`/`internal` visibility.
- Document every public function, focusing on functionality rather than implementation details.
- All displayed strings go in the value files in `:common`, English only, accessed via `stringResource`.
- Gate new features on the server version, for example `serverManager.getServer()?.version?.isAtLeast(2025, 6, 0) == true`.
- Never use `System.currentTimeMillis`; inject `kotlin.time.Clock` through Hilt.
- When JetBrains IDE (Android Studio) capabilities are available to you, prefer them over raw text edits and grep: use Rename refactoring for renames, Find Usages for impact analysis, Safe Delete, and Change Signature. They understand Kotlin semantics across all Gradle modules, where plain text search misses generated code, XML references, and overloads.

## Project Skills

Detailed guidance lives in project skills under `.agents/skills/`. Load the matching skill before detailed implementation or review:

- `ha-android-architecture`: modules, flavors, layers, repositories, use cases, Hilt, storage and encryption, and networking.
- `ha-android-ui`: Compose screens, ViewModels, state/events, HATheme design system, navigation, and widgets.
- `ha-android-kotlin-style`: constants, strong types, immutability, time types, naming, and documentation.
- `ha-android-concurrency`: coroutines, dispatchers, thread safety, and lifecycle scoping.
- `ha-android-logging-errors`: Timber, sensitive data, FailFast, and exception handling.
- `ha-android-testing`: JUnit, MockK, Robolectric, Turbine, screenshot tests, and test naming.
- `ha-android-e2e-debugging`: triaging an E2E failure through the Maestro report, logcat, Home Assistant logs, and upstream changes.
- `ha-android-r8`: recognizing and proving an R8 failure in a release build, keep rules, and reproducing on the release build.
- `ha-android-review`: reviewing a diff for correctness, style, convention adherence, and security.
- `ha-android-committing`: finalizing a change — format, tests, changelog, branch naming, and pull requests.
- `ha-android-skill-maintenance`: updating AGENTS.md or the skills when guidance is missing, stale, or corrected.

## Pull Requests

When creating a pull request, use `.github/pull_request_template.md` as the PR body. Keep PRs small and focused. If the change adds a feature or changes behavior visibly for end users, add it to the changelog in `app/src/main/kotlin/io/homeassistant/companion/android/changelog/ChangelogContent.kt`; small bug fixes don't get their own entry — the standing "Bug fixes and dependency updates" entry covers them. Before committing, format with ktlint and run the tests.

## AI policy

This project follows the [Open Home Foundation AI Policy](AI_POLICY.md).
Autonomous contributions are not accepted: a human must review, understand,
and be able to explain every change before it is submitted. Do not open
issues or pull requests autonomously, and do not post comments on behalf of
a user without their review.

---

# Fork guide: embedded remote access (Tailscale now, NetBird later)

This repository is **not** upstream `home-assistant/android`; it is a personal fork that adds an
**embedded, userspace overlay-network node**, so the app can reach a Home Assistant server on a
private Tailscale tailnet (and later a NetBird network) without a second app and without taking the
Android VPN slot. Everything above still applies to code that could go upstream. The rules below are
specific to this fork and are what keeps it rebasable.

## Engineering principles

- **YAGNI.** Build what this feature needs now. The provider abstraction exists only where Tailscale
  and NetBird genuinely share code; everything else stays concrete until a second provider proves the
  seam. No option, flag, or layer "for later".
- **KISS and the smallest complete change.** Prefer deleting code to adding it, a platform feature to a
  dependency, an existing helper to a new one, one obvious line to a clever abstraction.
- **No dead code.** If an approach is replaced, delete the old path in the same change. The previous
  fork shipped a fully written `VpnService` that nothing ever started — do not repeat that. Nothing
  unreferenced gets committed.
- **DRY after the fact.** Extract on the third repetition, not the first; a little duplication beats a
  wrong abstraction.
- **Explicit over clever.** Clear names, immutable data, strong types instead of strings and magic
  numbers, errors handled rather than swallowed, at least one PendingIntent mutability flag.
- **Test the logic, skip the trivia.** Every non-trivial piece — a branch, a loop, a parser, anything
  security- or data-related — leaves one small test or an assert-based self-check. Trivial changes
  need none.
- **Comments explain why.** One line, only where the code cannot show it.

## Branch model

- `main` mirrors upstream. Never commit to it; it exists for fast-forwarding and diffing only.
- `tailscale` is the working branch (the fork's default). It is upstream `main` plus a small stack of
  human-readable commits.
- `ts+nb-combined` is an overlay branch on top of `tailscale` that adds the NetBird provider so
  onboarding can offer both networks. It carries only provider-specific additions: shared fixes and
  improvements land on `tailscale` first, then the overlay is rebased onto `tailscale`.
- `netbird` will be a sibling branch with the same shape and a different engine. Keep provider-specific
  code isolated so every other layer moves between branches unchanged.

## Commit provenance (required)

- The repo-local git identity is the agent:
  `deepseek-v4.1-flash-on-opencode <deepseek-v4.1-flash-on-opencode@users.noreply.github.com>`.
- `.githooks/prepare-commit-msg` appends a `Generated-by: DeepSeek V4.1 Flash (opencode)` trailer to every
  commit. Enable it once per clone with `git config core.hooksPath .githooks`. Skip it for a
  hand-written commit with `NO_AGENT_TRAILER=1`.
- Keep messages human-readable: imperative subject, body explains the *why*, no agent chatter, no
  "as requested by the user".

## Keeping rebases clean

- Treat upstream files as read-only where you can. Put new code in new files or a new module. Touch an
  upstream file only at one obvious hook point (one list entry, one DI binding, one `when` branch) and
  keep that hunk tiny.
- Never commit built native binaries (`*.aar`, `*.so`), generated sources, signing keys/keystores, or
  passwords. Build them in CI.
- After any dependency change, run `./gradlew alldependencies --write-locks`.
- Reckon derives the app version from git tags and the fork has none; run `git fetch upstream --tags`
  (after adding the remote) so local builds get a version. CI does this already.

## Layout

- `:remoteaccess` (new Android library module): the provider-agnostic `EmbeddedNode` contract, the
  shared loopback-proxy and OkHttp plumbing, config, and reactive state. The Tailscale implementation
  lives in `remoteaccess/tailscale/`; NetBird (on `ts+nb-combined`) in `remoteaccess/netbird/`. The
  provider-agnostic wire types and interface serializer live at the package root — new providers reuse
  them rather than adding their own JSON shapes.
- Reachability, and the one deliberate exception: the app's own HTTP stacks use the node's
  authenticated loopback SOCKS5 proxy, but the frontend runs in a WebView, which cannot send proxy
  credentials. That traffic goes through a second, **unauthenticated** loopback HTTP proxy, scoped by
  binding to `127.0.0.1`, by dialing only through the node, and by existing only while the user has
  remote access switched on. Keep that scope when changing the proxy.
- `native/overlay/`: the Go bridges, compiled into one AAR by `native/build-aar.sh` with `gomobile`.
  Every provider must be bound in the same `gomobile bind` call: gomobile always names the native
  library `libgojni.so` and ships the same `go.*` classes, so two AARs cannot coexist in one APK.
  `native/overlay/tailscale/` wraps `tailscale.com/tsnet` (userspace netstack via gVisor, so **no
  `VpnService`**); NetBird (on `ts+nb-combined`) lives in `native/overlay/netbird/`. Built in CI and
  locally, never committed.
- `:app`: thin hooks only — a DI binding, settings/onboarding entry, and reachability — additive and
  minimal.

## Build and sync automation

- `.github/workflows/build-tailnet-apk.yml` runs on push to `tailscale`/`netbird`/`ts+nb-combined`, on a daily schedule,
  and manually. It rebases the branch onto upstream `main`, builds the native AAR when `native/` is
  present, builds the chosen APK, uploads artifacts, publishes a rolling `<branch>-latest` release, and
  force-pushes the rebased branch (`--force-with-lease`) only when the build succeeds. On a rebase
  conflict it aborts, pushes nothing, and fails the run so the conflict is visible.
- It is the fork's only workflow. Upstream's workflows (PR checks, E2E, nightly knowledge/stale jobs,
  release, CodeQL) either cannot run here or would spend the fork's minutes on work it never asked
  for, so they and the composite actions only they used were deleted. Keep it that way: a rebase that
  brings one of them back resolves by deleting the file again.
