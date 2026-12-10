package com.opalzora.liveview.auth;

import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.Role;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {}

    static final String USERNAME_FORMAT = "[a-z0-9][a-z0-9._-]{1,30}[a-z0-9]";
    static final String USERNAME_GUIDANCE = "Use 3–32 letters, numbers, periods, underscores or hyphens. Start and end with a letter or number.";

    public record LoginRequest(
            @NotBlank(message = "Enter your email address or username.")
            @Pattern(regexp = USERNAME_FORMAT + "|[^\\s@]+@[^\\s@]+", message = "Enter a valid email address or username.")
            @Size(max = 254) String email,
            @NotBlank(message = "Enter your password.") @Size(max = 128, message = "The password is too long.") String password) {

        public LoginRequest {
            email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return "LoginRequest[<redacted>]";
        }
    }

    public record AccountSetupRequest(
            @NotBlank(message = "Enter a username.") String username,
            @NotBlank(message = "Enter a new password.") @Size(max = 128) String newPassword,
            @NotBlank(message = "Confirm your new password.") @Size(max = 128) String confirmNewPassword) {

        @Override
        public String toString() {
            return "AccountSetupRequest[<redacted>]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "Enter your current password.") @Size(max = 128) String currentPassword,
            @NotBlank(message = "Enter a new password.") @Size(max = 128) String newPassword) {

        @Override
        public String toString() {
            return "ChangePasswordRequest[<redacted>]";
        }
    }

    /** What the frontend knows about the signed-in user (frontend/src/api/types.ts → User). */
    public record UserDto(UUID id, String fullName, String email, Role role, boolean mustChangePassword,
                          String username, boolean mustCompleteAccountSetup) {
        static UserDto of(Profile p) {
            return new UserDto(p.id(), p.fullName(), p.email(), p.role(), p.mustChangePassword(),
                    p.mustCompleteAccountSetup() ? null : p.username(), p.mustCompleteAccountSetup());
        }

        static UserDto of(LiveViewPrincipal p) {
            return new UserDto(p.id(), p.fullName(), p.email(), p.role(), p.mustChangePassword(),
                    p.username(), p.mustCompleteAccountSetup());
        }
    }

    public record CsrfDto(String headerName) {}
}
