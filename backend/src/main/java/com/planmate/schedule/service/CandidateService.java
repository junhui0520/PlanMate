package com.planmate.schedule.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.service.MemberService;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.schedule.dto.CandidateAddRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.repository.TripRepository;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 공동 후보 추가·삭제·목록·배치 상태·필수 방문 (PLC-05). 약속: contracts/schedule.yaml
 * 다른 파트(C 검색 결과 [후보에 추가]·AI, D 복제)도 후보가 필요하면 이 서비스를 부른다(AGENTS §8).
 *
 * 저장 기준 (11/30 결정): 카카오 장소는 이름·주소·좌표·카테고리 저장, 구글 장소는 장소 ID·좌표만 저장.
 * 구글 장소의 이름·주소는 화면에 보이는 카드만 C의 PlaceDetailService로 다시 받는다(getPlaces, 요금 때문에).
 * - 바뀐 항목 점: 후보를 추가·삭제하거나 필수 방문을 바꾸면 A NotificationService에 일정 변경 알림(TARGET_TYPE=CANDIDATE).
 *   받는 사람 = 바꾼 사람을 뺀 활성 참여자, 커밋 뒤 저장. 지운 후보는 점 없이 알림함에만
 * - 구글 좌표는 받은 지 30일까지만 쓴다(V05). 화면에 보일 때(getPlaces) 갱신하고, 하루 1번 job이 남은 것을 정리한다
 */
@Service
@RequiredArgsConstructor
public class CandidateService {

    // PLC-05-01 여행당 후보 최대 개수 (기준값 U03)
    static final int MAX_CANDIDATES = 100;
    // 구글 장소 좌표는 받은 뒤 30일까지 쓰고, 지나면 다시 받은 좌표로 바꾼다 (11/30 C 의견, V05)
    static final int GOOGLE_LOCATION_DAYS = 30;
    // 하루 1번 정리에서 100개씩 몇 번까지 할지 (한 번 실행에 최대 1만 곳, 끝나지 않으면 다음 날 이어서)
    static final int MAX_CLEANUP_BATCHES = 100;

    private final TripCandidateRepository tripCandidateRepository;
    private final VisitRepository visitRepository;
    private final TripRepository tripRepository;
    private final TripService tripService;
    private final TripAccessChecker tripAccessChecker;
    private final PlaceDetailService placeDetailService;
    private final SyncService syncService;
    private final MemberService memberService; // 추가한 사람 닉네임 "지은 추가" (A, ACC-05-01)
    private final NotificationService notificationService; // 바뀐 항목 점 (A, COL-06-01)

    /**
     * PLC-05-02 후보 목록 (여행 참여자 모두). 후보 ID 내림차순(새로 추가한 후보가 맨 위).
     * 구글 장소는 이름·주소·카테고리가 null이다. 화면이 보이는 카드만 getPlaces로 채운다.
     * 필터(전체·일정 없음·필수 방문)는 화면이 이 목록에서 거른다(최대 100개라 한 번에 준다).
     */
    @Transactional(readOnly = true)
    public List<CandidateResponse> getCandidates(Long tripId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        Set<Long> scheduled = visitRepository.findScheduledCandidateIds(tripId);
        List<TripCandidate> candidates = tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(tripId);
        Map<Long, String> nicknames = nicknamesOf(candidates);
        return candidates.stream()
                .map(candidate -> CandidateResponse.of(candidate, scheduled.contains(candidate.getCandidateId()))
                        .withNickname(nicknames))
                .toList();
    }

    /**
     * PLC-05-02 보이는 카드의 장소 정보 (여행 참여자 모두). 넘긴 후보 ID 순서대로, 최대 100개.
     * - 카카오 장소: 저장된 값 그대로 (구글을 부르지 않음)
     * - 구글 장소: C의 PlaceDetailService로 이름·주소·카테고리를 받는다. 받아 오지 못한 장소는 이름 등이 null
     *   (화면은 그 카드에만 "장소 정보를 불러오지 못했어요." + [다시 시도], 실패한 것만 다시 요청)
     * - 받은 구글 좌표가 있고 저장한 좌표가 30일이 지났으면 좌표·조회 시각을 바꿔 저장한다
     * - 이 여행의 후보가 아닌 ID(그사이 삭제됨 등)는 결과에서 뺀다
     * 외부 호출 중에 DB 연결을 잡고 있지 않도록 이 메서드에는 트랜잭션을 걸지 않는다(PlaceDetailService와 같음).
     */
    public List<CandidateResponse> getPlaces(Long tripId, Long memberId, List<Long> candidateIds) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        if (candidateIds == null || candidateIds.isEmpty()) {
            return List.of();
        }
        List<Long> ids = List.copyOf(new LinkedHashSet<>(candidateIds)); // 같은 ID는 한 번만, 순서 유지
        if (ids.size() > PlaceDetailService.MAX_GOOGLE_LOOKUP) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        Map<Long, TripCandidate> byId = tripCandidateRepository.findByTripIdAndCandidateIdIn(tripId, ids).stream()
                .collect(Collectors.toMap(TripCandidate::getCandidateId, Function.identity()));
        List<TripCandidate> found = ids.stream().filter(byId::containsKey).map(byId::get).toList();
        Set<Long> scheduled = visitRepository.findScheduledCandidateIds(tripId);

        // 구글 장소만 모아 한 번에 다시 받는다 (돌려받는 목록은 넘긴 순서·길이 그대로)
        List<TripCandidate> googles = found.stream().filter(TripCandidate::isGoogle).toList();
        List<PlaceResponse> places = googles.isEmpty() ? List.of() // 카카오만 있으면 구글을 부르지 않음
                : placeDetailService.getGooglePlaces(googles.stream().map(TripCandidate::getPlaceId).toList());
        Map<Long, PlaceResponse> placeByCandidate = new HashMap<>();
        for (int i = 0; i < googles.size(); i++) {
            TripCandidate candidate = googles.get(i);
            PlaceResponse place = places.get(i);
            refreshLocationIfOld(candidate, place);
            placeByCandidate.put(candidate.getCandidateId(), place);
        }

        Map<Long, String> nicknames = nicknamesOf(found);
        List<CandidateResponse> result = new ArrayList<>(found.size());
        for (TripCandidate candidate : found) {
            boolean isScheduled = scheduled.contains(candidate.getCandidateId());
            CandidateResponse card = candidate.isGoogle()
                    ? CandidateResponse.withGooglePlace(candidate, isScheduled, placeByCandidate.get(candidate.getCandidateId()))
                    : CandidateResponse.of(candidate, isScheduled);
            result.add(card.withNickname(nicknames));
        }
        return result;
    }

    /** 추가한 사람 닉네임 한 번에 (없는 키 = 탈퇴 처리 중 등 -> 화면 "탈퇴한 회원 추가") */
    private Map<Long, String> nicknamesOf(List<TripCandidate> candidates) {
        return candidates.isEmpty() ? Map.of()
                : memberService.findNicknames(candidates.stream().map(TripCandidate::getAddedBy).toList());
    }

    /**
     * PLC-05-01 후보 추가 (소유자·편집 참여자). 누르면 바로 저장, 새 후보는 목록 맨 위.
     * - 같은 장소(제공자 + 장소 ID)가 이미 있으면 "이미 이 여행 후보에 있는 장소예요."
     * - 여행당 최대 100개 "후보는 최대 100개까지 추가할 수 있어요." (여행 행을 잠가서 동시에 추가해도 넘지 않게)
     * - 여행 도시와 다른 지도 제공자 장소·좌표 없는 장소·이름 없는 카카오 장소는 INVALID_INPUT (화면이 먼저 막음)
     * - 내 보관함과는 별개(보관함에 저장하지 않음)
     */
    @Transactional
    public CandidateResponse add(Long tripId, Long memberId, CandidateAddRequest req) {
        tripAccessChecker.requireEditor(tripId, memberId);
        validatePlace(tripId, req);

        tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        String provider = req.provider().name();
        String placeId = req.placeId().strip();
        if (tripCandidateRepository.existsByTripIdAndProviderAndPlaceId(tripId, provider, placeId)) {
            throw new BusinessException(ErrorCode.CANDIDATE_DUPLICATE);
        }
        if (tripCandidateRepository.countByTripId(tripId) >= MAX_CANDIDATES) {
            throw new BusinessException(ErrorCode.CANDIDATE_LIMIT_EXCEEDED);
        }

        LocalDateTime now = DateTimeUtil.now();
        TripCandidate candidate = req.provider() == PlaceResponse.Provider.KAKAO
                ? TripCandidate.kakao(tripId, placeId, req.placeName().strip(), blankToNull(req.address()),
                        req.lat(), req.lng(), req.category() == null ? null : req.category().name(), memberId, now)
                : TripCandidate.google(tripId, placeId, req.lat(), req.lng(), memberId, now);
        try {
            candidate = tripCandidateRepository.saveAndFlush(candidate);
        } catch (DataIntegrityViolationException e) {
            // 유일 조건(UQ_TRIP_CANDIDATE_01): 확인 뒤 그사이 같은 장소가 들어간 경우
            throw new BusinessException(ErrorCode.CANDIDATE_DUPLICATE);
        }

        syncService.publishTripChange(tripId, ChangeType.CANDIDATE, List.of(candidate.getCandidateId()), memberId);
        notificationService.notifyScheduleChanged(tripId, memberId, Notification.TargetType.CANDIDATE,
                List.of(candidate.getCandidateId()));
        // 방금 만든 후보라 일정은 없다. 구글 장소면 화면이 가진 이름을 그대로 쓴다(저장하지 않으므로 응답에도 없음)
        Map<Long, String> nickname = memberService.findNickname(memberId)
                .map(name -> Map.of(memberId, name))
                .orElse(Map.of());
        return CandidateResponse.of(candidate, false).withNickname(nickname);
    }

    /**
     * PLC-05-01 후보 삭제 (소유자·편집 참여자).
     * 이 후보로 만든 방문 항목이 시간표에 하나라도 있으면 삭제 불가(R01). 내 보관함에는 영향 없음.
     */
    @Transactional
    public void delete(Long tripId, Long memberId, Long candidateId) {
        tripAccessChecker.requireEditor(tripId, memberId);
        TripCandidate candidate = findCandidate(tripId, candidateId);
        if (visitRepository.existsByCandidateId(candidateId)) {
            throw new BusinessException(ErrorCode.CANDIDATE_IN_SCHEDULE);
        }
        tripCandidateRepository.delete(candidate);
        syncService.publishTripChange(tripId, ChangeType.CANDIDATE, List.of(candidateId), memberId);
        notificationService.notifyScheduleChanged(tripId, memberId, Notification.TargetType.CANDIDATE,
                List.of(candidateId)); // 카드가 없어 점은 안 보이지만 알림함에는 남는다
    }

    /**
     * PLC-05-03 필수 방문 표시·해제 (소유자·편집 참여자). 누르면 바로 저장. 일정 배치와 별개(G02).
     */
    @Transactional
    public void changeRequired(Long tripId, Long memberId, Long candidateId, boolean required) {
        tripAccessChecker.requireEditor(tripId, memberId);
        TripCandidate candidate = findCandidate(tripId, candidateId);
        candidate.changeRequired(required);
        syncService.publishTripChange(tripId, ChangeType.CANDIDATE, List.of(candidateId), memberId);
        notificationService.notifyScheduleChanged(tripId, memberId, Notification.TargetType.CANDIDATE,
                List.of(candidateId));
    }

    // 이 여행의 후보 (없거나 다른 여행 후보면 RESOURCE_NOT_ACCESSIBLE: 그사이 다른 참여자가 지운 경우 등)
    private TripCandidate findCandidate(Long tripId, Long candidateId) {
        return tripCandidateRepository.findByCandidateIdAndTripId(candidateId, tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 넣을 수 있는 장소인지: 여행 도시와 같은 지도 제공자, 카카오면 장소명 필수
    private void validatePlace(Long tripId, CandidateAddRequest req) {
        if (req.provider() == PlaceResponse.Provider.ADDRESS) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 장소 ID 없는 주소 변환 결과는 후보에 못 넣음
        }
        TripBasicInfo trip = tripService.findBasicInfo(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (!req.provider().name().equals(trip.mapProvider())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 국내 여행에 구글 장소(또는 반대)
        }
        if (req.placeId().isBlank()
                || (req.provider() == PlaceResponse.Provider.KAKAO && (req.placeName() == null || req.placeName().isBlank()))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    /**
     * V05 받은 지 30일이 지난 구글 좌표 정리 (GoogleLocationScheduler가 하루 1번 부름). 바꾼 후보 수.
     * - 구글에서 다시 받으면 새 좌표·조회 시각으로 바꾼다
     * - 받지 못하면 좌표를 비운다(30일을 넘겨 보관하지 않음). 조회 시각은 그대로라 화면에 보일 때 다시 받는다
     * - 100개씩(구글 한 번 조회 최대) 남은 것이 없을 때까지. 바꾼 후보는 다음 조회에서 빠지므로 같은 후보를 두 번 부르지 않는다
     * 외부 호출 중에 DB 연결을 잡고 있지 않도록 트랜잭션을 걸지 않는다(getPlaces와 같음)
     */
    public int cleanUpOldGoogleLocations(LocalDateTime now) {
        LocalDateTime cutoff = now.minusDays(GOOGLE_LOCATION_DAYS);
        int changed = 0;
        for (int batch = 0; batch < MAX_CLEANUP_BATCHES; batch++) {
            List<TripCandidate> olds = tripCandidateRepository
                    .findTop100ByProviderAndFetchedAtLessThanEqualAndLatIsNotNullOrderByCandidateIdAsc("GOOGLE", cutoff);
            if (olds.isEmpty()) {
                break;
            }
            // 돌려받는 목록은 넘긴 순서·길이 그대로 (같은 장소 ID는 한 번만 조회)
            List<PlaceResponse> places = placeDetailService.getGooglePlaces(olds.stream().map(TripCandidate::getPlaceId).toList());
            for (int i = 0; i < olds.size(); i++) {
                PlaceResponse place = places.get(i);
                if (place.fetchedAt() != null && place.lat() != null && place.lng() != null) {
                    olds.get(i).refreshLocation(place.lat(), place.lng(), place.fetchedAt());
                } else {
                    olds.get(i).clearLocation();
                }
            }
            tripCandidateRepository.saveAll(olds);
            changed += olds.size();
        }
        return changed;
    }

    // 받은 구글 좌표가 있고, 저장한 좌표를 받은 지 30일이 지났으면 새 좌표로 바꿔 저장
    private void refreshLocationIfOld(TripCandidate candidate, PlaceResponse place) {
        if (place.fetchedAt() == null || place.lat() == null || place.lng() == null) {
            return; // 받아 오지 못함 -> 저장한 좌표 그대로
        }
        if (candidate.getFetchedAt().plusDays(GOOGLE_LOCATION_DAYS).isAfter(DateTimeUtil.now())) {
            return; // 아직 30일 안
        }
        candidate.refreshLocation(place.lat(), place.lng(), place.fetchedAt());
        tripCandidateRepository.save(candidate); // 트랜잭션 밖에서 읽은 후보라 save로 저장
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
