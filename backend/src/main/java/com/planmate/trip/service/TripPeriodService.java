package com.planmate.trip.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.dto.TripPeriodChangeRequest;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 기간 변경 확정·일정 비우기 (TRP-03-03).
 * 새 기간을 저장하면서 일정의 방문 항목을 모두 뺀다. 날짜만 옮기고 일수가 같아도 모두 비운다.
 * 장소는 공동 후보에 남고, 메모는 방문 항목과 함께 삭제, 고정은 풀린다(11/23 결정).
 * 전부 성공 또는 전부 취소(한 트랜잭션).
 */
@Service
@RequiredArgsConstructor
public class TripPeriodService {

    private final TripRepository tripRepository;
    private final TripDayRepository tripDayRepository;
    private final CityService cityService;
    private final TripService tripService;
    private final TripAccessChecker tripAccessChecker;
    private final VisitRepository visitRepository;
    private final SyncService syncService; // 저장한 뒤 다른 참여자 화면에 알림 (COL-06-01, 실제 전송은 커밋 뒤)

    /**
     * TRP-03-03 기간 변경 확정. 소유자·편집 참여자만 ("편집 권한이 없어요.").
     * 기간이 지금과 같으면 아무것도 바꾸지 않는다(일정도 그대로).
     * 성공하면 바뀐 여행 정보(새 일차 목록 포함)를 돌려준다.
     */
    @Transactional
    public TripDetailResponse changePeriod(Long tripId, Long memberId, TripPeriodChangeRequest req) {
        tripAccessChecker.requireEditor(tripId, memberId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        boolean startChanged = !trip.getStartDate().equals(req.startDate());
        boolean endChanged = !trip.getEndDate().equals(req.endDate());
        if (!startChanged && !endChanged) {
            return tripService.getDetail(tripId, memberId);
        }

        // 기간 검사 (TRP-01-01과 같음). 시작일을 안 바꿨으면 시작일 범위는 보지 않는다
        City city = cityService.getCity(trip.getCityId());
        TripService.validatePeriod(req.startDate(), req.endDate(), city.getTimezone(), startChanged);

        try {
            // 기간을 먼저 DB에 반영한다. 방문 삭제(visitRepository.deleteByTripId)가 끝나면 JPA가 들고 있던 엔티티를 모두
            // 비우므로(clearAutomatically), 그 뒤에 trip을 바꾸면 저장되지 않는다(12/02 실제 DB에서 기간이 안 바뀌던 원인)
            trip.changePeriod(req.startDate(), req.endDate(), memberId);
            tripRepository.flush(); // 저장 실패를 여기서 잡으려고 바로 반영

            // 날짜만 옮기고 일수가 같아도 모든 방문 항목을 일정에서 뺀다(11/23 결정).
            // 메모는 DB가 같이 지우고(ON DELETE CASCADE), 공동 후보는 남기고, 고정은 방문 항목과 함께 사라진다
            visitRepository.deleteByTripId(tripId);
            rebuildDays(tripId, req.startDate(), req.endDate());
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.TRIP_PERIOD_CHANGE_FAILED);
        }

        // 다른 참여자 화면의 기간·일차 탭을 바꾸게 (COL-06-01). 일정이 비워진 것도 이걸 받고 다시 조회한다
        syncService.publishTripChange(tripId, ChangeType.TRIP_PERIOD, List.of(tripId), memberId);
        return tripService.getDetail(tripId, memberId);
    }

    /*
     * 일차를 새 기간으로 다시 만든다. 예) 12/20~12/22 -> 12/25~12/26이면 1일차 12/25, 2일차 12/26
     * 지운 것을 먼저 DB에 반영(flush)해야 같은 일차 번호(UQ_TRIP_DAY_01)로 새로 넣을 때 겹치지 않는다.
     */
    private void rebuildDays(Long tripId, LocalDate startDate, LocalDate endDate) {
        tripDayRepository.deleteByTripId(tripId);
        tripDayRepository.flush();

        List<TripDay> days = new ArrayList<>();
        int dayNo = 1;
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            days.add(TripDay.of(tripId, dayNo, date));
            dayNo++;
        }
        tripDayRepository.saveAllAndFlush(days);
    }
}
