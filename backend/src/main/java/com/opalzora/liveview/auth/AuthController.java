package com.opalzora.liveview.auth;

import com.opalzora.liveview.auth.AuthDtos.AccountSetupRequest;
import com.opalzora.liveview.auth.AuthDtos.ChangePasswordRequest;
import com.opalzora.liveview.auth.AuthDtos.CsrfDto;
import com.opalzora.liveview.auth.AuthDtos.LoginRequest;
import com.opalzora.liveview.auth.AuthDtos.UserDto;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.AuthCookies;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;
    private final AuthCookies cookies;

    public AuthController(AuthService auth, AuthCookies cookies) {
        this.auth = auth;
        this.cookies = cookies;
    }

    /** Issues the XSRF-TOKEN cookie the SPA must echo in X-XSRF-TOKEN on POST/PUT/PATCH/DELETE. */
    @GetMapping("/csrf")
    public ApiResponse<CsrfDto> csrf(CsrfToken token) {
        token.getToken(); // materialise the token so the cookie is written
        return ApiResponse.ok(new CsrfDto(token.getHeaderName()));
    }

    @PostMapping("/login")
    public ApiResponse<UserDto> login(@Valid @RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        AuthService.Session s = auth.login(body.email(), body.password(), req.getRemoteAddr());
        cookies.write(res, s.tokens().accessToken(), s.tokens().expiresInSeconds(), s.tokens().refreshToken());
        noStore(res);
        return ApiResponse.ok(s.user());
    }

    @PostMapping("/refresh")
    public ApiResponse<UserDto> refresh(HttpServletRequest req, HttpServletResponse res) {
        String refreshToken = AuthCookies.read(req, AuthCookies.REFRESH).orElse(null);
        if (refreshToken == null) {
            cookies.clear(res);
            throw ApiException.unauthenticated();
        }
        try {
            AuthService.Session s = auth.refresh(refreshToken, req.getRemoteAddr());
            cookies.write(res, s.tokens().accessToken(), s.tokens().expiresInSeconds(), s.tokens().refreshToken());
            noStore(res);
            return ApiResponse.ok(s.user());
        } catch (ApiException e) {
            if (e.code() == com.opalzora.liveview.common.ErrorCode.UNAUTHENTICATED) cookies.clear(res);
            throw e;
        }
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest req, HttpServletResponse res) {
        try {
            auth.logout(
                    AuthCookies.read(req, AuthCookies.ACCESS).orElse(null),
                    AuthCookies.read(req, AuthCookies.REFRESH).orElse(null),
                    req.getRemoteAddr());
        } finally {
            cookies.clear(res); // the browser forgets the session even if server-side revocation fails
        }
        return ApiResponse.ok(null);
    }

    @GetMapping("/me")
    public ApiResponse<UserDto> me(@AuthenticationPrincipal LiveViewPrincipal user, HttpServletResponse res) {
        noStore(res);
        return ApiResponse.ok(UserDto.of(user));
    }

    @PutMapping("/password")
    public ApiResponse<UserDto> changePassword(@AuthenticationPrincipal LiveViewPrincipal user,
                                               @Valid @RequestBody ChangePasswordRequest body,
                                               HttpServletRequest req, HttpServletResponse res) {
        AuthService.Session s = auth.changePassword(user, body.currentPassword(), body.newPassword(), req.getRemoteAddr());
        cookies.write(res, s.tokens().accessToken(), s.tokens().expiresInSeconds(), s.tokens().refreshToken());
        noStore(res);
        return ApiResponse.ok(s.user());
    }

    @PutMapping("/account-setup")
    public ApiResponse<UserDto> completeAccountSetup(@AuthenticationPrincipal LiveViewPrincipal user,
                                                     @Valid @RequestBody AccountSetupRequest body,
                                                     HttpServletRequest req, HttpServletResponse res) {
        String setupToken = AuthCookies.read(req, AuthCookies.ACCESS).orElse(null);
        AuthService.Session s = auth.completeAccountSetup(user, setupToken, body, req.getRemoteAddr());
        cookies.write(res, s.tokens().accessToken(), s.tokens().expiresInSeconds(), s.tokens().refreshToken());
        noStore(res);
        return ApiResponse.ok(s.user());
    }

    private static void noStore(HttpServletResponse res) {
        res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
