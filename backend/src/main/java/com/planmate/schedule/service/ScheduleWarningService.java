package com.planmate.schedule.service;

import com.planmate.schedule.dto.ShareBlockingWarning;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.repository.VisitRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SCH-04-01 경고 중 커뮤니티 공유를 막는 경고를 서버에서 확인한다 (D 공유하기·게시물 갱신용, 12/7 B·D 결정).
 * - 막는 경고: 겹침(같은 날 두 방문이 5분 넘게 겹침)·자정 넘김(종료시각이 24:00를 넘음)
 * - 이동시간 부족·이동시간 미확인·활동시간 밖은 보지 않는다(이동시간은 C 경로 결과라 서버에서 다시 계산하지 않음)
 * - 경고 기준은 화면 계산(frontend scheduleApi.ts dayWarnings)과 같다. 한쪽을 바꾸면 다른 쪽도 같이 바꾼다
 * - 읽기만 한다. 권한·여행 상태 검사는 부르는 쪽(D)이 한다
 */
@Service
@RequiredArgsConstructor
public class ScheduleWarningService {

    /** 겹침 봐주는 시간(분): 이 시간 이하로 겹치면 경고 없음 (12/7 결정. 시간이 5분 단위라 실제로는 10분 이상 겹칠 때 경고) */
    public static final int OVERLAP_ALLOWED_MINUTES = 5;
    private static final int MINUTES_PER_DAY = 24 * 60;

    private final VisitRepository visitRepository;

    /**
     * 여행의 모든 일차에서 공유를 막을 경고가 있는 일차를 찾는다. 방문이 없는 여행이면 막지 않음(빈 목록).
     */
    @Transactional(readOnly = true)
    public ShareBlockingWarning findShareBlockingWarning(Long tripId) {
        Map<Integer, List<Visit>> byDay = new LinkedHashMap<>(); // 일차 작은 순 (조회 순서)
        for (Visit visit : visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(tripId)) {
            byDay.computeIfAbsent(visit.getDayNo(), day -> new ArrayList<>()).add(visit);
        }
        List<Integer> dayNos = byDay.entrySet().stream()
                .filter(entry -> hasBlockingWarning(entry.getValue()))
                .map(Map.Entry::getKey)
                .toList();
        return ShareBlockingWarning.of(dayNos);
    }

    // 하루치 방문에 겹침(5분 초과)이나 자정 넘김이 있는지
    static boolean hasBlockingWarning(List<Visit> visits) {
        for (int i = 0; i < visits.size(); i++) {
            int start = startOf(visits.get(i));
            int end = start + visits.get(i).getStayMinutes();
            if (end > MINUTES_PER_DAY) {
                return true;
            }
            for (int j = i + 1; j < visits.size(); j++) {
                int otherStart = startOf(visits.get(j));
                int otherEnd = otherStart + visits.get(j).getStayMinutes();
                if (Math.min(end, otherEnd) - Math.max(start, otherStart) > OVERLAP_ALLOWED_MINUTES) {
                    return true;
                }
            }
        }
        return false;
    }

    // "HH:mm" -> 0시부터 분
    private static int startOf(Visit visit) {
        String hhmm = visit.getStartTime();
        return Integer.parseInt(hhmm.substring(0, 2)) * 60 + Integer.parseInt(hhmm.substring(3, 5));
    }
}
