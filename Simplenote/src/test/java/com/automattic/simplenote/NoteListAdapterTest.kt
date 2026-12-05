package com.automattic.simplenote

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.TextAppearanceSpan
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.automattic.simplenote.models.NoteListItem
import com.automattic.simplenote.utils.DateTimeUtils
import com.automattic.simplenote.utils.PrefUtils
import com.automattic.simplenote.utils.SearchSnippetFormatter
import com.automattic.simplenote.widgets.CenteredImageSpan
import com.automattic.simplenote.widgets.CheckableSpan
import java.util.Calendar
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NoteListAdapterTest {
    private lateinit var themedContext: Context
    private lateinit var parent: FrameLayout
    private lateinit var listener: RecordingListener

    @Before
    fun setUp() {
        NoteListAdapter.setDiffExecutorForTesting(Executor(Runnable::run))
        themedContext = ContextThemeWrapper(
            ApplicationProvider.getApplicationContext(),
            R.style.Theme_Simplestyle,
        )
        parent = FrameLayout(themedContext)
        listener = RecordingListener()
    }

    @After
    fun tearDown() {
        NoteListAdapter.setDiffExecutorForTesting(null)
    }

    @Test
    fun bindsMultiLineNoteWithChecklistSpansInTitleAndPreview() {
        val adapter = NoteListAdapter(themedContext, listener)
        // JVM Matcher reads SpannableStringBuilder lazily as ChecklistUtils shrinks it (unlike ART's
        // String snapshot), so keep at most 3 chars after the unanchored checklist marker.
        val item = NoteListItem(
            simperiumKey = "n1",
            title = "- [ ] Go",
            contentPreview = "- [x] Ok",
        )
        val holder = bindSingleRow(adapter, NoteListRow(item, defaultConfig(), isActivated = false))

        val titleView = holder.itemView.findViewById<TextView>(R.id.note_title)
        val contentView = holder.itemView.findViewById<TextView>(R.id.note_content)
        val titleSpanned = titleView.text as Spanned
        val contentSpanned = contentView.text as Spanned

        assertEquals(View.VISIBLE, contentView.visibility)
        assertEquals(1, titleSpanned.getSpans(0, titleSpanned.length, CheckableSpan::class.java).size)
        assertEquals(1, titleSpanned.getSpans(0, titleSpanned.length, CenteredImageSpan::class.java).size)
        assertFalse(titleSpanned.getSpans(0, titleSpanned.length, CheckableSpan::class.java).single().isChecked)

        assertEquals(1, contentSpanned.getSpans(0, contentSpanned.length, CheckableSpan::class.java).size)
        assertEquals(1, contentSpanned.getSpans(0, contentSpanned.length, CenteredImageSpan::class.java).size)
        assertTrue(contentSpanned.getSpans(0, contentSpanned.length, CheckableSpan::class.java).single().isChecked)
        assertFalse(holder.itemView.isActivated)
    }

    @Test
    fun hidesPreviewForUntitledAndSingleLineNotes() {
        val adapter = NoteListAdapter(themedContext, listener)

        val untitledHolder = bindSingleRow(
            adapter,
            NoteListRow(
                NoteListItem(simperiumKey = "empty", title = "", contentPreview = ""),
                defaultConfig(titleFontSize = 18),
                isActivated = false,
            ),
        )
        val untitledTitle = untitledHolder.itemView.findViewById<TextView>(R.id.note_title)
        val untitledSpanned = untitledTitle.text as Spanned
        assertEquals(themedContext.getString(R.string.new_note_list), untitledTitle.text.toString())
        assertEquals(1, untitledSpanned.getSpans(0, untitledSpanned.length, TextAppearanceSpan::class.java).size)
        val sizeSpan = untitledSpanned.getSpans(0, untitledSpanned.length, AbsoluteSizeSpan::class.java).single()
        assertEquals(18, sizeSpan.size)
        assertTrue(sizeSpan.dip)
        assertEquals(View.GONE, untitledHolder.itemView.findViewById<View>(R.id.note_content).visibility)

        val singleLineHolder = bindSingleRow(
            adapter,
            NoteListRow(
                NoteListItem(simperiumKey = "single", title = "Just one line", contentPreview = "Just one line"),
                defaultConfig(),
                isActivated = false,
            ),
        )
        assertEquals(View.GONE, singleLineHolder.itemView.findViewById<View>(R.id.note_content).visibility)

        val literalUntitledHolder = bindSingleRow(
            adapter,
            NoteListRow(
                NoteListItem(
                    simperiumKey = "literal",
                    title = themedContext.getString(R.string.new_note_list),
                    contentPreview = "Second line",
                ),
                defaultConfig(),
                isActivated = false,
            ),
        )
        assertEquals(View.GONE, literalUntitledHolder.itemView.findViewById<View>(R.id.note_content).visibility)
    }

    @Test
    fun condensedModeHidesContentPreview() {
        val adapter = NoteListAdapter(themedContext, listener)
        val holder = bindSingleRow(
            adapter,
            NoteListRow(
                NoteListItem(simperiumKey = "c1", title = "Header", contentPreview = "Body preview"),
                defaultConfig(isCondensed = true),
                isActivated = false,
            ),
        )

        assertEquals(View.GONE, holder.itemView.findViewById<View>(R.id.note_content).visibility)
    }

    @Test
    fun searchHighlightingAppliesSpansAndFallsBackOnNullPointerException() {
        val adapter = NoteListAdapter(themedContext, listener)
        val searchItem = NoteListItem(
            simperiumKey = "s1",
            title = "Plain Title",
            contentPreview = "Plain Preview",
            matchedTitle = "Find <match>needle</match> here",
            matchedContent = "Body with <match>needle</match> match",
            matchOffsets = "0 0 5 6",
            hasMatchColumns = true,
        )
        val holder = bindSingleRow(
            adapter,
            NoteListRow(
                searchItem,
                defaultConfig(isSearching = true, searchSnapshot = "needle"),
                isActivated = false,
            ),
        )

        val titleSpanned = holder.itemView.findViewById<TextView>(R.id.note_title).text as Spanned
        val contentSpanned = holder.itemView.findViewById<TextView>(R.id.note_content).text as Spanned
        assertEquals("Find needle here", titleSpanned.toString())
        assertEquals("Body with needle match", contentSpanned.toString())
        assertEquals(1, titleSpanned.getSpans(0, titleSpanned.length, ForegroundColorSpan::class.java).size)
        assertEquals(1, titleSpanned.getSpans(0, titleSpanned.length, BackgroundColorSpan::class.java).size)
        assertEquals(1, contentSpanned.getSpans(0, contentSpanned.length, ForegroundColorSpan::class.java).size)
        assertEquals(1, contentSpanned.getSpans(0, contentSpanned.length, BackgroundColorSpan::class.java).size)

        val throwingFactory = SearchSnippetFormatter.SpanFactory { throw NullPointerException("boom") }
        val fallbackAdapter = NoteListAdapter(themedContext, listener, throwingFactory)
        val fallbackHolder = bindSingleRow(
            fallbackAdapter,
            NoteListRow(
                searchItem,
                defaultConfig(isSearching = true, searchSnapshot = "needle"),
                isActivated = false,
            ),
        )
        assertEquals("Plain Title", fallbackHolder.itemView.findViewById<TextView>(R.id.note_title).text.toString())
        assertEquals(
            "Plain Preview",
            fallbackHolder.itemView.findViewById<TextView>(R.id.note_content).text.toString(),
        )
    }

    @Test
    fun datesFollowSortPreferenceAndOnlyShowWhileSearching() {
        val createdMillis = Calendar.getInstance().apply { set(2024, Calendar.JANUARY, 15, 10, 0, 0) }.timeInMillis
        val modifiedMillis = Calendar.getInstance().apply { set(2025, Calendar.MARCH, 22, 10, 0, 0) }.timeInMillis
        val item = NoteListItem(
            simperiumKey = "d1",
            title = "Dated",
            contentPreview = "Preview",
            creationDateMillis = createdMillis,
            modificationDateMillis = modifiedMillis,
        )
        val expectedCreated = DateTimeUtils.getDateTextNumeric(
            Calendar.getInstance().apply { timeInMillis = createdMillis }
        )
        val expectedModified = DateTimeUtils.getDateTextNumeric(
            Calendar.getInstance().apply { timeInMillis = modifiedMillis }
        )

        val adapter = NoteListAdapter(themedContext, listener)

        val nonSearchHolder = bindSingleRow(
            adapter,
            NoteListRow(
                item,
                defaultConfig(isSearching = false, sortOrder = PrefUtils.DATE_MODIFIED_DESCENDING),
                isActivated = false,
            ),
        )
        assertEquals(View.GONE, nonSearchHolder.itemView.findViewById<TextView>(R.id.note_date).visibility)

        val createdHolder = bindSingleRow(
            adapter,
            NoteListRow(item, defaultConfig(isSearching = true, sortOrder = PrefUtils.DATE_CREATED_ASCENDING), false),
        )
        val createdDateView = createdHolder.itemView.findViewById<TextView>(R.id.note_date)
        assertEquals(View.VISIBLE, createdDateView.visibility)
        assertEquals(expectedCreated, createdDateView.text.toString())

        val modifiedHolder = bindSingleRow(
            adapter,
            NoteListRow(item, defaultConfig(isSearching = true, sortOrder = PrefUtils.DATE_MODIFIED_DESCENDING), false),
        )
        val modifiedDateView = modifiedHolder.itemView.findViewById<TextView>(R.id.note_date)
        assertEquals(View.VISIBLE, modifiedDateView.visibility)
        assertEquals(expectedModified, modifiedDateView.text.toString())

        for (alphaSort in listOf(PrefUtils.ALPHABETICAL_ASCENDING, PrefUtils.ALPHABETICAL_DESCENDING)) {
            val alphaHolder = bindSingleRow(
                adapter,
                NoteListRow(item, defaultConfig(isSearching = true, sortOrder = alphaSort), false),
            )
            val alphaDateView = alphaHolder.itemView.findViewById<TextView>(R.id.note_date)
            assertEquals(View.GONE, alphaDateView.visibility)
            assertEquals("", alphaDateView.text.toString())
        }
    }

    @Test
    fun statusIndicatorsShowOutsideSearchAndHideDuringSearch() {
        val adapter = NoteListAdapter(themedContext, listener)
        val item = NoteListItem(
            simperiumKey = "i1",
            title = "Decorated",
            contentPreview = "Body",
            isPinned = true,
            isPublished = true,
            hasCollaborators = true,
            modificationDateMillis = 1_700_000_000_000L,
        )

        val normalHolder = bindSingleRow(
            adapter,
            NoteListRow(item, defaultConfig(isSearching = false), isActivated = false),
        )
        assertEquals(View.VISIBLE, normalHolder.itemView.findViewById<View>(R.id.note_status).visibility)
        assertEquals(View.VISIBLE, normalHolder.itemView.findViewById<ImageView>(R.id.note_pinned).visibility)
        assertEquals(View.VISIBLE, normalHolder.itemView.findViewById<ImageView>(R.id.note_published).visibility)
        assertEquals(View.VISIBLE, normalHolder.itemView.findViewById<ImageView>(R.id.note_shared).visibility)

        val searchHolder = bindSingleRow(
            adapter,
            NoteListRow(item, defaultConfig(isSearching = true, sortOrder = PrefUtils.ALPHABETICAL_ASCENDING), false),
        )
        assertEquals(View.GONE, searchHolder.itemView.findViewById<ImageView>(R.id.note_pinned).visibility)
        assertEquals(View.GONE, searchHolder.itemView.findViewById<ImageView>(R.id.note_published).visibility)
        assertEquals(View.GONE, searchHolder.itemView.findViewById<ImageView>(R.id.note_shared).visibility)
        assertEquals(View.GONE, searchHolder.itemView.findViewById<View>(R.id.note_status).visibility)
    }

    @Test
    fun secondaryMouseClickDispatchesRightClickCallback() {
        val recyclerView = RecyclerView(themedContext).apply {
            layoutManager = LinearLayoutManager(themedContext)
        }
        val adapter = NoteListAdapter(themedContext, listener)
        recyclerView.adapter = adapter

        val item = NoteListItem(simperiumKey = "r1", title = "Right Click", contentPreview = "Body")
        adapter.submitList(listOf(NoteListRow(item, defaultConfig(), isActivated = false)))
        shadowOf(themedContext.mainLooper).idle()
        recyclerView.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        recyclerView.layout(0, 0, 400, 400)

        val rowView = recyclerView.getChildAt(0)
        val downTime = SystemClock.uptimeMillis()
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = 10f; y = 10f })
        val rightClick = MotionEvent.obtain(
            downTime,
            downTime,
            MotionEvent.ACTION_DOWN,
            1,
            properties,
            coords,
            0,
            MotionEvent.BUTTON_SECONDARY,
            1f,
            1f,
            0,
            0,
            0,
            0,
        )

        rowView.dispatchTouchEvent(rightClick)
        rightClick.recycle()

        assertEquals(listOf("r1"), listener.secondaryClicks.map { it.simperiumKey })
    }

    @Test
    fun diffCallbackChecksKeyEqualityContentEqualityAndActivatedPayload() {
        val baseItem = NoteListItem(simperiumKey = "k1", title = "Title", contentPreview = "Body")
        val baseRow = NoteListRow(baseItem, defaultConfig(), isActivated = false)
        val sameKeyEditedTitle = NoteListRow(baseItem.copy(title = "Edited"), defaultConfig(), isActivated = false)
        val sameKeyActivated = baseRow.copy(isActivated = true)
        val sameKeyCondensed = baseRow.copy(displayConfig = defaultConfig(isCondensed = true))
        val otherKeyRow = NoteListRow(baseItem.copy(simperiumKey = "k2"), defaultConfig(), isActivated = false)

        assertTrue(NoteListAdapter.DIFF_CALLBACK.areItemsTheSame(baseRow, sameKeyEditedTitle))
        assertFalse(NoteListAdapter.DIFF_CALLBACK.areItemsTheSame(baseRow, otherKeyRow))
        assertTrue(NoteListAdapter.DIFF_CALLBACK.areContentsTheSame(baseRow, baseRow.copy()))
        assertFalse(NoteListAdapter.DIFF_CALLBACK.areContentsTheSame(baseRow, sameKeyEditedTitle))
        assertFalse(NoteListAdapter.DIFF_CALLBACK.areContentsTheSame(baseRow, sameKeyActivated))
        assertFalse(NoteListAdapter.DIFF_CALLBACK.areContentsTheSame(baseRow, sameKeyCondensed))

        assertEquals(
            NoteListAdapter.PAYLOAD_ACTIVATED,
            NoteListAdapter.DIFF_CALLBACK.getChangePayload(baseRow, sameKeyActivated),
        )
        assertNull(NoteListAdapter.DIFF_CALLBACK.getChangePayload(baseRow, sameKeyEditedTitle))
        assertNull(NoteListAdapter.DIFF_CALLBACK.getChangePayload(baseRow, sameKeyCondensed))

        val adapter = NoteListAdapter(themedContext, listener)
        val holder = bindSingleRow(adapter, baseRow)
        assertFalse(holder.itemView.isActivated)

        adapter.submitList(listOf(sameKeyActivated))
        shadowOf(themedContext.mainLooper).idle()
        adapter.onBindViewHolder(holder, 0, mutableListOf(NoteListAdapter.PAYLOAD_ACTIVATED))
        assertTrue(holder.itemView.isActivated)
    }

    private fun bindSingleRow(
        adapter: NoteListAdapter,
        row: NoteListRow,
    ): NoteListAdapter.NoteViewHolder {
        adapter.submitList(listOf(row))
        shadowOf(themedContext.mainLooper).idle()
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)
        return holder
    }

    private fun defaultConfig(
        isSearching: Boolean = false,
        searchSnapshot: String? = null,
        isCondensed: Boolean = false,
        titleFontSize: Int = 16,
        previewFontSize: Int = 14,
        sortOrder: Int = PrefUtils.DATE_MODIFIED_DESCENDING,
    ) = NoteListDisplayConfig(
        isSearching = isSearching,
        searchSnapshot = searchSnapshot,
        isCondensed = isCondensed,
        titleFontSize = titleFontSize,
        previewFontSize = previewFontSize,
        sortOrder = sortOrder,
    )

    private class RecordingListener : NoteListAdapter.Listener {
        val clicks = mutableListOf<NoteListItem>()
        val longClicks = mutableListOf<NoteListItem>()
        val secondaryClicks = mutableListOf<NoteListItem>()

        override fun onNoteClick(item: NoteListItem, position: Int) {
            clicks.add(item)
        }

        override fun onNoteLongClick(item: NoteListItem, position: Int): Boolean {
            longClicks.add(item)
            return true
        }

        override fun onNoteSecondaryClick(view: View, item: NoteListItem, position: Int) {
            secondaryClicks.add(item)
        }
    }
}
