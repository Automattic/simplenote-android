package com.automattic.simplenote.viewmodels

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.automattic.simplenote.di.IoDispatcher
import com.automattic.simplenote.models.Note
import com.automattic.simplenote.models.NoteListItem
import com.automattic.simplenote.models.Suggestion
import com.automattic.simplenote.repositories.NoteQueryResult
import com.automattic.simplenote.repositories.NotesRepository
import com.automattic.simplenote.repositories.PreferencesRepository
import com.automattic.simplenote.repositories.TagsRepository
import com.automattic.simplenote.search.NoteFilter
import com.automattic.simplenote.search.NoteSearchRequest
import com.simperium.client.Bucket
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Owns the note list refresh pipeline, search state ([searchString]/[isSearching]), bulk pin and
 * trash writes, and suggestion feeds. Cursors returned by [NotesRepository.search] are mapped to
 * immutable [NoteListItem] snapshots on [ioDispatcher] and closed immediately inside `use {}`, so
 * no open cursor crosses to the UI layer.
 */
@HiltViewModel
class NoteListViewModel @Inject constructor(
    private val notesRepository: NotesRepository,
    private val preferencesRepository: PreferencesRepository,
    private val tagsRepository: TagsRepository,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _noteList = MutableLiveData<NoteListUpdate>()
    val noteList: LiveData<NoteListUpdate> = _noteList

    private val _suggestions = MutableLiveData<SuggestionsUpdate>()
    val suggestions: LiveData<SuggestionsUpdate> = _suggestions

    var filter: NoteFilter = NoteFilter.AllNotes
        private set

    var searchString: String? = null
        private set

    var isSearching: Boolean = false
        private set

    private var refreshJob: Job? = null
    private var refreshSequence = 0L
    private var suggestionsJob: Job? = null
    private val recentSearchMutex = Mutex()
    private var removedRecentSearchIndex = 0

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesChanged().collect {
                loadRecentSuggestions()
            }
        }
    }

    fun refreshList(filter: NoteFilter, fromNavSelect: Boolean) {
        this.filter = filter
        launchRefresh(filter, pinnedFirst = true, fromNavSelect = fromNavSelect)
    }

    fun refreshListForSearch() {
        launchRefresh(NoteFilter.AllNotes, pinnedFirst = false, fromNavSelect = false)
    }

    private fun launchRefresh(filter: NoteFilter, pinnedFirst: Boolean, fromNavSelect: Boolean) {
        val search = searchString
        val sequence = ++refreshSequence
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val sort = preferencesRepository.sortOrder()
            val result = notesRepository.search(NoteSearchRequest(filter, search, sort, pinnedFirst))
            val update = when (result) {
                is NoteQueryResult.Notes -> {
                    if (sequence != refreshSequence) {
                        result.cursor.close()
                        return@launch
                    }
                    val items = readCursorItems(result.cursor)
                    if (sequence != refreshSequence) {
                        return@launch
                    }
                    NoteListUpdate(items, result.searchSnapshot, fromNavSelect)
                }

                NoteQueryResult.InvalidQuery -> {
                    if (sequence != refreshSequence) {
                        return@launch
                    }
                    NoteListUpdate(emptyList(), null, fromNavSelect)
                }
            }
            _noteList.value = update
        }
    }

    internal suspend fun readCursorItems(cursor: Bucket.ObjectCursor<Note>): List<NoteListItem> {
        var enteredUse = false
        return try {
            withContext(ioDispatcher) {
                enteredUse = true
                cursor.use { activeCursor ->
                    val items = ArrayList<NoteListItem>(activeCursor.count.coerceAtLeast(0))
                    val titleIndex = activeCursor.getColumnIndex(Note.TITLE_INDEX_NAME)
                    val contentPreviewIndex = activeCursor.getColumnIndex(Note.CONTENT_PREVIEW_INDEX_NAME)
                    val matchOffsetsIndex = activeCursor.getColumnIndex(MATCH_OFFSETS_COLUMN)
                    val hasMatchColumns = matchOffsetsIndex != -1
                    val matchedTitleIndex = if (hasMatchColumns) {
                        activeCursor.getColumnIndex(Note.MATCHED_TITLE_INDEX_NAME)
                    } else {
                        -1
                    }
                    val matchedContentIndex = if (hasMatchColumns) {
                        activeCursor.getColumnIndex(Note.MATCHED_CONTENT_INDEX_NAME)
                    } else {
                        -1
                    }

                    while (activeCursor.moveToNext()) {
                        ensureActive()
                        val note = activeCursor.getObject()
                        val key = activeCursor.simperiumKey ?: note?.simperiumKey ?: continue
                        val title = readStringColumn(activeCursor, titleIndex) ?: note?.title.orEmpty()
                        val contentPreview = readStringColumn(activeCursor, contentPreviewIndex)
                            ?: note?.contentPreview.orEmpty()
                        items.add(
                            NoteListItem(
                                simperiumKey = key,
                                title = title,
                                contentPreview = contentPreview,
                                matchedTitle = readStringColumn(activeCursor, matchedTitleIndex),
                                matchedContent = readStringColumn(activeCursor, matchedContentIndex),
                                matchOffsets = if (hasMatchColumns) {
                                    readStringColumn(activeCursor, matchOffsetsIndex)
                                } else {
                                    null
                                },
                                hasMatchColumns = hasMatchColumns,
                                creationDateMillis = note?.creationDate?.timeInMillis,
                                modificationDateMillis = note?.modificationDate?.timeInMillis,
                                isPinned = note?.isPinned == true,
                                isPublished = !note?.publishedUrl.isNullOrEmpty(),
                                hasCollaborators = note?.hasCollaborators() == true,
                                isDeleted = note?.isDeleted == true,
                                isMarkdownEnabled = note?.isMarkdownEnabled == true,
                                isPreviewEnabled = note?.isPreviewEnabled == true,
                            )
                        )
                    }
                    items
                }
            }
        } finally {
            if (!enteredUse) {
                cursor.close()
            }
        }
    }

    private fun readStringColumn(cursor: Bucket.ObjectCursor<Note>, index: Int): String? =
        if (index >= 0) cursor.getString(index) else null

    fun searchNotes(searchString: String, isSubmit: Boolean) {
        isSearching = true
        this.searchString = searchString

        if (searchString.isEmpty()) {
            loadRecentSuggestions()
        } else {
            loadTagSuggestions(searchString)
        }

        if (isSubmit) {
            refreshListForSearch()
        }
    }

    fun stopSearching() {
        isSearching = false
    }

    fun clearSearchQuery() {
        searchString = null
    }

    fun hasSearchQuery(): Boolean = !searchString.isNullOrEmpty()

    fun addRecentSearch(query: String, index: Int) {
        viewModelScope.launch {
            recentSearchMutex.withLock {
                preferencesRepository.addRecentSearch(query, index)
            }
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            recentSearchMutex.withLock {
                removedRecentSearchIndex = preferencesRepository.removeRecentSearch(query)
            }
        }
    }

    fun restoreRemovedRecentSearch(query: String) {
        viewModelScope.launch {
            recentSearchMutex.withLock {
                preferencesRepository.addRecentSearch(query, removedRecentSearchIndex)
            }
        }
    }

    private fun loadRecentSuggestions() {
        suggestionsJob?.cancel()
        suggestionsJob = viewModelScope.launch {
            val recents = preferencesRepository.recentSearches()
            _suggestions.value = SuggestionsUpdate(
                recents.map { recent -> Suggestion(recent, Suggestion.Type.HISTORY) },
                isRecentSearches = true,
            )
        }
    }

    private fun loadTagSuggestions(query: String) {
        suggestionsJob?.cancel()
        suggestionsJob = viewModelScope.launch {
            val suggestions = mutableListOf(Suggestion(query, Suggestion.Type.QUERY))
            for (tagName in tagsRepository.suggestTags(query)) {
                suggestions.add(Suggestion(tagName, Suggestion.Type.TAG))
            }
            _suggestions.value = SuggestionsUpdate(suggestions, isRecentSearches = false)
        }
    }

    fun pinNotes(notesToPin: List<String>, notesToUnpin: List<String>, onComplete: Runnable) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                notesRepository.setPinned(notesToPin, true)
                notesRepository.setPinned(notesToUnpin, false)
            }
            if (isActive) {
                onComplete.run()
            }
        }
    }

    fun trashNotes(notesToTrash: List<String>, notesToRestore: List<String>, onComplete: Runnable) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                notesRepository.setTrashed(notesToTrash, true)
                notesRepository.setTrashed(notesToRestore, false)
            }
            if (isActive) {
                onComplete.run()
            }
        }
    }

    companion object {
        const val MATCH_OFFSETS_COLUMN = "match_offsets"
    }
}

/**
 * One refresh delivery containing immutable [NoteListItem] rows. Re-submitting the list on sticky
 * LiveData redelivery is idempotent, while one-shot post-refresh side effects (nav selection,
 * trash menu refresh, pending note selection) are latched by [consumeSideEffects].
 */
class NoteListUpdate(
    val items: List<NoteListItem>,
    val searchSnapshot: String?,
    val isFromNavSelect: Boolean,
) {
    private val sideEffectsConsumed = AtomicBoolean(false)

    fun consumeSideEffects(): Boolean = !sideEffectsConsumed.getAndSet(true)
}

class SuggestionsUpdate(val suggestions: List<Suggestion>, val isRecentSearches: Boolean)
