package com.qflow.identity.api.dto;

import com.qflow.identity.api.validation.ValidEmail;
import com.qflow.identity.api.validation.ValidPassword;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

public record RegisterRequest(
        @NotBlank @ValidEmail @JsonDeserialize(using = StrictStringDeserializer.class) String email,
        @NotNull @ValidPassword @JsonDeserialize(using = StrictStringDeserializer.class)
                String password) {

    @Override
    public String toString() {
        return "RegisterRequest[email=***, password=***]";
    }

    /** Keeps JSON coercion from converting other scalar values into credentials. */
    static final class StrictStringDeserializer extends StdScalarDeserializer<String> {

        StrictStringDeserializer() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "Expected a JSON string");
            }
            return parser.getString();
        }
    }
}
