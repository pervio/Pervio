import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.util.Base64
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Open-source builds without our Firebase config still work over SSH.
// Never put a service-account JSON/private key here.
if (file("google-services.json").isFile) {
    apply(plugin = "com.google.gms.google-services")
}

// The scripts that run on the computer ship inside the app and are laid down
// over SSH on connect — the same files, from the same folder, the iOS app
// bundles. They are staged under build/ so that they sit in the package as
// bin/… and templates/…, and nothing python leaves behind comes along.
val stagePervioAssets = tasks.register<Sync>("stagePervioAssets") {
    from(rootProject.file("../server/bin")) {
        into("bin")
        exclude("__pycache__/**", "**/*.pyc")
    }
    from(rootProject.file("../server/templates")) {
        into("templates")
    }
    into(layout.buildDirectory.dir("pervio-assets"))
}

fun sandboxForTheEmulator(): String? {
    val file = file(providers.environmentVariable("PERVIO_E2E_CONFIG").orNull ?: "/private/tmp/pervio-e2e-android/config.json")
    if (!file.isFile) return null
    @Suppress("UNCHECKED_CAST")
    val config = (JsonSlurper().parse(file) as Map<String, Any?>).toMutableMap()
    config["host"] = "10.0.2.2"
    return Base64.getEncoder().encodeToString(JsonOutput.toJson(config).toByteArray())
}

android {
    namespace = "app.pervio"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.pervio"
        minSdk = 26
        targetSdk = 37
        // Each build handed to testers carries a larger number than the last (dev/release.sh passes one made
        // from the date and time), or a phone that has the earlier one will not take it as an update.
        versionCode = providers.gradleProperty("pervioVersionCode").orNull?.toInt() ?: 1
        versionName = "0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The end-to-end tests are told which computer to talk to: the sandbox
        // the iOS end-to-end tests use (server/tests/e2e_ios/setup.sh start),
        // as its own config.json describes it, at the address an emulator
        // reaches this machine by. Where there is no sandbox they are skipped.
        sandboxForTheEmulator()?.let { testInstrumentationRunnerArguments["pervio_e2e_config"] = it }
    }

    // The release signing key and its passwords live outside the repository (by default
    // ~/.pervio-dev/android/keystore.properties; PERVIO_ANDROID_SIGNING names another file). Without
    // them a release build is unsigned — someone building the open-source code still gets an app.
    val signing = File(providers.environmentVariable("PERVIO_ANDROID_SIGNING").orNull
        ?: (System.getProperty("user.home") + "/.pervio-dev/android/keystore.properties"))
        .takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = File(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            // Not shrunk yet: kotlinx.serialization, sshj and Bouncy Castle reach classes by reflection, and
            // shrinking them needs keep rules worked out and tested first. The release is the debug build's
            // code less the test harness's way in (src/release/…/DebugBootstrap.kt is an empty one).
            isMinifyEnabled = false
            if (signing != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        named("main") {
            assets.directories.add(layout.buildDirectory.dir("pervio-assets").get().asFile.path)
        }
        // The reports the iOS tests are held to are what the page tests lay out too: read from where they are kept, not copied.
        named("androidTest") {
            assets.directories.add(rootProject.file("../ios/Tests/Fixtures/reports").path)
        }
    }
}

tasks.named("preBuild") { dependsOn(stagePervioAssets) }

dependencies {
    constraints {
        implementation(libs.androidx.fragment) {
            because("Google Play services brings an old Fragment; ActivityResult permission requests need 1.3+")
        }
    }
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.google.play.services.base)
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.termlib)
    // The formula library's published description carries what its own build and tests used (JitPack's template, JUnit, the test
    // runner, AppCompat); its classes use none of them, so none of them comes along.
    implementation(libs.androidmath) {
        exclude(group = "com.github.jitpack")
        exclude(group = "junit")
        exclude(group = "androidx.test")
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    debugImplementation(libs.compose.ui.test.manifest)
}
