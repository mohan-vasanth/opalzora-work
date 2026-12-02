package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void acceptsAStrongNewPassword() {
        assertThat(PasswordPolicy.check("Old-Passw0rd", "Brand-New-2027")).isEmpty();
    }

    @Test
    void rejectsShortLettersOnlyDigitsOnlyReusedPaddedAndOverlong() {
        assertThat(PasswordPolicy.check("x", "Short1")).containsKey("newPassword");
        assertThat(PasswordPolicy.check("x", "lettersonlypassword")).containsEntry("newPassword", "Use both letters and numbers.");
        assertThat(PasswordPolicy.check("x", "1234567890123")).containsEntry("newPassword", "Use both letters and numbers.");
        assertThat(PasswordPolicy.check("Same-Passw0rd1", "Same-Passw0rd1")).containsEntry("newPassword", "Choose a password different from the current one.");
        assertThat(PasswordPolicy.check("x", " Padded-Passw0rd ")).containsKey("newPassword");
        assertThat(PasswordPolicy.check("x", "a1".repeat(40))).containsEntry("newPassword", "Use at most 72 characters.");
    }
}
