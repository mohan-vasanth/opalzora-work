package com.opalzora.liveview.storage;

import java.util.List;
import java.util.Map;

/**
 * Private object storage (Supabase Storage). The browser never talks to storage with a key: files are written by
 * the backend, and customers read them only through short-lived signed URLs issued after a project-access check.
 */
public interface ObjectStorage {

    /** Bucket names (created private by the migration). */
    String PROJECT_PHOTOS = "project-photos";
    String INSPECTION_PHOTOS = "inspection-photos";

    /** Signed URLs are valid for 10 minutes. */
    int SIGNED_URL_SECONDS = 600;

    /** @throws StorageException if the object could not be stored */
    void upload(String bucket, String path, byte[] data, String contentType);

    /** Best effort. @return true only if the storage service confirmed the removal */
    boolean delete(String bucket, List<String> paths);

    /**
     * Signs {@code paths} for {@link #SIGNED_URL_SECONDS}. Paths the storage service cannot sign (for example a missing
     * object) are simply absent from the result.
     * @return path → absolute URL
     * @throws StorageException if the storage service could not be reached
     */
    Map<String, String> sign(String bucket, List<String> paths);
}
