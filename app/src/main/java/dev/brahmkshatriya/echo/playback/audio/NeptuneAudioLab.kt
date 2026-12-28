package dev.brahmkshatriya.echo.playback.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.security.MessageDigest

/** Private, global tone settings. Per-track speed/pitch and legacy FX remain separate. */
internal object NeptuneAudioLab {
    const val PREFS = "neptune_audio_lab"
    const val ENABLED = "enabled"
    const val BYPASS = "bypass"
    const val SMART = "smart_profiles"
    const val SHARE_SPATIAL = "share_spatial"
    private const val MANUAL = "manual_profile"

    val frequencies = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    enum class SpatialMode(val width: Double, val reflections: Double, val crossfeed: Double) {
        ORIGINAL(0.0, 0.0, 0.0),
        MUSIC(0.78, 0.24, 0.0),
        IMMERSIVE(1.48, 0.50, 0.08),
        CINEMA(1.04, 0.66, 0.0),
        SYSTEM(0.0, 0.0, 0.0);

        val isLocal get() = this == MUSIC || this == IMMERSIVE || this == CINEMA
    }

    private fun spatialMode(value: String?) = when (value) {
        "OFF" -> SpatialMode.ORIGINAL
        "HEADPHONES" -> SpatialMode.MUSIC
        else -> SpatialMode.entries.firstOrNull { it.name == value } ?: SpatialMode.MUSIC
    }

    private fun oldSpatialEnabled(value: String?) = value != null && value != "OFF"

    enum class NativeSpatialStatus { UNAVAILABLE, DISABLED, READY }

    fun nativeSpatialStatus(context: Context): NativeSpatialStatus {
        if (Build.VERSION.SDK_INT < 32) return NativeSpatialStatus.UNAVAILABLE
        return runCatching {
            val manager = context.getSystemService(AudioManager::class.java)
                ?: return NativeSpatialStatus.UNAVAILABLE
            val spatializer = manager.spatializer
            when {
                !spatializer.isAvailable -> NativeSpatialStatus.UNAVAILABLE
                !spatializer.isEnabled -> NativeSpatialStatus.DISABLED
                else -> NativeSpatialStatus.READY
            }
        }.getOrDefault(NativeSpatialStatus.UNAVAILABLE)
    }

    enum class Profile { GENERAL, PHONE, HEADPHONES, BLUETOOTH, CAR, SPEAKER }
    enum class Preset(val levels: List<Int>) {
        FLAT(List(10) { 0 }),
        EDM(listOf(5, 5, 3, 0, -2, -1, 1, 3, 4, 3)),
        DEEP_BASS(listOf(7, 6, 4, 1, 0, -1, 0, 1, 1, 0)),
        ROCK(listOf(3, 3, 1, -1, -1, 1, 3, 3, 2, 1)),
        POP(listOf(0, 2, 2, 1, 0, 2, 3, 2, 1, 0)),
        VOCAL(listOf(-3, -2, -1, 0, 2, 4, 4, 2, 0, -1)),
        ACOUSTIC(listOf(2, 2, 1, 0, 0, 1, 2, 3, 2, 1)),
        ELECTRONIC(listOf(4, 4, 2, -1, -2, 0, 2, 4, 4, 2)),
        CAR(listOf(3, 4, 2, -1, -1, 0, 2, 2, 1, 0))
    }

    data class Tuning(
        val bands: List<Int> = Preset.FLAT.levels,
        val preamp: Int = 0,
        val autoHeadroom: Boolean = true,
        val balance: Int = 0,
        val spatialMode: SpatialMode = SpatialMode.MUSIC,
        val spatialIntensity: Int = 60,
        val spatialEnabled: Boolean = false
    )
    data class Config(
        val enabled: Boolean = false,
        val bypass: Boolean = false,
        val tuning: Tuning = Tuning(),
        val compactSpeakers: Boolean = false
    ) {
        val processing get() = enabled && !bypass
        // The master owns the legacy tone path. Bypass is DSP-only and must
        // never enable/disable an Android audio effect or reconfigure a sink.
        val suppressLegacy get() = enabled
        val spatialActive get() = enabled && tuning.spatialEnabled
        val localSpatialActive get() = spatialActive && tuning.spatialMode.isLocal
        val localSpatialProcessing get() =
            processing && localSpatialActive && tuning.spatialIntensity > 0
        // Bypass must stay DSP-only. Switching it must not recreate AudioTrack.
        // Android's native spatializer is explicitly requested only in System
        // mode; when Spatial Audio is off, keep the platform default behavior.
        val nativeSpatializationAllowed get() =
            !spatialActive || tuning.spatialMode == SpatialMode.SYSTEM
    }
    class State {
        @Volatile var config = Config()
    }

    // Lightweight, process-local diagnostic. Mark only after real stereo
    // PCM has passed through the local stage, not just when UI settings change.
    private data class SpatialActivity(val mode: SpatialMode, val strength: Int,
        val compact: Boolean, val timestampMs: Long)
    @Volatile private var spatialActivity: SpatialActivity? = null

    fun markSpatialPcm(config: Config, nowMs: Long) {
        if (!config.localSpatialProcessing) return
        val previous = spatialActivity
        if (previous != null && previous.mode == config.tuning.spatialMode &&
            previous.strength == config.tuning.spatialIntensity &&
            previous.compact == config.compactSpeakers &&
            nowMs - previous.timestampMs < 500L) return
        spatialActivity = SpatialActivity(config.tuning.spatialMode, config.tuning.spatialIntensity,
            config.compactSpeakers, nowMs)
    }

    fun recentSpatialPcm(config: Config): Boolean {
        val sample = spatialActivity ?: return false
        return config.localSpatialProcessing && sample.mode == config.tuning.spatialMode &&
            sample.strength == config.tuning.spatialIntensity && sample.compact == config.compactSpeakers &&
            SystemClock.elapsedRealtime() - sample.timestampMs in 0L..3_000L
    }

    data class Route(val key: String, val label: String, val suggested: Profile)
    data class Selection(val route: Route?, val profile: Profile, val config: Config)

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun profile(value: String?): Profile =
        Profile.entries.firstOrNull { it.name == value } ?: Profile.GENERAL

    private fun profileKey(profile: Profile, key: String) = "${profile.name.lowercase()}_$key"

    private fun spatialKey(shared: Boolean, profile: Profile, key: String) =
        if (shared) "shared_$key" else profileKey(profile, key)

    private fun SharedPreferences.Editor.writeSpatial(
        shared: Boolean, profile: Profile, value: Tuning
    ) = putString(spatialKey(shared, profile, "spatial_mode"), value.spatialMode.name)
        .putInt(spatialKey(shared, profile, "spatial_intensity"), value.spatialIntensity)
        .putBoolean(spatialKey(shared, profile, "spatial_enabled"), value.spatialEnabled)

    fun shareSpatial(prefs: SharedPreferences, profile: Profile, enabled: Boolean) {
        val editor = prefs.edit().putBoolean(SHARE_SPATIAL, enabled)
        // Seed from the live profile. Disabling restores all per-profile settings.
        if (enabled) editor.writeSpatial(true, profile, tuning(prefs, profile))
        editor.apply()
    }

    fun tuning(prefs: SharedPreferences, profile: Profile): Tuning {
        val bands = prefs.getString(profileKey(profile, "bands"), null)
            ?.split(",")?.mapNotNull { it.toIntOrNull()?.coerceIn(-12, 12) }
            ?.takeIf { it.size == frequencies.size } ?: Preset.FLAT.levels
        val shared = prefs.getBoolean(SHARE_SPATIAL, false)
        val rawMode = prefs.getString(spatialKey(shared, profile, "spatial_mode"), null)
        return Tuning(bands, prefs.getInt(profileKey(profile, "preamp"), 0).coerceIn(-12, 6),
            prefs.getBoolean(profileKey(profile, "headroom"), true),
            prefs.getInt(profileKey(profile, "balance"), 0).coerceIn(-100, 100),
            spatialMode(rawMode),
            prefs.getInt(spatialKey(shared, profile, "spatial_intensity"), 60).coerceIn(0, 100),
            prefs.getBoolean(spatialKey(shared, profile, "spatial_enabled"), oldSpatialEnabled(rawMode)))
    }

    fun saveTuning(
        prefs: SharedPreferences, profile: Profile, value: Tuning,
        activate: Boolean = false
    ) {
        val editor = prefs.edit()
            .putString(profileKey(profile, "bands"), value.bands.joinToString(","))
            .putInt(profileKey(profile, "preamp"), value.preamp)
            .putBoolean(profileKey(profile, "headroom"), value.autoHeadroom)
            .putInt(profileKey(profile, "balance"), value.balance)
            .writeSpatial(prefs.getBoolean(SHARE_SPATIAL, false), profile, value)
        // Explicitly adjusting a DSP control should produce an audible effect
        // even on the first visit. Editing during A/B bypass preserves bypass.
        if (activate && !prefs.getBoolean(ENABLED, false)) {
            editor.putBoolean(ENABLED, true).putBoolean(BYPASS, false)
        }
        editor.apply()
    }

    private const val CUSTOM_NAMES = "custom_names"
    fun customNames(prefs: SharedPreferences) = prefs.getStringSet(CUSTOM_NAMES, emptySet())
        .orEmpty().filter { it.isNotBlank() }.sorted()

    private fun customKey(name: String) = "custom_" + MessageDigest.getInstance("SHA-256")
        .digest(name.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun saveCustom(prefs: SharedPreferences, name: String, tuning: Tuning): Boolean {
        val safeName = name.trim().take(32)
        val names = customNames(prefs).toMutableSet()
        if (safeName.isBlank() || (safeName !in names && names.size >= 24)) return false
        names.add(safeName)
        val encoded = listOf(tuning.bands.joinToString(","), tuning.preamp.toString(),
            tuning.autoHeadroom.toString(), tuning.balance.toString(), tuning.spatialMode.name,
            tuning.spatialIntensity.toString(), tuning.spatialEnabled.toString()).joinToString(";")
        prefs.edit().putStringSet(CUSTOM_NAMES, names).putString(customKey(safeName), encoded).apply()
        return true
    }

    fun loadCustom(prefs: SharedPreferences, name: String): Tuning? = runCatching {
        val parts = prefs.getString(customKey(name), null)?.split(";") ?: return null
        val bands = parts[0].split(",").map { it.toInt().coerceIn(-12, 12) }
        if (bands.size != frequencies.size) return null
        Tuning(bands, parts[1].toInt().coerceIn(-12, 6), parts[2].toBoolean(),
            parts[3].toInt().coerceIn(-100, 100),
            spatialMode(parts.getOrNull(4)),
            parts.getOrNull(5)?.toIntOrNull()?.coerceIn(0, 100) ?: 60,
            parts.getOrNull(6)?.toBooleanStrictOrNull() ?: oldSpatialEnabled(parts.getOrNull(4)))
    }.getOrNull()

    fun deleteCustom(prefs: SharedPreferences, name: String) {
        prefs.edit().putStringSet(CUSTOM_NAMES, customNames(prefs).toSet() - name)
            .remove(customKey(name)).apply()
    }

    fun selectProfile(prefs: SharedPreferences, route: Route?, selected: Profile) {
        val editor = prefs.edit()
        if (prefs.getBoolean(SMART, false) && route != null)
            editor.putString("route_${route.key}", selected.name)
        else editor.putString(MANUAL, selected.name)
        editor.apply()
    }

    fun resolve(context: Context, prefs: SharedPreferences = prefs(context)): Selection {
        val route = currentRoute(context)
        val manual = profile(prefs.getString(MANUAL, null))
        val selected = if (prefs.getBoolean(SMART, false) && route != null) {
            prefs.getString("route_${route.key}", null)?.let(::profile) ?: route.suggested
        } else manual
        val enabled = prefs.getBoolean(ENABLED, false)
        // Use the physical route, independently of the EQ profile. If Android
        // cannot identify the output, the manual Phone profile is the fallback.
        val compact = if (route != null) route.suggested == Profile.PHONE else selected == Profile.PHONE
        return Selection(route, selected, Config(enabled,
            enabled && prefs.getBoolean(BYPASS, false), tuning(prefs, selected), compact))
    }

    /** Query media routing where Android exposes it. Never guess a car from its Bluetooth name. */
    fun currentRoute(context: Context): Route? = runCatching {
        val manager = context.getSystemService(AudioManager::class.java) ?: return null
        val devices = if (Build.VERSION.SDK_INT >= 33) {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            manager.getAudioDevicesForAttributes(attributes)
        } else {
            // Connected devices are not necessarily selected routes. On older
            // Android only choose automatically when no external route exists.
            val available = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            if (available.any { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER &&
                    it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }) return null
            available.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        }
        val device = if (devices.isNotEmpty() && devices.all {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }) devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: devices.first()
            else devices.singleOrNull() ?: return null
        val suggested = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> Profile.PHONE
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET -> Profile.HEADPHONES
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> Profile.BLUETOOTH
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_LINE_ANALOG -> Profile.SPEAKER
            else -> Profile.GENERAL
        }
        val address = if (Build.VERSION.SDK_INT >= 28) runCatching { device.address }.getOrNull().orEmpty() else ""
        val label = device.productName.toString().ifBlank { suggested.name }
        val identity = "${device.type}:${address.ifBlank { label }}"
        val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        Route(key, label, suggested)
    }.getOrNull()
}
