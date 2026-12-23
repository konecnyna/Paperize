package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.GlareMeter
import javax.inject.Inject
import kotlinx.coroutines.flow.first

class RefreshFolderUseCase @Inject constructor(
    private val albumRepository: AlbumRepository,
    private val documents: DocumentSource,
    private val glareMeter: GlareMeter = GlareMeter { null }
) {
    suspend operator fun invoke(folderId: String) {
        val folder = albumRepository.getFolderSummary(folderId) ?: return
        val source = documents.readFolder(folder.uri)
        val stored = albumRepository.getFolderByIdFlow(folderId).first()
        val known = (stored?.wallpapers.orEmpty() + stored?.removedWallpapers.orEmpty()).mapTo(HashSet()) { it.uri }
        val (existing, added) = source.images.map { it.toWallpaper(folder.albumId, folderId) }.partition { it.uri in known }
        albumRepository.syncFolderToCompleteScan(folderId, existing + glareMeter.tag(added))
    }
}
