// An Android library included as a subproject by consumer apps (like
// sdk-android): no explicit plugin version here, the including root manages it.
// A separate module so apps that never use Identus never pull in the Identus
// Kotlin edge agent and its dependencies.
plugins {
    id("com.android.library")
}

group = "com.sayists.shyware"
version = "0.1.1"

android {
    namespace = "com.sayists.shyware.identus"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST")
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
    implementation("app.cash.sqldelight:android-driver:2.0.1")
    implementation("app.cash.sqldelight:runtime:2.0.1")
    implementation("io.ktor:ktor-client-core:2.3.11")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
}
