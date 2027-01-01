# Echo Neptune changelog

## v3.0.15-Stable — Fluid Motion & Expressive Navigation

### 🌊 Fluid Material 3 Expressive
- Reworked page, sheet and carousel/scroll-entry motion with reversible reveals, shared spring physics and cleaner cleanup of recycled or hidden views.
- Refined opening and closing of the account selector, settings and extension/quality panels, with animated return toward the activation point.
- Retained adjustable motion, haptic feedback and predictive back where supported.

### 🧭 Floating navigation
- Floating navigation is enabled by default in portrait, with Home, Search, Library and Extensions.
- The active destination displays its label beside its icon; the other destinations remain compact.
- Added horizontal edge-swipe navigation with expressive, reversible transitions when the floating dock is active.
- The appearance toggle restores the classic navigation bar.

### 🎵 Fluid Player & Material You
- Refined play/pause and loading motion, progress updates, artwork transitions and synchronization of player palettes.
- Improved quality, volume, lyrics, queue and track-info presentation.
- Fixed Material You (Monet) surface and control colors across popups, settings and the player, including the translucent quality badge and clearer inactive quality buttons.
- Reduced unnecessary rendering and suspended invisible motion where possible.

### 👤 Account management
- Added optional compatibility with separately installed, compatible Neptune Core versions: provider-specific account management, green connected status and available profile avatars.
- Opening the account selector no longer redirects automatically to the login page; sign-in remains an explicit action.
- The account selector uses the same anchored Fluid animation as other Neptune popups.
- Neptune Core is not bundled or automatically downloaded in v3.0.15.

### 📦 Installation & compatibility
- Version: **v3.0.15-Stable**; Android 7.0 (API 24) and newer; universal APK for arm64-v8a, armeabi-v7a, x86 and x86_64.
- To update an existing installation, use the signed **Echo-Neptune-v3.0.15-Stable-universal.apk** with the same signing key and a compatible version code. Regular Dev and Stable builds share the same application ID.
- APK signing and GitHub release publication remain manual.

---

## v3.0.14-Stable — Release Notes & Home Cards

### 📝 Release notes in the update dialog
- Release notes now render Markdown locally in the app, without new libraries. Headings, lists, quotes, links, images, code blocks, bold, italic and strikethrough text are formatted.
- Links open in the browser. Horizontal rules and GitHub-style callouts (`> [!NOTE]`) are handled.

### 🎨 Home compact grid cards
- The compact cards in the Home feed (for example the "Buongiorno" grid) now show a visible rounded card surface, in the style of Spotify.
- The subtitle under the title is hidden in these cards. The title is bold.
- Only the compact grid of the Home feed changed. Carousels, category tiles, search, library and other feeds are unchanged.

### 📦 Installation
- One universal APK for Android 7.0+ (API 24).
- To update an existing installation, use the signed **Echo-Neptune-v3.0.14-Stable-universal.apk** with the same signing key and a compatible version code. Regular Dev and Stable builds share the same application ID.
- APK signing and GitHub release publication remain manual.

---

## v3.0.12-Stable — External Music Links

### 🔗 Open music links in Neptune
- Spotify, Deezer, YouTube Music and SoundCloud links now open in Neptune. Tap a shared link, or share a track, album, playlist or artist to Neptune from another app.
- Spotify links use the native `spotify:kind:id` form. Deezer and SoundCloud short share links are resolved first, and only links on the service's own hosts are followed.
- YouTube Music support covers `music.youtube.com` only: tracks, playlists, albums and artists. Neptune does not claim YouTube, login or account links.
- Neptune uses Combine when its metadata provider matches the link service, or the dedicated Deezer, YouTube Music or SoundCloud extension directly. Enable the matching extension to open its links.
- A link opened on a cold start plays from the beginning and is not replaced by the saved queue.

### ⚙️ External link settings
- **Other settings → External links** lists each service with a switch and the number of active domains. Tap a row to open Android's link settings for Neptune.
- Added English and Italian messages for invalid links, short-link failures, timeouts and missing extensions.

### 🛠️ Fixes
- Fixed the "Extension file is missing" error shown when an imported `.eapk` was reopened. Neptune now imports a staged extension file once and ignores stale file intents.
- Startup extension update checks now wait when a pending extension import exists.
- Fixed search carousel track clicks and queue positions when item IDs repeat across shelves.
- Ordered autoplay and queue playback now use the exact selected feed item.

### 📦 Installation
- One universal APK for Android 7.0+ (API 24).
- To update an existing installation, use the signed **Echo-Neptune-v3.0.12-Stable-universal.apk** with the same signing key and a compatible version code. Regular Dev and Stable builds share the same application ID.

---

## v3.0.13-Stable — Settings Layout

### ⚙️ Other settings layout
- **Other settings** now shows the **External links** section below app updates and extension updates, and above Developer.
- New order: App updates → Extension updates → External links → Developer → Transfer.
- External link options and their behaviour are unchanged. Only the position of the section changed.

### 📦 Installation
- One universal APK for Android 7.0+ (API 24).
- To update an existing installation, use the signed **Echo-Neptune-v3.0.13-Stable-universal.apk** with the same signing key and a compatible version code. Regular Dev and Stable builds share the same application ID.

---

## v3.0.11-Stable — Neptune Audio Lab & Spatial Audio

### 🎛️ Neptune Audio Lab
- Open **Settings → Player → Audio effects** to tune a 10-band equalizer, preamp, automatic headroom and stereo balance. Save custom presets or use A/B bypass to compare the sound.
- Use Smart Profiles to remember settings for recognized outputs. Assign the Car profile to your vehicle’s Bluetooth or USB connection. A manual profile remains available when Android cannot identify the output.

### 🎧 Neptune Spatial Audio
- Choose **Original**, **Music**, **Immersive**, **Cinema** or **System**. Music, Immersive and Cinema offer adjustable intensity and process local stereo PCM. System relies on compatible Android spatialization.
- Added separate tuning for built-in phone speakers, stronger stereo separation for external outputs and linked peak protection during local spatial processing.
- Enable **Use on all outputs** below the intensity slider to share the spatial switch, mode and intensity. EQ and balance stay profile-specific. Turning sharing off restores individual spatial settings.

### 🎵 Playback, buffering and recovery
- True Crossfade prepares the next compatible local track on a second player and overlaps playback for up to 10 seconds. Set the duration to zero to disable it. Unsupported transitions fall back to normal playback.
- Smart Buffering adjusts playlist preloading to the connection and available resources. Native playlist preloading and the crossfade player avoid competing for the next track.
- Smart Playback Recovery retries selected temporary failures with backoff and can refresh expired stream links. It preserves the queue and restores the playback position where possible. Login and rate-limit errors do not trigger automatic playback retries.
- Lightweight playback checkpoints link the saved position to the track and provider without repeatedly rewriting the queue.

### ⚡ Resource management
- Crossfade polling pauses when playback is inactive. Audio output monitoring runs while needed during local playback.
- Lowered speculative preloading on low-RAM devices and in power-saving mode. Low storage or memory pressure can suspend playlist preloading, and memory pressure can release an unused standby player.
- Reduced temporary allocations when checking long queues before a crossfade.

### 🔄 Settings and updates
- **Other settings** now groups app updates and extension updates separately. Each has an automatic switch and a manual check with progress feedback.
- Review Stable release notes in the app. Neptune checks package identity, version code and signing compatibility before offering the Android installer.
- Improved manual refresh, GitHub rate-limit feedback and extension update handling during manual imports.

### 🛠️ Diagnostics and interface
- **Other settings → Developer → Diagnostic mode (DEV)** is off by default. View, copy or export a fresh report, or reset the session. Audio diagnostics are included in this single report.
- Reports cover device and process resources, network, battery, playback, effects, extensions and updates. Android 11+ can also provide recent crash and ANR counts.
- Up to 200 events and 30 significant errors are held in memory. Turning diagnostics off clears the session. Reports include device model and system data. Nothing is uploaded automatically.
- TXT exports use `Download/Neptune-Diagnostics` on Android 10+ or the system file picker on older versions.
- Added Fluid transitions to the diagnostic report, refreshed pull-to-refresh feedback and improved AMOLED contrast for the progress bar and playback controls on dark artwork.

### 📦 Installation
- One universal APK for Android 7.0+ (API 24). Android Auto and paired Wear OS media controls remain available.
- To update an existing installation, use the signed **Echo-Neptune-v3.0.11-Stable-universal.apk** with the same signing key and a compatible version code. Regular Dev and Stable builds share the same application ID.

---

## v3.0.10-Stable — MediaSession Fix

### ⌚ Galaxy Watch / Wear OS
- Fixed internal playback-selection values (such as `0 1 -1 -1`) appearing instead of the artist name in external media controls.
- Correct track and artist information on paired Galaxy Watch media controls, with album-artist fallback when the track artist is unavailable.
- Verified on a Galaxy Watch connected to an Android phone.

### 🛠️ Playback metadata
- Separated user-facing media metadata from internal playback request identity.
- Preserved internal server, source, background and subtitle selection, loading and retry state.
- Android Auto navigation, category artwork and playback integration remain unchanged; browsing and playback were regression-tested on an Android Auto emulator.

### 📦 Stable distribution
- Stable version: **v3.0.10-Stable**.
- One universal APK for Android 7.0+ (API 24).
- Same application ID as v3.0.9-Stable and regular Dev builds.
- Existing features and manual APK signing and release publication are retained.

---

## v3.0.9-Stable — Android Auto Update

**The first Stable release with the new native Android Auto experience!** 💜

### 🚘 Android Auto
- Fully integrated Android Auto media browser powered by the Neptune Project's Combine Extension.
- Personalized Home feed with provider recommendations, new releases, saved-content shortcuts and artwork where available.
- Browse categories, including music, podcasts and audiobooks, with native navigation.
- Library access to supported playlists, albums and artists.
- Native search and playback, including media controls, track information, cover artwork and playback queues.
- No separate Recents tab or newly introduced listening-history feature.
- Playback and metadata follow the providers configured in Combine.

### 🌌 Exclusive Neptune artwork
- Custom planet-inspired icons for Browse categories: glowing orbital rings, stars and neon pink, purple and blue gradients.
- Recognizable symbols for music, podcasts and audiobooks, with subtle category-specific color variation.
- Original provider artwork is preserved when available; missing or failed category images use native Neptune artwork instead of error icons.

### 🛠️ Reliability and navigation
- Corrected empty Home feeds by using the same default provider feed as the phone.
- Improved handling of unavailable extensions, empty feeds and request failures, with retry navigation.
- Native artwork delivery and paginated browsing for supported provider feeds.

### 📦 Stable distribution
- Stable version: **v3.0.9-Stable**, following the six development iterations.
- One universal APK for Android 7.0+ (API 24), with four supported ABIs.
- Regular Dev and Stable builds now share the package ID `io.github.thenewgessiko.echoneptune`, allowing in-place updates when signed with the same key and installed with a compatible version code.
- Existing Stable update detection through GitHub Releases and all v3.0.8 Stable features are retained.
- APK signing and GitHub release publication remain manual.

> Android Auto requires a compatible host and an enabled, configured Combine Extension. Available content, artwork and playback depend on the selected providers and their accounts. Host compatibility may differ by device or installation method.

---

## v3.0.8-Stable

**First official Stable release of Echo Neptune, following 27 development releases.**

### ✨ Interface and appearance
- Neptune branding, launcher icon, splash experience and app navigation.
- Material 3-inspired rounded components, light/dark/AMOLED themes and Material You dynamic colors.
- Contextual background gradients throughout Home, Search and Library; configurable player colors and blurred artwork backgrounds.
- Refined media cards, artwork, horizontal carousels, category chips and consistent themed icons.
- Removal of redundant top-level greetings and secondary navigation taps that duplicated actions.

### 💫 Motion and navigation
- Fluid, reversible panel and page transitions, with coordinated entrance and exit animations.
- Refined artwork/player transitions and fixes for visible flashes, overlapping surfaces and clipped closing animations.
- Predictive back support where available, configurable motion duration, element entrance effects, carousel compression and haptic feedback.
- Reworked extension switcher, media action menus, quality selection, provider selection and extension dialogs.

### 🎵 Player and miniplayer
- Restyled and aligned playback controls with rounded play/pause, shuffle, repeat, next and previous buttons.
- Compact miniplayer with artwork play/pause, favorite and close controls; swipe gestures for track navigation.
- Animated wavy progress around the miniplayer artwork and selectable full-player timeline styles.
- Fluid buffering and preloading feedback; no legacy Android spinner over the play/pause control.
- Artwork-side seek gestures for ±10 seconds, confined to the artwork.
- Quality and format information, track details, lyrics, queue and player shortcuts.
- Neptune media-volume control.
- Optional larger artwork, dynamic player accent and background artwork/video where available.

### 🔊 Playback and audio
- Real, configurable crossfade from 0 to 10 seconds: outgoing audio fades out while incoming audio fades in during overlap when supported.
- Streaming quality selection and a separate override for unmetered networks.
- Audio effects, playback queue management, automatic radio and configurable silence skipping.
- Optional pause when muted and resume when unmuted.
- Cache-size and playback processing preferences.
- Optional Google Cast playback for supported media and compatible receivers.

### 🧩 Extensions
- Automatically download the six Neptune Project extensions on fresh installation or after app data is cleared: Neptune, Deezer, SoundCloud, Combine, YouTube Music and Spotify.
- Unified and Offline built-in extensions disabled by default on fresh installation; manual enablement remains available.
- Refined extension login screens and metadata/provider selection panels.
- Improved extension add and management dialogs with complete reversible animations.
- Restored explicit installation confirmation when opening a manual `.eapk`, including name, icon, version, ID, author and description.
- Separate manual-import staging from updater cache and retain confirmation until an explicit answer.
- Existing extension update functionality preserved.

### ⚙️ Settings and reliability
- Redesigned appearance, player and advanced settings, with consistent theme colors.
- Configurable navigation/gradient, timeline, player background and motion preferences.
- Settings import/export and automatic update preferences.
- Material You crash-loop fixes, improved contrast and alignment, and removal of unwanted square touch feedback.
- Various player, dialog, artwork and navigation stability improvements.

### 📦 Stable distribution
- Stable version: **v3.0.8-Stable**.
- A single universal APK for Android 7.0+ (API 24); supports the four target ABIs where compatible.
- Stable package ID: `io.github.thenewgessiko.echoneptune`.
- GitHub Actions build and APK verification on `main`; developer builds remain on `dev`.
- In-app Stable update checks against newer semantic versions from GitHub Releases, excluding development and unsigned assets.
- APK signing and release publication remain manual.

> Provider quality, crossfade availability and Cast playback depend on the source, device and network. Fresh-install extension downloads require an internet connection.
