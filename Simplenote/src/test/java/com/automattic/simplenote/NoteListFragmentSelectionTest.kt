package com.automattic.simplenote

import android.os.Bundle
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.widget.PopupMenu
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.MutableLiveData
import androidx.recyclerview.widget.RecyclerView
import com.automattic.simplenote.models.NoteListItem
import com.automattic.simplenote.viewmodels.NoteListUpdate
import com.automattic.simplenote.viewmodels.NoteListViewModel
import dagger.hilt.android.internal.managers.ActivityComponentManager
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.internal.GeneratedComponentManager
import dagger.hilt.internal.GeneratedComponentManagerHolder
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [35])
class NoteListFragmentSelectionTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Before
    fun setUp() {
        NoteListAdapter.setDiffExecutorForTesting(Executor(Runnable::run))
        hiltRule.inject()
    }

    @After
    fun tearDown() {
        NoteListAdapter.setDiffExecutorForTesting(null)
    }

    @Test
    fun phoneTapForwardsMatchOffsetsWithoutStickyActivation() {
        val (activity, fragment) = launchFragment()
        val item = NoteListItem(
            simperiumKey = "n1",
            title = "Search Hit",
            contentPreview = "Body",
            matchOffsets = "0 0 7 3",
            hasMatchColumns = true,
            isMarkdownEnabled = true,
            isPreviewEnabled = false,
        )
        deliverNotes(fragment, listOf(item), searchSnapshot = "Hit")

        fragment.onNoteClick(item, 0)
        idle()

        assertEquals(1, activity.selectedNotes.size)
        val event = activity.selectedNotes.single()
        assertEquals("n1", event.noteId)
        assertEquals("0 0 7 3", event.matchOffsets)
        assertTrue(event.isMarkdownEnabled)
        assertFalse(event.isPreviewEnabled)
        assertFalse("Phone tap must not leave row activated", fragment.mNotesAdapter.currentList.single().isActivated)
    }

    @Test
    fun tabletSingleSelectActivatesOnlyTheSelectedRow() {
        val (_, fragment) = launchFragment()
        val first = NoteListItem(simperiumKey = "a", title = "First", contentPreview = "")
        val second = NoteListItem(simperiumKey = "b", title = "Second", contentPreview = "")
        fragment.setActivateOnItemClick(true)
        deliverNotes(fragment, listOf(first, second))

        fragment.onNoteClick(first, 0)
        idle()
        assertEquals(listOf(true, false), fragment.mNotesAdapter.currentList.map { it.isActivated })

        fragment.onNoteClick(second, 1)
        idle()
        assertEquals(listOf(false, true), fragment.mNotesAdapter.currentList.map { it.isActivated })

        fragment.clearActivatedNote()
        idle()
        assertEquals(listOf(false, false), fragment.mNotesAdapter.currentList.map { it.isActivated })
    }

    @Test
    fun trashListIsNotLongClickableAndNeverStartsActionMode() {
        val (activity, fragment) = launchFragment()
        val trashed = NoteListItem(simperiumKey = "t1", title = "Trashed", contentPreview = "", isDeleted = true)
        deliverNotes(fragment, listOf(trashed))
        fragment.setLongClickable(false)

        assertFalse(fragment.onNoteLongClick(trashed, 0))
        assertFalse(fragment.isInActionMode)
        assertNull(activity.activeActionMode)
        assertEquals(0, activity.actionModeCreatedCount)
        assertFalse(fragment.mNotesAdapter.currentList.single().isActivated)
    }

    @Test
    fun actionModeSelectionIsKeyedBySimperiumKeyAcrossListReordersAndFinishesWhenEmpty() {
        val (activity, fragment) = launchFragment()
        val a = NoteListItem(simperiumKey = "key-a", title = "Alpha", contentPreview = "")
        val b = NoteListItem(simperiumKey = "key-b", title = "Beta", contentPreview = "")
        val c = NoteListItem(simperiumKey = "key-c", title = "Gamma", contentPreview = "")
        deliverNotes(fragment, listOf(a, b, c))

        assertTrue(fragment.onNoteLongClick(b, 1))
        idle()
        assertTrue(fragment.isInActionMode)
        assertEquals(setOf("key-b"), fragment.selectedNoteKeys)
        assertEquals(listOf(false, true, false), fragment.mNotesAdapter.currentList.map { it.isActivated })
        val actionMode = requireNotNull(activity.activeActionMode)
        assertEquals(
            activity.resources.getQuantityString(R.plurals.selected_notes, 1, 1),
            actionMode.title.toString(),
        )

        // Reorder rows while in ActionMode: selection must stay on key-b, not position 1.
        deliverNotes(fragment, listOf(c, a, b))
        assertEquals(setOf("key-b"), fragment.selectedNoteKeys)
        assertEquals(listOf(false, false, true), fragment.mNotesAdapter.currentList.map { it.isActivated })

        // Tapping another row adds it to the ActionMode selection instead of opening the editor.
        fragment.onNoteClick(c, 0)
        idle()
        assertEquals(0, activity.selectedNotes.size)
        assertEquals(setOf("key-b", "key-c"), fragment.selectedNoteKeys)
        assertEquals(listOf(true, false, true), fragment.mNotesAdapter.currentList.map { it.isActivated })
        assertEquals(
            activity.resources.getQuantityString(R.plurals.selected_notes, 2, 2),
            actionMode.title.toString(),
        )

        // Deselecting all items finishes ActionMode and clears activation.
        fragment.onNoteClick(b, 2)
        fragment.onNoteClick(c, 0)
        idle()
        assertFalse(fragment.isInActionMode)
        assertEquals(1, activity.actionModeDestroyedCount)
        assertTrue(fragment.selectedNoteKeys.isEmpty())
        assertEquals(listOf(false, false, false), fragment.mNotesAdapter.currentList.map { it.isActivated })
    }

    @Test
    fun emptyStateUpdatesEvenOnStickyRedeliveryWhenSideEffectsAreAlreadyConsumed() {
        val (_, fragment) = launchFragment()
        val stickyEmptyUpdate = NoteListUpdate(emptyList(), null, isFromNavSelect = false)
        assertTrue(stickyEmptyUpdate.consumeSideEffects())

        postNoteListUpdate(fragment, stickyEmptyUpdate)
        idle()

        val root = fragment.requireView()
        assertEquals(View.VISIBLE, root.findViewById<View>(android.R.id.empty).visibility)
        assertEquals(View.GONE, root.findViewById<RecyclerView>(android.R.id.list).visibility)

        val nonEmptyUpdate = NoteListUpdate(
            listOf(NoteListItem(simperiumKey = "n1", title = "Back", contentPreview = "")),
            null,
            isFromNavSelect = false,
        )
        assertTrue(nonEmptyUpdate.consumeSideEffects())
        postNoteListUpdate(fragment, nonEmptyUpdate)
        idle()

        assertEquals(View.GONE, root.findViewById<View>(android.R.id.empty).visibility)
        assertEquals(View.VISIBLE, root.findViewById<RecyclerView>(android.R.id.list).visibility)
    }

    @Test
    fun actionModeCopyLinkCopiesSelectedLinksAndFinishesActionMode() {
        val (activity, fragment) = launchFragment()
        val first = NoteListItem(simperiumKey = "k1", title = "First Note", contentPreview = "")
        val second = NoteListItem(simperiumKey = "k2", title = "Second Note", contentPreview = "")
        deliverNotes(fragment, listOf(first, second))

        assertTrue(fragment.onNoteLongClick(first, 0))
        fragment.onNoteClick(second, 1)
        idle()

        val mode = requireNotNull(activity.activeActionMode)
        val linkItem = requireNotNull(mode.menu.findItem(R.id.menu_link))
        assertTrue(fragment.onActionItemClicked(mode, linkItem))
        idle()

        assertFalse(fragment.isInActionMode)
        assertTrue(fragment.selectedNoteKeys.isEmpty())
    }

    @Test
    @Config(qualifiers = "large-land")
    fun tabletNavSelectSelectsFirstNoteViaSubmitListCommitCallback() {
        val (activity, fragment) = launchFragment()
        val first = NoteListItem(
            simperiumKey = "first-note",
            title = "First",
            contentPreview = "Preview",
            isMarkdownEnabled = true,
            isPreviewEnabled = true,
        )
        val second = NoteListItem(simperiumKey = "second-note", title = "Second", contentPreview = "")

        deliverNotes(fragment, listOf(first, second), fromNavSelect = true)

        assertEquals(1, activity.selectedNotes.size)
        val selected = activity.selectedNotes.single()
        assertEquals("first-note", selected.noteId)
        assertNull(selected.matchOffsets)
        assertTrue(selected.isMarkdownEnabled)
        assertTrue(selected.isPreviewEnabled)
        assertNotNull(fragment.mNotesAdapter.currentList.firstOrNull { it.item.simperiumKey == "first-note" })
    }

    private fun launchFragment(): Pair<TestNoteListHostActivity, NoteListFragment> {
        val activity = Robolectric.buildActivity(TestNoteListHostActivity::class.java).setup().get()
        val fragment = NoteListFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow()
        idle()
        return activity to fragment
    }

    private fun deliverNotes(
        fragment: NoteListFragment,
        items: List<NoteListItem>,
        searchSnapshot: String? = null,
        fromNavSelect: Boolean = false,
    ) {
        postNoteListUpdate(fragment, NoteListUpdate(items, searchSnapshot, fromNavSelect))
        idle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun postNoteListUpdate(fragment: NoteListFragment, update: NoteListUpdate) {
        val vmField = NoteListFragment::class.java.getDeclaredField("mViewModel").apply { isAccessible = true }
        val viewModel = vmField.get(fragment) as NoteListViewModel
        val liveDataField = NoteListViewModel::class.java.getDeclaredField("_noteList").apply { isAccessible = true }
        val liveData = liveDataField.get(viewModel) as MutableLiveData<NoteListUpdate>
        liveData.value = update
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    data class NoteSelectionEvent(
        val noteId: String,
        val matchOffsets: String?,
        val isMarkdownEnabled: Boolean,
        val isPreviewEnabled: Boolean,
    )

    class TestNoteListHostActivity :
        AppCompatActivity(),
        GeneratedComponentManagerHolder,
        NoteListFragment.Callbacks {

        private val componentManager by lazy { ActivityComponentManager(this) }
        val selectedNotes = mutableListOf<NoteSelectionEvent>()
        var actionModeCreatedCount = 0
        var actionModeDestroyedCount = 0
        var activeActionMode: FakeActionMode? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Simplestyle)
            super.onCreate(savedInstanceState)
        }

        override fun componentManager(): GeneratedComponentManager<*> = componentManager

        override fun generatedComponent(): Any = componentManager.generatedComponent()

        override fun startActionMode(callback: ActionMode.Callback?): ActionMode? {
            if (callback == null) return null
            val menu = PopupMenu(this, window.decorView).menu
            val mode = FakeActionMode(menuInflater, menu, callback) {
                activeActionMode = null
            }
            if (!callback.onCreateActionMode(mode, menu)) {
                return null
            }
            callback.onPrepareActionMode(mode, menu)
            activeActionMode = mode
            return mode
        }

        override fun onActionModeCreated() {
            actionModeCreatedCount++
        }

        override fun onActionModeDestroyed() {
            actionModeDestroyedCount++
        }

        override fun onNoteSelected(
            noteID: String,
            matchOffsets: String?,
            isMarkdownEnabled: Boolean,
            isPreviewEnabled: Boolean,
        ) {
            selectedNotes.add(NoteSelectionEvent(noteID, matchOffsets, isMarkdownEnabled, isPreviewEnabled))
        }
    }

    class FakeActionMode(
        private val inflater: MenuInflater,
        private val menu: Menu,
        private val callback: ActionMode.Callback,
        private val onFinished: () -> Unit,
    ) : ActionMode() {
        private var currentTitle: CharSequence = ""
        private var currentSubtitle: CharSequence = ""
        private var customView: View? = null
        private var finished = false

        override fun setTitle(title: CharSequence?) {
            currentTitle = title ?: ""
        }

        override fun setTitle(resId: Int) {
            currentTitle = resId.toString()
        }

        override fun setSubtitle(subtitle: CharSequence?) {
            currentSubtitle = subtitle ?: ""
        }

        override fun setSubtitle(resId: Int) {
            currentSubtitle = resId.toString()
        }

        override fun setCustomView(view: View?) {
            customView = view
        }

        override fun invalidate() {
            callback.onPrepareActionMode(this, menu)
        }

        override fun finish() {
            if (!finished) {
                finished = true
                onFinished()
                callback.onDestroyActionMode(this)
            }
        }

        override fun getMenu(): Menu = menu

        override fun getTitle(): CharSequence = currentTitle

        override fun getSubtitle(): CharSequence = currentSubtitle

        override fun getCustomView(): View? = customView

        override fun getMenuInflater(): MenuInflater = inflater
    }
}
