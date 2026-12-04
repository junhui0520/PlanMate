package com.planmate.ai.service;

import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiProgressResponse;
import com.planmate.ai.dto.AiProgressResponse.Step;
import com.planmate.ai.dto.AiRecommendRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * AI 추천 요청 상태·1분 간격·중복 요청 방지·실패 처리 (AIT-07-01). 저장하지 않고 서버 메모리에만 둔다(서버를 다시 켜면 사라짐).
 * - 같은 회원은 마지막으로 추천을 요청한 시각부터 1분이 지나야 다시 요청할 수 있다(어느 여행이든 회원 기준).
 *   넘기면 429 AI_REQUEST_TOO_SOON + Retry-After(남은 초, 화면이 문구의 n을 바꿈)
 *   - 실패한 요청은 넣지 않는다(실패하면 바로 다시 요청 가능). 실패 = 권한·조건·후보 없음 같은 오류를 포함한 모든 실패
 *   - 처리 중인 요청이 있으면 1분이 지났어도 끝날 때까지 다른 요청을 막는다(남은 시간은 최소 1초로 알림)
 * - 같은 요청 식별값은 한 번만 처리: 처리 중이거나 이미 성공한 값이면 409 DUPLICATE_REQUEST.
 *   추천안을 서버에 두지 않아 공통 약속(같은 키 -> 이전과 같은 결과)처럼 결과를 다시 줄 수 없다(확정 필요).
 *   실패한 값은 처리하지 않은 것으로 본다
 * - 처리 중에는 지금 단계(후보 장소 확인 -> 이동시간 확인 -> 시간표 만들기)를 들고 있다가 화면이 물으면 알려 준다(progress)
 * - 원인을 모르는 실패는 "추천을 만들지 못했어요. 기존 일정은 그대로예요." (임의 원인을 붙이지 않음).
 *   규칙 위반(BusinessException)은 그 문구 그대로
 * - 회원 기록은 마지막 성공 뒤 FORGET_AFTER가 지나면 지운다(메모리 정리). 그 뒤에는 같은 요청 식별값도 다시 처리된다
 * - AI 호출 실패는 AiOrderService가 원인별 오류로 던진다: 시간 초과(AI_TIMEOUT), 호출 한도 초과(AI_RATE_LIMITED),
 *   AI 서비스 오류·응답 형식 오류(1번 다시 물은 뒤)는 원인을 붙이지 않는 문구(AI_RECOMMEND_FAILED). 모두 실패라 간격 계산에서 뺀다
 * TODO: 항목별 다시 추천(AIT-04-01)도 이 간격·중복 방지를 같이 쓴다
 */
@Slf4j
@Service
public class AiRequestService {

    /** 같은 회원의 재요청 간격 (AIT-07-01, 11/01 결정) */
    static final Duration INTERVAL = Duration.ofMinutes(1);

    /** 마지막 성공 뒤 회원 기록을 지우는 때 (메모리 정리용, 화면에 보이지 않음) */
    static final Duration FORGET_AFTER = Duration.ofMinutes(10);

    private static final int MAX_KEY_LENGTH = 64; // contracts/common.yaml RequestKey

    private final AiRecommendService aiRecommendService;
    private final Clock clock;

    // 회원 ID -> 기록. 모든 읽기·쓰기는 this로 잠근다
    private final Map<Long, Slot> slots = new HashMap<>();

    @Autowired
    public AiRequestService(AiRecommendService aiRecommendService) {
        this(aiRecommendService, Clock.systemUTC());
    }

    // 시험용: 시각을 정해 둘 수 있게
    AiRequestService(AiRecommendService aiRecommendService, Clock clock) {
        this.aiRecommendService = aiRecommendService;
        this.clock = clock;
    }

    /**
     * 공동 후보로 일정 짜기 요청. 간격·중복을 먼저 보고, 추천은 AiRecommendService가 만든다.
     * 외부 경로 응답을 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 없이 돈다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiPlanResponse recommend(Long tripId, Long memberId, AiRecommendRequest request) {
        if (request == null || request.condition() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String key = requireKey(request.requestKey());
        begin(memberId, tripId, key);
        boolean succeeded = false;
        try {
            AiPlanResponse plan = aiRecommendService.recommend(tripId, memberId, request.condition(),
                    step -> moveTo(memberId, key, step));
            succeeded = true;
            return plan;
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("AI 추천 실패(원인 모름): tripId={}", tripId, e);
            throw new BusinessException(ErrorCode.AI_RECOMMEND_FAILED);
        } finally {
            finish(memberId, key, succeeded);
        }
    }

    /**
     * 생성 중 지금 단계. 이 회원이 이 여행에서 이 요청 식별값으로 처리 중일 때만 단계를 주고, 아니면 null
     * (끝났거나, 아직 시작 전이거나, 모르는 값). DB를 읽지 않는다.
     */
    public synchronized AiProgressResponse progress(Long tripId, Long memberId, String requestKey) {
        Slot slot = slots.get(memberId);
        if (slot == null || slot.running == null || !slot.running.key().equals(requestKey)
                || !slot.running.tripId().equals(tripId)) {
            return new AiProgressResponse(null);
        }
        return new AiProgressResponse(slot.running.step());
    }

    private static String requireKey(String requestKey) {
        if (requestKey == null || requestKey.isBlank() || requestKey.length() > MAX_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return requestKey;
    }

    // 간격·중복 확인 후 처리 중으로 둔다. 첫 단계는 '후보 장소 확인 중'
    private synchronized void begin(Long memberId, Long tripId, String key) {
        Instant now = clock.instant();
        forgetOld(now);
        Slot slot = slots.computeIfAbsent(memberId, id -> new Slot());
        if (key.equals(slot.lastKey) || (slot.running != null && key.equals(slot.running.key()))) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST);
        }
        Instant last = slot.running != null ? slot.running.startedAt() : slot.lastAt;
        if (last != null) {
            Duration left = Duration.between(now, last.plus(INTERVAL));
            if (slot.running != null && left.compareTo(Duration.ofSeconds(1)) < 0) {
                left = Duration.ofSeconds(1);
            }
            if (left.isPositive()) {
                throw new BusinessException(ErrorCode.AI_REQUEST_TOO_SOON, left);
            }
        }
        slot.running = new Running(key, tripId, now, Step.CANDIDATES);
    }

    private synchronized void moveTo(Long memberId, String key, Step step) {
        Slot slot = slots.get(memberId);
        if (slot != null && slot.running != null && slot.running.key().equals(key)) {
            slot.running = slot.running.withStep(step);
        }
    }

    // 성공이면 요청 시각을 마지막 요청으로 남긴다. 실패면 남기지 않는다(간격 계산에서 뺌)
    private synchronized void finish(Long memberId, String key, boolean succeeded) {
        Slot slot = slots.get(memberId);
        if (slot == null || slot.running == null || !slot.running.key().equals(key)) {
            return;
        }
        if (succeeded) {
            slot.lastAt = slot.running.startedAt();
            slot.lastKey = key;
        }
        slot.running = null;
        if (slot.lastAt == null) {
            slots.remove(memberId);
        }
    }

    private void forgetOld(Instant now) {
        slots.values().removeIf(slot -> slot.running == null
                && (slot.lastAt == null || !now.isBefore(slot.lastAt.plus(FORGET_AFTER))));
    }

    // 시험용: 기록이 남아 있는 회원 수
    synchronized int size() {
        return slots.size();
    }

    /** 회원 한 명의 기록 */
    private static final class Slot {
        private Instant lastAt; // 마지막으로 성공한 요청의 요청 시각
        private String lastKey; // 마지막으로 성공한 요청 식별값
        private Running running; // 처리 중인 요청 (없으면 null)
    }

    /** 처리 중인 요청 */
    private record Running(String key, Long tripId, Instant startedAt, Step step) {

        Running withStep(Step next) {
            return new Running(key, tripId, startedAt, next);
        }
    }
}
