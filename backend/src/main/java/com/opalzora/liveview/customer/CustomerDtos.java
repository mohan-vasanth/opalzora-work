package com.opalzora.liveview.customer;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class CustomerDtos {

    private CustomerDtos() {}

    public record Customer(UUID id, String fullName, String email, String phone, boolean active,
                           boolean mustChangePassword, int projectCount, String createdAt) {}

    /** Returned once, on creation or password reset. The temporary password is never stored or logged. */
    public record CustomerWithPassword(Customer customer, String temporaryPassword) {
        @Override
        public String toString() {
            return "CustomerWithPassword[customer=" + customer + ", temporaryPassword=<redacted>]";
        }
    }

    public record StatusResult(Customer customer, boolean providerSynced) {}

    public record Page(List<Customer> items, long total, int page, int size) {}

    public record CreateRequest(
            @NotBlank(message = "Enter the customer's name.") @Size(max = 120, message = "Use at most 120 characters.") String fullName,
            @NotBlank(message = "Enter an email address.") @Email(message = "Enter a valid email address.")
            @Size(max = 254, message = "Use at most 254 characters.") String email,
            @Pattern(regexp = "^[0-9+ ]{6,20}$", message = "Use 6 to 20 digits, spaces or +.") String phone,
            // Admin-chosen temporary password (no longer auto-generated). Strength/match are checked in the
            // service with the same PasswordPolicy the self-service change-password flow uses, not here, so the
            // message can name the exact rule that failed. Not stripped: PasswordPolicy itself rejects a password
            // padded with spaces, and silently trimming would let the admin and the customer end up typing
            // different values without being told.
            @NotBlank(message = "Enter a temporary password.") String temporaryPassword,
            @NotBlank(message = "Confirm the temporary password.") String confirmTemporaryPassword) {

        public CreateRequest {
            fullName = fullName == null ? null : fullName.strip();
            email = email == null ? null : email.strip();
            phone = phone == null || phone.isBlank() ? null : phone.strip();
        }
    }

    public record UpdateRequest(
            @NotBlank(message = "Enter the customer's name.") @Size(max = 120, message = "Use at most 120 characters.") String fullName,
            @Pattern(regexp = "^[0-9+ ]{6,20}$", message = "Use 6 to 20 digits, spaces or +.") String phone) {

        public UpdateRequest {
            fullName = fullName == null ? null : fullName.strip();
            phone = phone == null || phone.isBlank() ? null : phone.strip();
        }
    }

    public record StatusRequest(@jakarta.validation.constraints.NotNull(message = "Choose active or inactive.") Boolean active) {}
}
