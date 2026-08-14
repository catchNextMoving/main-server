package wcwdfu.weasel.global.persistence;

import java.lang.reflect.Type;
import org.hibernate.type.format.AbstractJsonFormatMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps Hibernate's JSON persistence boundary on the same Jackson generation as Spring Boot 4.
 */
public final class Jackson3JsonFormatMapper extends AbstractJsonFormatMapper {
    private final ObjectMapper objectMapper = JsonMapper.builder()
        .findAndAddModules()
        .build();

    @Override
    protected <T> T fromString(CharSequence value, Type type) {
        try {
            return objectMapper.readValue(value.toString(), objectMapper.constructType(type));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Could not deserialize JSON as " + type, exception);
        }
    }

    @Override
    protected <T> String toString(T value, Type type) {
        try {
            return objectMapper.writerFor(objectMapper.constructType(type)).writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Could not serialize " + type + " as JSON", exception);
        }
    }
}
