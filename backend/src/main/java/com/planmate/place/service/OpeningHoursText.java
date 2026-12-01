package com.planmate.place.service;

import com.planmate.place.client.GoogleMapClient.OpeningHours;
import com.planmate.place.client.GoogleMapClient.Period;
import com.planmate.place.client.GoogleMapClient.Point;

import java.util.ArrayList;
import java.util.List;

/**
 * 구글 영업시간(periods) -> 장소 상세의 영업시간 한 줄과 휴무일 (PLC-02-01 화면 표시).
 * 영업시간 형식(기능정의서): "월~금 오전 10:00~오후 10:00 / 토 오전 10:00~오후 08:00 / 일 휴무" (12시간제)
 *
 * - 월요일부터 일요일 순서. 같은 시간이 이어지는 요일은 "월~금"처럼 묶는다(떨어져 있으면 따로)
 * - 하루에 여러 번 열면 ", "로 잇는다. 예: "오전 11:00~오후 03:00, 오후 05:00~오후 10:00"
 * - 그날 여는 시간이 없으면 영업시간 줄에 "휴무"(정의서 예시 형식), 휴무일 줄에는 그 요일(예: ["일"])
 * - 휴무일은 구글에 따로 요청하는 값이 아니라 요일별 영업시간에서 여는 시간이 없는 요일을 고른 것이다(매주 쉬는 요일만)
 * - 자정을 넘겨 닫으면 닫는 시각을 그대로 쓴다. 예: "오후 06:00~오전 02:00"
 * - 24시간 영업(닫는 때 없는 일요일 0시 하나, 문서)은 "월~일 24시간 영업", 휴무일은 빈 목록
 * - 영업시간 자체가 없으면 둘 다 null(화면은 "정보 없음"). 시간·휴무를 만들어 넣지 않는다
 * - 빈 목록은 문서상 "열지 않는 곳"(예: 공사로 임시 휴업)이라 모든 요일 휴무
 */
final class OpeningHoursText {

    static final String CLOSED = "휴무";
    /** 24시간 영업 글자 (정의서에 없는 문구, 확정 필요) */
    static final String ALWAYS_OPEN = "24시간 영업";

    // 구글 day 번호(0 = 일요일 ~ 6 = 토요일)의 한 글자 이름
    private static final String[] DAY_NAME = {"일", "월", "화", "수", "목", "금", "토"};
    // 보여 주는 순서: 월 화 수 목 금 토 일
    private static final int[] WEEK_ORDER = {1, 2, 3, 4, 5, 6, 0};

    private OpeningHoursText() {
    }

    static String format(OpeningHours hours) {
        List<List<String>> byDay = rangesByDay(hours);
        if (byDay == null) {
            return null; // 영업시간을 모름 -> 정보 없음
        }
        if (isAlwaysOpen(hours.periods())) {
            return "월~일 " + ALWAYS_OPEN;
        }

        // 월~일 순서로 그날 글자를 만들고, 같은 글자가 이어지면 묶는다
        String[] texts = new String[7];
        for (int i = 0; i < 7; i++) {
            List<String> ranges = byDay.get(WEEK_ORDER[i]);
            texts[i] = ranges.isEmpty() ? CLOSED : String.join(", ", ranges);
        }
        List<String> groups = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= 7; i++) {
            if (i == 7 || !texts[i].equals(texts[start])) {
                String days = i - 1 == start
                        ? DAY_NAME[WEEK_ORDER[start]]
                        : DAY_NAME[WEEK_ORDER[start]] + "~" + DAY_NAME[WEEK_ORDER[i - 1]];
                groups.add(days + " " + texts[start]);
                start = i;
            }
        }
        return String.join(" / ", groups);
    }

    /**
     * 휴무일: 여는 시간이 없는 요일, 월요일부터. 예: ["일"] / ["월", "화"].
     * 쉬는 요일이 없으면(24시간 영업 포함) 빈 목록 -> 화면 "없음". 영업시간을 모르면 null -> 화면 "정보 없음"
     */
    static List<String> closedDays(OpeningHours hours) {
        List<List<String>> byDay = rangesByDay(hours);
        if (byDay == null) {
            return null;
        }
        if (isAlwaysOpen(hours.periods())) {
            return List.of();
        }
        List<String> closed = new ArrayList<>();
        for (int day : WEEK_ORDER) {
            if (byDay.get(day).isEmpty()) {
                closed.add(DAY_NAME[day]);
            }
        }
        return List.copyOf(closed);
    }

    // 요일(구글 day 번호)별 여는 시간 글자 목록. 영업시간이 없으면 null
    private static List<List<String>> rangesByDay(OpeningHours hours) {
        if (hours == null || hours.periods() == null) {
            return null;
        }
        List<List<String>> byDay = new ArrayList<>(7);
        for (int day = 0; day < 7; day++) {
            byDay.add(new ArrayList<>());
        }
        for (Period period : hours.periods()) {
            if (period == null || period.open() == null) {
                continue;
            }
            int day = valueOf(period.open().day());
            if (day < 0 || day > 6) {
                continue;
            }
            byDay.get(day).add(time(period.open()) + "~" + (period.close() == null ? "" : time(period.close())));
        }
        return byDay;
    }

    // 닫는 때 없이 일요일 0시에 여는 기간 하나 = 24시간 영업 (문서)
    private static boolean isAlwaysOpen(List<Period> periods) {
        if (periods.size() != 1 || periods.getFirst() == null) {
            return false;
        }
        Period only = periods.getFirst();
        return only.open() != null && only.close() == null
                && valueOf(only.open().day()) == 0 && valueOf(only.open().hour()) == 0
                && valueOf(only.open().minute()) == 0;
    }

    // 12시간제 "오전 10:00" / "오후 02:05" / 자정 "오전 12:00" / 정오 "오후 12:00"
    static String time(Point point) {
        int hour = Math.floorMod(valueOf(point.hour()), 24);
        int minute = Math.floorMod(valueOf(point.minute()), 60);
        String half = hour < 12 ? "오전" : "오후";
        int hour12 = hour % 12 == 0 ? 12 : hour % 12;
        return String.format("%s %02d:%02d", half, hour12, minute);
    }

    // 0인 값은 응답에서 빠질 수 있어 null이면 0으로 본다
    private static int valueOf(Integer value) {
        return value == null ? 0 : value;
    }
}
