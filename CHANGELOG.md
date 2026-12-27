# Echo Neptune changelog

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
