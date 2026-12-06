package com.planmate.schedule.service;

import com.planmate.schedule.dto.ShareBlockingWarning;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.repository.VisitRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * 커뮤니티 공유를 막는 경고(겹침 5분 초과·자정 넘김) 확인. 기준은 화면 dayWarnings와 같다.
 */
@ExtendWith(MockitoExtension.class)
class ScheduleWarningServiceTest {

    private static final Long TRIP_ID = 12L;

    @Mock
    private VisitRepository visitRepository;

    @InjectMocks
    private ScheduleWarningService scheduleWarningService;

    @Test
    void 겹침이_5분이면_경고가_아니다() {
        // A 10:00~11:00, B 10:55 시작 -> 5분 겹침
        givenVisits(visit(1, "10:00", 60), visit(1, "10:55", 30));

        assertThat(result().blocked()).isFalse();
    }

    @Test
    void 겹침이_10분이면_막는다() {
        // A 10:00~11:00, B 10:50 시작 -> 10분 겹침 (시간이 5분 단위라 5분 다음은 10분)
        givenVisits(visit(1, "10:00", 60), visit(1, "10:50", 30));

        ShareBlockingWarning result = result();
        assertThat(result.blocked()).isTrue();
        assertThat(result.dayNos()).containsExactly(1);
    }

    @Test
    void 끝과_시작이_딱_붙으면_겹침이_아니다() {
        givenVisits(visit(1, "10:00", 60), visit(1, "11:00", 30));

        assertThat(result().blocked()).isFalse();
    }

    @Test
    void 바로_다음이_아닌_항목과_겹쳐도_찾는다() {
        // A 09:00~13:00(긴 체류) 안에 B·C가 들어감
        givenVisits(visit(1, "09:00", 240), visit(1, "10:00", 30), visit(1, "12:00", 30));

        assertThat(result().dayNos()).containsExactly(1);
    }

    @Test
    void 종료시각이_자정을_넘으면_막는다() {
        givenVisits(visit(2, "23:30", 60));

        assertThat(result().dayNos()).containsExactly(2);
    }

    @Test
    void 종료시각이_딱_자정이면_넘김이_아니다() {
        givenVisits(visit(2, "23:00", 60));

        assertThat(result().blocked()).isFalse();
    }

    @Test
    void 다른_날끼리는_겹침을_보지_않고_경고가_있는_일차만_작은_순으로_돌려준다() {
        givenVisits(
                visit(1, "10:00", 60),
                visit(2, "10:00", 60), visit(2, "10:30", 60), // 2일차 겹침
                visit(3, "10:30", 60),                         // 1일차와 시간이 겹쳐도 다른 날
                visit(4, "23:00", 120));                       // 4일차 자정 넘김

        ShareBlockingWarning result = result();
        assertThat(result.blocked()).isTrue();
        assertThat(result.dayNos()).containsExactly(2, 4);
    }

    @Test
    void 방문이_없으면_막지_않는다() {
        givenVisits();

        ShareBlockingWarning result = result();
        assertThat(result.blocked()).isFalse();
        assertThat(result.dayNos()).isEmpty();
    }

    @Test
    void 읽기만_한다() throws NoSuchMethodException {
        Transactional tx = ScheduleWarningService.class.getMethod("findShareBlockingWarning", Long.class)
                .getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.readOnly()).isTrue();
    }

    // ===== 도우미 =====

    private ShareBlockingWarning result() {
        return scheduleWarningService.findShareBlockingWarning(TRIP_ID);
    }

    // 저장소는 일차 -> 방문시간 -> 추가 순서로 준다
    private void givenVisits(Visit... visits) {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(visits));
    }

    private Visit visit(int dayNo, String startTime, int stayMinutes) {
        return Visit.create(TRIP_ID, 1L, dayNo, startTime, stayMinutes);
    }
}
