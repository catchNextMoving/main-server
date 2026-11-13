package wcwdfu.weasel.community.storage

import java.util.UUID

import java.util.*

@kotlin.jvm.JvmRecord
data class StoredCommunityImage(
    val id: UUID?,
    val storageProvider: String?,
    val storageKey: String?,
    val originalFileName: String?,
    val contentType: String?,
    val fileSizeBytes: Long
)
