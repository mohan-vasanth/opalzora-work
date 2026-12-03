package com.opalzora.liveview.camera.crypto;

/** A camera credential could not be protected or recovered. The message is generic and never carries secret data. */
public class CredentialCryptoException extends RuntimeException {

    public CredentialCryptoException(String message) {
        super(message);
    }
}
