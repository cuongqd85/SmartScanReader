package com.smartscan.reader.ui.library

import androidx.lifecycle.ViewModelStore
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.testutil.MainDispatcherRule
import com.smartscan.reader.testutil.TestDocumentDao
import com.smartscan.reader.testutil.TestOcrDao
import com.smartscan.reader.testutil.createFakePdfBuilder
import com.smartscan.reader.testutil.createTestSettingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun folderFilter_ftsContentSearch_selectionMode_and_bulkOperationsWork() = runTest {
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("lib_vm.preferences_pb"))
        val docRepo = DocumentRepository(docDao, tempFolder.newFolder("lib_docs"), createFakePdfBuilder())
        val ocrRepo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = object : OcrRunner {
                override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> =
                    Result.success(OcrPageResult("MLKIT", emptyList(), 100, 100))
            },
            settingsProvider = { AppSettings() }
        )

        docDao.insertDocumentWithPages(
            DocumentEntity("d1", "261221_QD_125", "/1.pdf", "", 1, SourceType.SCAN, "Hành chính", 10L, 10L),
            listOf(PageEntity("p1", "d1", 0, "/1.jpg", ocrStatus = OcrStatus.DONE))
        )
        docDao.insertDocumentWithPages(
            DocumentEntity("d2", "Daily Reading", "/2.pdf", "", 1, SourceType.IMPORT, "Tiếng Anh", 20L, 20L),
            listOf(PageEntity("p2", "d2", 0, "/2.jpg", ocrStatus = OcrStatus.DONE))
        )
        docDao.upsertDocument(
            DocumentEntity("d3", "Quick Note", "/3.pdf", "", 1, SourceType.SCAN, "", 30L, 30L)
        )
        ocrDao.upsertParagraphs(
            listOf(
                ParagraphEntity("para1", "p1", 0, "QUYẾT ĐỊNH phê duyệt dự án nâng cấp"),
                ParagraphEntity("para2", "p2", 0, "Dr. Sarah Jenkins recommends daily reading.")
            )
        )

        val vm = LibraryViewModel(
            repository = docRepo,
            pdfImportHelper = null,
            settingsDataStore = settingsStore,
            ocrRepository = ocrRepo
        )
        val vmStore = ViewModelStore()
        vmStore.put("library", vm)
        val job = launch { vm.uiState.collect() }
        try {
            val loaded = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { !it.isLoading && it.documents.size == 3 }
                }
            }
            assertEquals(listOf("Hành chính", "Tiếng Anh"), loaded.folders)

            vm.selectFolder(FOLDER_FILTER_UNCATEGORIZED)
            val uncat = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.selectedFolder == FOLDER_FILTER_UNCATEGORIZED }
                }
            }
            assertEquals(listOf("d3"), uncat.documents.map { it.id })

            vm.selectFolder("Hành chính")
            vm.updateSearchQuery("quyet dinh")
            advanceTimeBy(400L)
            val searched = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.contentHits.size == 1 }
                }
            }
            assertEquals("d1", searched.contentHits.first().documentId)

            vm.updateSearchQuery("")
            vm.selectFolder(null)
            advanceTimeBy(400L)
            vm.enterSelectionMode("d3")
            vm.toggleDocumentSelection("d2")
            val selected = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.isSelectionMode && it.selectedDocumentIds.size == 2 }
                }
            }
            assertTrue(selected.isSelectionMode)

            vm.moveSelectedToFolder("Lưu trữ")
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { !it.isSelectionMode }
                }
            }
            assertFalse(vm.uiState.value.isSelectionMode)
            assertEquals("Lưu trữ", docDao.getDocumentById("d3")?.folderName)
            assertEquals("Lưu trữ", docDao.getDocumentById("d2")?.folderName)

            vm.renameDocument("d1", "QD 125 Renamed")
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    var waited = 0
                    while (docDao.getDocumentById("d1")?.title != "QD 125 Renamed" && waited < 100) {
                        kotlinx.coroutines.delay(25L)
                        waited++
                    }
                }
            }
            assertEquals("QD 125 Renamed", docDao.getDocumentById("d1")?.title)

            vm.deleteDocument("d3")
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    var waited = 0
                    while (docDao.count() != 2 && waited < 100) {
                        kotlinx.coroutines.delay(25L)
                        waited++
                    }
                }
            }
            assertEquals(2, docDao.count())
        } finally {
            job.cancel()
            vmStore.clear()
        }
    }
}
