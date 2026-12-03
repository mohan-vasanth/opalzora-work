package com.opalzora.liveview.storage;

/** Storage failure. The message is for logs only; it never reaches the browser. */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }
}
