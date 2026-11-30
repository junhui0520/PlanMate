package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 휴지통 이동·목록·복원·영구 삭제 (TRP-05).
 * 지금은 TRP-05-01 휴지통 이동, 05-02 휴지통 목록, 05-03 복원이 있다.
 * TODO(B): 05-04 만료 영구 삭제·05-05 휴지통 비우기는 삭제 방식(CASCADE / 파트별 삭제 호출)을 A와 정한 뒤 만든다
 */
@Service
@RequiredArgsConstructor
public class TrashService {

    // 휴지통 보관 기간 (기준값 F02, 168시간). 영구 삭제 예정 시각 = 삭제 시각 + 7일
    static final int TRASH_DAYS = 7;

    private final TripRepository tripRepository;
    private final TripAccessChecker tripAccessChecker;
    private final CityService cityService;
    private final TripService tripService;

    /**
     * TRP-05-01 여행 삭제 = 휴지통으로 옮기기. 소유자만 ("여행 삭제는 소유자만 할 수 있어요.").
     * 이용 제한 회원도 삭제할 수 있다(이용 제한은 커뮤니티에만 적용).
     * 휴지통으로 가면 바로:
     * - 참여자 접근 막힘: A의 TripAccessChecker가 TRASHED 여행을 거부한다
     * - 공개 게시물 노출 중단: D가 TripStatusReader로 휴지통 여부를 보고 숨긴다(공개 여부는 바꾸지 않음)
     * - 소유자·참여자의 여행 개수에서 빠짐(활성 여행만 세므로)
     */
    @Transactional
    public void moveToTrash(Long tripId, Long memberId) {
        // 활성 여행 + 지금 소유자인지 (참여자면 TRIP_DELETE_OWNER_ONLY, 이미 휴지통·없는 여행이면 RESOURCE_NOT_ACCESSIBLE)
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.TRIP_DELETE_OWNER_ONLY);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        try {
            trip.moveToTrash(DateTimeUtil.now(), memberId);
            tripRepository.flush(); // 저장 실패를 여기서 잡으려고 바로 반영
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.TRIP_DELETE_FAILED);
        }

        // TODO(A에 요청): 초대 링크 사용 중단 (COL-01)
        // TODO(A에 요청): 소유자를 뺀 삭제 시점 참여자 전원에게 삭제 알림 저장 (SUP-03-02)
        //  문구: "'{여행 제목}' 여행이 삭제됐어요. 소유자가 복원해도 다시 초대받아야 참여할 수 있어요."
        // TODO(B, COL-06): 열어 둔 참여자 화면에 TRIP_ACCESS_ENDED (syncService.disconnectFromTrip)
    }

    /**
     * TRP-05-02 휴지통 목록. 내가 소유자이고 휴지통에 있는 여행만, 삭제 시각 최신순.
     * 보관 기간(7일)이 지난 여행은 영구 삭제 작업 전이라도 나오지 않는다.
     */
    @Transactional(readOnly = true)
    public List<TrashListResponse> getTrash(Long memberId) {
        // 내가 소유한 여행 ID. TRIP_MEMBER는 A 테이블이라 A의 ParticipantService에서 받는다
        // TODO(A에 요청): Set<Long> ownedTripIds = participantService.findOwnedTripIds(memberId);
        Set<Long> ownedTripIds = Set.of();
        return listTrash(ownedTripIds, DateTimeUtil.now());
    }

    // 휴지통 목록 만들기 (소유 여행 ID를 받은 뒤의 부분. 테스트에서 바로 부르려고 package-private)
    List<TrashListResponse> listTrash(Set<Long> ownedTripIds, LocalDateTime now) {
        if (ownedTripIds.isEmpty()) {
            return List.of();
        }
        Map<Long, City> cities = new HashMap<>();
        return tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(ownedTripIds, Trip.Status.TRASHED).stream()
                .filter(trip -> now.isBefore(purgeAt(trip))) // 보관 기간이 남은 여행만
                .map(trip -> {
                    City city = cities.computeIfAbsent(trip.getCityId(), cityService::getCity);
                    return new TrashListResponse(trip.getTripId(), trip.getTitle(), city.getNameKo(),
                            trip.getStartDate(), trip.getEndDate(), trip.getDeletedAt(), purgeAt(trip));
                })
                .toList();
    }

    /**
     * TRP-05-03 여행 복원. 휴지통 여행의 소유자만 (이용 제한 회원도 가능).
     * - 영구 삭제 예정 시각(삭제 시각 + 7일)이 지났으면 "보관 기간이 지나 복원할 수 없어요." (작업 주기와 상관없이 예정 시각 기준)
     * - 복원하면 소유자의 활성 여행이 3개를 넘으면 복원 불가 (TRP-01-01 생성 개수 규칙과 같음)
     * - 공개 게시물은 공개 여부를 바꾸지 않았으므로 복원하면 그대로 다시 보인다(D가 상태로 판단)
     */
    @Transactional
    public void restore(Long tripId, Long memberId) {
        // 휴지통 여행 + 소유자인지 (아니면 RESOURCE_NOT_ACCESSIBLE)
        tripAccessChecker.requireOwnerOfTrashed(tripId, memberId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        if (!DateTimeUtil.now().isBefore(purgeAt(trip))) {
            throw new BusinessException(ErrorCode.TRIP_RESTORE_EXPIRED);
        }
        // 휴지통 여행은 개수에 안 들어가므로, 지금 활성 여행이 이미 3개면 복원하면 4개가 된다
        if (tripService.countActiveTrips(memberId) >= TripService.MAX_ACTIVE_TRIPS) {
            throw new BusinessException(ErrorCode.TRIP_RESTORE_LIMIT_EXCEEDED);
        }

        trip.restore(memberId);
        // TODO(A에 요청): 소유자를 뺀 참여 관계 모두 삭제 (다시 참여하려면 새 초대 링크, 11/06 결정)
        //  삭제 전 초대 링크는 폐기 상태 그대로 둔다. 복원 알림은 없음
    }

    // 영구 삭제 예정 시각 = 삭제 시각 + 7일 (11/23 결정, 따로 저장하지 않음)
    static LocalDateTime purgeAt(Trip trip) {
        return trip.getDeletedAt().plusDays(TRASH_DAYS);
    }
}
