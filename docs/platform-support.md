# Platform support

Three platforms ship from this repository, from three different degrees of the same Kotlin
Multiplatform module set — since Phase 2 the UI lives in `:features:*` screens composed by the
`:ui-shell` root host on top of the `:shared` domain/state layer. This is the honest state of each,
not the aspiration.

| | Android (`:app`) | Desktop (`:desktopApp`) | iOS (`iosApp/`) |
|---|---|---|---|
| Talk floor, channels, reconnect, settings | Yes | Yes | Yes |
| Noticing a link that died without closing | Yes — OkHttp WebSocket pings (15 s) *and* the `ping`/`pong` keepalive in `PttController` | Yes — the same jvmCommonMain code as Android | Yes — the `ping`/`pong` keepalive only; the Darwin engine has no ping of its own |
| Audio capture/playback | Yes — `AudioRecord`/`AudioTrack` | Yes — `javax.sound.sampled` (Phase 6) | Yes — `AVAudioEngine` (Phase 7b) |
| Speaker / earpiece choice | Yes — `AudioAttributes` usage + `AudioManager` communication device | No — one output device, chosen in the OS; `domain/canRouteAudioOutput` is `false`, so the keys are omitted rather than shown inert | Yes — `AVAudioSession` category option + `overrideOutputAudioPort` |
| Playback volume | Yes — `AudioTrack.setVolume` | Yes — software gain (`audio/PcmGain.kt`); `javax.sound.sampled` exposes no dependable volume control | Yes — folded into the Int16 → Float32 conversion |
| Pinned TLS (`wss://`) | Yes — OkHttp + `PinnedTrustManager` | Yes — same jvmCommonMain code as Android | Yes — Darwin engine + a hand-rolled DER pin check; does **not** check the certificate's validity window (see `known-issues.md`) |
| On-device relay (**Host a relay on this device**) | Yes — `internalserver/InternalPttServer`, jvmCommonMain | Yes — same code | No — `domain/canHostRelay` is `false` on iOS; the relay is JVM-only (Ktor CIO server) |
| Persistent settings | DataStore, `<filesDir>/datastore/` | DataStore, `$XDG_CONFIG_HOME/ptt-client/` | DataStore, `<Documents>/settings.preferences_pb` |
| UI language (System / English / Russian / Serbian / Italian) | Yes — `Context.attachBaseContext()` + `Activity.recreate()` on change (`LocaleApplier.android.kt`) | Yes — `Locale.setDefault` + `key(languageMode) { ... }` recomposition (`Main.kt`) | Best-effort, **runtime-unverified** — writes the `AppleLanguages` `NSUserDefaults` key; takes effect next launch, since iOS gives no `Activity.recreate()`-equivalent to force the current composition (see `known-issues.md`) |
| Runs without the app open | Yes — microphone foreground service (`PttForegroundService`) keeps the session alive indefinitely | No — the process simply runs until the window is closed; no background concept to speak of on desktop | Partial — `UIBackgroundModes: audio` plus an active `AVAudioSession` keeps *audio* alive backgrounded, but there is no persistent always-on session the way a foreground service is |
| Cross-app overlay / floating button (setting hidden where unsupported — `domain/canShowFloatingButton`) | Yes — `overlay/OverlayBubbleView`, a `WindowManager` window | No — no cross-app window concept on desktop | No — iOS gives third-party apps no always-on-top window API |
| Volume keys / headset button as push-to-talk (**Volume keys and headset button**) | Yes — `MainActivity` key events (app on screen) and a `MediaSession` in `PttForegroundService` (headset, backgrounded); `domain/canUseHardwareButtons` | No — setting hidden | No — setting hidden |
| Home-screen widget | Yes — `widget/PttWidget` (Glance), toggle-only (RemoteViews cannot express hold) | No | No — an equivalent would need a separate WidgetKit extension target (its own process, no direct calls into the running app) and could not do hold-to-talk either, for the same discrete-tap reason |
| Notification with a transmit action | Yes — `service/PttNotifications` | No — no notification concept wired up | No — iOS cannot open the microphone from a background notification handler |
| Voice history of transmissions missed while backgrounded | Yes — capture, badge, playback and storage (`history/`, `<filesDir>/history/` + a DataStore index) | Screen and playback work; **capture is inert by decision** — desktop has no background concept, so `ForegroundProvider` is bound to `true` and nothing is ever recorded | Screen and playback work; **capture is inert** for the same reason; the iOS file-storage binding is frontend-compiled only, like the rest of `iosMain` |
| Unit tests | `testDebugUnitTest` (311, across `:shared`, `:features-api:settings` and the three `:features:*`) | `desktopTest` (311, same sources, every module in one invocation) | Frontend-compiled only — Kotlin/Native tests need a Mac to execute |
| UI tests | `:core` + `:features:main` + `:features:settings` `connectedDebugAndroidTest` (47, all pass); `:shared`'s instrumented suite adds 3 settings-migration + 3 opt-in TLS tests (53 total, the 3 TLS ones skip without a live relay) | None | None |
| CI coverage | `ci.yml`, `ubuntu-latest` | `ci.yml`, `ubuntu-latest` | `ios.yml`, `macos-latest` — the only place that actually links/runs iOS code; `ci.yml` only frontend-compiles it (see below) |
| Packaging | Signed APK attached to the GitHub release (`release.yml`); distribution to F-Droid goes through the official catalogue, which builds from source (submission in review) | `.deb`/`.msi`/`.exe`/`.dmg` via `desktop.yml`, one runner per OS — jpackage cannot cross-compile, and a wrong-host task is silently `SKIPPED`. Unsigned and un-notarised; attached to the GitHub release on a tag | Xcode archive, not automated here |

## Why iOS is verified less than the other two

Compose Multiplatform's iOS targets (`iosArm64`, `iosSimulatorArm64`) can only be **linked or run**
on a real Apple toolchain. This repository's regular development machine (and `ci.yml`) is Linux,
which can frontend-compile iOS Kotlin (catching type errors, bad `expect`/`actual` pairs, and most
cinterop mistakes) but cannot produce or execute a real binary. `.github/workflows/ios.yml`
(`macos-latest`) is the only place iOS code is actually linked and its Xcode project actually
built — treat anything under `shared/src/iosMain`, `ui-shell/src/iosMain` or `iosApp/` as
compile-verified but link/runtime-verified only when that job is green.

## Where each gap is explained in depth

- The overlay, widget and notification gaps, and why none of the three ports around them: `known-issues.md`, "iOS has no cross-app overlay window…".
- The TLS pin's validity-window gap: `known-issues.md`, "iOS's certificate pin does not check the certificate's validity window".
- Backgrounded operation on iOS vs. Android's foreground service: `architecture.md`'s iOS paragraph and `IosPttSessionLauncher`'s KDoc.
- Desktop and iOS audio implementations, including what's real hardware-verified vs. compile-verified only: `audio-pipeline.md`.

## Related

- [`architecture.md`](architecture.md) — the module layout each of these lives in
- [`known-issues.md`](known-issues.md) — the same gaps, with the full reasoning
- [`testing.md`](testing.md) — how each number in the table above is produced
