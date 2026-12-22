package com.qflow.identity.api.auth;

import com.qflow.identity.api.validation.StrictStringDeserializer;
import com.qflow.identity.api.validation.ValidEmail;
import com.qflow.identity.api.validation.ValidPassword;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;

public record RegisterRequest(
        @NotBlank @ValidEmail @JsonDeserialize(using = StrictStringDeserializer.class) String email,
        @NotNull @ValidPassword @JsonDeserialize(using = StrictStringDeserializer.class)
                String password) {

    @Override
    public String toString() {
        return "RegisterRequest[email=***, password=***]";
    }
}
