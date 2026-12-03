package com.opalzora.liveview.storage;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates one uploaded image and stores it privately under a server-generated name. Shared by project photos
 * and inspection photos so both follow exactly the same rules.
 */
@Component
public class ImageUploader {

    private static final Logger log = LoggerFactory.getLogger(ImageUploader.class);

    /** status is STORED, REJECTED (not an acceptable image) or FAILED (storage problem). */
    public record Outcome(String status, String reason, String path, ImageValidator.ImageInfo info, int bytes) {
        public boolean stored() {
            return "STORED".equals(status);
        }
    }

    private final ImageValidator validator;
    private final ObjectStorage storage;

    public ImageUploader(ImageValidator validator, ObjectStorage storage) {
        this.validator = validator;
        this.storage = storage;
    }

    /** @param directory server-built folder inside the bucket, e.g. {@code projects/<id>/photos/2026-12-02} */
    public Outcome store(String bucket, String directory, MultipartFile file) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            return new Outcome("FAILED", "The file could not be read.", null, null, 0);
        }
        ImageValidator.Result check = validator.validate(bytes, file.getContentType());
        if (!check.ok()) return new Outcome("REJECTED", check.rejection(), null, null, bytes.length);

        String path = directory + "/" + UUID.randomUUID() + "." + check.info().extension();
        try {
            storage.upload(bucket, path, bytes, check.info().contentType());
        } catch (StorageException e) {
            log.error("Image upload failed: {}", e.getMessage());
            return new Outcome("FAILED", "The photo could not be stored. Please try again.", null, null, bytes.length);
        }
        return new Outcome("STORED", null, path, check.info(), bytes.length);
    }

    /** Removes a file stored by {@link #store} when the database record could not be written. */
    public void discard(String bucket, String path) {
        boolean removed = storage.delete(bucket, List.of(path));
        if (!removed) log.error("Could not remove an orphaned stored file");
    }
}
