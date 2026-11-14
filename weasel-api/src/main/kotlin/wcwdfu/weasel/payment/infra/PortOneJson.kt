package wcwdfu.weasel.payment.infra

import tools.jackson.databind.JsonNode

object PortOneJson {
    fun findNode(node: JsonNode?, fieldName: String?): JsonNode? {
        if (node == null) return null
        val direct = node.get(fieldName)
        if (direct != null) return direct
        for (child in node) {
            val found = findNode(child, fieldName)
            if (found != null) return found
        }
        return null
    }

    fun firstText(root: JsonNode, vararg fieldNames: String?): String? {
        for (fieldName in fieldNames) {
            val direct = root.get(fieldName)
            if (direct != null && direct.isTextual()) return direct.asText()
        }
        for (fieldName in fieldNames) {
            val found = textValue(root, fieldName, null)
            if (found != null) return found
        }
        return null
    }

    fun textValue(node: JsonNode?, fieldName: String?, defaultValue: String?): String? {
        val found = findNode(node, fieldName)
        if (found != null && found.isTextual()) return found.asText()
        return defaultValue
    }
}
