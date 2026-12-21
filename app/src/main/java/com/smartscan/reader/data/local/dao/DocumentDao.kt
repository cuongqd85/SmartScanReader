package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {

    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    suspend fun getAllDocuments(): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE id = :documentId")
    fun observeDocument(documentId: String): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :documentId")
    suspend fun getDocumentById(documentId: String): DocumentEntity?

    @Query("SELECT COUNT(*) FROM documents")
    suspend fun count(): Int

    @Query("SELECT DISTINCT folderName FROM documents WHERE folderName != '' ORDER BY folderName ASC")
    fun observeFolders(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(document: DocumentEntity)

    @Query("UPDATE documents SET title = :title, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateDocumentTitle(documentId: String, title: String, updatedAt: Long)

    @Query("UPDATE documents SET folderName = :folderName, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateDocumentFolder(documentId: String, folderName: String, updatedAt: Long)

    @Query(
        "UPDATE documents SET docCategory = :docCategory, aiSummary = :aiSummary, " +
            "updatedAt = :updatedAt WHERE id = :documentId"
    )
    suspend fun updateDocumentAiMetadata(
        documentId: String,
        docCategory: String,
        aiSummary: String,
        updatedAt: Long
    )

    @Query(
        "UPDATE documents SET cloudSyncStatus = :cloudSyncStatus, cloudRemotePath = :cloudRemotePath, " +
            "updatedAt = :updatedAt WHERE id = :documentId"
    )
    suspend fun updateDocumentCloudSync(
        documentId: String,
        cloudSyncStatus: String,
        cloudRemotePath: String,
        updatedAt: Long
    )

    @Query(
        "UPDATE documents SET pdfPath = :pdfPath, coverImagePath = :coverImagePath, " +
            "pageCount = :pageCount, updatedAt = :updatedAt WHERE id = :documentId"
    )
    suspend fun updateDocumentMeta(
        documentId: String,
        pdfPath: String,
        coverImagePath: String,
        pageCount: Int,
        updatedAt: Long
    )

    @Query("DELETE FROM documents WHERE id = :documentId")
    suspend fun deleteDocumentById(documentId: String)

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    fun observePages(documentId: String): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    suspend fun getPagesByDocument(documentId: String): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getPageById(pageId: String): PageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPage(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPages(pages: List<PageEntity>)

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deletePageById(pageId: String)

    @Query("UPDATE pages SET pageIndex = :pageIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: String, pageIndex: Int)

    @Query(
        "UPDATE pages SET imagePath = :imagePath, originalImagePath = :originalImagePath, " +
            "filterType = :filterType, rotationDegrees = :rotationDegrees, " +
            "imageWidth = :width, imageHeight = :height WHERE id = :pageId"
    )
    suspend fun updatePageImageAndFilter(
        pageId: String,
        imagePath: String,
        originalImagePath: String,
        filterType: String,
        rotationDegrees: Int,
        width: Int,
        height: Int
    )

    @Query(
        "UPDATE pages SET qualityScore = :qualityScore, qualityIssues = :qualityIssues WHERE id = :pageId"
    )
    suspend fun updatePageQuality(
        pageId: String,
        qualityScore: Int,
        qualityIssues: String
    )

    @Query(
        "UPDATE pages SET imagePath = :imagePath, originalImagePath = :originalImagePath, " +
            "filterType = :filterType, rotationDegrees = :rotationDegrees, " +
            "imageWidth = :width, imageHeight = :height, " +
            "qualityScore = :qualityScore, qualityIssues = :qualityIssues, " +
            "ocrStatus = :ocrStatus, ocrSource = :ocrSource WHERE id = :pageId"
    )
    suspend fun replacePageImageAndQuality(
        pageId: String,
        imagePath: String,
        originalImagePath: String,
        filterType: String,
        rotationDegrees: Int,
        width: Int,
        height: Int,
        qualityScore: Int,
        qualityIssues: String,
        ocrStatus: String,
        ocrSource: String
    )

    @Transaction
    suspend fun insertDocumentWithPages(document: DocumentEntity, pages: List<PageEntity>) {
        upsertDocument(document)
        upsertPages(pages)
    }

    @Transaction
    suspend fun deletePageAndReindex(
        documentId: String,
        pageId: String,
        pdfPath: String,
        updatedAt: Long
    ): List<PageEntity> {
        deletePageById(pageId)
        val remaining = getPagesByDocument(documentId)
        val reindexed = remaining.mapIndexed { idx, page ->
            if (page.pageIndex != idx) {
                updatePageIndex(page.id, idx)
                page.copy(pageIndex = idx)
            } else {
                page
            }
        }
        val coverPath = reindexed.firstOrNull()?.imagePath.orEmpty()
        updateDocumentMeta(
            documentId = documentId,
            pdfPath = pdfPath,
            coverImagePath = coverPath,
            pageCount = reindexed.size,
            updatedAt = updatedAt
        )
        return reindexed
    }

    @Transaction
    suspend fun reorderPagesAndUpdateMeta(
        documentId: String,
        orderedPageIds: List<String>,
        pdfPath: String,
        updatedAt: Long
    ): List<PageEntity> {
        val currentPages = getPagesByDocument(documentId)
        val pageMap = currentPages.associateBy { it.id }
        val reordered = orderedPageIds.mapIndexed { idx, id ->
            val page = pageMap[id] ?: error("Không tìm thấy trang có id=$id")
            if (page.pageIndex != idx) {
                updatePageIndex(page.id, idx)
                page.copy(pageIndex = idx)
            } else {
                page
            }
        }
        val coverPath = reordered.firstOrNull()?.imagePath.orEmpty()
        updateDocumentMeta(
            documentId = documentId,
            pdfPath = pdfPath,
            coverImagePath = coverPath,
            pageCount = reordered.size,
            updatedAt = updatedAt
        )
        return reordered
    }
}
