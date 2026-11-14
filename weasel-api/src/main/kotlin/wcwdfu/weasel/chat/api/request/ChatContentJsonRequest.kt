package wcwdfu.weasel.chat.api.request

@kotlin.jvm.JvmRecord
data class ChatContentJsonRequest(
    val resultLimit: Int?,
    val resultOffset: Int?,
    val searchPreferences: SearchPreferences?
) {
    fun toMap(): MutableMap<String, Any?> {
        val json: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        if (resultLimit != null) json.put("resultLimit", resultLimit)
        if (resultOffset != null) json.put("resultOffset", resultOffset)
        if (searchPreferences != null) json.put("searchPreferences", searchPreferences.toMap())
        return json
    }

    @kotlin.jvm.JvmRecord
    data class SearchPreferences(
        val searchProfile: String?,
        val timeframeMode: String?,
        val symbolMode: String?,
        val assetScope: String?,
        val instrumentTypeScope: String?,
        val productFormScope: String?,
        val searchEngineVersion: String?
    ) {
        constructor(
            searchProfile: String?,
            timeframeMode: String?,
            symbolMode: String?,
            assetScope: String?,
            instrumentTypeScope: String?,
            productFormScope: String?
        ) : this(
            searchProfile,
            timeframeMode,
            symbolMode,
            assetScope,
            instrumentTypeScope,
            productFormScope,
            null
        )

        constructor(
            searchProfile: String?,
            timeframeMode: String?,
            symbolMode: String?,
            assetScope: String?,
            instrumentTypeScope: String?
        ) : this(searchProfile, timeframeMode, symbolMode, assetScope, instrumentTypeScope, null, null)

        fun toMap(): MutableMap<String, Any?> {
            val json: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
            if (searchProfile != null) json.put("searchProfile", searchProfile)
            if (timeframeMode != null) json.put("timeframeMode", timeframeMode)
            if (symbolMode != null) json.put("symbolMode", symbolMode)
            if (assetScope != null) json.put("assetScope", assetScope)
            if (instrumentTypeScope != null) json.put("instrumentTypeScope", instrumentTypeScope)
            if (productFormScope != null) json.put("productFormScope", productFormScope)
            if (searchEngineVersion != null) json.put("searchEngineVersion", searchEngineVersion)
            return json
        }
    }
}
