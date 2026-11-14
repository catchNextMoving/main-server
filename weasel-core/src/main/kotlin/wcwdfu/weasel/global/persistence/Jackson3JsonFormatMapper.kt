package wcwdfu.weasel.global.persistence

import org.hibernate.type.format.AbstractJsonFormatMapper
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Type

/**
 * Keeps Hibernate's JSON persistence boundary on the same Jackson generation as Spring Boot 4.
 */
class Jackson3JsonFormatMapper : AbstractJsonFormatMapper() {
    private val objectMapper: ObjectMapper = JsonMapper.builder()
        .findAndAddModules()
        .build()

    override fun <T> fromString(value: CharSequence, type: Type?): T {
        try { return objectMapper.readValue<T?>(value.toString(), objectMapper.constructType(type)) } catch (exception: JacksonException) {
            throw IllegalArgumentException("Could not deserialize JSON as " + type, exception)
        }
    }

    override fun <T> toString(value: T?, type: Type?): String? {
        try { return objectMapper.writerFor(objectMapper.constructType(type)).writeValueAsString(value) } catch (exception: JacksonException) {
            throw IllegalArgumentException("Could not serialize " + type + " as JSON", exception)
        }
    }
}
