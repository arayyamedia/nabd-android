package com.arayya.nabd.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The core against a real Nabd server (skipped unless NABD_E2E_ENDPOINT is set). The Nabd service's test suite runs
 * it with a fresh app and then checks what the server stored.
 */
class E2ETest {
    private fun identity(app: String, ext: String, secret: String, ttl: Long = 600): String {
        val exp = System.currentTimeMillis() / 1000 + ttl
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        val sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("$app|$ext|$exp".toByteArray()))
        return "$exp.$sig"
    }

    @Test fun againstARealNabd() {
        val ep = System.getenv("NABD_E2E_ENDPOINT")
        assumeTrue("NABD_E2E_ENDPOINT not set", ep != null)
        val app = System.getenv("NABD_E2E_APP_ID")!!
        val secret = System.getenv("NABD_E2E_IDENTITY_SECRET")!!
        val phone = FakePhone().apply { token = "e2e-android-" + "x".repeat(40) }
        val log = mutableListOf<String>()
        fun make() = NabdCore(phone, NabdApi(ep!!, app), log = { log.add(it) })

        val c = make()
        c.start()
        val id = c.deviceId
        assertNotNull("registered: $log", id)
        c.setTags(mapOf("city" to "kw")) // before login: Nabd clears tags on login, the SDK sends them again
        assertTrue(c.tagsSynced())

        // a token signed with the wrong secret is refused and reported
        try {
            c.login("444", identity(app, "444", "not-the-secret"))
            throw AssertionError("a forged identity token was accepted")
        } catch (e: NabdException) {
            assertEquals(403, e.status)
            assertTrue(e.code, e.code.startsWith("identity_"))
        }
        c.login("333", identity(app, "333", secret))
        assertEquals("333", c.externalId)
        assertTrue(c.reachable("333"))
        c.setTags(mapOf("plan" to "pro"))
        assertTrue(c.tagsSynced())

        // the app restarts: the saved credential proves the same device, the login stays
        val again = make()
        again.sync(force = true)
        assertEquals(id, again.deviceId)
        assertTrue(again.reachable("333"))
        again.setPushEnabled(true)

        System.getenv("NABD_E2E_OUT")?.let { File(it).writeText(id!!) }
    }
}
