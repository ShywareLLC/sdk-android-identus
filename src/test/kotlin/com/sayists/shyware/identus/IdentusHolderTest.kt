package com.sayists.shyware.identus

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.Base64

class IdentusHolderTest {
    // HKDF-SHA256(secret, no salt, "shyware-identus-holder:seed:<tenant>", 64), the
    // vector iOS and the web SDK check, so one device credential gives the same
    // wallet seed on every platform.
    @Test fun seedMatchesTheOtherPlatforms() {
        val seed = IdentusHolder.seed("11".repeat(32), "bigglom")
        assertEquals(64, seed.size)
        assertEquals(
            "d70b2b93d172f38a4734116da439e2a0b310bfed6761d765bc3ac76a115a80f2aec5b43b501565b7626e9e683b2a3ef15a3a608bbaeec6266ef69a292f8c93fa",
            seed.joinToString("") { "%02x".format(it) },
        )
    }

    @Test fun seedIsPerTenant() {
        assertNotEquals(IdentusHolder.seed("ab", "bigglom").toList(), IdentusHolder.seed("ab", "other").toList())
    }

    @Test fun databaseIsPerTenant() {
        assertEquals("shyware_identus_bigglom.db", IdentusHolder.databaseName("bigglom"))
    }

    @Test fun readsTheMessageAttachedToAnInvitation() {
        val offer = """{"id":"o-1","type":"https://didcomm.org/issue-credential/3.0/offer-credential","from":"did:peer:2.issuer","thid":"t-1","body":{},"attachments":[]}"""
        val invitation = """{"id":"i-1","type":"https://didcomm.org/out-of-band/2.0/invitation","from":"did:peer:2.issuer","body":{},"attachments":[{"id":"a","media_type":"application/json","data":{"json":$offer}}]}"""
        val link = "https://quorum.bigglom.com/didcomm?_oob=" + Base64.getUrlEncoder().withoutPadding().encodeToString(invitation.toByteArray())
        val attached = IdentusHolder.attachedMessage(link)
        assertEquals("o-1", attached["id"]!!.jsonPrimitive.content)
        assertEquals("t-1", attached["thid"]!!.jsonPrimitive.content)
    }

    @Test fun offerBodyDecodesWithoutMediaType() {
        val body = """{"goal_code":"Offer Credential","credential_preview":{"type":"https://didcomm.org/issue-credential/3.0/credential-credential","body":{"attributes":[{"name":"member","value":"true"},{"name":"tier","value":"x","mime_type":"text/plain"}]}},"formats":[]}"""
        val normalized = IdentusHolder.withMediaTypes(kotlinx.serialization.json.Json.parseToJsonElement(body))
        val attrs = normalized.jsonObject["credential_preview"]!!.jsonObject["body"]!!.jsonObject["attributes"]!!.jsonArray
        assertEquals(kotlinx.serialization.json.JsonNull, attrs[0].jsonObject["media_type"])
        assertEquals("text/plain", attrs[1].jsonObject["media_type"]!!.jsonPrimitive.content)
        kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromJsonElement(
            org.hyperledger.identus.walletsdk.edgeagent.protocols.issueCredential.OfferCredential.Body.serializer(), normalized)
    }
}
