package wcwdfu.weasel.community.storage

import org.springframework.web.multipart.MultipartFile

interface CommunityAttachmentStorage {
    fun storeImage(userId: Long?, file: MultipartFile?): StoredCommunityImage
    fun load(
        provider: String?,
        storageKey: String,
        contentType: String?,
        fileSizeBytes: Long
    ): StoredCommunityImageContent

    fun delete(provider: String?, storageKey: String)
}
