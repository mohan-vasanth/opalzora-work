package com.opalzora.liveview.photo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.opalzora.liveview.support.FakeSupabaseStorage;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import com.opalzora.liveview.support.TestHttp.FilePart;
import com.opalzora.liveview.support.TestImages;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Phase 4C — project photos: uploads, validation, private storage, signed URLs, isolation. */
class PhotoTest extends IntegrationTestBase {

    private static final String BUCKET = "project-photos";

    @MockitoSpyBean
    PhotoRepository repository;

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private FakeSupabaseStorage storage() {
        return AUTH.storage();
    }

    private static FilePart jpeg(String name) {
        return new FilePart("files", name, "image/jpeg", TestImages.jpeg(8, 6));
    }

    private static Map<String, String> fields(String date) {
        return Map.of("photoDate", date);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(TestHttp.Res r) {
        return (List<Map<String, Object>>) r.at("data.results");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> photos(TestHttp.Res r) {
        return (List<Map<String, Object>>) r.at("data");
    }

    private static HttpResponse<byte[]> fetch(String url) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private long dbPhotoCount(String projectId) {
        return jdbc.sql("select count(*) from liveview.project_photos where project_id = cast(:p as uuid)").param("p", projectId).query(Long.class).single();
    }

    // ------------------------------------------------------------------ valid uploads

    @Test
    void adminUploadsJpegPngAndWebpAndTheyAreStoredPrivatelyUnderServerChosenPaths() {
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos",
                Map.of("photoDate", "2026-12-02", "takenAt", "10:30", "captions", "Column reinforcement"),
                List.of(jpeg("a.jpg"), new FilePart("files", "b.png", "image/png", TestImages.png(4, 4)),
                        new FilePart("files", "c.webp", "image/webp", TestImages.webp())));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.created")).isEqualTo(3);
        assertThat(r.at("data.rejected")).isEqualTo(0);
        assertThat(results(r)).extracting(m -> m.get("status")).containsOnly("CREATED");
        assertThat(results(r).get(0)).containsEntry("fileName", "a.jpg");

        List<String> keys = storage().keysIn(BUCKET);
        String prefix = "projects/" + PROJECT_B1 + "/photos/2026-12-02/";
        List<String> mine = keys.stream().filter(k -> k.startsWith(prefix)).toList();
        assertThat(mine).hasSize(3);
        assertThat(mine).allMatch(k -> k.matches(".*/[0-9a-f-]{36}\\.(jpg|png|webp)"));
        assertThat(mine.stream().map(k -> k.substring(k.lastIndexOf('.') + 1)).toList()).containsExactlyInAnyOrder("jpg", "png", "webp");

        List<Map<String, Object>> rows = jdbc.sql("select caption, content_type, size_bytes, photo_date::text as d, taken_at::text as t from liveview.project_photos where project_id = cast(:p as uuid) order by created_at")
                .param("p", PROJECT_B1).query().listOfRows();
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry("caption", "Column reinforcement").containsEntry("content_type", "image/jpeg").containsEntry("d", "2026-12-02");
        assertThat(rows.get(1)).containsEntry("caption", "Site photo"); // no caption supplied → default
        assertThat((String) rows.get(0).get("t")).startsWith("10:30");
        assertThat(auditActions()).contains("PHOTO_UPLOADED");
    }

    @Test
    void theCustomerSeesTheirPhotosWithShortLivedSignedUrlsThatReallyServeTheFile() throws Exception {
        TestHttp admin = admin();
        byte[] original = TestImages.jpeg(8, 6);
        admin.multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", Map.of("photoDate", "2026-12-02", "captions", "Plastering"),
                List.of(new FilePart("files", "p.jpg", "image/jpeg", original)));

        TestHttp.Res list = signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/photos?date=2026-12-02");
        assertThat(list.status()).isEqualTo(200);
        assertThat(photos(list)).hasSize(1);
        Map<String, Object> photo = photos(list).get(0);
        assertThat(photo).containsKeys("id", "url", "caption", "photoDate", "takenAt", "stageId", "stageName"); // the frontend's Photo shape
        assertThat(photo).containsEntry("caption", "Plastering").containsEntry("photoDate", "2026-12-02");

        String url = (String) photo.get("url");
        assertThat(url).startsWith(AUTH.baseUrl() + "/storage/v1/object/sign/" + BUCKET + "/projects/" + PROJECT_B1 + "/photos/").contains("?token=");
        assertThat(url).doesNotContain("/object/public/");
        HttpResponse<byte[]> served = fetch(url);
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.body()).isEqualTo(original);
        assertThat(storage().signExpiries()).containsOnly(600); // 10 minutes
    }

    @Test
    void signedUrlsStopWorkingAfterTenMinutes() throws Exception {
        admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("x.jpg")));
        String url = (String) photos(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/photos")).get(0).get("url");

        assertThat(fetch(url).statusCode()).isEqualTo(200);
        storage().advanceClock(Duration.ofSeconds(599));
        assertThat(fetch(url).statusCode()).isEqualTo(200);
        storage().advanceClock(Duration.ofSeconds(2)); // 601 s after signing
        assertThat(fetch(url).statusCode()).isEqualTo(400);
        // the same photo can be signed again afterwards by someone who is still authorised
        String again = (String) photos(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/photos")).get(0).get("url");
        assertThat(fetch(again).statusCode()).isEqualTo(200);
    }

    @Test
    void thereIsNoPublicWayToReadAPhoto() throws Exception {
        admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("x.jpg")));
        String path = storage().keysIn(BUCKET).stream().filter(k -> k.contains(PROJECT_B1)).findFirst().orElseThrow();
        assertThat(fetch(AUTH.baseUrl() + "/storage/v1/object/public/" + BUCKET + "/" + path).statusCode()).isEqualTo(400);
        assertThat(fetch(AUTH.baseUrl() + "/storage/v1/object/" + BUCKET + "/" + path).statusCode()).isEqualTo(401);
        assertThat(fetch(AUTH.baseUrl() + "/storage/v1/object/sign/" + BUCKET + "/" + path + "?token=guess").statusCode()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ validation

    @Test
    void filesAreCheckedByTheirRealSignatureNotByNameOrDeclaredType() {
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(
                new FilePart("files", "script.jpg", "image/jpeg", TestImages.notAnImage()),               // text dressed as a JPEG
                new FilePart("files", "mismatch.jpg", "image/jpeg", TestImages.png(2, 2)),                // PNG declared as JPEG
                new FilePart("files", "animation.gif", "image/gif", "GIF89a\u0001\u0000\u0001\u0000".getBytes()),
                new FilePart("files", "vector.svg", "image/svg+xml", "<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes()),
                new FilePart("files", "doc.pdf", "application/pdf", "%PDF-1.4 test".getBytes()),
                new FilePart("files", "empty.jpg", "image/jpeg", new byte[0]),
                new FilePart("files", "good.jpg", "image/jpeg", TestImages.jpeg(3, 3))));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.created")).isEqualTo(1);
        assertThat(r.at("data.rejected")).isEqualTo(6);
        List<Map<String, Object>> res = results(r);
        assertThat(res.get(0)).containsEntry("status", "REJECTED").containsEntry("reason", "Only JPEG, PNG and WebP images are accepted.");
        assertThat(res.get(1)).containsEntry("status", "REJECTED").containsEntry("reason", "The file type does not match its contents.");
        assertThat(res.get(2)).containsEntry("status", "REJECTED");
        assertThat(res.get(3)).containsEntry("status", "REJECTED");
        assertThat(res.get(4)).containsEntry("status", "REJECTED");
        assertThat(res.get(5)).containsEntry("status", "REJECTED");
        assertThat(res.get(6)).containsEntry("status", "CREATED");
        assertThat(storage().keysIn(BUCKET).stream().filter(k -> k.contains(PROJECT_B1))).hasSize(1); // only the good one was stored
        assertThat(dbPhotoCount(PROJECT_B1)).isEqualTo(1);
        assertThat(auditActions()).contains("UPLOAD_REJECTED");
    }

    @Test
    void imagesWithAbsurdDimensionsAreRejectedWithoutBeingDecoded() {
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(
                new FilePart("files", "bomb.jpg", "image/jpeg", TestImages.jpegDeclaring(60000, 60000)),
                new FilePart("files", "bomb.png", "image/png", TestImages.pngDeclaring(40000, 40000))));
        assertThat(results(r)).extracting(m -> m.get("reason")).containsOnly("The image dimensions are too large.");
        assertThat(storage().keysIn(BUCKET).stream().filter(k -> k.contains(PROJECT_B1))).isEmpty();
    }

    @Test
    void theTenMegabyteLimitIsEnforced() {
        byte[] atLimit = Arrays.copyOf(TestImages.png(2, 2), 10 * 1024 * 1024);          // a valid PNG header padded to exactly 10 MB
        byte[] overLimit = Arrays.copyOf(TestImages.png(2, 2), 10 * 1024 * 1024 + 1);
        TestHttp admin = admin();

        TestHttp.Res ok = admin.multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"),
                List.of(new FilePart("files", "exactly10mb.png", "image/png", atLimit)));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.at("data.created")).isEqualTo(1);

        long storedBefore = storage().keysIn(BUCKET).size();
        TestHttp.Res tooBig = admin.multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"),
                List.of(new FilePart("files", "big.png", "image/png", overLimit)));
        assertThat(tooBig.status()).isEqualTo(413);
        assertThat(tooBig.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(storage().keysIn(BUCKET)).hasSize((int) storedBefore);
        assertThat(dbPhotoCount(PROJECT_B1)).isEqualTo(1);
    }

    @Test
    void aMaliciousFileNameCannotChangeWhereTheFileIsStored() {
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"),
                List.of(new FilePart("files", "../../../" + PROJECT_A1 + "/photos/evil.jpg", "image/jpeg", TestImages.jpeg(2, 2))));
        assertThat(r.at("data.created")).isEqualTo(1);
        assertThat(results(r).get(0).get("fileName")).isEqualTo("evil.jpg"); // only the last segment is echoed, as text
        assertThat(storage().keysIn(BUCKET)).noneMatch(k -> k.contains("evil") || k.contains(".."));
        assertThat(storage().keysIn(BUCKET).stream().filter(k -> k.contains("2026-12-02")))
                .allMatch(k -> k.startsWith("projects/" + PROJECT_B1 + "/photos/2026-12-02/"));
        assertThat(dbPhotoCount(PROJECT_A1)).isEqualTo(2); // project A untouched (the two seeded photos)
    }

    @Test
    void requestRulesAreChecked() {
        TestHttp admin = admin();
        String url = "/api/admin/projects/" + PROJECT_B1 + "/photos";
        assertThat(admin.multipart(url, fields("2026-12-02"), List.of()).status()).isEqualTo(400);                       // no files
        FilePart[] many = new FilePart[11];
        Arrays.fill(many, jpeg("m.jpg"));
        TestHttp.Res tooMany = admin.multipart(url, fields("2026-12-02"), List.of(many));
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(tooMany.at("error.fieldErrors.files")).isEqualTo("Upload at most 10 photos at a time.");
        assertThat(admin.multipart(url, fields("1999-01-01"), List.of(jpeg("a.jpg"))).status()).isEqualTo(400);        // absurd date
        assertThat(admin.multipart(url, fields("not-a-date"), List.of(jpeg("a.jpg"))).status()).isEqualTo(400);
        assertThat(admin.multipart("/api/admin/projects/" + UUID.randomUUID() + "/photos", fields("2026-12-02"), List.of(jpeg("a.jpg"))).status()).isEqualTo(404);
        assertThat(storage().keysIn(BUCKET).stream().filter(k -> k.contains(PROJECT_B1))).isEmpty();
    }

    @Test
    void aStageFromAnotherProjectIsRefused() {
        String foreignStage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) limit 1").param("p", PROJECT_A1).query(String.class).single();
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", Map.of("photoDate", "2026-12-02", "stageId", foreignStage), List.of(jpeg("a.jpg")));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.at("error.fieldErrors.stageId")).isEqualTo("Choose a stage of this project.");
        assertThat(dbPhotoCount(PROJECT_B1)).isZero();
    }

    // ------------------------------------------------------------------ authorization

    @Test
    void onlyAdminsMayUploadChangeOrDeletePhotos() {
        String photoId = jdbc.sql("select id::text from liveview.project_photos limit 1").query(String.class).single();
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.multipart("/api/admin/projects/" + PROJECT_A1 + "/photos", fields("2026-12-02"), List.of(jpeg("a.jpg"))).status()).isEqualTo(403);
        assertThat(a.put("/api/admin/photos/" + photoId, Map.of("caption", "x", "photoDate", "2026-12-01")).status()).isEqualTo(403);
        assertThat(a.send("DELETE", "/api/admin/photos/" + photoId, null, Map.of()).status()).isEqualTo(403);
        assertThat(http().multipart("/api/admin/projects/" + PROJECT_A1 + "/photos", fields("2026-12-02"), List.of(jpeg("a.jpg")), true).status()).isEqualTo(401); // anonymous, valid CSRF
        assertThat(http().multipart("/api/admin/projects/" + PROJECT_A1 + "/photos", fields("2026-12-02"), List.of(jpeg("a.jpg")), false).status()).isEqualTo(403); // anonymous, no CSRF
        assertThat(dbPhotoCount(PROJECT_A1)).isEqualTo(2);
        assertThat(storage().calls()).noneMatch(c -> c.startsWith("upload:"));
    }

    @Test
    void uploadsNeedCsrf() {
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("a.jpg")), false);
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CSRF_INVALID");
        assertThat(storage().calls()).noneMatch(c -> c.startsWith("upload:"));
    }

    @Test
    void aCustomerCanNeverSeeAnotherCustomersPhotos() {
        admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("b.jpg")));
        TestHttp a = signedIn("customer.a@opalzora.test");
        for (String suffix : List.of("/photos", "/photos?date=2026-12-02", "/photo-dates")) {
            TestHttp.Res r = a.get("/api/projects/" + PROJECT_B1 + suffix);
            assertThat(r.status()).as(suffix).isEqualTo(404);
            assertThat(r.raw()).doesNotContain("/object/sign/");
        }
        assertThat(http().get("/api/projects/" + PROJECT_B1 + "/photos").status()).isEqualTo(401);
        // and A sees only A's own two photos
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos"))).hasSize(2);
    }

    @Test
    void forgedFilterValuesCannotWidenTheResult() {
        admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("b.jpg")));
        TestHttp a = signedIn("customer.a@opalzora.test");
        String bStage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) limit 1").param("p", PROJECT_B1).query(String.class).single();
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos?stageId=" + bStage))).isEmpty(); // a foreign stage id matches nothing
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/photos?date=garbage").status()).isEqualTo(400);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/photos?stageId=garbage").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ reading, filtering, editing, deleting

    @Test
    void datesAreListedNewestFirstAndPhotosFilterByDateAndStage() {
        TestHttp admin = admin();
        String stage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) and position = 2").param("p", PROJECT_A1).query(String.class).single();
        admin.multipart("/api/admin/projects/" + PROJECT_A1 + "/photos", Map.of("photoDate", "2026-12-02", "stageId", stage, "captions", "Today"), List.of(jpeg("t.jpg")));

        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/photo-dates").at("data")).isEqualTo(List.of("2026-12-02", "2026-12-01"));
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos?date=2026-12-02"))).hasSize(1);
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos?date=2026-12-01"))).hasSize(2);
        List<Map<String, Object>> byStage = photos(a.get("/api/projects/" + PROJECT_A1 + "/photos?stageId=" + stage));
        assertThat(byStage).hasSize(1);
        assertThat(byStage.get(0)).containsEntry("stageName", "Plinth & floor base").containsEntry("caption", "Today");
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos"))).hasSize(3);
    }

    @Test
    void adminCanChangeACaptionDateAndStageButOnlyToAStageOfTheSameProject() {
        TestHttp admin = admin();
        String photoId = jdbc.sql("select id::text from liveview.project_photos limit 1").query(String.class).single();
        String ownStage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) and position = 1").param("p", PROJECT_A1).query(String.class).single();
        String foreignStage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) limit 1").param("p", PROJECT_B1).query(String.class).single();

        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("caption", "  Footing check\u0007 ");
        body.put("photoDate", "2026-11-30");
        body.put("stageId", ownStage);
        TestHttp.Res r = admin.put("/api/admin/photos/" + photoId, body);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.caption")).isEqualTo("Footing check"); // control characters and padding removed
        assertThat(r.at("data.stageName")).isEqualTo("Foundation");
        assertThat(r.at("data.photoDate")).isEqualTo("2026-11-30");

        body.put("stageId", foreignStage);
        assertThat(admin.put("/api/admin/photos/" + photoId, body).status()).isEqualTo(400);
        assertThat(admin.put("/api/admin/photos/" + UUID.randomUUID(), body).status()).isEqualTo(404);
        body.put("caption", " ");
        assertThat(admin.put("/api/admin/photos/" + photoId, body).status()).isEqualTo(400);
        assertThat(auditActions()).contains("PHOTO_UPDATED");
    }

    @Test
    void deletingAPhotoRemovesTheRecordAndTheStoredFile() {
        TestHttp admin = admin();
        admin.multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("d.jpg")));
        String id = jdbc.sql("select id::text from liveview.project_photos where project_id = cast(:p as uuid)").param("p", PROJECT_B1).query(String.class).single();
        String path = jdbc.sql("select storage_path from liveview.project_photos where id = cast(:i as uuid)").param("i", id).query(String.class).single();
        assertThat(storage().has(BUCKET, path)).isTrue();

        assertThat(signedIn("customer.b@opalzora.test").send("DELETE", "/api/admin/photos/" + id, null, Map.of()).status()).isEqualTo(403);
        assertThat(admin.send("DELETE", "/api/admin/photos/" + id, null, Map.of()).status()).isEqualTo(200);
        assertThat(storage().has(BUCKET, path)).isFalse();
        assertThat(dbPhotoCount(PROJECT_B1)).isZero();
        assertThat(admin.send("DELETE", "/api/admin/photos/" + id, null, Map.of()).status()).isEqualTo(404);
        assertThat(photos(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/photos"))).isEmpty();
        assertThat(auditActions()).contains("PHOTO_DELETED");
    }

    // ------------------------------------------------------------------ failure handling

    @Test
    void aStorageFailureStoresNothingAndTheOtherFilesStillWork() {
        storage().failNextUpload();
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("first.jpg"), jpeg("second.jpg")));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.created")).isEqualTo(1);
        assertThat(results(r).get(0)).containsEntry("status", "FAILED").containsEntry("reason", "The photo could not be stored. Please try again.");
        assertThat(results(r).get(1)).containsEntry("status", "CREATED");
        assertThat(dbPhotoCount(PROJECT_B1)).isEqualTo(1);
        assertThat(r.raw()).doesNotContain("storage error");
    }

    @Test
    void aDatabaseFailureAfterTheUploadRemovesTheStoredFileAgain() {
        doThrow(new DataAccessResourceFailureException("simulated failure (test)")).when(repository)
                .insert(any(), any(), any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        TestHttp.Res r = admin().multipart("/api/admin/projects/" + PROJECT_B1 + "/photos", fields("2026-12-02"), List.of(jpeg("orphan.jpg")));
        assertThat(results(r).get(0)).containsEntry("status", "FAILED");
        assertThat(storage().keysIn(BUCKET).stream().filter(k -> k.contains(PROJECT_B1))).isEmpty(); // no orphan file left
        assertThat(storage().calls()).anyMatch(c -> c.startsWith("delete:project-photos"));
        assertThat(dbPhotoCount(PROJECT_B1)).isZero();
    }

    @Test
    void listingFailsCleanlyWhenStorageIsDown() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        storage().setUnavailable(true);
        TestHttp.Res r = a.get("/api/projects/" + PROJECT_A1 + "/photos");
        storage().setUnavailable(false);
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(r.raw()).doesNotContain("127.0.0.1", "unavailable\"", "Exception");
    }

    @Test
    void aPhotoWhoseFileWentMissingIsHiddenInsteadOfShownBroken() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(photos(a.get("/api/projects/" + PROJECT_A1 + "/photos"))).hasSize(2);
        storage().remove(BUCKET, "projects/a/photos/2026-12-01/1.jpg"); // the record stays in the database
        List<Map<String, Object>> list = photos(a.get("/api/projects/" + PROJECT_A1 + "/photos"));
        assertThat(list).hasSize(1);
        assertThat(dbPhotoCount(PROJECT_A1)).isEqualTo(2);
    }
}
