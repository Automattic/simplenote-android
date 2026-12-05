package com.automattic.simplenote

import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.fragment.app.FragmentActivity
import com.automattic.simplenote.analytics.AnalyticsTracker
import com.automattic.simplenote.models.Note
import com.automattic.simplenote.repositories.NotesRepository
import com.automattic.simplenote.repositories.TagsRepository
import com.automattic.simplenote.utils.FileUtils
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.text.ParseException

class Importer(
    private val notesRepository: NotesRepository,
    private val tagsRepository: TagsRepository,
) {
    @VisibleForTesting
    @Throws(ImportException::class)
    internal fun dispatchFileImport(fileType: String, content: String) {
        when (fileType) {
            "json" -> importJsonFile(content)
            "md" -> importMarkdown(content)
            "txt" -> importPlaintext(content)
            else -> throw ImportException(FailureReason.UnknownExportType)
        }
    }

    private fun importPlaintext(content: String) {
        addNote(notesRepository.noteForImport(content))
    }

    private fun importMarkdown(content: String) {
        val note = notesRepository.noteForImport(content)
        note.enableMarkdown()
        addNote(note)
    }

    private fun addNote(note: Note) {
        for (tagName in note.tags) {
            if (!tagsRepository.saveTag(tagName)) {
                note.removeTag(tagName)
            }
        }

        notesRepository.saveImportedNote(note)
    }

    private fun importJsonFile(content: String) {
        try {
            importJsonExport(JSONObject(content))
        } catch (e: Exception) {
            when (e) {
                is JSONException, is ParseException -> throw ImportException(FailureReason.ParseError)
                else -> throw e
            }
        }
    }

    private fun importJsonExport(export: JSONObject) {
        val hasActiveNotes = export.has("activeNotes")
        val hasTrashedNotes = export.has("trashedNotes")

        if (!hasActiveNotes && !hasTrashedNotes) {
            throw JSONException("Neither activeNotes nor trashedNotes is present")
        }

        val activeNotes = export.optJSONArray("activeNotes")
        if (hasActiveNotes && activeNotes == null) {
            throw JSONException("activeNotes is present but is not an array")
        }

        val trashedNotes = export.optJSONArray("trashedNotes")
        if (hasTrashedNotes && trashedNotes == null) {
            throw JSONException("trashedNotes is present but is not an array")
        }

        val notesList = ArrayList<Note>()

        if (activeNotes != null) {
            for (i in 0 until activeNotes.length()) {
                val note = notesRepository.noteForImport(activeNotes.getJSONObject(i))
                notesList.add(note)
            }
        }

        if (trashedNotes != null) {
            for (j in 0 until trashedNotes.length()) {
                val note = notesRepository.noteForImport(trashedNotes.getJSONObject(j))
                note.isDeleted = true

                notesList.add(note)
            }
        }

        for (note in notesList) {
            addNote(note)
        }
    }

    enum class FailureReason {
        FileError,
        UnknownExportType,
        ParseError
    }

    class ImportException(val reason: FailureReason) : Exception()

    companion object {
        @JvmStatic
        @Throws(ImportException::class)
        fun fromUri(
            activity: FragmentActivity,
            uri: Uri,
            notesRepository: NotesRepository,
            tagsRepository: TagsRepository,
        ) {
            try {
                val fileType = FileUtils.getFileExtension(activity, uri)
                Importer(notesRepository, tagsRepository).dispatchFileImport(
                    fileType,
                    FileUtils.readFile(activity, uri),
                )

                AnalyticsTracker.track(
                    AnalyticsTracker.Stat.SETTINGS_IMPORT_NOTES,
                    AnalyticsTracker.CATEGORY_NOTE,
                    "import_notes_type_$fileType"
                )
            } catch (_: IOException) {
                throw ImportException(FailureReason.FileError)
            }
        }
    }
}
