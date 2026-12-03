package com.opalzora.liveview.photo;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.photo.PhotoDtos.Photo;
import com.opalzora.liveview.photo.PhotoDtos.UploadResponse;
import com.opalzora.liveview.photo.PhotoDtos.UploadResult;
import com.opalzora.liveview.photo.PhotoRepository.Row;
import com.opalzora.liveview.project.AdminProjectRepository;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import com.opalzora.liveview.storage.ImageUploader;
import com.opalzora.liveview.storage.ObjectStorage;
import com.opalzora.liveview.storage.StorageException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class PhotoService {

    private static final Logger log = LoggerFactory.getLogger(PhotoService.class);
    static final int MAX_FILES_PER_REQUEST = 10;
    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);

    private final PhotoRepository photos;
    private final AdminProjectRepository projects;
    private final ProjectAccessService access;
    private final ObjectStorage storage;
    private final ImageUploader uploader;
    private final AuditService audit;
    private final RateLimiter rateLimiter;

    public PhotoService(PhotoRepository photos, AdminProjectRepository projects, ProjectAccessService access, ObjectStorage storage,
                        ImageUploader uploader, AuditService audit, RateLimiter rateLimiter) {
        this.photos = photos;
        this.projects = projects;
        this.access = access;
        this.storage = storage;
        this.uploader = uploader;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
    }

    // ------------------------------------------------------------------ customer reads (same gate as every project read)

    public List<LocalDate> dates(LiveViewPrincipal user, UUID projectId, String ip) {
        access.requireReadable(user, projectId, ip);
        return photos.dates(projectId);
    }

    public List<Photo> list(LiveViewPrincipal user, UUID projectId, LocalDate date, UUID stageId, String ip) {
        access.requireReadable(user, projectId, ip);
        List<Row> rows = photos.list(projectId, date, stageId);
        Map<String, String> urls = signAll(rows);
        List<Photo> out = new ArrayList<>();
        for (Row r : rows) {
            String url = urls.get(r.storagePath());
            if (url == null) {
                log.error("Photo {} has no signable storage object; it is hidden from the list", r.id());
                continue;
            }
            out.add(toPhoto(r, url));
        }
        return out;
    }

    private Map<String, String> signAll(List<Row> rows) {
        if (rows.isEmpty()) return Map.of();
        try {
            return storage.sign(ObjectStorage.PROJECT_PHOTOS, rows.stream().map(Row::storagePath).toList());
        } catch (StorageException e) {
            log.error("Photo signing failed: {}", e.getMessage());
            throw ApiException.unavailable();
        }
    }

    // ------------------------------------------------------------------ admin writes

    public UploadResponse upload(LiveViewPrincipal admin, UUID projectId, LocalDate photoDate, UUID stageId, LocalTime takenAt,
                                 List<MultipartFile> files, List<String> captions, String ip) {
        rateLimiter.check("photo-upload:" + admin.id(), 60, Duration.ofMinutes(15));
        access.requireReadable(admin, projectId, ip); // 404 if the project does not exist
        if (files == null || files.isEmpty()) throw ApiException.validation("files", "Choose at least one photo.");
        if (files.size() > MAX_FILES_PER_REQUEST) throw ApiException.validation("files", "Upload at most " + MAX_FILES_PER_REQUEST + " photos at a time.");
        if (photoDate == null || photoDate.isBefore(EARLIEST)) throw ApiException.validation("photoDate", "Choose a valid date.");
        if (stageId != null && !photos.stageBelongsToProject(stageId, projectId)) throw ApiException.validation("stageId", "Choose a stage of this project.");

        List<UploadResult> results = new ArrayList<>();
        int created = 0;
        int rejected = 0;
        for (int i = 0; i < files.size(); i++) {
            MultipartFile file = files.get(i);
            String name = safeName(file.getOriginalFilename());
            String caption = i < captions.size() && captions.get(i) != null && !cleanText(captions.get(i)).isBlank()
                    ? cleanText(captions.get(i)) : "Site photo";
            UploadResult result = storeOne(admin, projectId, photoDate, stageId, takenAt, file, name, caption, ip);
            results.add(result);
            if ("CREATED".equals(result.status())) created++; else rejected++;
        }
        return new UploadResponse(created, rejected, results);
    }

    private UploadResult storeOne(LiveViewPrincipal admin, UUID projectId, LocalDate photoDate, UUID stageId, LocalTime takenAt,
                                  MultipartFile file, String name, String caption, String ip) {
        ImageUploader.Outcome out = uploader.store(ObjectStorage.PROJECT_PHOTOS, "projects/" + projectId + "/photos/" + photoDate, file);
        if ("REJECTED".equals(out.status())) {
            audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.UPLOAD_REJECTED, "photo", null, projectId,
                    Map.of("reason", out.reason(), "bytes", out.bytes()), ip));
        }
        if (!out.stored()) return new UploadResult(name, out.status(), out.reason(), null);

        UUID id;
        try {
            id = photos.insert(projectId, stageId, out.path(), caption, photoDate, takenAt, out.info().contentType(), out.bytes(), admin.id());
        } catch (RuntimeException e) {
            // the file is stored but the record failed: remove the file again so nothing is left behind
            uploader.discard(ObjectStorage.PROJECT_PHOTOS, out.path());
            log.error("Photo record insert failed", e);
            return new UploadResult(name, "FAILED", "The photo could not be saved. Please try again.", null);
        }
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PHOTO_UPLOADED, "photo", id.toString(), projectId,
                Map.of("bytes", out.bytes(), "type", out.info().contentType()), ip));
        Row row = photos.find(id).orElseThrow();
        return new UploadResult(name, "CREATED", null, toPhoto(row, null));
    }

    public Photo update(LiveViewPrincipal admin, UUID photoId, PhotoDtos.UpdateRequest r, String ip) {
        Row current = photos.find(photoId).orElseThrow(ApiException::notFound);
        if (r.photoDate().isBefore(EARLIEST)) throw ApiException.validation("photoDate", "Choose a valid date.");
        if (r.stageId() != null && !photos.stageBelongsToProject(r.stageId(), current.projectId())) {
            throw ApiException.validation("stageId", "Choose a stage of this project.");
        }
        photos.update(photoId, r.caption(), r.photoDate(), r.stageId());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PHOTO_UPDATED, "photo", photoId.toString(), current.projectId(),
                Map.of(), ip));
        return toPhoto(photos.find(photoId).orElseThrow(), null);
    }

    public void delete(LiveViewPrincipal admin, UUID photoId, String ip) {
        Row row = photos.find(photoId).orElseThrow(ApiException::notFound);
        photos.delete(photoId);
        boolean removed = storage.delete(ObjectStorage.PROJECT_PHOTOS, List.of(row.storagePath()));
        if (!removed) log.error("Photo {} was deleted but its storage object could not be removed (orphan)", photoId);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PHOTO_DELETED, "photo", photoId.toString(), row.projectId(),
                Map.of("objectRemoved", removed), ip));
    }

    // ------------------------------------------------------------------ helpers

    private static Photo toPhoto(Row r, String url) {
        return new Photo(r.id(), url, r.caption(), r.photoDate(), r.takenAt(), r.stageId(), r.stageName());
    }

    /** Removes control characters and surrounding spaces; safe for captions and for echoing file names. */
    public static String cleanText(String s) {
        return com.opalzora.liveview.common.Text.cleanLine(s);
    }

    /** Last path segment only, printable, shortened. Used for display; never as a storage name. */
    static String safeName(String original) {
        if (original == null || original.isBlank()) return "photo";
        String s = original.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        s = cleanText(s);
        if (s.isBlank()) return "photo";
        return s.length() > 100 ? s.substring(0, 100) : s;
    }
}
