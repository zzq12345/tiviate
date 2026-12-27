package app.tiviate.data.sync

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** GitHub #193: a login written in the link ("http://user:pass@host/…") is sent as HTTP Basic login. */
class UrlLoginTest {
    @Test
    fun theLoginInTheLinkIsSentAsBasic() {
        val req = HttpClients.withUrlLogin(Request.Builder().url("http://tv:p%40ss@192.168.1.5:9981/playlist/auth/channels").build())
        assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString("tv:p@ss".toByteArray()), req.header("Authorization"))
        assertEquals("http://192.168.1.5:9981/playlist/auth/channels", req.url.toString())
    }

    @Test
    fun linksWithoutALoginAndOwnLoginsAreLeftAlone() {
        val plain = Request.Builder().url("http://host/list.m3u").build()
        assertSame(plain, HttpClients.withUrlLogin(plain))
        assertNull(HttpClients.withUrlLogin(plain).header("Authorization"))
        val own = Request.Builder().url("http://a:b@host/x").header("Authorization", "Bearer t").build()
        assertEquals("Bearer t", HttpClients.withUrlLogin(own).header("Authorization"))
    }

    /** X-03: TLS may fall back to plain http only for a credential-free TV .flv GET, never with a login. */
    @Test
    fun tlsDowngradeOnlyForCredentialFreeFlvOnTv() {
        val flv = Request.Builder().url("https://host/live.flv?token=x").build()
        assertEquals(app.tiviate.BuildConfig.FORM_FACTOR == "tv", HttpClients.tlsDowngradeAllowed(flv))
        assertFalse(HttpClients.tlsDowngradeAllowed(Request.Builder().url("https://host/playlist.m3u").build()))
        assertFalse(HttpClients.tlsDowngradeAllowed(Request.Builder().url("https://host/guide.xml.gz").build()))
        assertFalse(HttpClients.tlsDowngradeAllowed(
            Request.Builder().url("https://host/live.flv").header("Authorization", "Basic x").build()))
        assertFalse(HttpClients.tlsDowngradeAllowed(
            Request.Builder().url("https://host/live.flv").header("Cookie", "s=1").build()))
        assertFalse(HttpClients.tlsDowngradeAllowed(Request.Builder().url("https://user:pass@host/live.flv").build()))
        assertFalse(HttpClients.tlsDowngradeAllowed(Request.Builder().url("http://host/live.flv").build()))
    }
}
