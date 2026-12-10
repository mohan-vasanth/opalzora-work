package com.opalzora.liveview.security;

import com.opalzora.liveview.config.AppProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Session cookies. Both are HttpOnly (JavaScript can never read them), Secure, SameSite=Strict and
 * scoped to the narrowest path: the access token to /api, the refresh token to /api/auth only.
 */
@Component
public class AuthCookies {

    public static final String ACCESS = "lv_at";
    public static final String REFRESH = "lv_rt";
    static final String ACCESS_PATH = "/api";
    static final String REFRESH_PATH = "/api/auth";

    private final AppProperties props;

    public AuthCookies(AppProperties props) {
        this.props = props;
    }

    public void write(HttpServletResponse res, String accessToken, long accessTtlSeconds, String refreshToken) {
        add(res, ACCESS, accessToken, ACCESS_PATH, Duration.ofSeconds(Math.max(1, accessTtlSeconds)));
        // A setup session must replace any full session cookies already in the browser.
        add(res, REFRESH, refreshToken == null ? "" : refreshToken, REFRESH_PATH,
                refreshToken == null ? Duration.ZERO : props.cookies().refreshMaxAge());
    }

    public void clear(HttpServletResponse res) {
        add(res, ACCESS, "", ACCESS_PATH, Duration.ZERO);
        add(res, REFRESH, "", REFRESH_PATH, Duration.ZERO);
    }

    public static Optional<String> read(HttpServletRequest req, String name) {
        Cookie[] cookies = req.getCookies();
        if (cookies == null) return Optional.empty();
        return Arrays.stream(cookies)
                .filter(c -> name.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank())
                .map(Cookie::getValue)
                .findFirst();
    }

    private void add(HttpServletResponse res, String name, String value, String path, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(props.cookies().secure())
                .sameSite("Strict")
                .path(path)
                .maxAge(maxAge)
                .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
