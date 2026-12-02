package com.opalzora.liveview.security;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.common.ErrorCode;
import com.opalzora.liveview.common.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes 401 / 403 responses in the standard envelope, without revealing why a token was rejected. */
@Component
public class SecurityErrorWriter implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final JsonMapper json;

    public SecurityErrorWriter(JsonMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException e) throws IOException {
        write(req, res, ErrorCode.UNAUTHENTICATED);
    }

    @Override
    public void handle(HttpServletRequest req, HttpServletResponse res, AccessDeniedException e) throws IOException {
        write(req, res, e instanceof CsrfException ? ErrorCode.CSRF_INVALID : ErrorCode.FORBIDDEN);
    }

    public void write(HttpServletRequest req, HttpServletResponse res, ErrorCode code) throws IOException {
        if (res.isCommitted()) return;
        res.setStatus(code.status().value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setHeader("Cache-Control", "no-store");
        json.writeValue(res.getOutputStream(),
                ApiResponse.error(code, code.defaultMessage(), null, req.getRequestURI(), RequestIdFilter.current(req)));
    }
}
