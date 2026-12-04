package com.qflow.identity.api.dto;

import com.qflow.identity.api.validation.ValidEmail;
import com.qflow.identity.api.validation.ValidPassword;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record RegisterRequest(
        @NotBlank @ValidEmail String email, @NotNull @ValidPassword String password) {

    @Override
    public String toString() {
        return "RegisterRequest[email=***, password=***]";
    }
}
