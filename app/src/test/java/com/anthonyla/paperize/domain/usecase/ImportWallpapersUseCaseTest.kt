package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.FolderSummary
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportWallpapersUseCaseTest {
    private val documents = mockk<DocumentSource>()
    private val repository = mockk<AlbumRepository>()
    private val useCase = ImportWallpapersUseCase(documents, repository)

    @Test fun `permission failure on one image saves nothing from the selection`() = runTest {
        coEvery { documents.retainReadPermission("ok") } just Runs
        coEvery { documents.readImage("ok") } returns SourceImage("ok", "photo.jpg", 42L)
        coEvery { documents.retainReadPermission("blocked") } throws SecurityException("No grant")
        assertTrue(runCatching { useCase.addImages("album", listOf("ok", "blocked")) { _, _ -> } }.exceptionOrNull() is SecurityException)
        coVerify(exactly = 0) { repository.addWallpapersToAlbum(any(), any(), any()) }
    }

    @Test fun `folder import keeps metadata and assigns membership`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getFolderSummaries("album") } returns emptyList()
        coEvery { documents.readFolder("tree", any()) } returns SourceFolder("Photos", listOf(SourceImage("image", "photo.png", 42L)))
        coEvery { repository.addFolderToAlbum(any(), any(), any()) } returns true
        assertTrue(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify { repository.addFolderToAlbum("album", match { folder ->
            folder.name == "Photos" && folder.wallpapers.single().let {
                it.folderId == folder.id && it.albumId == "album" &&
                    it.dateModified == 42L && it.fileName == "photo.png"
            }
        }, any()) }
    }

    @Test fun `imported images carry the glare measured from each file`() = runTest {
        val meter = GlareMeter { uri -> mapOf("snow" to 0.6f, "tree" to 0.05f)[uri] }
        val measuring = ImportWallpapersUseCase(documents, repository, meter)
        listOf("snow", "tree", "broken").forEach {
            coEvery { documents.retainReadPermission(it) } just Runs
            coEvery { documents.readImage(it) } returns SourceImage(it, "$it.jpg", 1L)
        }
        coEvery { repository.addWallpapersToAlbum(any(), any(), any()) } returns 3

        assertTrue(measuring.addImages("album", listOf("snow", "tree", "broken")) { _, _ -> })

        coVerify { repository.addWallpapersToAlbum("album", match { saved ->
            saved.map { it.uri to it.glare } == listOf("snow" to 0.6f, "tree" to 0.05f, "broken" to null)
        }, any()) }
    }

    @Test fun `existing folder restores access without rescanning`() = runTest {
        coEvery { documents.retainReadPermission("tree") } just Runs
        coEvery { repository.getFolderSummaries("album") } returns listOf(FolderSummary("folder", "album", "Photos", "tree"))
        assertFalse(useCase.addFolder("album", "tree", {}, { _, _ -> }))
        coVerify { documents.retainReadPermission("tree") }
        coVerify(exactly = 0) { documents.readFolder(any(), any()) }
    }
}
