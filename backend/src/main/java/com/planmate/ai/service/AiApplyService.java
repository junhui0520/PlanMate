package com.planmate.ai.service;

import com.planmate.ai.dto.AiApplyRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiPlanResponse.PlannedVisit;
import com.planmate.ai.dto.AiPlanResponse.WarningType;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.dto.ScheduleSaveRequest.Change;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.TimetableResponse.VisitItem;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.CandidateService;
import com.planmate.schedule.service.ScheduleSaveService;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 추천 적용 (AIT-06-01). 다시 검사한 뒤 B의 일정 저장(SCH-06-01)을 한 번 불러 수동 편집과 같은 방식으로 저장한다.
 * 따로 저장 경로를 만들지 않는다. 저장 성공 뒤 전파·구간 조회 시작도 B 저장이 한다.
 *
 * 순서
 * 1) 지금 역할: 소유자·편집 참여자 (조회 참여자로 바뀌었으면 "편집 권한이 바뀌어 적용할 수 없어요.")
 * 2) 같은 요청 식별값을 이미 적용했으면 "이미 적용한 추천이에요."
 * 3) 추천안의 결과 상태: 검토 필요(필수 누락·고정 충돌·이동시간 미확인)면 적용 불가, 확인 필요면 확인 체크가 있어야 함
 * 4) 최신 상태와 생성 기준 상태 비교. 하나라도 다르면 "추천 이후 일정이 바뀌었어요. 다시 추천받아 주세요."
 *    - 방문 항목(ID·버전): 생성 뒤 추가·삭제·수정·고정 변경 (메모는 방문 항목 버전을 바꾸지 않아 막지 않음)
 *    - 여행 기간(일차·날짜)
 *    - 추천안에 들어 있는 공동 후보가 삭제됨 (확정 필요: 정의서 목록에는 없지만 저장이 실패하므로 같은 안내)
 *    필수 표시는 지금 값으로 다시 본다(생성 뒤 다른 참여자가 필수로 바꾼 후보가 빠졌으면 필수 누락)
 * 5) 추천안 -> 일정 변경 목록: 빠진 기존 방문 삭제(메모 함께) / 기존 방문 날짜·시간 변경 / 새 장소 추가.
 *    고정 방문은 시간 고정이면 그대로, 날짜 고정이면 그날 안의 시간만 바뀔 수 있다
 * 6) B 저장 호출 (같은 요청 식별값). 실패하면 아무것도 바뀌지 않는다(B 저장 단위)
 *    적용 중 동시 수정은 B 규칙(COL-06-02, 나중 저장 우선)을 따른다: 4)와 6) 사이에 저장된 변경은 덮어쓸 수 있다
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiApplyService {

    /** 생성 뒤 필수로 바뀐 후보가 추천안에 없을 때 fieldErrors 문구 (정의서에 없음, 확정 필요) */
    static final String MSG_REQUIRED_ITEM = "일정에 넣지 못한 필수 방문 장소예요.";

    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private static final Set<WarningType> REVIEW_WARNINGS =
            EnumSet.of(WarningType.REQUIRED_UNPLACED, WarningType.PIN_CONFLICT, WarningType.TRAVEL_UNCONFIRMED);

    private final TripAccessChecker tripAccessChecker;
    private final DuplicateRequestChecker duplicateRequestChecker;
    private final TripService tripService;
    private final CandidateService candidateService;
    private final ScheduleService scheduleService;
    private final ScheduleSaveService scheduleSaveService;

    /**
     * 추천 적용. 적용한 뒤의 여행 전체 시간표(B 저장 응답)를 돌려준다(화면은 이것으로 시간표·지도를 갱신).
     * B 저장이 자기 트랜잭션으로 잠그고 저장하도록 여기서는 트랜잭션을 걸지 않는다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TimetableResponse apply(Long tripId, Long memberId, AiApplyRequest request) {
        if (request == null || request.plan() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        tripAccessChecker.requireEditor(tripId, memberId, ErrorCode.AI_EDIT_PERMISSION_CHANGED);
        if (duplicateRequestChecker.findProcessed(request.requestKey(), memberId).isPresent()) {
            throw new BusinessException(ErrorCode.AI_ALREADY_APPLIED);
        }
        AiPlanResponse plan = request.plan();
        checkPlanStatus(plan, request.confirmed());

        TripDetailResponse trip = tripService.getDetail(tripId, memberId);
        List<CandidateResponse> candidates = candidateService.getCandidates(tripId, memberId);
        TimetableResponse current = scheduleService.readStored(tripId);
        List<Change> changes = toChanges(plan, trip, candidates, current);

        try {
            return scheduleSaveService.save(tripId, memberId, new ScheduleSaveRequest(request.requestKey(), changes));
        } catch (BusinessException e) {
            throw translate(e, tripId);
        } catch (RuntimeException e) {
            log.warn("AI 추천 적용 저장 실패: tripId={}", tripId, e);
            throw new BusinessException(ErrorCode.AI_APPLY_FAILED);
        }
    }

    // 3) 결과 상태: 검토 필요면 사유별 안내, 확인 필요면 확인 체크
    private static void checkPlanStatus(AiPlanResponse plan, boolean confirmed) {
        List<AiPlanResponse.Warning> warnings = plan.warnings() == null ? List.of() : plan.warnings();
        Set<WarningType> types = EnumSet.noneOf(WarningType.class);
        warnings.stream().map(AiPlanResponse.Warning::type).filter(Objects::nonNull).forEach(types::add);

        if (types.contains(WarningType.REQUIRED_UNPLACED) || plan.requiredMissing() > 0) {
            List<FieldErrorData> missing = warnings.stream()
                    .filter(warning -> warning.type() == WarningType.REQUIRED_UNPLACED && warning.candidateId() != null)
                    .map(warning -> requiredItem(warning.candidateId()))
                    .toList();
            throw new BusinessException(ErrorCode.AI_REQUIRED_MISSING, missing);
        }
        if (types.contains(WarningType.PIN_CONFLICT)) {
            throw new BusinessException(ErrorCode.AI_PIN_CONFLICT);
        }
        boolean travelUnconfirmed = days(plan).stream()
                .flatMap(day -> visits(day).stream())
                .anyMatch(visit -> visit.travelMinutes() != null && !visit.travelConfirmed());
        if (types.contains(WarningType.TRAVEL_UNCONFIRMED) || travelUnconfirmed) {
            throw new BusinessException(ErrorCode.AI_TRAVEL_UNCONFIRMED);
        }
        if (plan.status() == null || plan.status() == AiPlanResponse.Status.NEEDS_REVIEW) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 사유 없는 검토 필요 = 잘못 만든 요청
        }
        boolean needsConfirm = plan.status() == AiPlanResponse.Status.NEEDS_CONFIRM
                || types.stream().anyMatch(type -> !REVIEW_WARNINGS.contains(type));
        if (needsConfirm && !confirmed) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 화면은 체크해야 [일정에 적용하기]가 켜진다
        }
    }

    // 4)·5) 생성 기준 상태 비교 + 일정 변경 목록 만들기
    private static List<Change> toChanges(AiPlanResponse plan, TripDetailResponse trip,
                                          List<CandidateResponse> candidates, TimetableResponse current) {
        // 여행 기간: 일차·날짜가 추천을 만들 때와 같아야 한다
        Map<Integer, LocalDate> tripDates = new HashMap<>();
        trip.days().forEach(day -> tripDates.put(day.dayNo(), day.dayDate()));
        Map<Integer, LocalDate> planDates = new HashMap<>();
        days(plan).forEach(day -> planDates.put(day.dayNo(), day.date()));
        if (!tripDates.equals(planDates)) {
            throw outdated();
        }

        // 방문 항목: 지금 일정의 ID·버전이 생성 기준 상태와 같아야 한다
        Map<Long, VisitItem> currentVisits = new HashMap<>();
        Map<Long, Integer> currentDayOf = new HashMap<>();
        Map<Long, Integer> currentVersions = new HashMap<>();
        for (TimetableResponse.Day day : current.days()) {
            for (VisitItem visit : day.visits()) {
                currentVisits.put(visit.visitId(), visit);
                currentDayOf.put(visit.visitId(), day.dayNo());
                currentVersions.put(visit.visitId(), visit.version());
            }
        }
        Map<Long, Integer> baseVersions = new HashMap<>();
        for (AiPlanResponse.BaseVisit base : plan.baseline() == null ? List.<AiPlanResponse.BaseVisit>of() : plan.baseline()) {
            if (base == null || base.visitId() == null || baseVersions.put(base.visitId(), base.version()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
        }
        if (!currentVersions.equals(baseVersions)) {
            throw outdated();
        }

        // 공동 후보: 추천안의 장소가 지금도 후보에 있어야 한다. 필수 표시는 지금 값
        Map<Long, CandidateResponse> candidateById = new HashMap<>();
        candidates.forEach(candidate -> candidateById.put(candidate.candidateId(), candidate));
        Set<Long> plannedCandidates = new HashSet<>();
        Set<Long> plannedVisitIds = new HashSet<>();
        List<Change> updates = new ArrayList<>();
        List<Change> adds = new ArrayList<>();
        for (AiPlanResponse.Day day : days(plan)) {
            for (PlannedVisit visit : visits(day)) {
                Long candidateId = visit.place() == null ? null : visit.place().candidateId();
                if (candidateId == null || !isStartTime(visit.startTime())) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT);
                }
                if (!candidateById.containsKey(candidateId)) {
                    throw outdated();
                }
                plannedCandidates.add(candidateId);
                if (visit.visitId() == null) {
                    adds.add(new Change(Change.Type.ADD, null, candidateId, day.dayNo(), visit.startTime(),
                            visit.stayMinutes(), null, null, null));
                    continue;
                }
                VisitItem existing = currentVisits.get(visit.visitId());
                if (existing == null || !plannedVisitIds.add(visit.visitId())
                        || !Objects.equals(existing.candidateId(), candidateId)) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT);
                }
                int currentDay = currentDayOf.get(visit.visitId());
                checkPinKept(existing, currentDay, day.dayNo(), visit);
                boolean changed = currentDay != day.dayNo() || !existing.startTime().equals(visit.startTime())
                        || !Objects.equals(existing.stayMinutes(), visit.stayMinutes());
                if (changed) {
                    updates.add(new Change(Change.Type.UPDATE, visit.visitId(), null, day.dayNo(), visit.startTime(),
                            visit.stayMinutes(), null, null, null));
                }
            }
        }

        List<FieldErrorData> missingRequired = candidates.stream()
                .filter(CandidateResponse::required)
                .filter(candidate -> !plannedCandidates.contains(candidate.candidateId()))
                .map(candidate -> requiredItem(candidate.candidateId()))
                .toList();
        if (!missingRequired.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_REQUIRED_MISSING, missingRequired);
        }

        // 추천에서 빠진 기존 방문: 삭제(메모도 함께, 장소는 공동 후보에 남음). 고정 방문은 빠질 수 없다
        List<Change> deletes = new ArrayList<>();
        for (VisitItem visit : currentVisits.values()) {
            if (plannedVisitIds.contains(visit.visitId())) {
                continue;
            }
            if (visit.pinType() != null && visit.pinType() != Visit.PinType.NONE) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            deletes.add(new Change(Change.Type.DELETE, visit.visitId(), null, null, null, null, null, null, null));
        }
        deletes.sort((a, b) -> Long.compare(a.visitId(), b.visitId()));

        List<Change> changes = new ArrayList<>(deletes);
        changes.addAll(updates);
        changes.addAll(adds);
        return changes;
    }

    // 고정 방문: 시간 고정은 날짜·시간·체류 그대로, 날짜 고정은 날짜 그대로 (추천은 고정을 풀지 않는다)
    private static void checkPinKept(VisitItem existing, int currentDay, int plannedDay, PlannedVisit visit) {
        Visit.PinType pin = existing.pinType() == null ? Visit.PinType.NONE : existing.pinType();
        boolean dayMoved = currentDay != plannedDay;
        boolean timeMoved = !existing.startTime().equals(visit.startTime())
                || !Objects.equals(existing.stayMinutes(), visit.stayMinutes());
        if (pin == Visit.PinType.TIME && (dayMoved || timeMoved) || pin == Visit.PinType.DATE && dayMoved) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    // B 저장 실패 -> 적용 안내
    private BusinessException translate(BusinessException e, Long tripId) {
        ErrorCode code = e.getErrorCode();
        return switch (code) {
            case SCHEDULE_EDIT_PERMISSION_CHANGED -> new BusinessException(ErrorCode.AI_EDIT_PERMISSION_CHANGED);
            // 비교한 뒤 저장하기 전에 다른 참여자가 지우거나 고정함, 또는 그사이 들어온 일정 때문에 형식 오류(하루 25개 초과 등)
            case VISIT_ALREADY_DELETED, VISIT_PINNED, SCHEDULE_INVALID -> outdated();
            // 같은 요청 식별값이 동시에 들어와 앞의 것이 먼저 저장됨
            // (차례로 다시 오면 B 저장은 성공처럼 지금 시간표를 돌려주므로, 저장 전에 findProcessed로 먼저 막는다)
            case DUPLICATE_REQUEST -> new BusinessException(ErrorCode.AI_ALREADY_APPLIED);
            // 여행에 들어갈 수 없게 됨(휴지통·참여 종료 등)은 그 안내 그대로
            case RESOURCE_NOT_ACCESSIBLE, TRIP_IN_TRASH, TRIP_DELETED_BY_OWNER -> e;
            default -> {
                log.warn("AI 추천 적용 저장 거절: tripId={}, code={}, fields={}", tripId, code, e.getFieldErrors());
                yield new BusinessException(ErrorCode.AI_APPLY_FAILED);
            }
        };
    }

    private static BusinessException outdated() {
        return new BusinessException(ErrorCode.AI_PLAN_OUTDATED);
    }

    private static FieldErrorData requiredItem(Long candidateId) {
        return new FieldErrorData("candidates[" + candidateId + "]", MSG_REQUIRED_ITEM);
    }

    private static List<AiPlanResponse.Day> days(AiPlanResponse plan) {
        return plan.days() == null ? List.of() : plan.days();
    }

    private static List<PlannedVisit> visits(AiPlanResponse.Day day) {
        return day.visits() == null ? List.of() : day.visits();
    }

    // "HH:mm" 모양인지만 본다. 5분 단위 등 값 규칙은 B 저장이 다시 검사한다(고정 방문은 저장된 값 그대로라 보내지 않음)
    private static boolean isStartTime(String value) {
        return value != null && HH_MM.matcher(value).matches();
    }
}
