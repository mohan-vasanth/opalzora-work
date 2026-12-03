package com.opalzora.liveview.camera;

/**
 * The two streams a camera can offer: the light sub stream (grids, phones, 4G sites) and the full main stream.
 * Part of the encryption context of a stored RTSP source, so a ciphertext can never be used for the other stream.
 */
public enum StreamKind {
    MAIN,
    SUB
}
