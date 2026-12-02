package com.opalzora.liveview.auth;

import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.Role;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {}

    public record LoginRequest(
            @NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
            @NotBlank(message = "Enter your password.") @Size(max = 128, message = "The password is too long.") String password) {

        public LoginRequest {
            email = email == null ? null : email.strip(); // tolerate autofill spaces; passwords are never altered
        }

        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=<redacted>]";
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
    public record UserDto(UUID id, String fullName, String email, Role role, boolean mustChangePassword) {
        static UserDto of(Profile p) {
            return new UserDto(p.id(), p.fullName(), p.email(), p.role(), p.mustChangePassword());
        }

        static UserDto of(LiveViewPrincipal p) {
            return new UserDto(p.id(), p.fullName(), p.email(), p.role(), p.mustChangePassword());
        }
    }

    public record CsrfDto(String headerName) {}
}
