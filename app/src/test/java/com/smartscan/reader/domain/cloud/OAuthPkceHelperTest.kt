package com.smartscan.reader.domain.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthPkceHelperTest {

    @Test
    fun rfc7636TestVectorProducesExactS256Challenge() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, OAuthPkceHelper.computeCodeChallengeS256(verifier))
    }

    @Test
    fun generatedVerifierAndStateAreUrlSafeAndValidLength() {
        val verifier = OAuthPkceHelper.generateCodeVerifier()
        val state = OAuthPkceHelper.generateState()
        assertTrue(verifier.length in 43..128)
        assertFalse(verifier.contains("="))
        assertFalse(verifier.contains("+"))
        assertFalse(verifier.contains("/"))
        assertTrue(state.length >= 20)
        assertFalse(state.contains("="))
    }

    @Test
    fun buildAuthorizationUrlsIncludeExpectedProviderParams() {
        val gdrive = OAuthPkceHelper.createPkceRequest(
            provider = CloudProviderType.GOOGLE_DRIVE,
            clientId = "google-client-123",
            codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk",
            state = "state-abc"
        )
        assertTrue(gdrive.authorizationUrl.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
        assertTrue(gdrive.authorizationUrl.contains("code_challenge_method=S256"))
        assertTrue(gdrive.authorizationUrl.contains("access_type=offline"))
        assertTrue(gdrive.authorizationUrl.contains("prompt=consent"))
        assertTrue(gdrive.authorizationUrl.contains("drive.file"))
        assertEquals("com.smartscan.reader:/oauth2redirect/gdrive", gdrive.redirectUri)

        val onedrive = OAuthPkceHelper.createPkceRequest(
            provider = CloudProviderType.ONEDRIVE,
            clientId = "ms-client-456",
            codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk",
            state = "state-ms"
        )
        assertTrue(onedrive.authorizationUrl.startsWith("https://login.microsoftonline.com/common/oauth2/v2.0/authorize?"))
        assertTrue(onedrive.authorizationUrl.contains("Files.ReadWrite"))
        assertTrue(onedrive.authorizationUrl.contains("offline_access"))
        assertEquals("com.smartscan.reader://oauth2redirect/onedrive", onedrive.redirectUri)

        val dropbox = OAuthPkceHelper.createPkceRequest(
            provider = CloudProviderType.DROPBOX,
            clientId = "dbx-app-key",
            codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk",
            state = "state-dbx"
        )
        assertTrue(dropbox.authorizationUrl.startsWith("https://www.dropbox.com/oauth2/authorize?"))
        assertTrue(dropbox.authorizationUrl.contains("token_access_type=offline"))
        assertTrue(dropbox.authorizationUrl.contains("files.content.write"))
    }

    @Test
    fun parseRedirectUriSupportsSingleAndDoubleSlashFormats() {
        val singleSlash = OAuthPkceHelper.parseRedirectUri(
            "com.smartscan.reader:/oauth2redirect/gdrive?code=abc123&state=xyz789"
        )
        assertTrue(singleSlash is OAuthRedirectResult.Success)
        singleSlash as OAuthRedirectResult.Success
        assertEquals(CloudProviderType.GOOGLE_DRIVE, singleSlash.provider)
        assertEquals("abc123", singleSlash.code)
        assertEquals("xyz789", singleSlash.state)
        assertEquals("com.smartscan.reader:/oauth2redirect/gdrive", singleSlash.redirectUri)

        val doubleSlash = OAuthPkceHelper.parseRedirectUri(
            "com.smartscan.reader://oauth2redirect/onedrive?code=ms_code&state=ms_state"
        )
        assertTrue(doubleSlash is OAuthRedirectResult.Success)
        doubleSlash as OAuthRedirectResult.Success
        assertEquals(CloudProviderType.ONEDRIVE, doubleSlash.provider)
        assertEquals("ms_code", doubleSlash.code)
        assertEquals("com.smartscan.reader://oauth2redirect/onedrive", doubleSlash.redirectUri)

        assertTrue(OAuthPkceHelper.isOAuthRedirectUri("com.smartscan.reader:/oauth2redirect/dropbox?code=1"))
        assertTrue(OAuthPkceHelper.isOAuthRedirectUri("com.smartscan.reader://oauth2redirect/gdrive?code=1"))
        assertFalse(OAuthPkceHelper.isOAuthRedirectUri("content://media/external/file/1"))
    }

    @Test
    fun parseRedirectUriReportsErrorsAndMissingParams() {
        val denied = OAuthPkceHelper.parseRedirectUri(
            "com.smartscan.reader:/oauth2redirect/dropbox?error=access_denied&error_description=User%20cancelled"
        )
        assertTrue(denied is OAuthRedirectResult.Failure)
        denied as OAuthRedirectResult.Failure
        assertEquals(CloudProviderType.DROPBOX, denied.provider)
        assertEquals("access_denied", denied.error)
        assertEquals("User cancelled", denied.description)

        val missingCode = OAuthPkceHelper.parseRedirectUri(
            "com.smartscan.reader:/oauth2redirect/gdrive?state=xyz"
        )
        assertTrue(missingCode is OAuthRedirectResult.Failure)
        assertEquals("missing_code", (missingCode as OAuthRedirectResult.Failure).error)

        val missingState = OAuthPkceHelper.parseRedirectUri(
            "com.smartscan.reader:/oauth2redirect/gdrive?code=abc"
        )
        assertTrue(missingState is OAuthRedirectResult.Failure)
        assertEquals("missing_state", (missingState as OAuthRedirectResult.Failure).error)
    }

    @Test
    fun validateStateAndFileNameHelpersBehaveCorrectly() {
        assertTrue(OAuthPkceHelper.validateState("secret-state", "secret-state"))
        assertFalse(OAuthPkceHelper.validateState("secret-state", "other-state"))
        assertFalse(OAuthPkceHelper.validateState("", ""))

        val safe = CloudFileNameHelper.buildSafePdfFileName("261221_QD_125_Phe duyet: du an/2026")
        assertEquals("261221_QD_125_Phe duyet du an 2026.pdf", safe)

        val existing = listOf("261221_QD_125.pdf", "261221_QD_125 (1).pdf")
        assertEquals("261221_QD_125 (2).pdf", CloudFileNameHelper.resolveUniqueFileName("261221_QD_125.pdf", existing))

        val escaped = CloudFileNameHelper.escapeDropboxHeaderJson("{\"path\":\"/Quyết định/a\nb\tc\u007f.pdf\"}")
        assertTrue(escaped.all { it.code in 0x20..0x7E })
        assertTrue(escaped.contains("\\u1ebf"))
        assertTrue(escaped.contains("\\u000a"))
        assertTrue(escaped.contains("\\u0009"))
        assertTrue(escaped.contains("\\u007f"))
    }
}
