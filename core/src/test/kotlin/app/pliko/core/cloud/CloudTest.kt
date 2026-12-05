package app.pliko.core.cloud

import app.pliko.core.server.FileResponses
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudTest {
    @Test fun dropboxHeaderIsAscii() {
        val h = DropboxFileSource.headerJson(buildJsonObject { put("path", "/Zdjęcia/ż.jpg") })
        assertTrue(h.all { it.code < 128 })
        assertEquals("{\"path\":\"/Zdj\\u0119cia/\\u017c.jpg\"}", h)
    }

    @Test fun ownCloudUrl() {
        assertEquals("https://cloud.example.com/remote.php/dav/files/jan%20k", CloudSources.ownCloudDavUrl("cloud.example.com/", "jan k"))
        assertEquals("http://nas:8080/remote.php/dav/files/a", CloudSources.ownCloudDavUrl("http://nas:8080/remote.php/dav/files/a", "x"))
    }

    @Test fun pkceAndAuthUrl() {
        val p = OAuth.pkce()
        val url = OAuth.authorizationUrl(OAuth.config(CloudProvider.DROPBOX, "abc", null), p)
        assertTrue(url.contains("code_challenge=${p.challenge}"))
        assertTrue(url.contains("token_access_type=offline"))
        assertTrue(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A53682%2F"))
    }

    @Test fun ranges() {
        assertEquals(0L to 99L, FileResponses.parseRange("bytes=0-99", 1000))
        assertEquals(900L to 999L, FileResponses.parseRange("bytes=900-", 1000))
        assertEquals(950L to 999L, FileResponses.parseRange("bytes=-50", 1000))
        assertEquals(-1L to -1L, FileResponses.parseRange("bytes=1000-", 1000))
    }
}
