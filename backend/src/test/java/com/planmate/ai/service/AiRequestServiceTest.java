package com.planmate.ai.service;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiProgressResponse.Step;
import com.planmate.ai.dto.AiRecommendRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** AIT-07-01 같은 회원 1분 간격·같은 요청 식별값 한 번만·실패 처리·생성 중 단계 (서버 메모리) */
class AiRequestServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final AiConditionRequest CONDITION = new AiConditionRequest(Trip.TravelMode.CAR,
            AiConditionRequest.Density.NORMAL, "09:00", "22:00", null, null, null, null, null);
    private static final AiPlanResponse PLAN = new AiPlanResponse(AiPlanResponse.Status.DONE, Trip.TravelMode.CAR,
            List.of(), List.of(), List.of(), 0, new AiPlanResponse.TravelTotal(0, 0, 0), List.of(), 0);

    private AiRecommendService aiRecommendService;
    private TestClock clock;
    private AiRequestService service;

    @BeforeEach
    void setUp() {
        aiRecommendService = mock(AiRecommendService.class);
        clock = new TestClock();
        service = new AiRequestService(aiRecommendService, clock);
        answer(invocation -> PLAN);
    }

    @Test
    void 성공_뒤_1분_안의_다른_요청은_남은_시간과_함께_막는다() {
        assertThat(service.recommend(TRIP_ID, MEMBER_ID, request("k1"))).isSameAs(PLAN);
        clock.plus(Duration.ofSeconds(30));

        BusinessException e = exceptionOf(TRIP_ID, MEMBER_ID, request("k2"));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_TOO_SOON);
        assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(30));
        verify(aiRecommendService, times(1)).recommend(any(), any(), any(), any());
    }

    @Test
    void 정확히_1분이_지나면_다시_요청할_수_있다() {
        service.recommend(TRIP_ID, MEMBER_ID, request("k1"));
        clock.plus(Duration.ofMinutes(1));

        assertThat(service.recommend(TRIP_ID, MEMBER_ID, request("k2"))).isSameAs(PLAN);
    }

    @Test
    void 간격은_회원_기준이라_다른_여행도_막고_다른_회원은_막지_않는다() {
        service.recommend(TRIP_ID, MEMBER_ID, request("k1"));

        assertThat(exceptionOf(99L, MEMBER_ID, request("k2")).getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_TOO_SOON);
        assertThat(service.recommend(TRIP_ID, 2L, request("other"))).isSameAs(PLAN);
    }

    @Test
    void 같은_요청_식별값은_한_번만_처리한다() {
        service.recommend(TRIP_ID, MEMBER_ID, request("k1"));
        clock.plus(Duration.ofMinutes(2));

        assertThat(exceptionOf(TRIP_ID, MEMBER_ID, request("k1")).getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_REQUEST);
        verify(aiRecommendService, times(1)).recommend(any(), any(), any(), any());
    }

    @Test
    void 실패한_요청은_간격에_넣지_않아_바로_다시_요청할_수_있다() {
        willAnswer(invocation -> {
            throw new BusinessException(ErrorCode.AI_NO_CANDIDATES);
        }).given(aiRecommendService).recommend(any(), any(), any(), any());

        assertThat(exceptionOf(TRIP_ID, MEMBER_ID, request("k1")).getErrorCode()).isEqualTo(ErrorCode.AI_NO_CANDIDATES);

        answer(invocation -> PLAN);
        assertThat(service.recommend(TRIP_ID, MEMBER_ID, request("k2"))).isSameAs(PLAN);
        // 실패한 식별값은 처리하지 않은 것: 간격이 지난 뒤 같은 값으로 다시 보낼 수 있다
        clock.plus(Duration.ofMinutes(1));
        assertThat(service.recommend(TRIP_ID, MEMBER_ID, request("k1"))).isSameAs(PLAN);
    }

    @Test
    void 원인을_모르는_실패는_추천을_만들지_못했다고_알린다() {
        willAnswer(invocation -> {
            throw new IllegalStateException("예상하지 못한 오류");
        }).given(aiRecommendService).recommend(any(), any(), any(), any());

        BusinessException e = exceptionOf(TRIP_ID, MEMBER_ID, request("k1"));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_RECOMMEND_FAILED);
        assertThat(e.getMessage()).isEqualTo("추천을 만들지 못했어요. 기존 일정은 그대로예요.");
    }

    @Test
    void 생성_중에는_지금_단계를_알려_주고_끝나면_단계가_없다() {
        List<Step> seen = new ArrayList<>();
        List<ErrorCode> blocked = new ArrayList<>();
        answer(invocation -> {
            Consumer<Step> progress = invocation.getArgument(3);
            seen.add(service.progress(TRIP_ID, MEMBER_ID, "k1").step());
            progress.accept(Step.TRAVEL);
            seen.add(service.progress(TRIP_ID, MEMBER_ID, "k1").step());
            seen.add(service.progress(99L, MEMBER_ID, "k1").step()); // 다른 여행
            seen.add(service.progress(TRIP_ID, 2L, "k1").step()); // 다른 회원
            seen.add(service.progress(TRIP_ID, MEMBER_ID, "other").step()); // 다른 식별값
            blocked.add(exceptionOf(TRIP_ID, MEMBER_ID, request("k2")).getErrorCode()); // 처리 중 다른 요청
            blocked.add(exceptionOf(TRIP_ID, MEMBER_ID, request("k1")).getErrorCode()); // 처리 중 같은 요청
            progress.accept(Step.SCHEDULE);
            seen.add(service.progress(TRIP_ID, MEMBER_ID, "k1").step());
            return PLAN;
        });

        service.recommend(TRIP_ID, MEMBER_ID, request("k1"));

        assertThat(seen).containsExactly(Step.CANDIDATES, Step.TRAVEL, null, null, null, Step.SCHEDULE);
        assertThat(blocked).containsExactly(ErrorCode.AI_REQUEST_TOO_SOON, ErrorCode.DUPLICATE_REQUEST);
        assertThat(service.progress(TRIP_ID, MEMBER_ID, "k1").step()).isNull();
    }

    @Test
    void 처리가_1분을_넘겨도_끝날_때까지_다른_요청을_막는다() {
        List<BusinessException> late = new ArrayList<>();
        answer(invocation -> {
            clock.plus(Duration.ofSeconds(90));
            late.add(exceptionOf(TRIP_ID, MEMBER_ID, request("k2")));
            return PLAN;
        });

        service.recommend(TRIP_ID, MEMBER_ID, request("k1"));

        assertThat(late.get(0).getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_TOO_SOON);
        assertThat(late.get(0).getRetryAfter()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void 요청_식별값이_없거나_64자를_넘으면_입력값_오류() {
        for (String key : Arrays.asList(null, "", "   ", "x".repeat(65))) {
            assertThat(exceptionOf(TRIP_ID, MEMBER_ID, request(key)).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
        assertThat(exceptionOf(TRIP_ID, MEMBER_ID, new AiRecommendRequest("k1", null)).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        verify(aiRecommendService, never()).recommend(any(), any(), any(), any());
    }

    private void answer(Answer<AiPlanResponse> answer) {
        willAnswer(answer).given(aiRecommendService).recommend(any(), any(), any(), any());
    }

    private static AiRecommendRequest request(String key) {
        return new AiRecommendRequest(key, CONDITION);
    }

    private BusinessException exceptionOf(Long tripId, Long memberId, AiRecommendRequest request) {
        try {
            service.recommend(tripId, memberId, request);
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("요청이 막히지 않았어요");
    }

    /** 시각을 정해 두고 옮길 수 있는 시계 */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-12-02T09:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void plus(Duration duration) {
            now = now.plus(duration);
        }
    }
}
