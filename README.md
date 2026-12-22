# sdk-android-identus

An in-app Identus holder (edge agent) for a tenant's membership credential, so a
person needs no separate wallet app. The Android twin of `sdk-ios-identus` and
`@shyware/sdk/clients/identusHolder`. Built on the Identus Kotlin SDK 5.0.0
(`org.hyperledger.identus:sdk-android`), JWT credentials only.

```kotlin
val holder = IdentusHolder.start(
    context, tenant = "bigglom", deviceSecretHex = device.secretHex,
    mediatorUrl = "https://quorum.bigglom.com/mediator",
    cloudAgentUrl = "https://quorum.bigglom.com/cloud-agent")
holder.acceptOffer(offer.invitationUrl)                 // from CredentialRecoveryClient
holder.answerRequest(request.invitationUrl, issuerDid)  // from TenantEnrollmentClient
holder.stop()
IdentusHolder.erase(context, "bigglom")                 // in a ShywareWipe.erase step, after revoking
```

The seed is derived from the Didit device credential's secret (HKDF-SHA256,
info `shyware-identus-holder:seed:<tenant>`), identical to iOS and web. Each
tenant gets its own database (`shyware_identus_<tenant>.db`). No UI.

Connectionless credential offers (the Cloud Agent's `credential-offers/invitation`)
are read here, since the Kotlin SDK's out-of-band handling covers proof requests
only; preview attributes without `media_type` are accepted.

## Consumer Gradle setup

The Identus SDK pulls in AnonCreds (published only on GitHub Packages), a JVM
Tink and old BouncyCastle builds. This library excludes them; the app also needs:

```kotlin
android {
    packaging {
        resources {
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST")
            pickFirsts += setOf("**/*.proto")
        }
    }
}
configurations.configureEach {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    exclude(group = "com.google.crypto.tink", module = "tink")
    resolutionStrategy.dependencySubstitution {
        listOf("bcpkix", "bcutil").forEach { m ->
            listOf("jdk15to18", "jdk15on").forEach { v ->
                substitute(module("org.bouncycastle:$m-$v")).using(module("org.bouncycastle:$m-jdk18on:1.80"))
            }
        }
    }
}
```

Docs: https://docs.shyware.fyi
