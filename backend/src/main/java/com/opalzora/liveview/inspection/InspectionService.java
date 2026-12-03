package com.opalzora.liveview.inspection;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.Text;
import com.opalzora.liveview.inspection.InspectionDtos.ChecklistItem;
import com.opalzora.liveview.inspection.InspectionDtos.ChecklistRequest;
import com.opalzora.liveview.inspection.InspectionDtos.Inspection;
import com.opalzora.liveview.inspection.InspectionDtos.InspectionPhoto;
import com.opalzora.liveview.inspection.InspectionDtos.UpdateRequest;
import com.opalzora.liveview.inspection.InspectionDtos.UploadResponse;
import com.opalzora.liveview.inspection.InspectionDtos.UploadResult;
import com.opalzora.liveview.inspection.InspectionRepository.ChecklistRow;
import com.opalzora.liveview.inspection.InspectionRepository.PhotoRow;
import com.opalzora.liveview.inspection.InspectionRepository.Row;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import com.opalzora.liveview.storage.ImageUploader;
import com.opalzora.liveview.storage.ObjectStorage;
import com.opalzora.liveview.storage.StorageException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Inspections: one per stage per project (decision D5), created UPCOMING with the project. Customers only read.
 * Every change is written to the audit log with the project id, which is the change history until a dedicated
 * history table is approved.
 */
@Service
public class InspectionService {

    private static final Logger log = LoggerFactory.getLogger(InspectionService.class);
    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    static final int MAX_FILES_PER_REQUEST = 10;
    static final int MAX_PHOTOS_PER_INSPECTION = 30;
    static final int MAX_CHECKLIST_ITEMS = 50;

    private final InspectionRepository inspections;
    private final ProjectAccessService access;
    private final ObjectStorage storage;
    private final ImageUploader uploader;
    private final AuditService audit;
    private final RateLimiter rateLimiter;

    public InspectionService(InspectionRepository inspections, ProjectAccessService access, ObjectStorage storage, ImageUploader uploader,
                             AuditService audit, RateLimiter rateLimiter) {
        this.inspections = inspections;
        this.access = access;
        this.storage = storage;
        this.uploader = uploader;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
    }

    // ------------------------------------------------------------------ reads

    /** Customer and admin read: everything for the project's inspections, photos as 10-minute signed URLs. */
    public List<Inspection> list(LiveViewPrincipal user, UUID projectId, String ip) {
        access.requireReadable(user, projectId, ip);
        return assemble(inspections.listForProject(projectId));
    }

    public Inspection get(UUID inspectionId) {
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        return assemble(List.of(row)).get(0);
    }

    private List<Inspection> assemble(List<Row> rows) {
        List<UUID> ids = rows.stream().map(Row::id).toList();
        Map<UUID, List<ChecklistItem>> checklists = inspections.checklistRows(ids).stream()
                .collect(Collectors.groupingBy(ChecklistRow::inspectionId, LinkedHashMap::new, Collectors.mapping(ChecklistRow::item, Collectors.toList())));
        List<PhotoRow> photoRows = inspections.photos(ids);
        Map<String, String> urls = sign(photoRows);
        Map<UUID, List<InspectionPhoto>> photos = new LinkedHashMap<>();
        for (PhotoRow p : photoRows) {
            String url = urls.get(p.storagePath());
            if (url == null) {
                log.error("Inspection photo {} has no signable storage object; it is hidden", p.id());
                continue;
            }
            photos.computeIfAbsent(p.inspectionId(), k -> new ArrayList<>()).add(new InspectionPhoto(p.id(), url, p.caption()));
        }
        List<Inspection> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(new Inspection(r.id(), r.stage(), r.status(), r.inspectionDate(), r.inspectedBy(), r.remarks(),
                    checklists.getOrDefault(r.id(), List.of()), photos.getOrDefault(r.id(), List.of())));
        }
        return out;
    }

    private Map<String, String> sign(List<PhotoRow> rows) {
        if (rows.isEmpty()) return Map.of();
        try {
            return storage.sign(ObjectStorage.INSPECTION_PHOTOS, rows.stream().map(PhotoRow::storagePath).toList());
        } catch (StorageException e) {
            log.error("Inspection photo signing failed: {}", e.getMessage());
            throw ApiException.unavailable();
        }
    }

    // ------------------------------------------------------------------ admin: inspections

    /** Re-creates a missing inspection for a stage (normally all six exist from project creation). */
    public Inspection create(LiveViewPrincipal admin, UUID projectId, String stage, String ip) {
        access.requireReadable(admin, projectId, ip);
        if (inspections.exists(projectId, stage)) throw ApiException.conflict("stage", "This inspection already exists for the project.");
        UUID id = inspections.insert(projectId, stage, admin.id());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.INSPECTION_CREATED, "inspection", id.toString(), projectId,
                Map.of("stage", stage), ip));
        return get(id);
    }

    public Inspection update(LiveViewPrincipal admin, UUID inspectionId, UpdateRequest r, String ip) {
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        Map<String, String> errors = new LinkedHashMap<>();
        if (r.inspectionDate() != null && r.inspectionDate().isBefore(EARLIEST)) errors.put("inspectionDate", "Choose a valid date.");
        if ("COMPLETED".equals(r.status()) && r.inspectionDate() == null) errors.put("inspectionDate", "Record the inspection date to mark it completed.");
        if (!errors.isEmpty()) throw ApiException.validation(errors);

        inspections.update(inspectionId, r.status(), r.inspectionDate(), blankToNull(Text.cleanLine(r.inspectedBy())), blankToNull(Text.clean(r.remarks())), admin.id());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.INSPECTION_UPDATED, "inspection", inspectionId.toString(), row.projectId(),
                Map.of("stage", row.stage(), "from", row.status(), "to", r.status()), ip));
        return get(inspectionId);
    }

    // ------------------------------------------------------------------ admin: checklist

    public ChecklistItem addChecklist(LiveViewPrincipal admin, UUID inspectionId, ChecklistRequest r, String ip) {
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        String item = Text.cleanLine(r.item());
        if (item.isBlank()) throw ApiException.validation("item", "Enter the checklist item.");
        if (inspections.checklistCount(inspectionId) >= MAX_CHECKLIST_ITEMS) throw ApiException.validation("item", "A checklist can have at most " + MAX_CHECKLIST_ITEMS + " items.");
        UUID id = inspections.insertChecklist(inspectionId, item, Boolean.TRUE.equals(r.isCompleted()), blankToNull(Text.cleanLine(r.remarks())));
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CHECKLIST_CHANGED, "inspection", inspectionId.toString(), row.projectId(),
                Map.of("change", "added", "checklistId", id.toString()), ip));
        return inspections.findChecklist(id).orElseThrow();
    }

    public ChecklistItem updateChecklist(LiveViewPrincipal admin, UUID checklistId, ChecklistRequest r, String ip) {
        UUID inspectionId = inspections.checklistOwner(checklistId).orElseThrow(ApiException::notFound);
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        String item = Text.cleanLine(r.item());
        if (item.isBlank()) throw ApiException.validation("item", "Enter the checklist item.");
        inspections.updateChecklist(checklistId, item, Boolean.TRUE.equals(r.isCompleted()), blankToNull(Text.cleanLine(r.remarks())));
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CHECKLIST_CHANGED, "inspection", inspectionId.toString(), row.projectId(),
                Map.of("change", "updated", "checklistId", checklistId.toString(), "completed", Boolean.TRUE.equals(r.isCompleted())), ip));
        return inspections.findChecklist(checklistId).orElseThrow();
    }

    public void deleteChecklist(LiveViewPrincipal admin, UUID checklistId, String ip) {
        UUID inspectionId = inspections.checklistOwner(checklistId).orElseThrow(ApiException::notFound);
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        inspections.deleteChecklist(checklistId);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CHECKLIST_CHANGED, "inspection", inspectionId.toString(), row.projectId(),
                Map.of("change", "deleted", "checklistId", checklistId.toString()), ip));
    }

    // ------------------------------------------------------------------ admin: photos

    public UploadResponse uploadPhotos(LiveViewPrincipal admin, UUID inspectionId, List<MultipartFile> files, List<String> captions, String ip) {
        rateLimiter.check("photo-upload:" + admin.id(), 60, Duration.ofMinutes(15));
        Row row = inspections.find(inspectionId).orElseThrow(ApiException::notFound);
        if (files == null || files.isEmpty()) throw ApiException.validation("files", "Choose at least one photo.");
        if (files.size() > MAX_FILES_PER_REQUEST) throw ApiException.validation("files", "Upload at most " + MAX_FILES_PER_REQUEST + " photos at a time.");
        if (inspections.photoCount(inspectionId) + files.size() > MAX_PHOTOS_PER_INSPECTION) {
            throw ApiException.validation("files", "An inspection can have at most " + MAX_PHOTOS_PER_INSPECTION + " photos.");
        }

        List<UploadResult> results = new ArrayList<>();
        int created = 0;
        for (int i = 0; i < files.size(); i++) {
            MultipartFile file = files.get(i);
            String name = safeName(file.getOriginalFilename());
            String caption = i < captions.size() && captions.get(i) != null && !Text.cleanLine(captions.get(i)).isBlank()
                    ? Text.cleanLine(captions.get(i)) : null;
            if (caption != null && caption.length() > 200) caption = caption.substring(0, 200);
            UploadResult result = storeOne(admin, row, file, name, caption, ip);
            results.add(result);
            if ("CREATED".equals(result.status())) created++;
        }
        return new UploadResponse(created, results.size() - created, results);
    }

    private UploadResult storeOne(LiveViewPrincipal admin, Row row, MultipartFile file, String name, String caption, String ip) {
        ImageUploader.Outcome out = uploader.store(ObjectStorage.INSPECTION_PHOTOS,
                "projects/" + row.projectId() + "/inspections/" + row.id(), file);
        if ("REJECTED".equals(out.status())) {
            audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.UPLOAD_REJECTED, "inspection_photo", null, row.projectId(),
                    Map.of("reason", out.reason(), "bytes", out.bytes()), ip));
        }
        if (!out.stored()) return new UploadResult(name, out.status(), out.reason(), null);
        UUID id;
        try {
            id = inspections.insertPhoto(row.id(), out.path(), caption, out.info().contentType(), out.bytes(), admin.id());
        } catch (RuntimeException e) {
            uploader.discard(ObjectStorage.INSPECTION_PHOTOS, out.path());
            log.error("Inspection photo record insert failed", e);
            return new UploadResult(name, "FAILED", "The photo could not be saved. Please try again.", null);
        }
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.INSPECTION_PHOTO_UPLOADED, "inspection", row.id().toString(), row.projectId(),
                Map.of("photoId", id.toString(), "bytes", out.bytes()), ip));
        return new UploadResult(name, "CREATED", null, new InspectionPhoto(id, null, caption));
    }

    public void deletePhoto(LiveViewPrincipal admin, UUID photoId, String ip) {
        PhotoRow photo = inspections.photo(photoId).orElseThrow(ApiException::notFound);
        Row row = inspections.find(photo.inspectionId()).orElseThrow(ApiException::notFound);
        inspections.deletePhoto(photoId);
        boolean removed = storage.delete(ObjectStorage.INSPECTION_PHOTOS, List.of(photo.storagePath()));
        if (!removed) log.error("Inspection photo {} was deleted but its storage object could not be removed (orphan)", photoId);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.INSPECTION_PHOTO_DELETED, "inspection", row.id().toString(), row.projectId(),
                Map.of("photoId", photoId.toString(), "objectRemoved", removed), ip));
    }

    // ------------------------------------------------------------------ helpers

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String safeName(String original) {
        if (original == null || original.isBlank()) return "photo";
        String s = original.replace('\\', '/');
        s = Text.cleanLine(s.substring(s.lastIndexOf('/') + 1));
        if (s.isBlank()) return "photo";
        return s.length() > 100 ? s.substring(0, 100) : s;
    }
}
