package com.opalzora.liveview.camera.media;

/** The media server could not be reached or refused a request. The message is generic: no address, no credential, no body. */
public class MediaServerException extends RuntimeException {

    public MediaServerException(String message) {
        super(message);
    }
}
