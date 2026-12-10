package com.opalzora.liveview.auth.idp;

import java.util.UUID;

/** The identity service that stores passwords and issues tokens (Supabase Auth). Passwords are never stored here. */
public interface IdentityProvider {

    enum SignOutScope { LOCAL, OTHERS, GLOBAL }

    record Tokens(String accessToken, String refreshToken, long expiresInSeconds) {
        @Override
        public String toString() {
            return "Tokens[<redacted>, expiresIn=" + expiresInSeconds + "]";
        }
    }

    /** @throws IdpException INVALID_CREDENTIALS, RATE_LIMITED or UNAVAILABLE */
    Tokens signInWithPassword(String email, String password);

    /** @throws IdpException INVALID_SESSION, RATE_LIMITED or UNAVAILABLE */
    Tokens refresh(String refreshToken);

    /**
     * Best effort: revokes refresh tokens for the session(s). Never throws.
     * @return true only if the identity provider confirmed the sign-out
     */
    boolean signOut(String accessToken, SignOutScope scope);

    /** Sets a new password with server-side privileges. @throws IdpException WEAK_PASSWORD or UNAVAILABLE */
    void setPassword(UUID userId, String newPassword);

    /**
     * Creates a confirmed user with the given initial provider password and returns its id.
     * @throws IdpException EMAIL_EXISTS, WEAK_PASSWORD or UNAVAILABLE
     */
    UUID createUser(String email, String password);

    /** Best effort removal, used only to undo a half-finished customer creation. @return true if removed */
    boolean deleteUser(UUID userId);

    /**
     * Blocks (or unblocks) new sign-ins and refreshes for the user at the identity provider.
     * @return true only if the identity provider confirmed the change. Never throws.
     */
    boolean setBanned(UUID userId, boolean banned);
}
