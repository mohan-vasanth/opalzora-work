package com.opalzora.liveview.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectIsolationTest extends IntegrationTestBase {

    @SuppressWarnings("unchecked")
    private static List<String> ids(TestHttp.Res r) {
        return ((List<Map<String, Object>>) r.at("data")).stream().map(m -> (String) m.get("id")).toList();
    }

    @Test
    void eachCustomerListsOnlyTheirOwnProjects_adminListsAll() {
        assertThat(ids(signedIn("customer.a@opalzora.test").get("/api/projects"))).containsExactlyInAnyOrder(PROJECT_A1, PROJECT_A2);
        assertThat(ids(signedIn("customer.b@opalzora.test").get("/api/projects"))).containsExactly(PROJECT_B1);
        assertThat(ids(signedIn("admin@opalzora.test").get("/api/projects"))).containsExactlyInAnyOrder(PROJECT_A1, PROJECT_A2, PROJECT_B1);
    }

    @Test
    void customerACannotReachCustomerBsProjectByChangingTheId() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res notFoundAtAll = a.get("/api/projects/" + UUID.randomUUID());
        for (String suffix : List.of("", "/summary", "/stages")) {
            TestHttp.Res r = a.get("/api/projects/" + PROJECT_B1 + suffix);
            assertThat(r.status()).as(suffix).isEqualTo(404);
            assertThat(r.code()).isEqualTo("NOT_FOUND");
            // indistinguishable from a project that does not exist
            assertThat(r.at("error.message")).isEqualTo(notFoundAtAll.at("error.message"));
            assertThat(r.raw()).doesNotContain("B House", "Customer B");
        }
        assertThat(auditActions()).contains("PROJECT_ACCESS_DENIED");
    }

    @Test
    void malformedIdsAreTreatedAsNotFound() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        for (String id : List.of("abc", "1%20or%201=1", "..%2F..%2Fadmin")) {
            TestHttp.Res r = a.get("/api/projects/" + id);
            assertThat(r.status()).as(id).isIn(400, 404);
            assertThat(r.raw()).doesNotContain("Exception", "SQL");
        }
    }

    @Test
    void customerSeesFullDetailsOfOwnProject() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.project.projectName")).isEqualTo("A Residence (test)");
        assertThat(r.at("data.project.customerName")).isEqualTo("Customer A (test)");
        assertThat(r.at("data.project.viewingHours.start")).isEqualTo("09:00");
        assertThat(r.at("data.project.viewingHours.timezone")).isEqualTo("Asia/Kolkata");
        assertThat(r.at("data.project.startDate")).isEqualTo("2026-10-18");
        assertThat((List<?>) r.at("data.stages")).hasSize(5);
        assertThat(r.at("data.latestReport.number")).isEqualTo(2);
        assertThat(r.at("data.latestReport.progressPercentage")).isEqualTo(24);
        assertThat(r.at("data.latestPhotoDay.count")).isEqualTo(2);
        assertThat(r.at("data.latestPhotoDay.firstCaption")).isEqualTo("Plinth masonry (test)");
        assertThat(r.at("data.latestInspection.stage")).isEqualTo("FOUNDATION");
        assertThat(r.at("data.contact.phone")).isEqualTo("93630 55707");
        assertThat(r.json()).containsKey("data");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.at("data");
        assertThat(data).containsKeys("cameraStatus", "previewPhoto"); // present as null until Phases 5–6
    }

    @Test
    void emptyProjectReturnsEmptyCollectionsNotErrors() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A2 + "/summary");
        assertThat(r.status()).isEqualTo(200);
        assertThat((List<?>) r.at("data.stages")).isEmpty();
        assertThat(r.at("data.latestReport")).isNull();
        assertThat(r.at("data.latestPhotoDay")).isNull();
    }

    @Test
    void adminCanOpenAnyProject() {
        TestHttp admin = signedIn("admin@opalzora.test");
        assertThat(admin.get("/api/projects/" + PROJECT_B1).at("data.projectName")).isEqualTo("B House (test)");
        assertThat(admin.get("/api/projects/" + PROJECT_A1 + "/stages").status()).isEqualTo(200);
    }

    @Test
    void reassigningAProjectMovesAccessImmediately() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp b = signedIn("customer.b@opalzora.test");
        jdbc.sql("update liveview.projects set customer_id = '00000000-0000-4000-8000-000000000003' where id = cast(:id as uuid)")
                .param("id", PROJECT_A2).update();
        assertThat(a.get("/api/projects/" + PROJECT_A2).status()).isEqualTo(404);
        assertThat(b.get("/api/projects/" + PROJECT_A2).status()).isEqualTo(200);
    }
}
