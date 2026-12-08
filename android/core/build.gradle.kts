// Everything that does not need Android: what the computer-side scripts print
// and how it is read, the commands sent over SSH, the SSH transport itself.
// A plain JVM library, so that its tests run on this machine in seconds and
// against the same fixtures and the same sandbox sshd the iOS tests use.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.sshj)
    implementation(libs.bouncycastle.prov)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mina.sshd.core)
    testRuntimeOnly(libs.slf4j.nop)
}

tasks.test {
    // The transport tests talk to the sandbox sshd the iOS end-to-end tests use
    // (server/tests/e2e_ios/setup.sh start). Where it is not up they are skipped
    // and say so; PERVIO_E2E_CONFIG names its config.json.
    environment("PERVIO_E2E_CONFIG", System.getenv("PERVIO_E2E_CONFIG") ?: "/private/tmp/pervio-e2e-android/config.json")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
