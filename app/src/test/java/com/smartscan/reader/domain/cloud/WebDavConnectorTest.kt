package com.smartscan.reader.domain.cloud

import com.smartscan.reader.data.local.SoftwareAesSecretCipher
import com.smartscan.reader.testutil.createTestSettingsDataStore
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavConnectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun mockWebDavClient(
        handler: (Request, ByteArray) -> Pair<Int, String>
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val reqBytes = buf.readByteArray()
                val (code, xml) = handler(req, reqBytes)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock-$code")
                    .body(xml.toResponseBody("application/xml; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
    }

    @Test
    fun urlJoiningAndBasicAuthHeaderEncodeSpacesVietnameseAndRejectInvalidInputs() {
        val joined = WebDavConnector.joinWebDavUrl(
            baseUrl = "https://nas.local:5006/homes/cuong/",
            relativePath = "/Hồ sơ 2026/../Quyết định & Báo giá/",
            trailingSlash = true
        )
        // Khoảng trắng phải mã hóa thành %20 (không dùng '+') và chặn '..'
        assertEquals(
            "https://nas.local:5006/homes/cuong/H%E1%BB%93%20s%C6%A1%202026/Quy%E1%BA%BFt%20%C4%91%E1%BB%8Bnh%20%26%20B%C3%A1o%20gi%C3%A1/",
            joined
        )

        val fileUrl = WebDavConnector.joinWebDavUrl(
            baseUrl = "https://cloud.example.com/remote.php/dav/files/cuong",
            relativePath = "SmartScan Reader/261223_QD_125_Phe duyet.pdf",
            trailingSlash = false
        )
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/cuong/SmartScan%20Reader/261223_QD_125_Phe%20duyet.pdf",
            fileUrl
        )

        assertNull(WebDavConnector.buildBasicAuthHeader("", ""))
        val basic = WebDavConnector.buildBasicAuthHeader("cuong", "P@ssw0rd!2026")
        assertEquals("Basic Y3Vvbmc6UEBzc3cwcmQhMjAyNg==", basic)

        assertTrue(runCatching { WebDavConnector.normalizeServerUrl("ftp://nas.local/files") }.isFailure)
        assertTrue(runCatching { WebDavConnector.buildBasicAuthHeader("bad:user", "pw") }.isFailure)
        assertTrue(runCatching { WebDavConnector.buildBasicAuthHeader("user\n", "pw") }.isFailure)
    }

    @Test
    fun propfindMkcolAndPutHandleNextcloudAndPaperlessWebDavFlowsCorrectly() = runTest {
        val calls = mutableListOf<Triple<String, String, String?>>()
        var uploadedBytes = ByteArray(0)

        val propfindXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/remote.php/dav/files/cuong/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/remote.php/dav/files/cuong/SmartScan%20Reader/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/remote.php/dav/files/cuong/H%E1%BB%93%20s%C6%A1/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/remote.php/dav/files/cuong/readme.pdf</d:href>
                <d:propstat><d:prop><d:resourcetype/></d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val client = mockWebDavClient { req, bytes ->
            calls += Triple(req.method, req.url.encodedPath, req.header("Authorization"))
            when (req.method) {
                "PROPFIND" -> 207 to propfindXml
                "MKCOL" -> {
                    // Cấp 1 đã tồn tại (405), cấp 2 tạo mới (201)
                    if (req.url.encodedPath.endsWith("/SmartScan%20Reader/")) 405 to ""
                    else 201 to ""
                }
                "PUT" -> {
                    uploadedBytes = bytes
                    201 to ""
                }
                else -> 400 to ""
            }
        }

        val connector = WebDavConnector(httpClient = client)
        val baseUrl = "https://cloud.example.com/remote.php/dav/files/cuong"

        val label = connector.testConnection(baseUrl, "cuong", "app-secret").getOrThrow()
        assertEquals("cuong@cloud.example.com", label)

        val folders = connector.listSubfolders(baseUrl, "cuong", "app-secret").getOrThrow()
        assertEquals(listOf("Hồ sơ", "SmartScan Reader"), folders.map { it.name })

        val pdfFile = tempFolder.newFile("sample.pdf").apply {
            writeBytes("%PDF-1.6\nHello WebDAV".toByteArray())
        }
        val uploadRes = connector.uploadPdf(
            serverUrl = baseUrl,
            username = "cuong",
            password = "app-secret",
            pdfFile = pdfFile,
            remoteFileName = "261223_QD_125_Phe duyet",
            targetFolder = CloudFolder(id = "/SmartScan Reader/2026", name = "SmartScan Reader/2026")
        ).getOrThrow()

        assertEquals(CloudProviderType.WEBDAV, uploadRes.provider)
        assertEquals("/SmartScan Reader/2026/261223_QD_125_Phe duyet.pdf", uploadRes.remotePath)
        assertEquals("%PDF-1.6\nHello WebDAV", String(uploadedBytes))
        assertTrue(calls.any { it.first == "MKCOL" && it.second.endsWith("/SmartScan%20Reader/") })
        assertTrue(calls.any { it.first == "MKCOL" && it.second.endsWith("/SmartScan%20Reader/2026/") })
        assertTrue(calls.all { it.third == WebDavConnector.buildBasicAuthHeader("cuong", "app-secret") })
    }

    @Test
    fun webDavRegistryEncryptsPasswordAndMaps401And503ErrorsProperly() = runTest {
        var nextPutCode = 204
        val client = mockWebDavClient { req, _ ->
            when (req.method) {
                "PROPFIND" -> 207 to ""
                "MKCOL" -> 201 to ""
                "PUT" -> nextPutCode to ""
                else -> 405 to ""
            }
        }
        val cipher = SoftwareAesSecretCipher()
        val rawDataStore = createTestSettingsDataStore(tempFolder.newFile("webdav_reg.preferences_pb"))
        // Dùng SoftwareAesSecretCipher thực để xác minh mật khẩu không bao giờ lưu plaintext
        val storeField = rawDataStore.javaClass.getDeclaredField("dataStore").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefsDataStore = storeField.get(rawDataStore) as androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>
        val encryptedStore = com.smartscan.reader.data.local.SettingsDataStore(prefsDataStore, cipher)

        val registry = CloudConnectorRegistry(
            webDavConnector = WebDavConnector(client),
            settingsDataStore = encryptedStore,
            secretCipher = cipher
        )

        // Lưu & xác minh tài khoản Paperless-ngx consume folder ('/' không tạo thư mục con)
        val saved = registry.saveAndVerifyWebDavAccount(
            serverUrl = "https://paperless.local/consume/",
            username = "scanner",
            rawPassword = "super-secret-password",
            defaultFolderName = "/"
        ).getOrThrow()

        assertTrue(saved.isConnected)
        assertTrue(cipher.isEncrypted(saved.encryptedPassword))
        assertNotNull(saved.encryptedPassword)
        assertFalse(saved.encryptedPassword.contains("super-secret-password"))
        assertEquals("super-secret-password", cipher.decrypt(saved.encryptedPassword))

        val pdfFile = tempFolder.newFile("consume.pdf").apply { writeBytes("%PDF-1.6".toByteArray()) }
        val okUpload = registry.uploadPdfWithAutoRefresh(
            provider = CloudProviderType.WEBDAV,
            pdfFile = pdfFile,
            remoteFileName = "261223_Invoice.pdf",
            targetFolder = saved.toTargetFolder()
        ).getOrThrow()
        assertEquals("/261223_Invoice.pdf", okUpload.remotePath)

        // Lỗi 503 phải đánh dấu isRetryable = true cho CloudUploadWorker
        nextPutCode = 503
        val err503 = registry.uploadPdfWithAutoRefresh(
            provider = CloudProviderType.WEBDAV,
            pdfFile = pdfFile,
            remoteFileName = "261223_Invoice.pdf",
            targetFolder = null
        ).exceptionOrNull() as CloudApiException
        assertTrue(err503.isRetryable)
        assertFalse(err503.isAuthError)

        // Lỗi 401 phải đánh dấu isAuthError = true và không retry vô ích
        nextPutCode = 401
        val err401 = registry.uploadPdfWithAutoRefresh(
            provider = CloudProviderType.WEBDAV,
            pdfFile = pdfFile,
            remoteFileName = "261223_Invoice.pdf",
            targetFolder = null
        ).exceptionOrNull() as CloudApiException
        assertTrue(err401.isAuthError)
        assertFalse(err401.isRetryable)
    }
}
