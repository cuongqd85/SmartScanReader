package com.smartscan.reader.domain.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.SoftwareAesSecretCipher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CloudConnectorsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(flow.value)
            flow.value = next
            return next
        }
    }

    private fun stubClient(handler: (Request) -> Pair<Int, String>): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val (code, body) = handler(req)
            val respBuilder = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("HTTP $code")
                .body(body.toResponseBody("application/json".toMediaType()))
            if (code == 200 && req.url.queryParameter("uploadType") == "resumable") {
                respBuilder.header("Location", "https://upload.example.com/resumable-session-1")
            }
            respBuilder.build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }

    private fun createPdfFile(name: String, content: ByteArray = "PDF-DATA".toByteArray()): File {
        return tempFolder.newFile(name).apply { writeBytes(content) }
    }

    @Test
    fun googleDriveConnectorSupportsTokenFolderMultipartAndErrors() = runTest {
        val seenPaths = mutableListOf<String>()
        val client = stubClient { req ->
            seenPaths += "${req.method} ${req.url.encodedPath}"
            when {
                req.url.encodedPath.endsWith("/token") ->
                    200 to """{"access_token":"gd-tok-1","refresh_token":"gd-ref-1","expires_in":3600}"""
                req.url.encodedPath.endsWith("/about") ->
                    200 to """{"user":{"emailAddress":"cuong@example.com","displayName":"Cuong"}}"""
                req.method == "GET" && req.url.encodedPath.endsWith("/files") &&
                    req.url.queryParameter("q").orEmpty().contains("name='SmartScan Reader'") ->
                    200 to """{"files":[]}"""
                req.method == "GET" && req.url.encodedPath.endsWith("/files") ->
                    200 to """{"files":[{"id":"f1","name":"SmartScan Reader"}]}"""
                req.method == "POST" && req.url.encodedPath.endsWith("/files") &&
                    req.url.queryParameter("uploadType") == null ->
                    200 to """{"id":"new-folder-id","name":"SmartScan Reader"}"""
                req.method == "POST" && req.url.queryParameter("uploadType") == "multipart" ->
                    200 to """{"id":"file-id-1","name":"261221_QD_125.pdf"}"""
                else -> 404 to """{"error":"unexpected ${req.url}"}"""
            }
        }
        val connector = GoogleDriveConnector(
            httpClient = client,
            apiBaseUrl = "https://mock.drive/v3",
            uploadBaseUrl = "https://mock.drive/upload/v3",
            tokenUrl = "https://mock.drive/token"
        )

        val token = connector.exchangeAuthCode("cid", "code", "verifier".repeat(6), "com.smartscan.reader:/oauth2redirect/gdrive").getOrThrow()
        assertEquals("gd-tok-1", token.accessToken)
        assertEquals("gd-ref-1", token.refreshToken)

        assertEquals("cuong@example.com", connector.fetchAccountLabel("gd-tok-1").getOrThrow())
        val folder = connector.ensureFolder("gd-tok-1", "SmartScan Reader").getOrThrow()
        assertEquals("new-folder-id", folder.id)

        val pdf = createPdfFile("261221_QD_125.pdf")
        val uploaded = connector.uploadPdf("gd-tok-1", pdf, "261221_QD_125.pdf", folder).getOrThrow()
        assertEquals("file-id-1", uploaded.remoteId)
        assertEquals("SmartScan Reader/261221_QD_125.pdf", uploaded.remotePath)

        // Error 401 & 503 mapping
        val failing401 = GoogleDriveConnector(
            httpClient = stubClient { 401 to """{"error":"invalid_token"}""" },
            apiBaseUrl = "https://mock.drive/v3"
        ).listFolders("bad-tok")
        val err401 = failing401.exceptionOrNull() as CloudApiException
        assertTrue(err401.isAuthError)
        assertFalse(err401.isRetryable)

        val failing503 = GoogleDriveConnector(
            httpClient = stubClient { 503 to """{"error":"unavailable"}""" },
            apiBaseUrl = "https://mock.drive/v3"
        ).listFolders("tok")
        assertTrue((failing503.exceptionOrNull() as CloudApiException).isRetryable)
    }

    @Test
    fun oneDriveConnectorHandlesFolderPathLookupPaginationUploadSessionAnd404Recreate() = runTest {
        val seenQueries = mutableListOf<String>()
        val chunkContentTypes = mutableListOf<String>()
        var pathLookupCalls = 0
        var sessionCreateCalls = 0

        val client = stubClient { req ->
            seenQueries += "${req.method} ${req.url}"
            when {
                req.url.encodedPath.endsWith("/token") ->
                    200 to """{"access_token":"ms-tok","refresh_token":"ms-ref","expires_in":3600}"""
                req.url.encodedPath.endsWith("/me") ->
                    200 to """{"mail":"cuong@outlook.com","displayName":"Nguyen Hoang Cuong"}"""
                req.method == "GET" && req.url.encodedPath.contains("/root:/SmartScan%20Reader") -> {
                    pathLookupCalls++
                    if (pathLookupCalls == 1) {
                        404 to """{"error":{"code":"itemNotFound"}}"""
                    } else {
                        200 to """{"id":"od-folder-1","name":"SmartScan Reader","folder":{}}"""
                    }
                }
                req.method == "GET" && req.url.encodedPath.endsWith("/children") -> {
                    if (req.url.queryParameter("skiptoken") == "page2") {
                        200 to """{"value":[{"id":"od-f2","name":"Page Two Folder","folder":{}}]}"""
                    } else {
                        200 to """{"value":[{"id":"od-f1","name":"Page One Folder","folder":{}},{"id":"not-folder","name":"file.pdf","folder":null}],"@odata.nextLink":"https://mock.graph/v1.0/me/drive/root/children?skiptoken=page2"}"""
                    }
                }
                req.method == "POST" && req.url.encodedPath.endsWith("/children") ->
                    409 to """{"error":{"code":"nameAlreadyExists"}}"""
                req.method == "POST" && req.url.encodedPath.endsWith("/createUploadSession") -> {
                    sessionCreateCalls++
                    if (req.url.encodedPath.contains("deleted-folder")) {
                        404 to """{"error":{"code":"itemNotFound"}}"""
                    } else {
                        200 to """{"uploadUrl":"https://upload.onedrive.test/session-$sessionCreateCalls"}"""
                    }
                }
                req.method == "PUT" && req.url.host == "upload.onedrive.test" -> {
                    chunkContentTypes += req.header("Content-Type").orEmpty()
                    200 to """{"id":"od-file-1","name":"261221_CV_48 (1).pdf"}"""
                }
                else -> 404 to """{"error":"unexpected ${req.method} ${req.url}"}"""
            }
        }

        val connector = OneDriveConnector(
            httpClient = client,
            graphBaseUrl = "https://mock.graph/v1.0",
            tokenUrl = "https://mock.graph/token",
            chunkSizeBytes = 4
        )

        val refreshed = connector.refreshAccessToken("ms-cid", "old-ref").getOrThrow()
        assertEquals("ms-tok", refreshed.accessToken)
        assertEquals("cuong@outlook.com", connector.fetchAccountLabel("ms-tok").getOrThrow())

        // listFolders uses $filter=folder ne null and follows @odata.nextLink
        val folders = connector.listFolders("ms-tok").getOrThrow()
        assertEquals(listOf("Page One Folder", "Page Two Folder"), folders.map { it.name })
        assertTrue(seenQueries.any { it.contains("filter=folder%20ne%20null") })

        // ensureFolder uses direct path lookup, handles 409 by re-checking path
        val folder = connector.ensureFolder("ms-tok", "SmartScan Reader").getOrThrow()
        assertEquals("od-folder-1", folder.id)
        assertTrue(pathLookupCalls >= 2)

        // Upload Session uses application/octet-stream per chunk & takes server-renamed filename
        val pdf = createPdfFile("261221_CV_48.pdf", "1234567".toByteArray())
        val uploaded = connector.uploadPdf("ms-tok", pdf, "261221_CV_48.pdf", CloudFolder("deleted-folder", "SmartScan Reader")).getOrThrow()
        assertEquals("od-file-1", uploaded.remoteId)
        assertEquals("261221_CV_48 (1).pdf", uploaded.fileName)
        assertEquals("SmartScan Reader/261221_CV_48 (1).pdf", uploaded.remotePath)
        assertEquals("od-folder-1", uploaded.resolvedFolderId)
        assertTrue(chunkContentTypes.isNotEmpty())
        assertTrue(chunkContentTypes.all { it.startsWith("application/octet-stream") })
    }

    @Test
    fun dropboxConnectorSupportsPaginationConflictTypesChunkedSessionAndControlCharEscape() = runTest {
        var capturedApiArg = ""
        val sessionSteps = mutableListOf<String>()
        val client = stubClient { req ->
            when {
                req.url.encodedPath.endsWith("/oauth2/token") ->
                    200 to """{"access_token":"dbx-tok","refresh_token":"dbx-ref","expires_in":14400}"""
                req.url.encodedPath.endsWith("/get_current_account") ->
                    200 to """{"email":"cuong@dropbox.test","name":{"display_name":"Cuong"}}"""
                req.url.encodedPath.endsWith("/list_folder/continue") ->
                    200 to """{"entries":[{"id":"id:3",".tag":"folder","name":"Page 2 Folder","path_display":"/Page 2 Folder"}],"has_more":false}"""
                req.url.encodedPath.endsWith("/list_folder") ->
                    200 to """{"entries":[{"id":"id:1",".tag":"folder","name":"SmartScan Reader","path_display":"/SmartScan Reader"},{"id":"id:2",".tag":"file","name":"x.pdf"}],"has_more":true,"cursor":"cur-1"}"""
                req.url.encodedPath.endsWith("/create_folder_v2") -> {
                    val bodyStr = req.body?.let { b ->
                        okio.Buffer().also { b.writeTo(it) }.readUtf8()
                    }.orEmpty()
                    if (bodyStr.contains("FileClash")) {
                        409 to """{"error_summary":"path/conflict/file/...","error":{".tag":"path","path":{".tag":"conflict","conflict":{".tag":"file"}}}}"""
                    } else {
                        409 to """{"error_summary":"path/conflict/folder/"}"""
                    }
                }
                req.url.encodedPath.endsWith("/files/upload_session/start") -> {
                    sessionSteps += "start"
                    200 to """{"session_id":"dbx-sess-1"}"""
                }
                req.url.encodedPath.endsWith("/files/upload_session/append_v2") -> {
                    sessionSteps += "append"
                    200 to "{}"
                }
                req.url.encodedPath.endsWith("/files/upload_session/finish") -> {
                    sessionSteps += "finish"
                    capturedApiArg = req.header("Dropbox-API-Arg").orEmpty()
                    200 to """{"id":"id:chunked1","name":"Big.pdf","path_display":"/SmartScan Reader/Big.pdf"}"""
                }
                req.url.encodedPath.endsWith("/files/upload") -> {
                    capturedApiArg = req.header("Dropbox-API-Arg").orEmpty()
                    200 to """{"id":"id:file1","name":"261221_QD_125_Phê duyệt dự án.pdf","path_display":"/SmartScan Reader/261221_QD_125_Phê duyệt dự án.pdf"}"""
                }
                else -> 404 to "{}"
            }
        }
        val connector = DropboxConnector(
            httpClient = client,
            apiBaseUrl = "https://mock.dbx/2",
            contentBaseUrl = "https://mock.dbx.content/2",
            tokenUrl = "https://mock.dbx/oauth2/token",
            chunkedUploadThresholdBytes = 8L,
            chunkSizeBytes = 4
        )

        val folders = connector.listFolders("dbx-tok").getOrThrow()
        assertEquals(listOf("/Page 2 Folder", "/SmartScan Reader"), folders.map { it.path })

        val folder = connector.ensureFolder("dbx-tok", "SmartScan Reader").getOrThrow()
        assertEquals("/SmartScan Reader", folder.path)

        val fileClash = connector.ensureFolder("dbx-tok", "FileClash")
        assertTrue(fileClash.isFailure)
        assertEquals(409, (fileClash.exceptionOrNull() as CloudApiException).statusCode)

        // Small single-shot upload with Vietnamese chars
        val pdf = createPdfFile("vi_doc.pdf", "12345".toByteArray())
        val uploaded = connector.uploadPdf("dbx-tok", pdf, "261221_QD_125_Phê duyệt dự án.pdf", folder).getOrThrow()
        assertEquals("id:file1", uploaded.remoteId)
        assertTrue(capturedApiArg.all { it.code in 0x20..0x7E })
        assertTrue(capturedApiArg.contains("\\u1ec7"))

        // Chunked upload session (10 bytes > threshold 8, chunkSize 4 -> start(4), append(4), finish(2))
        val bigPdf = createPdfFile("big_doc.pdf", "0123456789".toByteArray())
        val chunkedRes = connector.uploadPdf("dbx-tok", bigPdf, "Big.pdf", folder).getOrThrow()
        assertEquals("id:chunked1", chunkedRes.remoteId)
        assertEquals(listOf("start", "append", "finish"), sessionSteps)

        // Expired token inside 401
        val expiredRes = DropboxConnector(
            httpClient = stubClient { 401 to """{"error_summary":"expired_access_token/..."}""" },
            apiBaseUrl = "https://mock.dbx/2"
        ).fetchAccountLabel("old-tok")
        assertTrue((expiredRes.exceptionOrNull() as CloudApiException).isAuthError)
    }

    @Test
    fun googleDriveConnectorUsesRootParentPaginationAndRecreatesDeletedFolderOn404() = runTest {
        val seenUrls = mutableListOf<String>()
        var uploadCalls = 0
        val client = stubClient { req ->
            seenUrls += req.url.toString()
            when {
                req.method == "GET" && req.url.encodedPath.endsWith("/files") &&
                    req.url.queryParameter("pageToken") == "tok-p2" ->
                    200 to """{"files":[{"id":"f2","name":"Folder Two"}]}"""
                req.method == "GET" && req.url.encodedPath.endsWith("/files") &&
                    req.url.queryParameter("q").orEmpty().contains("name='SmartScan Reader'") ->
                    200 to """{"files":[]}"""
                req.method == "GET" && req.url.encodedPath.endsWith("/files") ->
                    200 to """{"files":[{"id":"f1","name":"Folder One"}],"nextPageToken":"tok-p2"}"""
                req.method == "POST" && req.url.encodedPath.endsWith("/files") &&
                    req.url.queryParameter("uploadType") == null ->
                    200 to """{"id":"recreated-fld","name":"SmartScan Reader"}"""
                req.method == "POST" && req.url.queryParameter("uploadType") == "multipart" -> {
                    uploadCalls++
                    if (uploadCalls == 1) {
                        404 to """{"error":{"message":"File not found: old-fld"}}"""
                    } else {
                        200 to """{"id":"gd-file-recreated","name":"Doc.pdf"}"""
                    }
                }
                else -> 404 to "{}"
            }
        }
        val connector = GoogleDriveConnector(
            httpClient = client,
            apiBaseUrl = "https://mock.drive/v3",
            uploadBaseUrl = "https://mock.drive/upload/v3",
            tokenUrl = "https://mock.drive/token"
        )

        val folders = connector.listFolders("tok").getOrThrow()
        assertEquals(listOf("f1", "f2"), folders.map { it.id })
        assertTrue(seenUrls.first().contains("root"))

        val pdf = createPdfFile("gd_404.pdf")
        val uploaded = connector.uploadPdf("tok", pdf, "Doc.pdf", CloudFolder("old-fld", "SmartScan Reader")).getOrThrow()
        assertEquals("gd-file-recreated", uploaded.remoteId)
        assertEquals("recreated-fld", uploaded.resolvedFolderId)
        assertEquals(2, uploadCalls)
    }

    @Test
    fun registryRefreshesTokenOn401AndRejectsInvalidState() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val dataStore = SettingsDataStore(InMemoryPreferencesDataStore(), secretCipher = cipher)
        var nowMs = 1_000_000L
        var uploadAttempt = 0
        var refreshCalls = 0

        val fakeDrive = object : CloudConnector {
            override val provider = CloudProviderType.GOOGLE_DRIVE
            override suspend fun exchangeAuthCode(clientId: String, code: String, codeVerifier: String, redirectUri: String) =
                Result.success(CloudTokenBundle("tok-ex", "ref-ex", 3600))
            override suspend fun refreshAccessToken(clientId: String, refreshToken: String): Result<CloudTokenBundle> {
                refreshCalls++
                return Result.success(CloudTokenBundle("tok-fresh", refreshToken, 3600))
            }
            override suspend fun fetchAccountLabel(accessToken: String) = Result.success("cuong@gmail.com")
            override suspend fun listFolders(accessToken: String, parentId: String?) = Result.success(emptyList<CloudFolder>())
            override suspend fun ensureFolder(accessToken: String, folderName: String) =
                Result.success(CloudFolder("fld1", folderName, folderName))
            override suspend fun uploadPdf(accessToken: String, pdfFile: File, remoteFileName: String, targetFolder: CloudFolder?): Result<CloudUploadResult> {
                uploadAttempt++
                return if (accessToken == "tok-stale") {
                    Result.failure(CloudApiException(401, "expired"))
                } else {
                    Result.success(CloudUploadResult(provider, "up-1", "SmartScan/$remoteFileName", remoteFileName, pdfFile.length()))
                }
            }
        }

        val registry = CloudConnectorRegistry(
            googleDriveConnector = fakeDrive,
            settingsDataStore = dataStore,
            secretCipher = cipher,
            buildConfigClientIdProvider = { "build-cid-${it.id}" },
            clock = { nowMs }
        )

        // BuildConfig fallback vs BYOK override
        assertEquals("build-cid-gdrive", registry.resolveClientId(CloudProviderType.GOOGLE_DRIVE, null))
        assertEquals(
            "byok-cid",
            registry.resolveClientId(CloudProviderType.GOOGLE_DRIVE, CloudAccountConfig(CloudProviderType.GOOGLE_DRIVE, clientId = "byok-cid"))
        )

        // Seed connected account with stale token (not yet expired locally -> hits 401 -> refreshes once)
        dataStore.upsertCloudAccount(
            CloudAccountConfig(
                provider = CloudProviderType.GOOGLE_DRIVE,
                clientId = "byok-cid",
                encryptedAccessToken = "tok-stale",
                encryptedRefreshToken = "ref-1",
                tokenExpiresAtMs = nowMs + 600_000L,
                enabled = true
            )
        )
        val pdf = createPdfFile("refresh_test.pdf")
        val uploaded = registry.uploadPdfWithAutoRefresh(
            provider = CloudProviderType.GOOGLE_DRIVE,
            pdfFile = pdf,
            remoteFileName = "refresh_test.pdf",
            targetFolder = CloudFolder("fld1", "SmartScan")
        ).getOrThrow()
        assertEquals("up-1", uploaded.remoteId)
        assertEquals(1, refreshCalls)
        assertEquals(2, uploadAttempt)

        // Verify persisted token is encrypted
        val rawStored = dataStore.getSettings().cloudAccountFor(CloudProviderType.GOOGLE_DRIVE).encryptedAccessToken
        assertTrue(cipher.isEncrypted(rawStored))
        assertEquals("tok-fresh", cipher.decrypt(rawStored))

        // Invalid state rejected during OAuth redirect
        registry.beginOAuth(CloudProviderType.GOOGLE_DRIVE, "byok-cid").getOrThrow()
        val badRedirect = registry.handleOAuthRedirect("com.smartscan.reader:/oauth2redirect/gdrive?code=c1&state=wrong")
        assertTrue(badRedirect.isFailure)
        assertTrue(badRedirect.exceptionOrNull() is SecurityException)
    }

    @Test
    fun registryMutexPreventsConcurrentRefreshPreservesNewTokenOn5xxAndEnforcesTtl() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val dataStore = SettingsDataStore(InMemoryPreferencesDataStore(), secretCipher = cipher)
        var nowMs = 10_000_000L
        val refreshCalls = AtomicInteger(0)
        var return500OnUpload = false
        var returnedAccountLabel = "user-a@example.com"
        var returnedRefreshToken = ""

        val fakeOneDrive = object : CloudConnector {
            override val provider = CloudProviderType.ONEDRIVE
            override suspend fun exchangeAuthCode(clientId: String, code: String, codeVerifier: String, redirectUri: String) =
                Result.success(CloudTokenBundle("ex-acc", returnedRefreshToken, 3600))
            override suspend fun refreshAccessToken(clientId: String, refreshToken: String): Result<CloudTokenBundle> {
                refreshCalls.incrementAndGet()
                delay(40L)
                return Result.success(CloudTokenBundle("rotated-acc", "rotated-ref", 3600))
            }
            override suspend fun fetchAccountLabel(accessToken: String) = Result.success(returnedAccountLabel)
            override suspend fun listFolders(accessToken: String, parentId: String?) = Result.success(emptyList<CloudFolder>())
            override suspend fun ensureFolder(accessToken: String, folderName: String) =
                Result.success(CloudFolder("od-1", folderName, folderName))
            override suspend fun uploadPdf(accessToken: String, pdfFile: File, remoteFileName: String, targetFolder: CloudFolder?): Result<CloudUploadResult> {
                return if (return500OnUpload) {
                    Result.failure(CloudApiException(500, "Server boom"))
                } else {
                    Result.success(CloudUploadResult(provider, "up-od", "SmartScan/$remoteFileName", remoteFileName, pdfFile.length()))
                }
            }
        }

        val registry = CloudConnectorRegistry(
            oneDriveConnector = fakeOneDrive,
            settingsDataStore = dataStore,
            secretCipher = cipher,
            buildConfigClientIdProvider = { "build-default-${it.id}" },
            clock = { nowMs }
        )

        // 1. Expired account -> 2 concurrent calls only trigger ONE refresh via per-provider Mutex
        dataStore.upsertCloudAccount(
            CloudAccountConfig(
                provider = CloudProviderType.ONEDRIVE,
                encryptedAccessToken = "old-acc",
                encryptedRefreshToken = "old-ref",
                tokenExpiresAtMs = nowMs - 5_000L,
                accountLabel = "user-a@example.com",
                enabled = true
            )
        )
        val pdf = createPdfFile("mutex_test.pdf")
        val results = listOf(
            async { registry.uploadPdfWithAutoRefresh(CloudProviderType.ONEDRIVE, pdf, "a.pdf", null) },
            async { registry.uploadPdfWithAutoRefresh(CloudProviderType.ONEDRIVE, pdf, "b.pdf", null) }
        ).awaitAll()
        assertTrue(results.all { it.isSuccess })
        assertEquals(1, refreshCalls.get())

        // 2. Proactive refresh succeeds, then upload hits 500 -> DataStore must KEEP rotated token!
        nowMs += 4_000_000L // expire rotated-acc
        return500OnUpload = true
        val fail500 = registry.uploadPdfWithAutoRefresh(CloudProviderType.ONEDRIVE, pdf, "c.pdf", null)
        assertTrue(fail500.isFailure)
        val afterFail = dataStore.getSettings().cloudAccountFor(CloudProviderType.ONEDRIVE)
        assertEquals("rotated-acc", cipher.decrypt(afterFail.encryptedAccessToken))
        assertEquals("rotated-ref", cipher.decrypt(afterFail.encryptedRefreshToken))
        assertEquals("Server boom", afterFail.lastError)

        // 3. PendingOAuthSession TTL 15 minutes
        val expiredPkce = registry.beginOAuth(CloudProviderType.ONEDRIVE).getOrThrow()
        assertEquals("build-default-onedrive", expiredPkce.clientId)
        nowMs += CloudConnectorRegistry.PENDING_OAUTH_TTL_MS + 1_000L
        val ttlRes = registry.handleOAuthRedirect("${expiredPkce.redirectUri}?code=abc&state=${expiredPkce.state}")
        assertTrue(ttlRes.isFailure)
        assertTrue(ttlRes.exceptionOrNull()!!.message!!.contains("15 phút"))

        // 4. Logging into a different account without refresh_token does NOT retain old refresh_token
        //    and BuildConfig clientId is NOT frozen into CloudAccountConfig.
        val pkce2 = registry.beginOAuth(CloudProviderType.ONEDRIVE).getOrThrow()
        returnedAccountLabel = "user-b@example.com"
        returnedRefreshToken = ""
        val reauth = registry.handleOAuthRedirect("${pkce2.redirectUri}?code=newcode&state=${pkce2.state}").getOrThrow()
        assertEquals("user-b@example.com", reauth.accountLabel)
        assertEquals("", reauth.encryptedRefreshToken)
        assertEquals("", reauth.clientId) // BuildConfig ID must not be frozen!
    }
}
