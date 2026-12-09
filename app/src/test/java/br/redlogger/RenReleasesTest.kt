package br.redlogger

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RenReleasesTest {
    @Test fun comparesVersionComponentsAndPreservesReleaseNotes() {
        val release = requireNotNull(parseRenRelease(
            """{"tag_name":"v0.10.0","body":"## Novidades\n- Correções na conexão"}""", "0.9.9"))
        assertEquals("0.10.0", release.version)
        assertEquals("## Novidades\n- Correções na conexão", release.changelog)
        assertEquals("$REN_RELEASES/tag/v0.10.0", release.pageUrl)
    }

    @Test fun ignoresOldEqualDraftAndPreviewVersions() {
        assertNull(parseRenRelease("""{"tag_name":"v0.4.0"}""", "0.5.0"))
        assertNull(parseRenRelease("""{"tag_name":"v0.5.0"}""", "0.5.0"))
        assertNull(parseRenRelease("""{"tag_name":"v0.6.0","draft":true}""", "0.5.0"))
        assertNull(parseRenRelease("""{"tag_name":"v0.6.0-rc.1"}""", "0.5.0"))
        assertNull(parseRenRelease("""{"tag_name":"v0.6.0","prerelease":true}""", "0.5.0"))
    }

    @Test fun acceptsUploadedApkFromTheProjectReleaseOnly() {
        val apk = "$REN_RELEASES/download/v0.6.0/RENLogger.apk"
        val release = requireNotNull(parseRenRelease(
            """{"tag_name":"v0.6.0","assets":[
                {"state":"uploaded","browser_download_url":"https://example.org/app.apk"},
                {"state":"uploaded","browser_download_url":"$REN_RELEASES/download/v0.5.0/RENLogger.apk"},
                {"state":"new","browser_download_url":"$REN_RELEASES/download/v0.6.0/incomplete.apk"},
                {"state":"uploaded","browser_download_url":"$apk"}
            ]}""", "0.5.0"))
        assertEquals(apk, release.apkUrl)
    }
}
