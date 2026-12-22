// An Android library included as a subproject by consumer apps (like
// sdk-android): no explicit plugin version here, the including root manages it.
// A separate module so apps that never use Identus never pull in the Identus
// Kotlin edge agent and its dependencies.
plugins {
    id("com.android.library")
}

group = "com.sayists.shyware"
version = "0.1.2"

android {
    namespace = "com.sayists.shyware.identus"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST", "META-INF/*.kotlin_module")
            // Protobuf's well-known .proto files arrive from two dependencies (device-test APK).
            pickFirsts += setOf("google/protobuf/*.proto", "**/*.proto")
        }
    }
}

dependencies {
    // The Identus edge agent (KMP, Android variant). It brings bcprov-jdk15on 1.68;
    // sdk-android uses bcprov-jdk18on 1.80, the same classes, so the old one is
    // excluded to avoid duplicate classes.
    // anoncreds_uniffi is published only on GitHub Packages (a token even to
    // read). This holder takes JWT credentials only, so AnonCreds is left out.
    api("org.hyperledger.identus:sdk-android:5.0.0") {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
        exclude(group = "org.hyperledger", module = "anoncreds_uniffi")
        // The JVM build of Tink; apps already carry tink-android (androidx security-crypto), the same classes.
        exclude(group = "com.google.crypto.tink", module = "tink")
    }
    // The edge agent declares these runtime-only; the holder compiles against them.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("app.cash.sqldelight:android-driver:2.4.1")
    implementation("app.cash.sqldelight:runtime:2.4.1")
    implementation("app.cash.sqldelight:coroutines-extensions:2.4.1")
    // ktor stays on 2.x: Identus sdk-android 5.0.0 (the latest) is compiled
    // against ktor 2, and on ktor 3 its HttpClient setup fails at runtime
    // (NoClassDefFoundError: io.ktor.client.plugins.contentnegotiation.ContentNegotiation,
    // a class in 2.x and a plugin value in 3.x). Verified by the device test.
    implementation("io.ktor:ktor-client-core:2.3.11")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.google.crypto.tink:tink-android:1.24.0")
}

// The device test's APK, like an app, keeps one copy of the agent's crypto
// stack (mirrors the consumer apps' resolution; library consumers are unaffected).
configurations.matching { it.name.contains("AndroidTest") }.configureEach {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    exclude(group = "com.google.crypto.tink", module = "tink")
    resolutionStrategy.dependencySubstitution {
        substitute(module("org.bouncycastle:bcpkix-jdk15to18")).using(module("org.bouncycastle:bcpkix-jdk18on:1.80"))
        substitute(module("org.bouncycastle:bcpkix-jdk15on")).using(module("org.bouncycastle:bcpkix-jdk18on:1.80"))
        substitute(module("org.bouncycastle:bcutil-jdk15to18")).using(module("org.bouncycastle:bcutil-jdk18on:1.80"))
    }
}
