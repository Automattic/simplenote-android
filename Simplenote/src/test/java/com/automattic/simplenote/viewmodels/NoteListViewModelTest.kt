package com.automattic.simplenote.viewmodels

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.automattic.simplenote.CoroutineTestRule
import com.automattic.simplenote.models.Note
import com.automattic.simplenote.models.NoteListItem
import com.automattic.simplenote.models.Suggestion
import com.automattic.simplenote.models.Tag
import com.automattic.simplenote.models.TagItem
import com.automattic.simplenote.repositories.NoteChange
import com.automattic.simplenote.repositories.NoteQueryResult
import com.automattic.simplenote.repositories.NoteReference
import com.automattic.simplenote.repositories.NotesRepository
import com.automattic.simplenote.repositories.PreferencesRepository
import com.automattic.simplenote.repositories.RevisionsResult
import com.automattic.simplenote.repositories.TagsRepository
import com.automattic.simplenote.search.NoteFilter
import com.automattic.simplenote.search.NoteSearchRequest
import com.automattic.simplenote.search.SortOrder
import com.simperium.client.Bucket
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@ExperimentalCoroutinesApi
class NoteListViewModelTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val coroutinesTestRule = CoroutineTestRule(StandardTestDispatcher())

    private val notesRepository = FakeNotesRepository()
    private val preferencesRepository = FakePreferencesRepository()
    private val tagsRepository = FakeTagsRepository()
    private val viewModelStore = ViewModelStore()

    private val viewModel by lazy {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = NoteListViewModel(
                notesRepository,
                preferencesRepository,
                tagsRepository,
                coroutinesTestRule.testDispatcher,
            ) as T
        }
        ViewModelProvider(viewModelStore, factory)[NoteListViewModel::class.java]
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
    }

    private fun advanceUntilIdle() = coroutinesTestRule.testDispatcher.scheduler.advanceUntilIdle()

    private fun runCurrent() = coroutinesTestRule.testDispatcher.scheduler.runCurrent()

    private fun suggestionPairs() = requireNotNull(viewModel.suggestions.value).suggestions
        .map { suggestion -> suggestion.name to suggestion.type }

    @Test
    fun refreshBuildsAPinnedFirstRequestForEveryFilter() {
        preferencesRepository.sort = SortOrder.CREATED_ASC
        viewModel.searchNotes("welcome tag:x", isSubmit = false)
        val filters = listOf(
            NoteFilter.AllNotes,
            NoteFilter.Trash,
            NoteFilter.Untagged,
            NoteFilter.InTag("shopping"),
        )

        for (filter in filters) {
            notesRepository.results.add(NoteQueryResult.InvalidQuery)
            viewModel.refreshList(filter, false)
            advanceUntilIdle()
        }

        assertEquals(
            filters.map { filter ->
                NoteSearchRequest(filter, "welcome tag:x", SortOrder.CREATED_ASC, pinnedFirst = true)
            },
            notesRepository.requests
        )
        assertEquals(NoteFilter.InTag("shopping"), viewModel.filter)
    }

    @Test
    fun notesResultIsMappedClosedAndDeliveredWithNavFlagAndOneShotLatch() {
        val created = Calendar.getInstance().apply { timeInMillis = 1_700_000_000_000L }
        val modified = Calendar.getInstance().apply { timeInMillis = 1_700_000_500_000L }
        val note = mockNote(
            key = "note-1",
            creationDate = created,
            modificationDate = modified,
            isPinned = true,
            publishedUrl = "http://simp.ly/p/abc",
            hasCollaborators = true,
            isDeleted = false,
            isMarkdownEnabled = true,
            isPreviewEnabled = true,
        )
        val cursor = cursorWithRows(
            listOf(
                CursorRow(
                    key = "note-1",
                    note = note,
                    title = "Shopping list",
                    contentPreview = "Milk and eggs",
                )
            ),
            includeSearchColumns = false,
        )
        notesRepository.results.add(NoteQueryResult.Notes(cursor, null))

        viewModel.refreshList(NoteFilter.AllNotes, true)
        advanceUntilIdle()

        val update = requireNotNull(viewModel.noteList.value)
        assertEquals(
            listOf(
                NoteListItem(
                    simperiumKey = "note-1",
                    title = "Shopping list",
                    contentPreview = "Milk and eggs",
                    matchedTitle = null,
                    matchedContent = null,
                    matchOffsets = null,
                    hasMatchColumns = false,
                    creationDateMillis = 1_700_000_000_000L,
                    modificationDateMillis = 1_700_000_500_000L,
                    isPinned = true,
                    isPublished = true,
                    hasCollaborators = true,
                    isDeleted = false,
                    isMarkdownEnabled = true,
                    isPreviewEnabled = true,
                )
            ),
            update.items
        )
        assertNull(update.searchSnapshot)
        assertTrue(update.isFromNavSelect)
        assertTrue(update.consumeSideEffects())
        assertFalse("Side effects must run once per refresh delivery", update.consumeSideEffects())
        verify(cursor).close()
    }

    @Test
    fun searchCursorRowsPreserveMatchColumnsAndCloseCursor() {
        val note = mockNote(key = "match-1", isPinned = false)
        val cursor = cursorWithRows(
            listOf(
                CursorRow(
                    key = "match-1",
                    note = note,
                    title = "Project plan",
                    contentPreview = "Ship the recycler migration",
                    matchedTitle = "Project <match>plan</match>",
                    matchedContent = "Ship the <match>recycler</match> migration",
                    matchOffsets = "0 0 8 4 1 0 9 8",
                )
            ),
            includeSearchColumns = true,
        )
        notesRepository.results.add(NoteQueryResult.Notes(cursor, "plan recycler"))

        viewModel.searchNotes("plan recycler", isSubmit = true)
        advanceUntilIdle()

        val update = requireNotNull(viewModel.noteList.value)
        assertEquals("plan recycler", update.searchSnapshot)
        assertEquals(1, update.items.size)
        val item = update.items.single()
        assertEquals("match-1", item.simperiumKey)
        assertTrue(item.hasMatchColumns)
        assertEquals("Project <match>plan</match>", item.matchedTitle)
        assertEquals("Ship the <match>recycler</match> migration", item.matchedContent)
        assertEquals("0 0 8 4 1 0 9 8", item.matchOffsets)
        verify(cursor).close()
    }

    @Test
    fun invalidQueryIsDeliveredAsEmptyListWithNullSearchSnapshot() {
        notesRepository.results.add(NoteQueryResult.InvalidQuery)
        viewModel.searchNotes("t/", isSubmit = false)

        viewModel.refreshList(NoteFilter.AllNotes, false)
        advanceUntilIdle()

        val update = requireNotNull(viewModel.noteList.value)
        assertEquals(emptyList<NoteListItem>(), update.items)
        assertNull(update.searchSnapshot)
        assertFalse(update.isFromNavSelect)
    }

    @Test
    fun consecutiveRefreshesCloseEveryCursorImmediately() {
        val firstCursor = emptyCursor()
        notesRepository.results.add(NoteQueryResult.Notes(firstCursor, null))
        viewModel.refreshList(NoteFilter.AllNotes, false)
        advanceUntilIdle()

        val secondCursor = emptyCursor()
        notesRepository.results.add(NoteQueryResult.Notes(secondCursor, null))
        viewModel.refreshList(NoteFilter.AllNotes, false)
        advanceUntilIdle()

        verify(firstCursor).close()
        verify(secondCursor).close()
    }

    @Test
    fun cursorIsClosedEvenWhenReadingRowsThrows() = runTest(coroutinesTestRule.testDispatcher) {
        val failingCursor = mock<Bucket.ObjectCursor<Note>>()
        whenever(failingCursor.count).thenReturn(1)
        whenever(failingCursor.getColumnIndex(any())).thenReturn(-1)
        whenever(failingCursor.moveToNext()).thenReturn(true)
        whenever(failingCursor.getObject()).thenThrow(IllegalStateException("corrupt row"))

        try {
            viewModel.readCursorItems(failingCursor)
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
            // Expected from test cursor failure.
        }

        verify(failingCursor).close()
    }

    @Test
    fun aNewerRefreshCancelsTheSuspendedOneAndOnlyTheNewerResultArrives() {
        val gate = CompletableDeferred<NoteQueryResult>()
        notesRepository.gates.add(gate)
        viewModel.refreshList(NoteFilter.AllNotes, false)
        runCurrent()
        assertNull("First refresh must still be suspended", viewModel.noteList.value)

        val secondCursor = cursorWithRows(
            listOf(CursorRow(key = "newer", note = mockNote("newer"), title = "Newer", contentPreview = "Body")),
            includeSearchColumns = false,
        )
        notesRepository.results.add(NoteQueryResult.Notes(secondCursor, null))
        viewModel.refreshList(NoteFilter.Trash, false)
        advanceUntilIdle()

        assertEquals(1, notesRepository.cancelledSearches)
        assertEquals(listOf("newer"), requireNotNull(viewModel.noteList.value).items.map { it.simperiumKey })
        verify(secondCursor).close()

        gate.complete(NoteQueryResult.InvalidQuery)
        advanceUntilIdle()
        assertEquals(listOf("newer"), requireNotNull(viewModel.noteList.value).items.map { it.simperiumKey })
    }

    @Test
    fun aStaleResultThatSurvivesCancellationIsClosedAndNeverDelivered() {
        val staleCursor = cursorWithRows(
            listOf(CursorRow(key = "stale", note = mockNote("stale"), title = "Stale", contentPreview = "")),
            includeSearchColumns = false,
        )
        val gate = CompletableDeferred<NoteQueryResult>()
        notesRepository.gates.add(gate)
        notesRepository.resultSwallowingCancellation = NoteQueryResult.Notes(staleCursor, null)
        viewModel.refreshList(NoteFilter.AllNotes, false)
        runCurrent()

        val newerCursor = cursorWithRows(
            listOf(CursorRow(key = "fresh", note = mockNote("fresh"), title = "Fresh", contentPreview = "")),
            includeSearchColumns = false,
        )
        notesRepository.results.add(NoteQueryResult.Notes(newerCursor, null))
        viewModel.refreshList(NoteFilter.AllNotes, false)
        advanceUntilIdle()

        assertEquals(listOf("fresh"), requireNotNull(viewModel.noteList.value).items.map { it.simperiumKey })
        verify(staleCursor).close()
        verify(newerCursor).close()
    }

    @Test
    fun searchSubmitRoutesAnAllNotesUnpinnedRequestAndKeepsTheSelectedFilter() {
        preferencesRepository.sort = SortOrder.MODIFIED_ASC
        notesRepository.results.add(NoteQueryResult.InvalidQuery)
        viewModel.refreshList(NoteFilter.InTag("shopping"), false)
        advanceUntilIdle()

        notesRepository.results.add(NoteQueryResult.InvalidQuery)
        viewModel.searchNotes("hello tag:x", isSubmit = true)
        advanceUntilIdle()

        assertEquals(
            listOf(
                NoteSearchRequest(NoteFilter.InTag("shopping"), null, SortOrder.MODIFIED_ASC, pinnedFirst = true),
                NoteSearchRequest(NoteFilter.AllNotes, "hello tag:x", SortOrder.MODIFIED_ASC, pinnedFirst = false),
            ),
            notesRepository.requests
        )
        assertEquals(NoteFilter.InTag("shopping"), viewModel.filter)
    }

    @Test
    fun searchWithoutSubmitIssuesNoListRefresh() {
        viewModel.searchNotes("hello", isSubmit = false)
        advanceUntilIdle()

        assertEquals(emptyList<NoteSearchRequest>(), notesRepository.requests)
        assertNull(viewModel.noteList.value)
        assertTrue(viewModel.isSearching)
        assertEquals("hello", viewModel.searchString)
    }

    @Test
    fun aSearchRefreshSupersedesAnInFlightPlainRefresh() {
        val gate = CompletableDeferred<NoteQueryResult>()
        notesRepository.gates.add(gate)
        viewModel.refreshList(NoteFilter.AllNotes, false)
        runCurrent()

        val searchCursor = cursorWithRows(
            listOf(CursorRow(key = "found", note = mockNote("found"), title = "Found", contentPreview = "")),
            includeSearchColumns = false,
        )
        notesRepository.results.add(NoteQueryResult.Notes(searchCursor, "hello"))
        viewModel.searchNotes("hello", isSubmit = true)
        advanceUntilIdle()

        assertEquals(1, notesRepository.cancelledSearches)
        assertEquals("hello", requireNotNull(viewModel.noteList.value).searchSnapshot)
        assertEquals(listOf("found"), requireNotNull(viewModel.noteList.value).items.map { it.simperiumKey })
        verify(searchCursor).close()
    }

    @Test
    fun aPlainRefreshSupersedesAnInFlightSearchRefresh() {
        val gate = CompletableDeferred<NoteQueryResult>()
        notesRepository.gates.add(gate)
        viewModel.searchNotes("hello", isSubmit = true)
        runCurrent()

        val plainCursor = cursorWithRows(
            listOf(CursorRow(key = "plain", note = mockNote("plain"), title = "Plain", contentPreview = "")),
            includeSearchColumns = false,
        )
        notesRepository.results.add(NoteQueryResult.Notes(plainCursor, "hello"))
        viewModel.refreshList(NoteFilter.InTag("shopping"), false)
        advanceUntilIdle()

        assertEquals(1, notesRepository.cancelledSearches)
        assertEquals(listOf("plain"), requireNotNull(viewModel.noteList.value).items.map { it.simperiumKey })
        assertEquals(
            NoteSearchRequest(NoteFilter.InTag("shopping"), "hello", SortOrder.MODIFIED_DESC, pinnedFirst = true),
            notesRepository.requests.last()
        )
        verify(plainCursor).close()
    }

    @Test
    fun theDeliveredSnapshotTracksTheRequestNotTheLiveSearchState() {
        notesRepository.echoSearchSnapshot = true

        viewModel.searchNotes("hello", isSubmit = true)
        advanceUntilIdle()
        assertEquals("hello", requireNotNull(viewModel.noteList.value).searchSnapshot)

        viewModel.stopSearching()
        viewModel.clearSearchQuery()
        viewModel.refreshList(NoteFilter.AllNotes, false)
        advanceUntilIdle()

        assertNull(requireNotNull(viewModel.noteList.value).searchSnapshot)
    }

    @Test
    fun searchStateFollowsTheLegacyFieldSemantics() {
        assertFalse(viewModel.isSearching)
        assertFalse(viewModel.hasSearchQuery())

        viewModel.searchNotes("", isSubmit = false)
        assertTrue(viewModel.isSearching)
        assertFalse("An empty query is not a search query", viewModel.hasSearchQuery())

        viewModel.searchNotes("hello", isSubmit = false)
        assertTrue(viewModel.hasSearchQuery())

        viewModel.stopSearching()
        assertFalse(viewModel.isSearching)
        assertTrue("Stopping search mode keeps the query until it is cleared", viewModel.hasSearchQuery())

        viewModel.clearSearchQuery()
        assertFalse(viewModel.hasSearchQuery())
        assertNull(viewModel.searchString)
    }

    @Test
    fun anEmptyQueryFeedsTheRecentSearches() {
        preferencesRepository.recents = listOf("alpha", "beta")

        viewModel.searchNotes("", isSubmit = false)
        advanceUntilIdle()

        assertTrue(requireNotNull(viewModel.suggestions.value).isRecentSearches)
        assertEquals(
            listOf("alpha" to Suggestion.Type.HISTORY, "beta" to Suggestion.Type.HISTORY),
            suggestionPairs()
        )
    }

    @Test
    fun aTypedQueryFeedsItselfFirstThenTheSuggestedTags() {
        tagsRepository.suggestions = listOf("grocery", "groceries")

        viewModel.searchNotes("gro", isSubmit = false)
        advanceUntilIdle()

        assertEquals("gro", tagsRepository.queries.single())
        assertFalse(requireNotNull(viewModel.suggestions.value).isRecentSearches)
        assertEquals(
            listOf(
                "gro" to Suggestion.Type.QUERY,
                "grocery" to Suggestion.Type.TAG,
                "groceries" to Suggestion.Type.TAG,
            ),
            suggestionPairs()
        )
    }

    @Test
    fun aNewerSuggestionLoadSupersedesTheInFlightOne() {
        val gate = CompletableDeferred<List<String>>()
        tagsRepository.gates.add(gate)
        viewModel.searchNotes("a", isSubmit = false)
        runCurrent()

        tagsRepository.suggestions = listOf("about")
        viewModel.searchNotes("ab", isSubmit = false)
        advanceUntilIdle()

        assertEquals(
            listOf("ab" to Suggestion.Type.QUERY, "about" to Suggestion.Type.TAG),
            suggestionPairs()
        )

        gate.complete(listOf("aardvark"))
        advanceUntilIdle()
        assertEquals(
            listOf("ab" to Suggestion.Type.QUERY, "about" to Suggestion.Type.TAG),
            suggestionPairs()
        )
    }

    @Test
    fun aPreferencesChangeReloadsTheRecentSearches() {
        preferencesRepository.recents = listOf("alpha")
        viewModel
        runCurrent()

        preferencesRepository.changes.tryEmit(Unit)
        advanceUntilIdle()

        assertTrue(requireNotNull(viewModel.suggestions.value).isRecentSearches)
        assertEquals(listOf("alpha" to Suggestion.Type.HISTORY), suggestionPairs())
    }

    @Test
    fun removingARecentSearchCapturesItsIndexForTheUndoRestore() {
        preferencesRepository.removeRecentSearchResult = 3

        viewModel.removeRecentSearch("beta")
        advanceUntilIdle()
        viewModel.restoreRemovedRecentSearch("beta")
        advanceUntilIdle()

        assertEquals(listOf("beta"), preferencesRepository.removedRecents)
        assertEquals(listOf("beta" to 3), preferencesRepository.addedRecents)
    }

    @Test
    fun theSubmitPathAddsTheRecentSearchAtTheTop() {
        viewModel.addRecentSearch("hello", 0)
        advanceUntilIdle()

        assertEquals(listOf("hello" to 0), preferencesRepository.addedRecents)
    }

    @Test
    fun bulkPinPartitionsAreDelegatedBeforeTheCompletionCallback() {
        val completions = mutableListOf<String>()
        notesRepository.onMutation = { completions.add(it) }

        viewModel.pinNotes(listOf("a", "b"), listOf("c")) { completions.add("complete") }
        advanceUntilIdle()

        assertEquals(listOf("setPinned([a, b], true)", "setPinned([c], false)", "complete"), completions)
    }

    @Test
    fun bulkTrashPartitionsAreDelegatedBeforeTheCompletionCallback() {
        val completions = mutableListOf<String>()
        notesRepository.onMutation = { completions.add(it) }

        viewModel.trashNotes(listOf("x"), listOf("y", "z")) { completions.add("complete") }
        advanceUntilIdle()

        assertEquals(listOf("setTrashed([x], true)", "setTrashed([y, z], false)", "complete"), completions)
    }

    private data class CursorRow(
        val key: String,
        val note: Note,
        val title: String,
        val contentPreview: String,
        val matchedTitle: String? = null,
        val matchedContent: String? = null,
        val matchOffsets: String? = null,
    )

    private fun emptyCursor(): Bucket.ObjectCursor<Note> = cursorWithRows(emptyList(), includeSearchColumns = false)

    private fun mockNote(
        key: String,
        creationDate: Calendar = Calendar.getInstance(),
        modificationDate: Calendar = Calendar.getInstance(),
        isPinned: Boolean = false,
        publishedUrl: String = "",
        hasCollaborators: Boolean = false,
        isDeleted: Boolean = false,
        isMarkdownEnabled: Boolean = false,
        isPreviewEnabled: Boolean = false,
    ): Note {
        val note = mock<Note>()
        whenever(note.simperiumKey).thenReturn(key)
        whenever(note.creationDate).thenReturn(creationDate)
        whenever(note.modificationDate).thenReturn(modificationDate)
        whenever(note.isPinned).thenReturn(isPinned)
        whenever(note.publishedUrl).thenReturn(publishedUrl)
        whenever(note.hasCollaborators()).thenReturn(hasCollaborators)
        whenever(note.isDeleted).thenReturn(isDeleted)
        whenever(note.isMarkdownEnabled).thenReturn(isMarkdownEnabled)
        whenever(note.isPreviewEnabled).thenReturn(isPreviewEnabled)
        return note
    }

    private fun cursorWithRows(
        rows: List<CursorRow>,
        includeSearchColumns: Boolean,
    ): Bucket.ObjectCursor<Note> {
        val cursor = mock<Bucket.ObjectCursor<Note>>()
        var index = -1
        whenever(cursor.count).thenReturn(rows.size)
        whenever(cursor.getColumnIndex(Note.TITLE_INDEX_NAME)).thenReturn(0)
        whenever(cursor.getColumnIndex(Note.CONTENT_PREVIEW_INDEX_NAME)).thenReturn(1)
        whenever(cursor.getColumnIndex(NoteListViewModel.MATCH_OFFSETS_COLUMN))
            .thenReturn(if (includeSearchColumns) 2 else -1)
        whenever(cursor.getColumnIndex(Note.MATCHED_TITLE_INDEX_NAME))
            .thenReturn(if (includeSearchColumns) 3 else -1)
        whenever(cursor.getColumnIndex(Note.MATCHED_CONTENT_INDEX_NAME))
            .thenReturn(if (includeSearchColumns) 4 else -1)

        whenever(cursor.moveToNext()).thenAnswer {
            index++
            index < rows.size
        }
        whenever(cursor.simperiumKey).thenAnswer { rows[index].key }
        whenever(cursor.getObject()).thenAnswer { rows[index].note }
        whenever(cursor.getString(0)).thenAnswer { rows[index].title }
        whenever(cursor.getString(1)).thenAnswer { rows[index].contentPreview }
        whenever(cursor.getString(2)).thenAnswer { rows[index].matchOffsets }
        whenever(cursor.getString(3)).thenAnswer { rows[index].matchedTitle }
        whenever(cursor.getString(4)).thenAnswer { rows[index].matchedContent }
        return cursor
    }

    private class FakeNotesRepository : NotesRepository {
        val requests = mutableListOf<NoteSearchRequest>()
        val results = ArrayDeque<NoteQueryResult>()
        val gates = ArrayDeque<CompletableDeferred<NoteQueryResult>>()
        var resultSwallowingCancellation: NoteQueryResult? = null
        var echoSearchSnapshot = false
        var cancelledSearches = 0
        var onMutation: (String) -> Unit = {}

        override suspend fun search(request: NoteSearchRequest): NoteQueryResult {
            requests.add(request)
            val gate = gates.removeFirstOrNull()
            if (gate == null) {
                if (echoSearchSnapshot) {
                    val cursor = mock<Bucket.ObjectCursor<Note>>()
                    whenever(cursor.getColumnIndex(any())).thenReturn(-1)
                    return NoteQueryResult.Notes(cursor, request.rawSearch)
                }
                return results.removeFirst()
            }
            return try {
                gate.await()
            } catch (exception: CancellationException) {
                resultSwallowingCancellation ?: run {
                    cancelledSearches++
                    throw exception
                }
            }
        }

        override suspend fun setPinned(keys: List<String>, pinned: Boolean) {
            onMutation("setPinned($keys, $pinned)")
        }

        override suspend fun setTrashed(keys: List<String>, trashed: Boolean) {
            onMutation("setTrashed($keys, $trashed)")
        }

        override suspend fun getNote(key: String): Note? = null
        override suspend fun trashedNoteCount(): Int = 0
        override suspend fun interlinkSuggestions(titleFilter: String, sort: SortOrder): NoteQueryResult =
            NoteQueryResult.InvalidQuery

        override suspend fun referencesTo(key: String): List<NoteReference> = emptyList()
        override suspend fun hasUnsyncedNotes(): Boolean = false
        override suspend fun allNotesForExport(): List<Note> = emptyList()
        override suspend fun createNote(content: String, key: String?): Note = Note(key ?: "fake")
        override suspend fun saveNote(note: Note) = Unit
        override suspend fun emptyTrash() = Unit
        override suspend fun permanentlyDelete(key: String) = Unit
        override suspend fun setPreviewEnabled(key: String, enabled: Boolean) = Unit
        override suspend fun setPublished(key: String, published: Boolean) = Unit
        override suspend fun getRevisions(key: String, max: Int): RevisionsResult = RevisionsResult.Failure
        override fun noteChanges(): Flow<NoteChange> = emptyFlow()
        override fun noteForImport(content: String): Note = Note("fake-import")
        override fun noteForImport(exportedJson: JSONObject): Note = Note("fake-import")
        override fun saveImportedNote(note: Note) = Unit
    }

    private class FakePreferencesRepository : PreferencesRepository {
        var sort: SortOrder = SortOrder.MODIFIED_DESC
        var recents: List<String> = emptyList()
        var removeRecentSearchResult = -1
        val addedRecents = mutableListOf<Pair<String, Int>>()
        val removedRecents = mutableListOf<String>()
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        override suspend fun isAnalyticsEnabled(): Boolean = true
        override suspend fun setAnalyticsEnabled(enabled: Boolean) = Unit
        override fun analyticsEnabledSnapshot(): Boolean = true
        override suspend fun recentSearches(): List<String> = recents

        override suspend fun addRecentSearch(query: String, index: Int) {
            addedRecents.add(query to index)
        }

        override suspend fun removeRecentSearch(query: String): Int {
            removedRecents.add(query)
            return removeRecentSearchResult
        }

        override fun preferencesChanged(): Flow<Unit> = changes
        override suspend fun sortOrder(): SortOrder = sort
    }

    private class FakeTagsRepository : TagsRepository {
        var suggestions: List<String> = emptyList()
        val queries = mutableListOf<String>()
        val gates = ArrayDeque<CompletableDeferred<List<String>>>()

        override suspend fun suggestTags(query: String): List<String> {
            queries.add(query)
            val gate = gates.removeFirstOrNull() ?: return suggestions
            return gate.await()
        }

        override fun saveTag(tagName: String): Boolean = false
        override fun isTagValid(tagName: String): Boolean = false
        override fun isTagMissing(tagName: String): Boolean = false
        override fun isTagConflict(tagName: String, oldTagName: String): Boolean = false
        override fun getCanonicalTagName(tagName: String): String = tagName
        override fun renameTag(tagName: String, oldTag: Tag): Boolean = false
        override suspend fun allTags(): List<TagItem> = emptyList()
        override suspend fun searchTags(query: String): List<TagItem> = emptyList()
        override suspend fun deleteTag(tag: Tag) = Unit
        override suspend fun tagsChanged(): Flow<Boolean> = emptyFlow()
    }
}
