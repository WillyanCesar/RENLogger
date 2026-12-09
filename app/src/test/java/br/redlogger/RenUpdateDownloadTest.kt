package br.redlogger

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.net.URI

class RenUpdateDownloadTest {
    @Test fun onlyAllowsHttpsRedirectsToGitHubAssetHosts() {
        assertTrue(allowedRenAssetRedirect(URI("https://release-assets.githubusercontent.com/object?sig=abc")))
        assertTrue(allowedRenAssetRedirect(URI("https://objects.githubusercontent.com/object")))
        assertFalse(allowedRenAssetRedirect(URI("http://release-assets.githubusercontent.com/object")))
        assertFalse(allowedRenAssetRedirect(URI("https://release-assets.githubusercontent.com.example.org/object")))
        assertFalse(allowedRenAssetRedirect(URI("https://identity@release-assets.githubusercontent.com/object")))
        assertFalse(allowedRenAssetRedirect(URI("https://release-assets.githubusercontent.com:8080/object")))
    }

    @Test fun associatesTheDigestWithTheSelectedApk() {
        val digest = "0123456789ABCDEF".repeat(4)
        val release = requireNotNull(parseRenRelease("""
            {"tag_name":"v0.5.3","assets":[{"state":"uploaded",
            "browser_download_url":"$REN_RELEASES/download/v0.5.3/RENLogger-v0.5.3.apk",
            "digest":"sha256:$digest"}]}
        """, "0.5.2"))
        assertEquals(digest.lowercase(), release.apkSha256)
    }
}
