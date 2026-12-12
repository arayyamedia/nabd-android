package com.arayya.nabd.android

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The phone, without a phone. */
class FakePhone : NabdNative {
    var token: String? = "a".repeat(64)
    var permission = "granted"
    val kv = mutableMapOf<String, String>()
    var secret: String? = null
    override fun deviceInfo(): Map<String, Any?> = mapOf(
        "platform" to "android", "token" to token, "permission" to permission, "locale" to "ar-KW",
        "timezone" to "Asia/Kuwait", "app_version" to "1.0.0", "os_version" to "16", "model" to "Google Pixel 9",
    )
    override fun kvGet(key: String) = kv[key]
    override fun kvSet(key: String, value: String?) {
        if (value == null) kv.remove(key) else kv[key] = value
    }
    override fun secretGet() = secret
    override fun secretSet(value: String?) {
        secret = value
    }
}

data class Call(val method: String, val path: String, val auth: String?, val body: Map<String, Any?>) {
    override fun toString() = "$method $path"
}

/** A tiny Nabd: remembers calls; answers like the real SDK API. */
class FakeNabd {
    val calls = mutableListOf<Call>()
    val validSecrets = mutableMapOf<String, String>()
    val tags = mutableMapOf<String, MutableMap<String, String>>()
    val linked = mutableMapOf<String, String?>()
    val patches = mutableListOf<Map<String, Any?>>()
    var failStatus: Int? = null
    var n = 0
    var down = false
    var logoutDown = false
    var refuseLoginCode: String? = null
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.createContext("/") { ex ->
            val text = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            @Suppress("UNCHECKED_CAST")
            val body = if (text.isEmpty()) emptyMap() else NabdApi.fromJson(JSONObject(text)) as Map<String, Any?>
            val (status, out) = synchronized(this) { answer(ex.requestMethod, ex.requestURI.path, ex.requestHeaders.getFirst("Authorization"), body) }
            val bytes = (out?.let { NabdApi.toJson(it).toString() } ?: "").toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) } else ex.close()
        }
        server.executor = Executors.newFixedThreadPool(4)
        server.start()
    }

    fun stop() = try { server.stop(0) } catch (_: Exception) {}

    private fun err(code: String, m: String) = mapOf("error" to mapOf("code" to code, "message" to m))

    private fun answer(method: String, path: String, auth: String?, body: Map<String, Any?>): Pair<Int, Any?> {
        calls.add(Call(method, path, auth, body))
        if (down) return 503 to err("down", "down")
        val m = auth?.let { Regex("^Device (.+)\\.(.+)$").find(it) }
        val proven = if (m != null && validSecrets[m.groupValues[1]] == m.groupValues[2]) m.groupValues[1] else null
        if (path == "/v1/sdk/devices") {
            if (proven != null) return 200 to mapOf("device_id" to proven, "device_secret" to null, "linked" to true)
            n++
            val id = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
            val s = "S".repeat(42) + n
            validSecrets[id] = s
            tags[id] = mutableMapOf()
            return 201 to mapOf("device_id" to id, "device_secret" to s, "linked" to false)
        }
        if (proven == null) return 401 to err("device_unknown", "no")
        failStatus?.let { return it to err("temporary", "try later") }
        if (method == "PATCH") {
            patches.add(body)
            @Suppress("UNCHECKED_CAST")
            val t = body["tags"] as? Map<String, Any?>
            if (t != null && t.size > 100) return 422 to err("too_many_tags", "At most 100 tags per call.")
            t?.forEach { (k, v) -> if (v == null) tags[proven]!!.remove(k) else tags[proven]!![k] = v.toString() }
            return 200 to mapOf("ok" to true)
        }
        if (path.endsWith("/login")) {
            refuseLoginCode?.let { return 403 to err(it, "refused") }
            val ext = body["external_id"] as? String
            if (linked[proven] != ext) tags[proven] = mutableMapOf() // a different person starts with no tags
            linked[proven] = ext
            return 200 to mapOf("ok" to true)
        }
        if (path.endsWith("/logout")) {
            if (logoutDown) return 503 to null
            linked[proven] = null
            tags[proven] = mutableMapOf()
            return 200 to mapOf("ok" to true)
        }
        return 404 to err("not_found", "?")
    }
}

class CoreTest {
    private lateinit var nabd: FakeNabd
    private lateinit var phone: FakePhone
    private var now = 1_796_983_200_000L
    private var loginNeeded = 0

    private fun make() = NabdCore(phone, NabdApi(nabd.url, "app-1"), now = { now }, loginNeeded = { loginNeeded++ })
    private fun paths() = nabd.calls.map { it.toString() }
    private fun expectCode(code: String, f: () -> Unit) {
        try {
            f()
            fail("expected $code")
        } catch (e: NabdException) {
            assertEquals(code, e.code)
        }
    }

    @Before fun setUp() {
        nabd = FakeNabd()
        phone = FakePhone()
        loginNeeded = 0
    }

    @After fun tearDown() = nabd.stop()

    @Test fun noTokenYetTagsWaitForTheFirstRegistration() {
        phone.token = null
        val c = make()
        c.start()
        c.setTags(mapOf("premium" to "1"))
        assertTrue(nabd.calls.isEmpty())
        phone.token = "b".repeat(64)
        c.sync()
        assertEquals(listOf("POST /v1/sdk/devices", "PATCH /v1/sdk/apps/app-1/devices/${c.deviceId}"), paths())
        assertEquals(mapOf("premium" to "1"), nabd.tags[c.deviceId])
        val reg = nabd.calls[0].body
        assertEquals("app-1", reg["app_id"])
        assertEquals("ar", reg["lang"])
        assertEquals("android", reg["platform"])
        assertNull("no apns_env on Android", reg["apns_env"])
        assertEquals(NABD_SDK_VERSION, reg["sdk_version"])
    }

    @Test fun credentialKeptAndProvesTheDeviceNothingChangedNoCall() {
        val c = make()
        c.start()
        assertEquals(c.deviceId, phone.kv["device_id"])
        val secret = phone.secret!!
        assertFalse("the secret is never in the plain store", phone.kv.values.any { it.contains(secret) })
        nabd.calls.clear()
        val again = make()
        again.start()
        assertTrue("same fields within 24 h", nabd.calls.isEmpty())
        again.setLanguage("en")
        assertEquals(listOf("POST /v1/sdk/devices"), paths())
        assertEquals("Device ${c.deviceId}.$secret", nabd.calls[0].auth)
        assertEquals("en", nabd.calls[0].body["lang"])
        now += 25 * 3600_000L
        nabd.calls.clear()
        again.sync()
        assertEquals("once a day even when nothing changed", listOf("POST /v1/sdk/devices"), paths())
    }

    @Test fun loginOncePerDayRefusedTokenReportedAndDropped() {
        val c = make()
        c.start()
        nabd.calls.clear()
        c.login("333", "tok")
        c.login("333", "tok2")
        assertEquals(listOf("POST /v1/sdk/apps/app-1/devices/${c.deviceId}/login"), paths())
        assertEquals(mapOf("external_id" to "333", "identity_token" to "tok"), nabd.calls[0].body)
        nabd.refuseLoginCode = "identity_expired"
        expectCode("identity_expired") { c.login("444", "old") }
        nabd.calls.clear()
        c.sync(force = true)
        assertTrue("not retried", nabd.calls.none { it.path.endsWith("/login") })
        assertEquals("333", c.externalId)
    }

    @Test fun syncBeforeStartProvesTheDeviceAndKeepsTheLogin() {
        val c = make()
        c.start()
        c.login("333", "tok")
        nabd.calls.clear()
        loginNeeded = 0
        now += 25 * 3600_000L
        val again = make()
        again.sync(force = true)
        again.start()
        val secret = phone.secret!!
        assertTrue(nabd.calls.filter { it.path == "/v1/sdk/devices" }.all { it.auth == "Device ${c.deviceId}.$secret" })
        assertEquals(c.deviceId, again.deviceId)
        assertEquals("Nabd keeps the login", "333", nabd.linked[c.deviceId])
        assertEquals("333", again.externalId)
        assertEquals(0, loginNeeded)
    }

    @Test fun linkedExternalIdReadsTheSavedLinkNullAfterLogout() {
        val c = make()
        c.start()
        c.login("333", "tok")
        val again = make()
        assertEquals("loaded from the phone without start()", "333", again.linkedExternalId())
        again.logout()
        assertNull(again.linkedExternalId())
    }

    @Test fun reachable() {
        val c = make()
        c.start()
        assertFalse("not linked", c.reachable("333"))
        c.login("333", "tok")
        assertTrue(c.reachable("333"))
        assertFalse("another user", c.reachable("444"))
        phone.permission = "denied"
        assertFalse("notifications off", c.reachable("333"))
        phone.permission = "granted"
        phone.token = "b".repeat(64) // a new token Nabd has not accepted yet
        assertFalse(c.reachable("333"))
        c.sync(force = true)
        assertTrue(c.reachable("333"))
        c.logout()
        assertFalse(c.reachable("333"))
        assertTrue("a guest phone is reached by «everyone» messages", c.reachable(null))
    }

    @Test fun nabdForgotTheDevice401RegistersAgainRestoresTagsAsksForLogin() {
        val c = make()
        c.start()
        c.setTags(mapOf("premium" to "1", "city" to "kw"))
        c.login("333", "tok")
        val old = c.deviceId
        nabd.validSecrets.clear() // e.g. the user was deleted on the server
        c.setTags(mapOf("city" to null))
        assertNotEquals(old, c.deviceId)
        assertEquals(mapOf("premium" to "1"), nabd.tags[c.deviceId])
        assertNull("the identity token is short-lived: the app logs in again", c.externalId)
    }

    @Test fun staleCredentialAtRegistrationGetsANewOne() {
        val c = make()
        c.start()
        c.setTags(mapOf("premium" to "1"))
        c.login("333", "tok")
        nabd.validSecrets.clear()
        c.setLanguage("en") // registers with a proof Nabd no longer accepts → 201 new secret
        assertEquals(mapOf("premium" to "1"), nabd.tags[c.deviceId])
        assertNull(c.externalId)
    }

    @Test fun nabdUnreachableChangesWaitForTheNextSync() {
        val c = make()
        c.start()
        nabd.down = true
        assertTrue(c.tagsSynced())
        c.setTags(mapOf("premium" to "1")) // no throw: it is kept
        assertFalse("Nabd has not accepted the tag yet", c.tagsSynced())
        c.setPushEnabled(false)
        assertNotNull(phone.kv["pending"])
        nabd.down = false
        nabd.calls.clear()
        val later = make() // even after the app restarts
        later.start()
        val patch = nabd.calls.filter { it.method == "PATCH" }
        assertEquals(1, patch.size)
        assertEquals(mapOf("tags" to mapOf("premium" to "1"), "push_enabled" to false), patch[0].body)
        assertNull(phone.kv["pending"])
        assertTrue(later.tagsSynced())
    }

    @Test fun logoutUnlinksAndClearsTagsHereAndOnNabd() {
        val c = make()
        c.start()
        c.setTags(mapOf("premium" to "1"))
        c.login("333", "tok")
        c.logout()
        assertEquals("/v1/sdk/apps/app-1/devices/${c.deviceId}/logout", nabd.calls.last().path)
        assertEquals(emptyMap<String, String>(), nabd.tags[c.deviceId])
        assertNull(c.externalId)
        assertNull(phone.kv["tags"])
    }

    @Test fun jobsRunOneAtATimeInOrder() {
        val c = make()
        val ex = Executors.newSingleThreadExecutor() // how Nabd.kt runs them
        val f = listOf(
            ex.submit { c.start() },
            ex.submit { c.setTags(mapOf("a" to "1")) },
            ex.submit { c.setTags(mapOf("b" to "2")) },
            ex.submit { c.login("1", "t") },
        )
        f.forEach { it.get(30, TimeUnit.SECONDS) }
        ex.shutdown()
        assertEquals(mapOf("a" to "1", "b" to "2"), nabd.tags[c.deviceId])
        assertEquals("POST /v1/sdk/devices", nabd.calls.first().toString())
        assertEquals(1, nabd.calls.count { it.path.endsWith("/login") })
    }

    @Test fun tagsSetBeforeTheFirstLoginSurviveIt() {
        val c = make()
        c.start()
        c.setTags(mapOf("city" to "kw"))
        c.login("333", "tok")
        assertEquals(mapOf("city" to "kw"), nabd.tags[c.deviceId])
    }

    @Test fun anotherPersonDoesNotInheritThePreviousTags() {
        val c = make()
        c.start()
        c.login("A", "tok")
        c.setTags(mapOf("vip" to "1"))
        now += 60_000
        c.login("B", "tok")
        assertEquals(emptyMap<String, String>(), nabd.tags[c.deviceId])
        nabd.validSecrets.clear() // a later re-key must not send A's tags for B either
        c.sync(force = true)
        assertEquals(emptyMap<String, String>(), nabd.tags[c.deviceId])
    }

    @Test fun logoutThatCouldNotReachNabdIsKeptAndSentLater() {
        val c = make()
        c.start()
        c.login("333", "tok")
        nabd.logoutDown = true
        c.logout()
        assertEquals("1", phone.kv["pending_logout"])
        assertEquals("not reached yet", "333", nabd.linked[c.deviceId])
        nabd.logoutDown = false
        val later = make()
        later.start()
        assertNull(nabd.linked[c.deviceId])
        assertNull(phone.kv["pending_logout"])
    }

    @Test fun temporaryRefusalsKeepChangesTags100PerCall() {
        val c = make()
        c.start()
        nabd.failStatus = 409
        c.setPushEnabled(false) // app paused on Nabd: kept, not thrown away
        assertTrue(phone.kv["pending"]!!.contains("push_enabled"))
        nabd.failStatus = null
        c.setTags((0 until 150).associate { "k$it" to "v" })
        assertEquals(150, nabd.tags[c.deviceId]!!.size)
        @Suppress("UNCHECKED_CAST")
        assertTrue(nabd.patches.all { ((it["tags"] as? Map<String, Any?>) ?: emptyMap()).size <= 100 })
        assertTrue(nabd.patches.any { it["push_enabled"] == false })
        assertNull(phone.kv["pending"])
    }

    @Test fun aTagNabdWouldRefuseIsRefusedAtOnce() {
        val c = make()
        c.start()
        expectCode("invalid_argument") { c.setTags(mapOf("bad key!" to "1")) }
        expectCode("invalid_argument") { c.setTags(mapOf("k" to "x".repeat(257))) }
        c.setTags(mapOf("ok" to "1"))
        assertEquals(mapOf("ok" to "1"), nabd.tags[c.deviceId])
    }

    @Test fun loginBeforeAPushTokenSaysSo() {
        phone.token = null
        val c = make()
        c.start()
        expectCode("not_registered") { c.login("333", "tok") }
    }

    @Test fun aReKeyTellsTheAppToLogInAgain() {
        val c = make()
        c.start()
        c.login("333", "tok")
        loginNeeded = 0
        nabd.validSecrets.clear()
        c.sync(force = true)
        assertEquals(1, loginNeeded)
        assertNull(c.externalId)
    }

    @Test fun networkErrorIsKeptNotThrown() {
        val c = make()
        c.start()
        nabd.stop() // nothing listens any more
        c.setPushEnabled(true)
        assertNotNull(phone.kv["pending"])
    }
}
