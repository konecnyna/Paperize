package com.anthonyla.paperize.service.seasonal

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.PhotoCandidate
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.UnsplashQuota
import com.anthonyla.paperize.domain.model.remainingAt
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.domain.source.UnsplashSource
import com.anthonyla.paperize.domain.source.screenImageUrl
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class CandidateDownloader @Inject constructor(
    private val seasonal: SeasonalRepository,
    private val unsplash: UnsplashSource,
    private val glareMeter: GlareMeter,
    private val clock: Clock
) {
    suspend fun download(rule: SeasonalRule, key: String, candidates: List<PhotoCandidate>): List<SavedPhoto> {
        val saved = mutableListOf<SavedPhoto>()
        try {
            for (candidate in candidates) {
                val file = seasonal.photoFile(rule.albumId, candidate.unsplashId)
                runCatchingCancellable { unsplash.download(screenImageUrl(candidate.rawUrl), file) }
                    .onFailure { Log.w(TAG, "Could not download a photo for '${rule.query}'", it) }
                    .getOrNull() ?: continue
                ping(key, candidate)
                val uri = seasonal.photoUri(file)
                val glare = glareMeter.measure(uri)
                if (glare != null) seasonal.setCandidateGlare(rule.albumId, candidate.unsplashId, glare)
                saved += SavedPhoto(uri, candidate.credit, glare)
            }
        } finally {
            withContext(NonCancellable) { seasonal.addPhotos(rule, saved) }
        }
        return saved
    }

    private suspend fun ping(key: String, candidate: PhotoCandidate) {
        val now = clock.millis()
        val known = seasonal.getQuota()
        runCatchingCancellable { unsplash.trackDownload(key, candidate.downloadLocation) }
            .onSuccess { left ->
                val quota = left?.let { UnsplashQuota(it, now) }
                    ?: known?.takeIf { known.remainingAt(now) != null }?.let { it.copy(remaining = it.remaining - 1) }
                quota?.let { seasonal.setQuota(it) }
            }
            .onFailure { Log.w(TAG, "Could not record an Unsplash download", it) }
    }

    private companion object {
        const val TAG = "CandidateDownloader"
    }
}
