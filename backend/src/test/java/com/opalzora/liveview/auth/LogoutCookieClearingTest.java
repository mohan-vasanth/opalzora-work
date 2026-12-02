package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.opalzora.liveview.security.RevokedSessionRepository;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** R2 / F-05 — the browser's session cookies are cleared on sign-out even when server-side revocation fails. */
class LogoutCookieClearingTest extends IntegrationTestBase {

    @MockitoSpyBean
    RevokedSessionRepository revoked;

    @Test
    void cookiesAreClearedEvenWhenRevocationFails() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        doThrow(new DataAccessResourceFailureException("database unavailable (test)"))
                .when(revoked).revoke(any(), any(), any());

        TestHttp.Res out = h.post("/api/auth/logout", null);

        assertThat(out.status()).isEqualTo(500);
        assertThat(out.code()).isEqualTo("SERVER");
        assertThat(out.raw()).doesNotContain("database unavailable");
        assertThat(out.setCookie("lv_at")).contains("Max-Age=0");
        assertThat(out.setCookie("lv_rt")).contains("Max-Age=0");
        assertThat(h.cookie("lv_at")).isNull();
        assertThat(h.cookie("lv_rt")).isNull();
    }
}
