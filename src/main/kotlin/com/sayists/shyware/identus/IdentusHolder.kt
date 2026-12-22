package com.sayists.shyware.identus

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ArraySerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.hyperledger.identus.walletsdk.SdkPlutoDb
import org.hyperledger.identus.walletsdk.apollo.ApolloImpl
import org.hyperledger.identus.walletsdk.castor.CastorImpl
import org.hyperledger.identus.walletsdk.castor.resolvers.PrismDIDApiResolver
import org.hyperledger.identus.walletsdk.domain.models.ApiImpl
import org.hyperledger.identus.walletsdk.domain.models.AttachmentDescriptor
import org.hyperledger.identus.walletsdk.domain.models.Credential
import org.hyperledger.identus.walletsdk.domain.models.DID
import org.hyperledger.identus.walletsdk.domain.models.Seed
import org.hyperledger.identus.walletsdk.domain.models.httpClient
import org.hyperledger.identus.walletsdk.edgeagent.EdgeAgent
import org.hyperledger.identus.walletsdk.edgeagent.mediation.BasicMediatorHandler
import org.hyperledger.identus.walletsdk.edgeagent.protocols.ProtocolType
import org.hyperledger.identus.walletsdk.edgeagent.protocols.issueCredential.IssueCredential
import org.hyperledger.identus.walletsdk.edgeagent.protocols.issueCredential.OfferCredential
import org.hyperledger.identus.walletsdk.edgeagent.protocols.proofOfPresentation.RequestPresentation
import org.hyperledger.identus.walletsdk.mercury.MercuryImpl
import org.hyperledger.identus.walletsdk.mercury.resolvers.DIDCommWrapper
import org.hyperledger.identus.walletsdk.pluto.PlutoImpl
import org.hyperledger.identus.walletsdk.pluto.data.DbConnection
import org.hyperledger.identus.walletsdk.pollux.PolluxImpl
import org.hyperledger.identus.walletsdk.pollux.models.JWTCredential
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// An in-app Identus holder (edge agent) for a tenant's membership credential,
// so the person needs no separate wallet app. The Android twin of
// sdk-ios-identus and the web SDK's clients/identusHolder.
//
// A separate module so apps that never use Identus never pull in Hyperledger
// Identus's Kotlin edge agent. It receives DIDComm through the tenant's
// mediator and resolves the issuer's PRISM DID through the tenant's public,
// read-only resolver route (<cloud agent>/dids/<did>).
//
//   acceptOffer(invitationUrl)    CredentialRecoveryClient.requestCredential -> offer link
//   answerRequest(invitationUrl)  TenantEnrollmentClient.requestPresentation -> request link
//
// Keys: the agent's seed is derived from the Didit device credential's secret
// (HKDF, per tenant), byte-for-byte as on iOS and the web: no secret of its own
// to keep. If the device credential goes, the person verifies with Didit
// again and gets a new credential; the old one is revoked.
//
// Storage: one SQLite database per tenant, databaseName(tenant). erase()
// deletes it; call it from a ShywareWipe.erase step after revoking the
// credential.
//
// No UI.

class IdentusHolderException(message: String) : Exception(message)

class IdentusHolder private constructor(val tenant: String, val agent: EdgeAgent) {

    /** The credentials this holder keeps. */
    suspend fun credentials(): List<Credential> = agent.getAllCredentials().first()

    /** Whether this holder keeps a credential from [issuer] (any issuer when null). */
    suspend fun holdsCredential(issuer: String?): Boolean = credentials().any { issuer == null || it.issuer == issuer }

    /**
     * Accepts a connectionless credential offer (the Cloud Agent's
     * `credential-offers/invitation`) and waits for the credential. The Kotlin
     * edge agent's own out-of-band handling covers connectionless proof
     * requests only, so the offer is read here and answered with the agent's
     * own request builder.
     */
    suspend fun acceptOffer(invitationUrl: String, timeoutMs: Long = 120_000): Credential {
        val attached = attachedMessage(invitationUrl)
        if (attached.str("type") != ProtocolType.DidcommOfferCredential.value) throw IdentusHolderException("That link isn't a credential offer.")
        val own = agent.createNewPeerDID(updateMediator = true)
        val offer = OfferCredential(
            id = attached.str("id") ?: throw IdentusHolderException("The offer has no id."),
            body = json.decodeFromJsonElement(OfferCredential.Body.serializer(), withMediaTypes(attached["body"] ?: throw IdentusHolderException("The offer has no body."))),
            attachments = attachments(attached),
            thid = attached.str("thid"),
            from = DID(attached.str("from") ?: throw IdentusHolderException("The offer names no issuer.")),
            to = own,
        )
        val subject = agent.createNewPrismDID(alias = "$tenant member")
        val request = agent.prepareRequestCredentialWithIssuer(subject, offer).makeMessage()
        val thid = request.thid ?: offer.thid
        val before = agent.handleReceivedMessagesEvents().first().map { it.id }.toSet()
        agent.sendMessage(request)
        val issued = withTimeout(timeoutMs) {
            while (true) {
                val match = agent.handleReceivedMessagesEvents().first().firstOrNull {
                    it.id !in before && it.piuri == ProtocolType.DidcommIssueCredential.value && (thid == null || it.thid == thid)
                }
                if (match != null) return@withTimeout match
                delay(1000)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
        return agent.processIssuedCredentialMessage(IssueCredential.fromMessage(issued))
    }

    /** Answers a connectionless proof request with a stored credential (newest from [issuer], else newest). */
    suspend fun answerRequest(invitationUrl: String, issuer: String?) {
        val attached = attachedMessage(invitationUrl)
        if (attached.str("type") != ProtocolType.DidcommRequestPresentation.value) throw IdentusHolderException("That link isn't a proof request.")
        val all = credentials()
        val credential = (issuer?.let { iss -> all.filter { it.issuer == iss } } ?: all).lastOrNull { it is JWTCredential } as? JWTCredential
            ?: throw IdentusHolderException("No membership credential on this device.")
        val request = RequestPresentation(
            id = attached.str("id") ?: throw IdentusHolderException("The request has no id."),
            body = json.decodeFromJsonElement(RequestPresentation.Body.serializer(), withMediaTypes(attached["body"] ?: throw IdentusHolderException("The request has no body."))),
            attachments = attachments(attached),
            thid = attached.str("thid"),
            from = DID(attached.str("from") ?: throw IdentusHolderException("The request names no verifier.")),
            to = agent.createNewPeerDID(updateMediator = true),
        )
        agent.sendMessage(agent.preparePresentationForRequestProof(request, credential).makeMessage())
    }

    suspend fun stop() {
        agent.stopFetchingMessages()
        agent.stop()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun databaseName(tenant: String) = "shyware_identus_$tenant.db"

        /** Erases the holder's database for [tenant]. Stop the holder first. */
        fun erase(context: Context, tenant: String) {
            context.applicationContext.deleteDatabase(databaseName(tenant))
        }

        /** The holder's seed (64 bytes): HKDF-SHA256(device secret, no salt, "shyware-identus-holder:seed:<tenant>"). */
        fun seed(deviceSecretHex: String, tenant: String): ByteArray {
            val secret = deviceSecretHex.hexBytes() ?: throw IdentusHolderException("No device credential.")
            if (secret.isEmpty()) throw IdentusHolderException("No device credential.")
            val prk = hmac(ByteArray(32), secret)
            val info = "shyware-identus-holder:seed:$tenant".toByteArray()
            val out = ByteArray(64)
            var block = ByteArray(0)
            var offset = 0
            var counter = 1
            while (offset < out.size) {
                block = hmac(prk, block + info + byteArrayOf(counter.toByte()))
                val n = minOf(block.size, out.size - offset)
                System.arraycopy(block, 0, out, offset, n)
                offset += n
                counter++
            }
            return out
        }

        /** The mediator's DID, from its out-of-band invitation endpoint (`<mediator>/invitationOOB`). */
        suspend fun mediatorDID(mediatorUrl: String): DID = withContext(Dispatchers.IO) {
            val conn = URL(mediatorUrl.trimEnd('/') + "/invitationOOB").openConnection() as HttpURLConnection
            val text = try { conn.inputStream.bufferedReader().readText().trim() } finally { conn.disconnect() }
            val invitation = if (text.startsWith("{")) json.parseToJsonElement(text).jsonObject else oobJson(text)
            DID(invitation.str("from") ?: throw IdentusHolderException("The mediator's invitation couldn't be read."))
        }

        /**
         * Starts the holder for one tenant.
         * @param deviceSecretHex the Didit device credential's secret (DiditDevice.secretHex)
         * @param mediatorUrl e.g. https://quorum.bigglom.com/mediator
         * @param cloudAgentUrl the tenant's public resolver base, e.g. https://quorum.bigglom.com/cloud-agent
         */
        suspend fun start(context: Context, tenant: String, deviceSecretHex: String, mediatorUrl: String, cloudAgentUrl: String): IdentusHolder {
            val seed = seed(deviceSecretHex, tenant)
            val apollo = ApolloImpl()
            val castor = CastorImpl(apollo).apply { addResolver(PrismDIDApiResolver(apollo, cloudAgentUrl.trimEnd('/'))) }
            val pluto = PlutoImpl(TenantDbConnection(databaseName(tenant)))
            pluto.start(context.applicationContext)
            val mercury = MercuryImpl(castor, DIDCommWrapper(castor, pluto, apollo), ApiImpl(httpClient()))
            val pollux = PolluxImpl(apollo, castor)
            val handler = BasicMediatorHandler(mediatorDID(mediatorUrl), mercury, BasicMediatorHandler.PlutoMediatorRepositoryImpl(pluto))
            val agent = EdgeAgent(apollo, castor, pluto, mercury, pollux, Seed(seed), null, handler)
            agent.start()
            agent.startFetchingMessages(2)
            return IdentusHolder(tenant, agent)
        }

        /** The DIDComm message attached to an out-of-band invitation link (`...?_oob=<base64url JSON>`). */
        internal fun attachedMessage(invitationUrl: String): JsonObject {
            val invitation = oobJson(invitationUrl)
            val attachment = invitation["attachments"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw IdentusHolderException("That link carries no request.")
            val data = attachment["data"]?.jsonObject ?: throw IdentusHolderException("That link carries no request.")
            data["json"]?.let { return it.jsonObject }
            data["base64"]?.jsonPrimitive?.content?.let { return json.parseToJsonElement(String(decodeBase64Url(it))).jsonObject }
            throw IdentusHolderException("That link carries no request.")
        }

        internal fun oobJson(link: String): JsonObject {
            val query = link.substringAfter('?', "")
            val oob = query.split('&').firstOrNull { it.startsWith("_oob=") }?.removePrefix("_oob=")
                ?: throw IdentusHolderException("That isn't an invitation link.")
            return json.parseToJsonElement(String(decodeBase64Url(java.net.URLDecoder.decode(oob, "UTF-8")))).jsonObject
        }

        /**
         * The Cloud Agent leaves `media_type` off preview attributes (or calls it
         * `mime_type`); the Kotlin SDK's serializer requires the key, so it is
         * filled in from `mime_type`, else null.
         */
        internal fun withMediaTypes(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { (key, value) ->
                if (key == "attributes" && value is kotlinx.serialization.json.JsonArray) kotlinx.serialization.json.JsonArray(value.map { attr ->
                    if (attr is JsonObject && "media_type" !in attr) JsonObject(attr + ("media_type" to (attr["mime_type"] ?: kotlinx.serialization.json.JsonNull))) else attr
                }) else withMediaTypes(value)
            })
            is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(element.map { withMediaTypes(it) })
            else -> element
        }

        private fun attachments(message: JsonObject): Array<AttachmentDescriptor> =
            json.decodeFromJsonElement(ArraySerializer(AttachmentDescriptor.serializer()), message["attachments"] ?: throw IdentusHolderException("The message has no attachments."))

        private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content

        private fun decodeBase64Url(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trimEnd('=').replace('+', '-').replace('/', '_'))

        private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

        private fun String.hexBytes(): ByteArray? {
            if (length % 2 != 0) return null
            return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null }
        }
    }
}

/** Pluto's Android connection under a per-tenant database name (the SDK's default is one shared "prism.db"). */
private class TenantDbConnection(private val name: String) : DbConnection {
    override var driver: SqlDriver? = null
    override suspend fun connectDb(context: Any?): SqlDriver {
        val androidContext = context as? Context ?: throw IdentusHolderException("Pluto needs an Android context.")
        return AndroidSqliteDriver(SdkPlutoDb.Schema, androidContext, name).also { driver = it }
    }
}
