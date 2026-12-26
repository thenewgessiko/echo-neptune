# Echo Neptune

An open-source, extension-based music player for Android, maintained by **TheNewGessiko** as part of the Neptune Project. Built on [Echo](https://github.com/brahmkshatriya/echo), with a distinct Neptune interface and playback experience.

[Download the latest Stable release](https://github.com/thenewgessiko/echo-neptune/releases/latest) • [Neptune Project on Telegram](https://t.me/NeptuneProjectModdedApps) • [Changelog](CHANGELOG.md)

## Features

- Neptune interface with Material 3, dynamic Material You colors, dark/light themes, AMOLED and customizable gradients.
- Fluid, reversible transitions, predictive back where supported, haptic feedback and adjustable motion.
- Player and miniplayer with animated progress, artwork gestures, quality information, lyrics, queue and track details.
- Audio crossfade (0–10 seconds), playback preferences, per-network stream quality, audio effects and optional mute/resume behavior.
- Google Cast playback on compatible receivers and sources.
- Extension-based sources, configurable providers and metadata selection, and explicit confirmation for manually imported `.eapk` files.
- Stable update checks through this repository's GitHub Releases.

## Download and installation

Android 7.0 (API 24) or newer. A single universal APK supports devices using `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64`, subject to compatible Android versions, hardware and extensions. Stable releases use the package ID `io.github.thenewgessiko.echoneptune`.

1. Download the signed universal APK from [Releases](https://github.com/thenewgessiko/echo-neptune/releases), not the unsigned CI artifact.
2. Open it with Android's package installer and approve installation if prompted.
3. On a fresh installation or after clearing the app data, Neptune downloads the default extensions from their respective repositories when a network connection is available.

Stable and Dev use separate package IDs. To update an existing Stable installation in place, keep the same application signing key. Android may require approval for an update installation.

## Neptune Project extensions

| Extension | Repository |
| --- | --- |
| Neptune | [neptune-echo-extension](https://github.com/thenewgessiko/neptune-echo-extension) |
| Deezer | [echo-deezer-extension](https://github.com/thenewgessiko/echo-deezer-extension) |
| SoundCloud | [echo-soundcloud-extension](https://github.com/thenewgessiko/echo-soundcloud-extension) |
| Combine | [echo-combine-extension](https://github.com/thenewgessiko/echo-combine-extension) |
| YouTube Music | [echo-ytmusic-extension](https://github.com/thenewgessiko/echo-ytmusic-extension) |
| Spotify | [echo-spotify-extension](https://github.com/thenewgessiko/echo-spotify-extension) |

The built-in Unified and Offline extensions start disabled on a fresh install and can be enabled manually. Extension functionality depends on the provider, the extension version and, where required, the user's account.

## Development and releases

- `main`: Stable channel. The [Stable workflow](https://github.com/thenewgessiko/echo-neptune/actions/workflows/stable.yml) builds and validates one unsigned universal APK on a push or manual run on `main`.
- `dev`: Development channel and its separate [Dev workflow](https://github.com/thenewgessiko/echo-neptune/actions/workflows/debug.yml).

Build locally with JDK 17 and the Android SDK:

```bash
./gradlew :app:assembleStable
```

Stable APKs are signed and published manually by the maintainer. Use the version tag `vX.Y.Z-Stable` and a signed asset named `Echo-Neptune-vX.Y.Z-Stable-universal.apk` for the in-app updater. Keep the signing key consistent for subsequent releases. The CI workflow only generates an artifact; it does not create, publish or delete GitHub releases.

## Credits and license

Echo Neptune is maintained by [TheNewGessiko](https://github.com/thenewgessiko). The original Echo project and its extension architecture are credited to [brahmkshatriya](https://github.com/brahmkshatriya/echo) and upstream contributors. See [LICENSE.md](LICENSE.md) for the applicable license.

Echo Neptune does not host a music catalog and is not affiliated with external content providers. Only use sources and accounts you are authorized to access, in accordance with their terms and applicable laws.
