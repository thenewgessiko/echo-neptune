# Echo Neptune

An open-source, extension-based music player for Android, maintained by **TheNewGessiko** as part of the Neptune Project. Built on [Echo](https://github.com/brahmkshatriya/echo), with a distinct Neptune interface and playback experience.

[Download the latest Stable release](https://github.com/thenewgessiko/echo-neptune/releases/latest) • [Neptune Project on Telegram](https://t.me/NeptuneProjectModdedApps) • [Changelog](CHANGELOG.md)

## Features

- Neptune interface with Material 3, dynamic Material You colors, dark/light themes, AMOLED and customizable gradients.
- Fluid, reversible transitions, predictive back where supported, haptic feedback and adjustable motion.
- Material 3 Expressive floating navigation, selected-destination labels and edge-swipe gestures, with an optional classic navigation bar.
- Player and miniplayer with animated progress, artwork gestures, quality information, lyrics, queue and track details.
- True Crossfade (0–10 seconds), Smart Buffering, Smart Playback Recovery, per-network stream quality and optional pause at zero volume.
- Neptune Audio Lab with a 10-band EQ, smart output profiles, custom presets, stereo balance and Neptune Spatial Audio.
- Google Cast playback on compatible receivers and sources.
- Native Android Auto media browsing, search and playback through the Combine extension, with exclusive Neptune category artwork.
- System media controls on paired Wear OS devices, with corrected track and artist information verified on Galaxy Watch.
- Extension-based sources, configurable providers and metadata selection, and explicit confirmation for manually imported `.eapk` files.
- Open Spotify, Deezer, YouTube Music and SoundCloud links in Neptune, with per-service link controls under **Settings → Other → External links**.
- Separate app and extension update controls, plus optional local diagnostic reports.
- Release notes in the update dialog render Markdown locally, without new libraries.
- Compact cards in the Home grid show a rounded card surface, a bold title and no subtitle, in the style of Spotify.

## Playback and audio in v3.0.11

In **Settings → Player**, choose the crossfade duration. For compatible local tracks, Neptune prepares a second player before the transition. A duration of zero disables overlap. With crossfade off, playlist preloading adapts to network conditions, memory and available storage. Smart Playback Recovery can retry temporary stream failures and resume near the saved position.

In **Player → Audio effects**, enable **Neptune Audio Lab** to adjust the EQ, preamp, headroom and stereo balance. Use bypass for a quick comparison. Smart Profiles can remember a profile per recognized output. For a Bluetooth or USB car connection, select **Car** while connected.

For **Spatial Audio**, choose Original, Music, Immersive, Cinema or System. The three adjustable modes require local stereo PCM. System depends on Android and the selected output. **Use on all outputs** shares spatial settings while preserving separate EQ and balance profiles. Crossfade and Audio Lab can disable hardware audio offload.

## Other settings

Sections appear in this order: App updates → Extension updates → External links → Developer → Transfer.

- **External links** — See each music service, its switch and how many domains are active. Tap a row to open Android's link settings for Neptune. Android controls link association: allow supported links and select Neptune there.
- **Updates** — Configure automatic checks for the app and extensions independently, or check manually. Android asks before installing an app update.
- **Developer → Diagnostic mode (DEV)** — Opt in before reproducing an issue. Open **Diagnostic report** to review playback, crossfade, recovery, audio settings, device resources and errors. Copy the report or export a TXT file to `Download/Neptune-Diagnostics` on Android 10+. Older devices use the system file picker.
- **Privacy** — The session keeps up to 200 events and 30 significant errors in RAM. Reset the session or disable diagnostics to clear it. Exported files remain on your device. Review device model and system details before sharing a report.

## Download and installation

Android 7.0 (API 24) or newer. A single universal APK supports devices using `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64`, subject to compatible Android versions, hardware and extensions. Stable releases use the package ID `io.github.thenewgessiko.echoneptune`.

1. Download the signed universal APK from [Releases](https://github.com/thenewgessiko/echo-neptune/releases), not the unsigned CI artifact.
2. Open it with Android's package installer and approve installation if prompted.
3. On a fresh installation or after clearing the app data, Neptune downloads the default extensions from their respective repositories when a network connection is available.

Stable and regular Dev builds now use the same package ID, so a correctly signed Dev or Stable APK can update the existing installation without creating a duplicate app. Android requires the same signing key and a compatible (non-decreasing) version code. The optional local preview build is intentionally isolated. Android may require approval for an update installation.

## Android Auto

Echo Neptune v3.0.9 introduces a native Android Auto media browser powered by [Combine](https://github.com/thenewgessiko/echo-combine-extension).

- **Home:** the configured metadata provider's default home feed, including available recommendations, releases and saved-content shortcuts.
- **Browse:** provider categories with original artwork when available; otherwise, custom Neptune planet-style icons with glowing orbital rings.
- **Library:** supported playlists, albums and artists from the configured provider, without a separate Recents screen.
- **Search and playback:** native search, media controls, metadata and artwork, with playback resolved through Combine's configured audio providers.

Before connecting to a vehicle, install and enable Combine, configure the metadata and playback providers, and sign in to the services you use if needed. Open Echo Neptune on a compatible Android Auto host. App visibility and presentation can vary with the host and installation method. Configure accounts and extensions on the phone while parked.

## Galaxy Watch and Wear OS

Echo Neptune v3.0.10 corrects artist information in Android's shared playback metadata, including the media controls on a paired Samsung Galaxy Watch. Use the watch's system media controller while playing music on the connected Android phone. Playback remains on the phone or its selected audio output; a standalone watch app is not required or included.

Android Auto browsing and playback introduced in v3.0.9 are retained.

## Music links in v3.0.12

Echo Neptune can open public music links from Spotify, Deezer, YouTube Music and SoundCloud. Tap a link, or use Android's share sheet to send a link to Neptune.

- **Spotify:** track, album, playlist and artist links on `open.spotify.com` and public `spotify.com` aliases, plus `spotify:` URIs.
- **Deezer:** track, album, playlist and artist links on `deezer.com` and `www.deezer.com`, including localized paths. Short share links are resolved first.
- **YouTube Music:** tracks, playlists, albums and artists on `music.youtube.com` only. Neptune does not claim YouTube, login or account links.
- **SoundCloud:** tracks, playlists and artists on `soundcloud.com`, `m.soundcloud.com` and `on.soundcloud.com`.

Link playback uses Combine when its metadata provider matches the service, or the dedicated Deezer, YouTube Music or SoundCloud extension directly. Enable the matching extension to open its links. A link opened on a cold start plays from the beginning and is not replaced by the saved queue.

In **Settings → Other → External links**, each service shows its switch and how many domains are active. Tap a row to open Android's link settings for Neptune. Android controls link association: open the app info page, allow supported links and select Neptune.

## Changes in v3.0.13 and v3.0.14

### Settings layout in v3.0.13

In **Settings → Other**, the sections now follow this order: App updates → Extension updates → External links → Developer → Transfer. External link options and their behaviour are unchanged. Only the position of the section changed.

### Markdown release notes in v3.0.14

The in-app update dialog now renders Markdown locally, without new libraries. Headings, lists, quotes, links, images, code blocks, bold, italic and strikethrough text are formatted. Links open in the browser. Horizontal rules and GitHub-style callouts such as `> [!NOTE]` are handled.

### Home compact grid in v3.0.14

The compact cards in the Home feed, for example the "Buongiorno" grid, now show a rounded card surface, a bold title and no subtitle, in the style of Spotify. This change applies only to the compact grid of the Home feed. Carousels, category tiles, search, library and other feeds are unchanged.

## Changes in v3.0.15 — Fluid Motion & Expressive Navigation

- **Floating navigation:** enabled by default in portrait. The dock has Home, Search, Library and Extensions, with the selected label beside its icon. Turn off **Floating navigation** in Settings → Appearance and style to restore the classic bar.
- **Expressive gestures:** horizontal edge swipes between dock destinations, with reversible spring-driven transitions. Classic navigation retains its normal behavior.
- **Fluid motion:** refined page reveals, anchored popups and carousel/scroll-entry animations; motion settings and predictive back remain supported where available.
- **Fluid Player:** synchronized artwork and color transitions, smoother playback/loading controls and progress, and refined quality/volume feedback. Material You (Monet) applies consistent surface roles, including visibly distinct unselected quality buttons.
- **Optional Neptune Core compatibility:** an installed compatible Core extension can expose individual provider account states, profile avatars and manual sign-in/management. It is not bundled or added to the default extension downloads in this release.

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
- `dev`: Development channel and its separate [Dev workflow](https://github.com/thenewgessiko/echo-neptune/actions/workflows/debug.yml), generating one unsigned universal APK using the same package ID as Stable.

Build locally with JDK 17 and the Android SDK:

```bash
./gradlew :app:assembleStable
```

Stable APKs are signed and published manually by the maintainer. Use the version tag `vX.Y.Z-Stable` and a signed asset named `Echo-Neptune-vX.Y.Z-Stable-universal.apk` for the in-app updater. Keep the signing key consistent for subsequent releases. The CI workflow only generates an artifact; it does not create, publish or delete GitHub releases.

## Credits and license

Echo Neptune is maintained by [TheNewGessiko](https://github.com/thenewgessiko). The original Echo project and its extension architecture are credited to [brahmkshatriya](https://github.com/brahmkshatriya/echo) and upstream contributors. See [LICENSE.md](LICENSE.md) for the applicable license.

Echo Neptune does not host a music catalog and is not affiliated with external content providers. Only use sources and accounts you are authorized to access, in accordance with their terms and applicable laws.
