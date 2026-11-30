package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 휴지통 이동·목록·복원·영구 삭제 (TRP-05).
 * 지금은 TRP-05-01 여행 삭제(휴지통 이동)만 있다.
 */
@Service
@RequiredArgsConstructor
public class TrashService {

    private final TripRepository tripRepository;
    private final TripAccessChecker tripAccessChecker;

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
        //  문구: "'{여행 제목}' 여행이 삭제됐어요." + 복원 기능이 생기면 " 소유자가 복원해도 다시 초대받아야 참여할 수 있어요."
        // TODO(B, COL-06): 열어 둔 참여자 화면에 TRIP_ACCESS_ENDED (syncService.disconnectFromTrip)
    }
}
