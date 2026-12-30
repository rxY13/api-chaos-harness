package lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.util.Locale;

final class Sanitizer {
    static JsonNode redact(JsonNode value) {
        if (value instanceof ObjectNode obj) {
            for (var field : obj.properties()) {
                String name = field.getKey().toLowerCase(Locale.ROOT);
                if (name.matches(".*(csrf|token|cookie|secret|password|authorization).*"))
                    field.setValue(TextNode.valueOf("[REDACTED]"));
                else redact(field.getValue());
            }
        } else if (value.isArray()) value.forEach(Sanitizer::redact);
        return value;
    }

    static void compare(ObjectNode row,String key,JsonNode expected,JsonNode actual) {
        if (!expected.equals(actual)) {
            var diff = row.withArray("mismatches").addObject().put("field",key);
            diff.set("expected",expected);
            diff.set("actual",actual);
        }
    }
}
