package com.qflow.identity.support;

import com.qflow.identity.api.error.IdentitySecurityErrorHandler;
import com.qflow.identity.config.SecurityConfig;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Imports the real security filter chains and error handler into a {@code @WebMvcTest} slice. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Import({SecurityConfig.class, IdentitySecurityErrorHandler.class})
@MockitoBean(types = JwtDecoder.class)
public @interface SecuredWebSlice {}
