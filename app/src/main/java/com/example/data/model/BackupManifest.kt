package com.example.data.model

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class BackupFolder(
    val id: Long,
    val name: String,
    val orderIndex: Int,
    val createdAt: Long
)

@JsonClass(generateAdapter = true)
data class BackupPdf(
    val id: Long,
    val title: String,
    val fileName: String,
    val coverFileName: String?,
    val pageCount: Int,
    val lastPage: Int,
    val folderId: Long?,
    val orderIndex: Int,
    val lastReadAt: Long,
    val createdAt: Long,
    val bookmarkPage: Int? = null,
    val bookmarkX: Float = 0.5f,
    val bookmarkY: Float = 0.5f
)

@JsonClass(generateAdapter = true)
data class BackupSettings(
    val dimLightLevel: Int,
    val eyeCareLevel: Int,
    val readingType: String,
    val themeMode: String,
    val isSoundEnabled: Boolean,
    val isReaderLandscape: Boolean
)

@JsonClass(generateAdapter = true)
data class BackupManifest(
    val version: Int = 2,
    val createdAt: Long = System.currentTimeMillis(),
    val folders: List<BackupFolder>,
    val pdfs: List<BackupPdf>,
    val settings: BackupSettings
)
