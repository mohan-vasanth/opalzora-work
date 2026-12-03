package com.opalzora.liveview.auth.idp;

/** Failure from the identity provider. Carries a kind only — upstream messages are never shown to users. */
public class IdpException extends RuntimeException {

    public enum Kind { INVALID_CREDENTIALS, INVALID_SESSION, WEAK_PASSWORD, EMAIL_EXISTS, RATE_LIMITED, UNAVAILABLE }

    private final Kind kind;

    public IdpException(Kind kind, String detail) {
        super(kind + (detail == null ? "" : ": " + detail));
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
