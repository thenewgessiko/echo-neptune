# Echo Neptune — v3.0.8-Stable

**First official Stable release of Echo Neptune, following 27 development releases.**

## ✨ Interface and appearance
- Neptune branding, launcher icon, splash experience and app navigation.
- Material 3-inspired rounded components, light/dark/AMOLED themes and Material You dynamic colors.
- Contextual background gradients throughout Home, Search and Library; configurable player colors and blurred artwork backgrounds.
- Refined media cards, artwork, horizontal carousels, category chips and consistent themed icons.
- Removal of redundant top-level greetings and secondary navigation taps that duplicated actions.

## 💫 Motion and navigation
- Fluid, reversible panel and page transitions, with coordinated entrance and exit animations.
- Refined artwork/player transitions and fixes for visible flashes, overlapping surfaces and clipped closing animations.
- Predictive back support where available, configurable motion duration, element entrance effects, carousel compression and haptic feedback.
- Reworked extension switcher, media action menus, quality selection, provider selection and extension dialogs.

## 🎵 Player and miniplayer
- Restyled and aligned playback controls with rounded play/pause, shuffle, repeat, next and previous buttons.
- Compact miniplayer with artwork play/pause, favorite and close controls; swipe gestures for track navigation.
- Animated wavy progress around the miniplayer artwork and selectable full-player timeline styles.
- Fluid buffering and preloading feedback; no legacy Android spinner over the play/pause control.
- Artwork-side seek gestures for ±10 seconds, confined to the artwork.
- Quality and format information, track details, lyrics, queue and player shortcuts.
- Neptune media-volume control.
- Optional larger artwork, dynamic player accent and background artwork/video where available.

## 🔊 Playback and audio
- Real, configurable crossfade from 0 to 10 seconds: outgoing audio fades out while incoming audio fades in during overlap when supported.
- Streaming quality selection and a separate override for unmetered networks.
- Audio effects, playback queue management, automatic radio and configurable silence skipping.
- Optional pause when muted and resume when unmuted.
- Cache-size and playback processing preferences.
- Optional Google Cast playback for supported media and compatible receivers.

## 🧩 Extensions
- Automatically download the six Neptune Project extensions on fresh installation or after app data is cleared: Neptune, Deezer, SoundCloud, Combine, YouTube Music and Spotify.
- Unified and Offline built-in extensions disabled by default on fresh installation; manual enablement remains available.
- Refined extension login screens and metadata/provider selection panels.
- Improved extension add and management dialogs with complete reversible animations.
- Restored explicit installation confirmation when opening a manual `.eapk`, including name, icon, version, ID, author and description.
- Separate manual-import staging from updater cache and retain confirmation until an explicit answer.
- Existing extension update functionality preserved.

## ⚙️ Settings and reliability
- Redesigned appearance, player and advanced settings, with consistent theme colors.
- Configurable navigation/gradient, timeline, player background and motion preferences.
- Settings import/export and automatic update preferences.
- Material You crash-loop fixes, improved contrast and alignment, and removal of unwanted square touch feedback.
- Various player, dialog, artwork and navigation stability improvements.

## 📦 Stable distribution
- Stable version: **v3.0.8-Stable**.
- A single universal APK for Android 7.0+ (API 24); supports the four target ABIs where compatible.
- Stable package ID: `io.github.thenewgessiko.echoneptune`.
- GitHub Actions build and APK verification on `main`; developer builds remain on `dev`.
- In-app Stable update checks against newer semantic versions from GitHub Releases, excluding development and unsigned assets.
- APK signing and release publication remain manual.

> Provider quality, crossfade availability and Cast playback depend on the source, device and network. Fresh-install extension downloads require an internet connection.
