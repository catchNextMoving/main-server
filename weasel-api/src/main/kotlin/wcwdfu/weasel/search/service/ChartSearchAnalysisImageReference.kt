package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.LinkedHashMap
import java.util.Optional

import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import java.util.*

@kotlin.jvm.JvmRecord
data class ChartSearchAnalysisImageReference(
    val storageProvider: String?,
    val storageKey: String?,
    val filename: String?,
    val mimeType: String?,
    val fileSizeBytes: Long
) {
    fun load(attachmentStorage: ChatAttachmentStorage): StoredChatAttachmentContent? {
        return attachmentStorage.load(storageProvider!!, storageKey!!, mimeType, fileSizeBytes)
    }

    fun delete(attachmentStorage: ChatAttachmentStorage) { attachmentStorage.delete(storageProvider, storageKey!!) }

    companion object {
        fun jsonFrom(storedAttachments: MutableList<StoredChatAttachment>?): MutableMap<String, Any?>? {
            if (storedAttachments == null || storedAttachments.isEmpty()) return null
            val variant = storedAttachments.get(0).highQualityVariant
            if (variant == null) return null

            val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
            value.put("storageProvider", variant.storageProvider)
            value.put("storageKey", variant.storageKey)
            value.put("filename", variant.filename)
            value.put("mimeType", variant.mimeType)
            value.put("fileSizeBytes", variant.fileSizeBytes)
            value.put("width", variant.width)
            value.put("height", variant.height)
            value.put("sha256", variant.sha256)
            return value
        }

        fun fromJson(
            value: MutableMap<String, Any?>?,
            fallbackFilename: String?
        ): Optional<ChartSearchAnalysisImageReference> {
            if (value == null || value.isEmpty() || value.get("deletedAt") != null) {
                return Optional.empty<ChartSearchAnalysisImageReference>()
            }

            val storageProvider: String? = stringValue(value.get("storageProvider"))
            val storageKey: String? = stringValue(value.get("storageKey"))
            val filename: String? = stringValue(value.get("filename"))
            val mimeType: String? = stringValue(value.get("mimeType"))
            val fileSizeBytes: Long? = longValue(value.get("fileSizeBytes"))
            if (storageProvider == null || storageKey == null || mimeType == null || fileSizeBytes == null) {
                return Optional.empty<ChartSearchAnalysisImageReference>()
            }
            return Optional.of<ChartSearchAnalysisImageReference>(
                ChartSearchAnalysisImageReference(
                    storageProvider,
                    storageKey,
                    if (filename == null) fallbackFilename else filename,
                    mimeType,
                    fileSizeBytes
                )
            )
        }

        private fun stringValue(value: Any?): String? {
            if (value == null) return null
            val string = value.toString()
            return if (string.isJavaBlank()) null else string
        }

        private fun longValue(value: Any?): Long? {
            if (value is Number) return value.toLong()
            if (value is String && !value.isJavaBlank()) {
                try { return value.toLong() } catch (ignored: NumberFormatException) {
                    return null
                }
            }
            return null
        }
    }
}
