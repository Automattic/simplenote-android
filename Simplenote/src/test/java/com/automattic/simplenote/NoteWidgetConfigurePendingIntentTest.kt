package com.automattic.simplenote

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NoteWidgetConfigurePendingIntentTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun darkWidgetReconfigurationUpdatesPendingIntentExtras() {
        assertReconfigureUpdatesNoteId(widgetId = 101) { id, intent ->
            NoteWidgetDarkConfigureActivity.createNoteClickPendingIntent(context, id, intent)
        }
    }

    @Test
    fun lightWidgetReconfigurationUpdatesPendingIntentExtras() {
        assertReconfigureUpdatesNoteId(widgetId = 102) { id, intent ->
            NoteWidgetLightConfigureActivity.createNoteClickPendingIntent(context, id, intent)
        }
    }

    private fun assertReconfigureUpdatesNoteId(
        widgetId: Int,
        build: (Int, Intent) -> android.app.PendingIntent,
    ) {
        val first = Intent(context, NoteEditorActivity::class.java).putExtra(NoteEditorFragment.ARG_ITEM_ID, "note-1")
        val second = Intent(context, NoteEditorActivity::class.java).putExtra(NoteEditorFragment.ARG_ITEM_ID, "note-2")

        build(widgetId, first)
        val updated = build(widgetId, second)
        assertEquals("note-2", shadowOf(updated).savedIntent.getStringExtra(NoteEditorFragment.ARG_ITEM_ID))
    }
}
