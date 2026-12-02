package pt.felipe.logbook.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    @Test
    fun releasesCompareByTheirNumbers() {
        assertTrue(isNewer("v5.0.2-sync2", "5.0.2-sync1"))
        assertTrue(isNewer("v5.0.3-sync1", "5.0.2-sync9"))
        assertTrue(isNewer("v5.1.0-sync1", "5.0.10-sync1"))
        assertFalse(isNewer("v5.0.2-sync1", "5.0.2-sync1"))
        assertFalse(isNewer("v5.0.2-sync1", "5.0.3-sync1"))
    }

    @Test
    fun aLocalBuildIsOlderThanAnyRelease() {
        assertTrue(isNewer("v5.0.2-sync1", "dev"))
        assertFalse(isNewer("nightly", "5.0.2-sync1"))
    }

    @Test
    fun theApkAssetIsPicked() {
        val r = parseRelease(Json.parseToJsonElement("""{"tag_name":"v5.0.2-sync1","assets":[
            {"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":3},
            {"name":"Logbook-v5.0.2-sync1.apk","browser_download_url":"https://x/a.apk","size":1234}]}""").jsonObject)!!
        assertEquals("5.0.2-sync1", r.name)
        assertEquals("https://x/a.apk", r.apkUrl)
        assertEquals(1234L, r.size)
    }

    @Test
    fun aReleaseWithoutAnApkIsIgnored() {
        assertNull(parseRelease(Json.parseToJsonElement("""{"tag_name":"v1","assets":[]}""").jsonObject))
    }
}
