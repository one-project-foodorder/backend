package com.foodorder.common.security;

import com.foodorder.common.api.ApiResponses;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfException;
import tools.jackson.databind.ObjectMapper;

final class ApiSecurityErrors {
    private final ObjectMapper mapper;

    ApiSecurityErrors(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    void denied(HttpServletResponse response, boolean csrf) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        mapper.writeValue(response.getOutputStream(), ApiResponses.failure("FORBIDDEN",
                csrf ? "CSRF_INVALID" : "ROLE_NOT_ALLOWED",
                csrf ? "요청 출처 또는 보안 토큰을 확인해 주세요." : "접근이 허용되지 않습니다.",
                List.of()));
    }

    void unauthenticated(HttpServletResponse response, Exception exception) throws IOException {
        String reason = "TOKEN_INVALID";
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.springframework.security.oauth2.jwt.JwtValidationException validation
                    && validation.getErrors().stream().anyMatch(error -> "TOKEN_EXPIRED".equals(error.getErrorCode()))) {
                reason = "TOKEN_EXPIRED";
            }
            if (cause instanceof org.springframework.security.oauth2.core.OAuth2AuthenticationException auth) {
                if ("SESSION_REVOKED".equals(auth.getError().getErrorCode())) reason = "SESSION_REVOKED";
                if ("ACCOUNT_INACTIVE".equals(auth.getError().getErrorCode())) reason = "ACCOUNT_INACTIVE";
            }
        }
        boolean inactive = reason.equals("ACCOUNT_INACTIVE");
        response.setStatus(inactive ? 403 : 401);
        if (!inactive) response.setHeader("WWW-Authenticate", "Bearer");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        mapper.writeValue(response.getOutputStream(), ApiResponses.failure(inactive ? "FORBIDDEN" : "UNAUTHENTICATED",
                reason, "인증 정보를 확인해 주세요.", List.of()));
    }

    void denied(HttpServletResponse response, Exception exception) throws IOException {
        denied(response, exception instanceof CsrfException);
    }
}
