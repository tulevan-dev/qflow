package com.qflow.identity.application.usecase.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.application.port.RefreshTokenGenerator;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LogoutUseCaseTest {

    private static final String COOKIE = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCdE";
    private static final String HASH = "a".repeat(64);
    private static final UUID USER_ID = UUID.randomUUID();

    private final RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);
    private final LogoutTx logoutTx = mock(LogoutTx.class);
    private final LogoutUseCase logoutUseCase = new LogoutUseCase(generator, logoutTx);

    @Test
    void hashesCookieAndRevokesFamily(CapturedOutput output) {
        when(generator.hash(COOKIE)).thenReturn(HASH);
        when(logoutTx.revokeFamily(HASH)).thenReturn(Optional.of(USER_ID));

        logoutUseCase.logout(COOKIE);

        var order = inOrder(generator, logoutTx);
        order.verify(generator).hash(COOKIE);
        order.verify(logoutTx).revokeFamily(HASH);
        assertThat(output.getOut()).contains("User logged out userId=" + USER_ID);
        assertThat(output.getAll()).doesNotContain(COOKIE, HASH);
    }

    @Test
    void nothingRevokedIsSilentSuccess(CapturedOutput output) {
        when(generator.hash(COOKIE)).thenReturn(HASH);
        when(logoutTx.revokeFamily(HASH)).thenReturn(Optional.empty());

        assertThatCode(() -> logoutUseCase.logout(COOKIE)).doesNotThrowAnyException();

        var order = inOrder(generator, logoutTx);
        order.verify(generator).hash(COOKIE);
        order.verify(logoutTx).revokeFamily(HASH);
        assertThat(output.getAll()).doesNotContain("User logged out");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "garbage", "%zz"})
    void malformedCookieIsIgnoredWithoutDatabase(String cookieValue) {
        assertThatCode(() -> logoutUseCase.logout(cookieValue)).doesNotThrowAnyException();

        verifyNoInteractions(generator, logoutTx);
    }
}
