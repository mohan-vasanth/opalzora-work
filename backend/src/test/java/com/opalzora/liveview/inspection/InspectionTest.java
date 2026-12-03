package com.opalzora.liveview.inspection;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import com.opalzora.liveview.support.TestHttp.FilePart;
import com.opalzora.liveview.support.TestImages;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Phase 4E — stage-wise inspections, checklists and photos. */
class InspectionTest extends IntegrationTestBase {

    private static final String BUCKET = "inspection-photos";

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private String inspectionId(String projectId, String stage) {
        return jdbc.sql("select id::text from liveview.inspections where project_id = cast(:p as uuid) and stage = cast(:s as liveview.inspection_stage)")
                .param("p", projectId).param("s", stage).query(String.class).single();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(TestHttp.Res r, String path) {
        return (List<Map<String, Object>>) r.at(path);
    }

    private static Map<String, Object> update(String status, String date) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("inspectionDate", date);
        m.put("inspectedBy", "Site engineer (test)");
        m.put("remarks", "Reviewed on site.");
        return m;
    }

    // ------------------------------------------------------------------ reading

    @Test
    void customerSeesTheirInspectionsInTheShapeTheFrontendExpects() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/inspections");
        assertThat(r.status()).isEqualTo(200);
        List<Map<String, Object>> items = list(r, "data");
        assertThat(items).extracting(m -> m.get("stage")).containsExactly("FOUNDATION", "PLUMBING");
        assertThat(items.get(0)).containsOnlyKeys("id", "stage", "status", "inspectionDate", "inspectedBy", "remarks", "checklist", "photos");
        assertThat(items.get(0)).containsEntry("status", "COMPLETED").containsEntry("inspectionDate", "2026-11-20")
                .containsEntry("inspectedBy", "Site engineer (test)").containsEntry("remarks", "Footings ready (test)");
        assertThat(items.get(1)).containsEntry("status", "UPCOMING").containsEntry("inspectionDate", null);
        assertThat(items.get(1).get("checklist")).isEqualTo(List.of());
        assertThat(items.get(1).get("photos")).isEqualTo(List.of());
    }

    @Test
    void aCustomerCanNeverReadAnotherCustomersInspections() {
        admin().post("/api/admin/projects/" + PROJECT_B1 + "/inspections", Map.of("stage", "MASONRY"));
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res r = a.get("/api/projects/" + PROJECT_B1 + "/inspections");
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.raw()).doesNotContain("MASONRY");
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/inspections").status()).isEqualTo(401);
        assertThat(list(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/inspections"), "data")).hasSize(1);
        assertThat(list(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A2 + "/inspections"), "data")).isEmpty();
    }

    // ------------------------------------------------------------------ create / update

    @Test
    void adminCreatesAMissingInspectionOncePerStage() {
        TestHttp admin = admin();
        TestHttp.Res r = admin.post("/api/admin/projects/" + PROJECT_B1 + "/inspections", Map.of("stage", "MASONRY"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.at("data.stage")).isEqualTo("MASONRY");
        assertThat(r.at("data.status")).isEqualTo("UPCOMING");
        TestHttp.Res dup = admin.post("/api/admin/projects/" + PROJECT_B1 + "/inspections", Map.of("stage", "MASONRY"));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.at("error.fieldErrors.stage")).isEqualTo("This inspection already exists for the project.");
        assertThat(admin.post("/api/admin/projects/" + PROJECT_B1 + "/inspections", Map.of("stage", "ROOFING")).status()).isEqualTo(400);
        assertThat(admin.post("/api/admin/projects/" + UUID.randomUUID() + "/inspections", Map.of("stage", "MASONRY")).status()).isEqualTo(404);
        assertThat(auditActions()).contains("INSPECTION_CREATED");
    }

    @Test
    void adminRecordsStatusDateInspectorAndNotesAndTheCustomerSeesThem() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "PLUMBING");
        TestHttp.Res r = admin.put("/api/admin/inspections/" + id, update("IN_PROGRESS", "2026-12-02"));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.status")).isEqualTo("IN_PROGRESS");
        assertThat(r.at("data.inspectionDate")).isEqualTo("2026-12-02");

        Map<String, Object> done = update("COMPLETED", "2026-12-03");
        done.put("remarks", "Pressure test passed.\u0007");
        assertThat(admin.put("/api/admin/inspections/" + id, done).at("data.remarks")).isEqualTo("Pressure test passed.");

        List<Map<String, Object>> seen = list(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/inspections"), "data");
        assertThat(seen.get(1)).containsEntry("status", "COMPLETED").containsEntry("inspectionDate", "2026-12-03").containsEntry("remarks", "Pressure test passed.");
    }

    @Test
    void completingNeedsADateAndInputIsValidated() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "PLUMBING");
        TestHttp.Res noDate = admin.put("/api/admin/inspections/" + id, update("COMPLETED", null));
        assertThat(noDate.status()).isEqualTo(400);
        assertThat(noDate.at("error.fieldErrors.inspectionDate")).isEqualTo("Record the inspection date to mark it completed.");
        assertThat(admin.put("/api/admin/inspections/" + id, update("DONE", "2026-12-02")).status()).isEqualTo(400);
        assertThat(admin.put("/api/admin/inspections/" + id, update("IN_PROGRESS", "1999-01-01")).status()).isEqualTo(400);
        Map<String, Object> longNote = update("IN_PROGRESS", "2026-12-02");
        longNote.put("remarks", "x".repeat(2001));
        assertThat(admin.put("/api/admin/inspections/" + id, longNote).status()).isEqualTo(400);
        assertThat(admin.put("/api/admin/inspections/" + UUID.randomUUID(), update("IN_PROGRESS", "2026-12-02")).status()).isEqualTo(404);
        assertThat(jdbc.sql("select status::text from liveview.inspections where id = cast(:i as uuid)").param("i", id).query(String.class).single()).isEqualTo("UPCOMING");
    }

    @Test
    void everyChangeIsRecordedAsHistoryInTheAuditLog() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "PLUMBING");
        admin.put("/api/admin/inspections/" + id, update("IN_PROGRESS", "2026-12-02"));
        admin.put("/api/admin/inspections/" + id, update("COMPLETED", "2026-12-03"));
        TestHttp.Res log = admin.get("/api/admin/audit-logs?projectId=" + PROJECT_A1 + "&limit=50");
        List<Map<String, Object>> rows = list(log, "data");
        List<Map<String, Object>> changes = rows.stream().filter(m -> "INSPECTION_UPDATED".equals(m.get("action"))).toList();
        assertThat(changes).hasSize(2);
        assertThat(changes.get(0).get("details").toString()).contains("COMPLETED").contains("IN_PROGRESS");   // newest first: IN_PROGRESS → COMPLETED
        assertThat(changes.get(1).get("details").toString()).contains("UPCOMING").contains("IN_PROGRESS");
        assertThat(changes.get(0)).containsEntry("entityId", id);
    }

    @Test
    void adminCanReadOneInspectionInDetail() {
        String id = inspectionId(PROJECT_A1, "FOUNDATION");
        TestHttp admin = admin();
        assertThat(admin.get("/api/admin/inspections/" + id).at("data.stage")).isEqualTo("FOUNDATION");
        assertThat(admin.get("/api/admin/inspections/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(signedIn("customer.a@opalzora.test").get("/api/admin/inspections/" + id).status()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ checklist

    @Test
    void checklistItemsCanBeAddedTickedAndRemoved() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "FOUNDATION");
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("item", "Footing size as per drawing");
        first.put("isCompleted", true);
        TestHttp.Res added = admin.post("/api/admin/inspections/" + id + "/checklist", first);
        assertThat(added.status()).isEqualTo(201);
        assertThat(added.at("data")).isInstanceOf(Map.class);
        assertThat(added.at("data.isCompleted")).isEqualTo(true);
        String firstId = (String) added.at("data.id");
        admin.post("/api/admin/inspections/" + id + "/checklist", Map.of("item", "Cover blocks in place"));

        List<Map<String, Object>> checklist = list(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/inspections"), "data").get(0).get("checklist") instanceof List<?> l
                ? castList(l) : List.of();
        assertThat(checklist).extracting(m -> m.get("item")).containsExactly("Footing size as per drawing", "Cover blocks in place");
        assertThat(checklist.get(0)).containsOnlyKeys("id", "item", "isCompleted", "remarks");
        assertThat(checklist.get(1)).containsEntry("isCompleted", false);

        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("item", "Footing size as per drawing");
        edit.put("isCompleted", false);
        edit.put("remarks", "Re-measure");
        assertThat(admin.put("/api/admin/checklist/" + firstId, edit).at("data.remarks")).isEqualTo("Re-measure");
        assertThat(admin.send("DELETE", "/api/admin/checklist/" + firstId, null, Map.of()).status()).isEqualTo(200);
        assertThat(admin.send("DELETE", "/api/admin/checklist/" + firstId, null, Map.of()).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/inspections/" + id + "/checklist", Map.of("item", " ")).status()).isEqualTo(400);
        assertThat(admin.post("/api/admin/inspections/" + UUID.randomUUID() + "/checklist", Map.of("item", "x")).status()).isEqualTo(404);
        assertThat(auditActions()).contains("CHECKLIST_CHANGED");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(List<?> l) {
        return (List<Map<String, Object>>) l;
    }

    // ------------------------------------------------------------------ photos

    @Test
    void inspectionPhotosAreStoredPrivatelyAndServedThroughShortLivedSignedUrls() throws Exception {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "FOUNDATION");
        byte[] bytes = TestImages.jpeg(6, 6);
        TestHttp.Res up = admin.multipart("/api/admin/inspections/" + id + "/photos", Map.of("captions", "Footing check"),
                List.of(new FilePart("files", "f.jpg", "image/jpeg", bytes), new FilePart("files", "bad.jpg", "image/jpeg", TestImages.notAnImage())));
        assertThat(up.status()).isEqualTo(200);
        assertThat(up.at("data.created")).isEqualTo(1);
        assertThat(up.at("data.rejected")).isEqualTo(1);

        List<String> keys = AUTH.storage().keysIn(BUCKET);
        assertThat(keys).hasSize(1);
        assertThat(keys.get(0)).startsWith("projects/" + PROJECT_A1 + "/inspections/" + id + "/").endsWith(".jpg");
        assertThat(AUTH.storage().keysIn("project-photos")).noneMatch(k -> k.contains("/inspections/")); // right bucket

        List<Map<String, Object>> photos = castList((List<?>) list(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/inspections"), "data").get(0).get("photos"));
        assertThat(photos).hasSize(1);
        assertThat(photos.get(0)).containsOnlyKeys("id", "url", "caption").containsEntry("caption", "Footing check");
        String url = (String) photos.get(0).get("url");
        assertThat(url).contains("/object/sign/" + BUCKET + "/").doesNotContain("/object/public/");
        HttpResponse<byte[]> served = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.body()).isEqualTo(bytes);

        AUTH.storage().advanceClock(Duration.ofSeconds(601));
        assertThat(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(400);
        assertThat(AUTH.storage().signExpiries()).containsOnly(600);
        assertThat(auditActions()).contains("INSPECTION_PHOTO_UPLOADED", "UPLOAD_REJECTED");
    }

    @Test
    void inspectionPhotoRulesAreEnforced() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "FOUNDATION");
        String url = "/api/admin/inspections/" + id + "/photos";
        assertThat(admin.multipart(url, Map.of(), List.of()).status()).isEqualTo(400);
        FilePart[] eleven = new FilePart[11];
        java.util.Arrays.fill(eleven, new FilePart("files", "m.jpg", "image/jpeg", TestImages.jpeg(2, 2)));
        assertThat(admin.multipart(url, Map.of(), List.of(eleven)).status()).isEqualTo(400);
        assertThat(admin.multipart("/api/admin/inspections/" + UUID.randomUUID() + "/photos", Map.of(), List.of(eleven[0])).status()).isEqualTo(404);
        TestHttp.Res bomb = admin.multipart(url, Map.of(), List.of(new FilePart("files", "b.png", "image/png", TestImages.pngDeclaring(50000, 50000))));
        assertThat(bomb.at("data.rejected")).isEqualTo(1);
        assertThat(AUTH.storage().keysIn(BUCKET)).isEmpty();
    }

    @Test
    void deletingAnInspectionPhotoRemovesTheRecordAndTheFile() {
        TestHttp admin = admin();
        String id = inspectionId(PROJECT_A1, "FOUNDATION");
        admin.multipart("/api/admin/inspections/" + id + "/photos", Map.of(), List.of(new FilePart("files", "f.jpg", "image/jpeg", TestImages.jpeg(2, 2))));
        String photoId = jdbc.sql("select id::text from liveview.inspection_photos").query(String.class).single();
        assertThat(signedIn("customer.a@opalzora.test").send("DELETE", "/api/admin/inspection-photos/" + photoId, null, Map.of()).status()).isEqualTo(403);
        assertThat(admin.send("DELETE", "/api/admin/inspection-photos/" + photoId, null, Map.of()).status()).isEqualTo(200);
        assertThat(AUTH.storage().keysIn(BUCKET)).isEmpty();
        assertThat(jdbc.sql("select count(*) from liveview.inspection_photos").query(Long.class).single()).isZero();
        assertThat(admin.send("DELETE", "/api/admin/inspection-photos/" + photoId, null, Map.of()).status()).isEqualTo(404);
        assertThat(auditActions()).contains("INSPECTION_PHOTO_DELETED");
    }

    // ------------------------------------------------------------------ authorization

    @Test
    void customersAndAnonymousUsersCannotChangeInspections() {
        String id = inspectionId(PROJECT_A1, "PLUMBING");
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.put("/api/admin/inspections/" + id, update("COMPLETED", "2026-12-02")).status()).isEqualTo(403);
        assertThat(a.post("/api/admin/projects/" + PROJECT_A1 + "/inspections", Map.of("stage", "MASONRY")).status()).isEqualTo(403);
        assertThat(a.post("/api/admin/inspections/" + id + "/checklist", Map.of("item", "x")).status()).isEqualTo(403);
        assertThat(a.multipart("/api/admin/inspections/" + id + "/photos", Map.of(), List.of(new FilePart("files", "f.jpg", "image/jpeg", TestImages.jpeg(2, 2)))).status()).isEqualTo(403);
        assertThat(http().put("/api/admin/inspections/" + id, update("COMPLETED", "2026-12-02")).status()).isEqualTo(401);
        assertThat(admin().withoutAutoCsrf().put("/api/admin/inspections/" + id, update("COMPLETED", "2026-12-02")).code()).isEqualTo("CSRF_INVALID");
        assertThat(jdbc.sql("select status::text from liveview.inspections where id = cast(:i as uuid)").param("i", id).query(String.class).single()).isEqualTo("UPCOMING");
        assertThat(AUTH.storage().calls()).noneMatch(c -> c.startsWith("upload:"));
    }
}
