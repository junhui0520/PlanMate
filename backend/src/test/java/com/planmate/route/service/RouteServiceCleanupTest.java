package com.planmate.route.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.client.RouteApiClient;
import com.planmate.route.repository.RouteSegmentRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** RTE-02-01 만료된 구간 정리: 받은 시각 기준으로 지우고 지운 행 수를 돌려준다 */
class RouteServiceCleanupTest {

    @Test
    void 받은_시각보다_먼저_만료된_구간을_지운다() {
        RouteSegmentRepository repository = mock(RouteSegmentRepository.class);
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 20);
        given(repository.deleteExpiredBefore(now)).willReturn(7);
        RouteService service = new RouteService(repository, mock(RouteApiClient.class),
                mock(ApiCallLogRepository.class), mock(SyncService.class), mock(TripAccessChecker.class),
                JsonMapper.builder().build());

        int deleted = service.deleteExpiredSegments(now);

        assertThat(deleted).isEqualTo(7);
        verify(repository).deleteExpiredBefore(now);
        service.destroy();
    }
}
