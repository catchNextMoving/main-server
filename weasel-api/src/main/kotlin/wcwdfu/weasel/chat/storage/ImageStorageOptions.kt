package wcwdfu.weasel.chat.storage

@kotlin.jvm.JvmRecord
data class ImageStorageOptions(
    val createHighQualityVariant: Boolean
) {
    companion object {
        private val STANDARD = ImageStorageOptions(false)
        private val WITH_HIGH_QUALITY_VARIANT = ImageStorageOptions(true)

        fun standard(): ImageStorageOptions { return STANDARD }

        fun withHighQualityVariant(): ImageStorageOptions { return WITH_HIGH_QUALITY_VARIANT }
    }
}
