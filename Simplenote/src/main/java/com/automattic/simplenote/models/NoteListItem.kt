package com.automattic.simplenote.models

data class NoteListItem(
    val simperiumKey: String,
    val title: String,
    val contentPreview: String,
    val matchedTitle: String? = null,
    val matchedContent: String? = null,
    val matchOffsets: String? = null,
    val hasMatchColumns: Boolean = false,
    val creationDateMillis: Long? = null,
    val modificationDateMillis: Long? = null,
    val isPinned: Boolean = false,
    val isPublished: Boolean = false,
    val hasCollaborators: Boolean = false,
    val isDeleted: Boolean = false,
    val isMarkdownEnabled: Boolean = false,
    val isPreviewEnabled: Boolean = false,
)
