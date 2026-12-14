plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kotlinCompose)
    alias(libs.plugins.kotlinSerialization)
}

// Release signing comes only from the environment. Nothing secret is committed.
val releaseKeystore: String? = System.getenv("ANDROID_KEYSTORE_PATH")
val releaseKeystorePassword: String? = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias: String? = System.getenv("ANDROID_KEY_ALIAS")
val releaseKeyPassword: String? = System.getenv("ANDROID_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseKeystore, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrEmpty() }

// Self-update feed (Settings › About › Updates): -PhqUpdateFeed=<url> or HQ_UPDATE_FEED; empty means not set up.
val hqUpdateFeed: String = (findProperty("hqUpdateFeed") as String?) ?: System.getenv("HQ_UPDATE_FEED") ?: ""
// Demo sign-in (Google Play review): -PHQ_DEMO_PASSWORD=<password> or HQ_DEMO_PASSWORD. Empty means a typed demo.hq
// sign-in is always refused and only the Try the Demo button opens the demo. Never commit the value.
val hqDemoPassword: String = (findProperty("HQ_DEMO_PASSWORD") as String?) ?: System.getenv("HQ_DEMO_PASSWORD") ?: ""
// One source for the version name: hqVersionName in gradle.properties. tools/publish-update.sh passes a rising
// -PversionCode; debug builds keep 1.
val hqVersionName: String = (findProperty("hqVersionName") as String?)?.trim()?.takeIf { it.isNotEmpty() }
    ?: throw GradleException("Set hqVersionName in gradle.properties.")

// Fail closed: a release variant never builds unsigned or debug-signed.
gradle.taskGraph.whenReady {
    val includesRelease = allTasks.any { it.project == project && it.name.lowercase().contains("release") }
    if (includesRelease && !hasReleaseSigning) {
        throw GradleException(
            "Release signing is required. Set ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, " +
                "ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD (see README.md)."
        )
    }
}

android {
    namespace = "net.sitekings.hermeshq"
    compileSdk = 36

    defaultConfig {
        applicationId = "net.sitekings.hermeshq"
        minSdk = 28
        targetSdk = 36
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = hqVersionName
        buildConfigField("String", "UPDATE_FEED_URL", "\"" + hqUpdateFeed.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
        buildConfigField("String", "DEMO_PASSWORD", "\"" + hqDemoPassword.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // "direct" = sideloaded builds with the self-updater; "play" = Google Play (Play forbids self-updates,
    // so the updater and REQUEST_INSTALL_PACKAGES are removed; see src/play/AndroidManifest.xml).
    flavorDimensions += "store"
    productFlavors {
        create("direct") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "true")
            buildConfigField("boolean", "FOREGROUND_SERVICES", "true")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "false")
            // Play testing builds skip foreground services (Talk and live replies stop when HQ leaves the screen)
            // until the Play foreground-service declaration and its demo videos are done.
            buildConfigField("boolean", "FOREGROUND_SERVICES", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    // Settings › About › What's New reads the repository's CHANGELOG.md, copied into the assets at build time.
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/changelog"))
}

val copyChangelog by tasks.registering(Copy::class) {
    from(rootProject.file("CHANGELOG.md"))
    into(layout.buildDirectory.dir("generated/changelog"))
}
tasks.named("preBuild") { dependsOn(copyChangelog) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.browser)
    // Inline video cards in replies (upstream InlineVideoCardView plays with AVPlayer).
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    // GPT-Live: the WebRTC peer to OpenAI (upstream LiveVoiceSession.swift uses Google's WebRTC framework).
    implementation(libs.webrtc)

    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Screenshots of the real screens on the JVM (Robolectric native graphics), against upstream's fixture gateways.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Screenshot tests (ScreenTourTest) write their pictures rather than compare them.
tasks.withType<Test>().configureEach {
    systemProperty("roborazzi.test.record", "true")
    // Long runs share one Robolectric JVM; work left behind by earlier classes piles up until a Compose test can no longer
    // go idle. A fresh JVM every 60 classes keeps each test from inheriting that.
    forkEvery = 60
    System.getenv("HERMES_SHOTS_CREDENTIALS")?.let { environment("HERMES_SHOTS_CREDENTIALS", it) }
    System.getenv("HERMES_SHOTS_DIR")?.let { environment("HERMES_SHOTS_DIR", it) }
    System.getenv("HERMES_MENUS_CREDENTIALS")?.let { environment("HERMES_MENUS_CREDENTIALS", it) }
    System.getenv("HQ_PUBLISHED_FEED")?.let { environment("HQ_PUBLISHED_FEED", it) }
}
