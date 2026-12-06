package dev.jdtech.jellyfin.film.presentation.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.core.Constants
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.film.presentation.collection.CollectionState
import dev.jdtech.jellyfin.models.CollectionSection
import dev.jdtech.jellyfin.models.FindroidEpisode
import dev.jdtech.jellyfin.models.FindroidItem
import dev.jdtech.jellyfin.models.FindroidMovie
import dev.jdtech.jellyfin.models.FindroidShow
import dev.jdtech.jellyfin.models.FindroidSource
import dev.jdtech.jellyfin.models.FindroidSourceType
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.models.toFindroidEpisode
import dev.jdtech.jellyfin.models.toFindroidMovie
import dev.jdtech.jellyfin.repository.JellyfinRepository
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.utils.Downloader
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** One downloaded file of a watched movie or episode, ready to be removed. */
data class WatchedDownload(val item: FindroidItem, val source: FindroidSource, val bytes: Long)

data class CleanupState(
    val isScanning: Boolean = false,
    val isDeleting: Boolean = false,
    /** Non-null while the confirm dialog is shown. Empty list = nothing to delete. */
    val pending: List<WatchedDownload>? = null,
    /** Set after a cleanup finishes, so the screen can show a short message. */
    val deletedCount: Int? = null,
    val freedBytes: Long = 0,
) {
    val pendingBytes: Long
        get() = pending?.sumOf { it.bytes } ?: 0
}

@HiltViewModel
class DownloadsViewModel
@Inject
constructor(
    private val repository: JellyfinRepository,
    private val database: ServerDatabaseDao,
    private val appPreferences: AppPreferences,
    private val downloader: Downloader,
) : ViewModel() {
    private val _state = MutableStateFlow(CollectionState())
    val state = _state.asStateFlow()

    private val _cleanupState = MutableStateFlow(CleanupState())
    val cleanupState = _cleanupState.asStateFlow()

    fun loadItems() {
        viewModelScope.launch {
            _state.emit(_state.value.copy(isLoading = true, error = null))

            try {
                val items = repository.getDownloads()

                val sections = mutableListOf<CollectionSection>()

                withContext(Dispatchers.Default) {
                    CollectionSection(
                            Constants.FAVORITE_TYPE_MOVIES,
                            UiText.StringResource(CoreR.string.movies_label),
                            items.filterIsInstance<FindroidMovie>(),
                        )
                        .let {
                            if (it.items.isNotEmpty()) {
                                sections.add(it)
                            }
                        }
                    CollectionSection(
                            Constants.FAVORITE_TYPE_SHOWS,
                            UiText.StringResource(CoreR.string.shows_label),
                            items.filterIsInstance<FindroidShow>(),
                        )
                        .let {
                            if (it.items.isNotEmpty()) {
                                sections.add(it)
                            }
                        }
                }

                _state.emit(_state.value.copy(isLoading = false, sections = sections))
            } catch (e: Exception) {
                _state.emit(_state.value.copy(isLoading = false, error = e))
            }
        }
    }

    /** Finds every downloaded movie/episode marked as watched and opens the confirm dialog. */
    fun scanWatchedDownloads() {
        if (_cleanupState.value.isScanning || _cleanupState.value.isDeleting) return
        viewModelScope.launch {
            _cleanupState.emit(CleanupState(isScanning = true))
            val found =
                try {
                    withContext(Dispatchers.IO) { findWatchedDownloads() }
                } catch (e: Exception) {
                    Timber.e(e)
                    emptyList()
                }
            _cleanupState.emit(CleanupState(pending = found))
        }
    }

    fun dismissCleanup() {
        _cleanupState.value = CleanupState()
    }

    fun confirmCleanup() {
        val toDelete = _cleanupState.value.pending ?: return
        viewModelScope.launch {
            _cleanupState.emit(_cleanupState.value.copy(isDeleting = true))
            var deleted = 0
            var freed = 0L
            withContext(Dispatchers.IO) {
                for (entry in toDelete) {
                    try {
                        downloader.deleteItem(entry.item, entry.source)
                        deleted++
                        freed += entry.bytes
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to delete download ${entry.item.name}")
                    }
                }
            }
            _cleanupState.emit(CleanupState(deletedCount = deleted, freedBytes = freed))
            loadItems()
        }
    }

    fun clearCleanupMessage() {
        _cleanupState.value = _cleanupState.value.copy(deletedCount = null, freedBytes = 0)
    }

    private suspend fun findWatchedDownloads(): List<WatchedDownload> {
        val serverId = appPreferences.getValue(appPreferences.currentServer) ?: return emptyList()
        val userId = repository.getUserId()

        val items = mutableListOf<FindroidItem>()
        database.getMoviesByServerId(serverId).forEach {
            items.add(it.toFindroidMovie(database, userId))
        }
        database.getEpisodesByServerId(serverId).forEach {
            items.add(it.toFindroidEpisode(database, userId))
        }

        return items
            .filter { isWatched(it) }
            .flatMap { item ->
                item.sources
                    .filter { it.type == FindroidSourceType.LOCAL }
                    // Skip files that are still downloading.
                    .filterNot { it.path.endsWith(".download") }
                    .map { source -> WatchedDownload(item, source, fileSize(source)) }
            }
    }

    /**
     * Watched if marked played locally, or (when online) on the server — so episodes you finished
     * on another device such as a TV also count.
     */
    private suspend fun isWatched(item: FindroidItem): Boolean {
        if (item.played) return true
        return try {
            when (item) {
                is FindroidMovie -> repository.getMovie(item.id).played
                is FindroidEpisode ->
                    repository.getEpisode(item.id).played
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun fileSize(source: FindroidSource): Long {
        var total = File(source.path).length()
        source.mediaStreams.forEach { stream ->
            stream.path?.let { total += File(it).length() }
        }
        return total
    }
}
