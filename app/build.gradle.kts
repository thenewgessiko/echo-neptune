plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlinx.serialization)

    alias(libs.plugins.gms) apply false
    alias(libs.plugins.crashlytics) apply false
}

val hasGoogleServices = file("google-services.json").exists()
val gitHash = execute("git", "rev-parse", "HEAD").take(7)
val gitCount = execute("git", "rev-list", "--count", "HEAD").toInt()
// Release version is independent of the monotonically increasing Android versionCode.
val version = "3.0.15"
val neptuneAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

android {
    namespace = "dev.brahmkshatriya.echo"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.thenewgessiko.echoneptune"
        minSdk = 24
        targetSdk = 36
        versionCode = gitCount
        versionName = "v$version"
        // A single APK includes the native libraries for every supported ABI.
        ndk {
            abiFilters.addAll(neptuneAbis)
        }
    }

    buildTypes {
        getByName("debug") {
            val preview = providers.gradleProperty("neptunePreview").orNull == "true"
            // Normal Dev builds upgrade the installed Stable package, retaining its data.
            // Ship unsigned so the owner can sign with the same Neptune release keystore.
            // The explicitly requested, separately installed preview remains isolated.
            if (preview) {
                applicationIdSuffix = ".preview"
                resValue("string", "app_name", "Echo Neptune Preview")
            } else {
                signingConfig = null
            }
            // Development iteration resets for each new release series; bump for each dev build.
            versionNameSuffix = "-dev.6-account-section-fix"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
            )
        }
        create("nightly") {
            initWith(getByName("release"))
            applicationIdSuffix = ".nightly"
            versionNameSuffix = "_$gitHash($gitCount)"
            resValue("string", "app_name", "Echo Neptune Nightly")
        }
        create("stable") {
            initWith(getByName("release"))
            versionNameSuffix = "-Stable"
            // Preserve the tested extension runtime in the first Stable build.
            // Extensions are loaded dynamically; avoid untested R8/resource removal.
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    androidResources {
        @Suppress("UnstableApiUsage")
        generateLocaleConfig = true
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":common"))
    implementation(libs.kotlin.reflect)
    implementation(libs.bundles.androidx)
    implementation(libs.material)
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("androidx.transition:transition:1.6.0")
    implementation(libs.bundles.paging)
    implementation(libs.filekache)
    implementation(libs.bundles.room)
    ksp(libs.room.compiler)
    implementation(libs.bundles.koin)
    implementation(libs.bundles.media3)
    implementation("androidx.media3:media3-cast:1.8.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation(libs.bundles.coil)

    implementation(libs.pikolo)
    implementation(libs.fadingedgelayout)
    implementation(libs.fastscroll)
    implementation(libs.kenburnsview)
    implementation(libs.nestedscrollwebview)
    implementation(libs.acsbendi.webview)

    if (!hasGoogleServices) return@dependencies
    implementation(libs.bundles.firebase)
}

if (hasGoogleServices) {
    apply(plugin = libs.plugins.gms.get().pluginId)
    apply(plugin = libs.plugins.crashlytics.get().pluginId)
}

fun execute(vararg command: String): String = providers.exec {
    commandLine(*command)
}.standardOutput.asText.get().trim()
