package com.opalzora.liveview.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.opalzora.liveview.common.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Unit test: the controller only wraps the repository's numbers; it adds no data and allows no caching. */
class AdminDashboardControllerTest {

    private final DashboardRepository repository = mock(DashboardRepository.class);
    private final AdminDashboardController controller = new AdminDashboardController(repository);

    @Test
    void wrapsTheRepositoryNumbersUnchangedAndForbidsCaching() {
        when(repository.summary()).thenReturn(new DashboardSummary(12, 7, 5, 9));
        MockHttpServletResponse res = new MockHttpServletResponse();

        ApiResponse<DashboardSummary> body = controller.summary(res);

        assertThat(body.success()).isTrue();
        assertThat(body.error()).isNull();
        assertThat(body.data()).isEqualTo(new DashboardSummary(12, 7, 5, 9));
        assertThat(res.getHeader("Cache-Control")).isEqualTo("no-store");
        verify(repository).summary();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void theRecordHoldsExactlyTheFourAgreedTotals() {
        assertThat(DashboardSummary.class.getRecordComponents())
                .extracting(c -> c.getName())
                .containsExactly("totalPhotos", "totalReports", "pendingInspections", "completedInspections");
    }
}
