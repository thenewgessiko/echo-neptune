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
val version = "3.0.$gitCount"
val neptuneAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val neptuneAbiSplits = providers.gradleProperty("neptuneAbiSplits").orNull == "true"

android {
    namespace = "dev.brahmkshatriya.echo"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.thenewgessiko.echoneptune"
        minSdk = 24
        targetSdk = 36
        versionCode = gitCount
        versionName = "v${version}_$gitHash($gitCount)"
        // Keep ordinary (including stable/nightly) builds universal.
        // AGP does not allow ndk.abiFilters and ABI splits simultaneously.
        if (!neptuneAbiSplits) {
            ndk {
                abiFilters.addAll(neptuneAbis)
            }
        }
    }

    if (neptuneAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include(*neptuneAbis.toTypedArray())
                isUniversalApk = true
            }
        }
    }

    buildTypes {
        getByName("debug") {
            val preview = providers.gradleProperty("neptunePreview").orNull == "true"
            applicationIdSuffix = if (preview) ".preview" else ".dev"
            if (preview) resValue("string", "app_name", "Echo Neptune Preview")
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
            resValue("string", "app_name", "Echo Neptune Nightly")
        }
        create("stable") {
            initWith(getByName("release"))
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