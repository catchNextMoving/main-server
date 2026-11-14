package wcwdfu.weasel.user.identity.infra

import wcwdfu.weasel.common.text.isJavaBlank

import tools.jackson.databind.JsonNode

object PortOneIdentityVerificationJson {
    fun requiredTextValue(node: JsonNode?, fieldName: String?): String {
        val value = textValue(node, fieldName)
        check(!(value == null || value.isJavaBlank())) { "PortOne verification response does not contain " + fieldName + "." }
        return value
    }

    fun textValue(node: JsonNode?, fieldName: String?): String? {
        if (node == null) return null
        val direct = node.get(fieldName)
        if (direct != null && direct.isTextual()) return direct.asText()
        for (child in node) {
            val found = textValue(child, fieldName)
            if (found != null) return found
        }
        return null
    }
}
