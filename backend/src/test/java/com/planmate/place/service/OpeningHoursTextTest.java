package com.planmate.place.service;

import com.planmate.place.client.GoogleMapClient.OpeningHours;
import com.planmate.place.client.GoogleMapClient.Period;
import com.planmate.place.client.GoogleMapClient.Point;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** PLC-02-01 영업시간 한 줄 (12시간제, 월~일 순서, 같은 시간이 이어지면 묶음)과 휴무일 */
class OpeningHoursTextTest {

    // 구글 day: 0 = 일요일 ~ 6 = 토요일
    private static Period period(int day, int openHour, int openMinute, int closeDay, int closeHour, int closeMinute) {
        return new Period(new Point(day, openHour, openMinute), new Point(closeDay, closeHour, closeMinute));
    }

    @Test
    void 기능정의서_예시_형식() {
        List<Period> periods = new ArrayList<>();
        for (int day = 1; day <= 5; day++) {
            periods.add(period(day, 10, 0, day, 22, 0)); // 월~금 10:00~22:00
        }
        periods.add(period(6, 10, 0, 6, 20, 0)); // 토 10:00~20:00 (일요일 없음 = 휴무)

        assertThat(OpeningHoursText.format(new OpeningHours(periods)))
                .isEqualTo("월~금 오전 10:00~오후 10:00 / 토 오전 10:00~오후 08:00 / 일 휴무");
    }

    @Test
    void 하루에_두_번_열고_자정을_넘겨_닫는_곳() {
        List<Period> periods = new ArrayList<>();
        for (int day = 0; day <= 6; day++) {
            periods.add(period(day, 11, 0, day, 15, 0));
            periods.add(period(day, 17, 0, (day + 1) % 7, 2, 0)); // 다음 날 02:00에 닫음
        }

        assertThat(OpeningHoursText.format(new OpeningHours(periods)))
                .isEqualTo("월~일 오전 11:00~오후 03:00, 오후 05:00~오전 02:00");
    }

    @Test
    void 같은_시간이어도_떨어진_요일은_따로_쓴다() {
        List<Period> periods = List.of(
                period(1, 9, 0, 1, 18, 0),  // 월
                period(3, 9, 0, 3, 18, 0),  // 수 (화요일 휴무)
                period(4, 9, 0, 4, 18, 0),  // 목
                period(5, 9, 0, 5, 18, 0),  // 금
                period(6, 9, 0, 6, 18, 0),  // 토
                period(0, 9, 0, 0, 18, 0)); // 일

        assertThat(OpeningHoursText.format(new OpeningHours(periods)))
                .isEqualTo("월 오전 09:00~오후 06:00 / 화 휴무 / 수~일 오전 09:00~오후 06:00");
    }

    @Test
    void 이십사시간_영업은_닫는_때_없는_일요일_0시_하나() {
        // 응답에서 0인 값(day·hour·minute)이 빠져 null로 와도 같다
        OpeningHours hours = new OpeningHours(List.of(new Period(new Point(null, null, null), null)));

        assertThat(OpeningHoursText.format(hours)).isEqualTo("월~일 24시간 영업");
    }

    @Test
    void 영업시간이_없으면_null이고_만들어_넣지_않는다() {
        assertThat(OpeningHoursText.format(null)).isNull();
        assertThat(OpeningHoursText.format(new OpeningHours(null))).isNull();
        // 빈 목록 = 열지 않는 곳(문서, 예: 공사로 임시 휴업) -> 모든 요일 휴무
        assertThat(OpeningHoursText.format(new OpeningHours(List.of()))).isEqualTo("월~일 휴무");
    }

    @Test
    void 휴무일은_여는_시간이_없는_요일_월요일부터() {
        List<Period> periods = new ArrayList<>();
        for (int day = 1; day <= 5; day++) {
            periods.add(period(day, 10, 0, day, 22, 0));
        }
        periods.add(period(6, 10, 0, 6, 20, 0)); // 일요일 없음

        assertThat(OpeningHoursText.closedDays(new OpeningHours(periods))).containsExactly("일");
        assertThat(OpeningHoursText.closedDays(new OpeningHours(List.of(
                period(3, 9, 0, 3, 18, 0), period(4, 9, 0, 4, 18, 0), period(5, 9, 0, 5, 18, 0),
                period(6, 9, 0, 6, 18, 0), period(0, 9, 0, 0, 18, 0)))))
                .containsExactly("월", "화");
    }

    @Test
    void 쉬는_요일이_없으면_빈_목록() {
        List<Period> periods = new ArrayList<>();
        for (int day = 0; day <= 6; day++) {
            periods.add(period(day, 17, 0, (day + 1) % 7, 2, 0)); // 자정을 넘겨 닫아도 여는 요일 기준
        }

        assertThat(OpeningHoursText.closedDays(new OpeningHours(periods))).isEmpty();
        assertThat(OpeningHoursText.closedDays(new OpeningHours(List.of(new Period(new Point(0, 0, 0), null)))))
                .isEmpty(); // 24시간 영업
    }

    @Test
    void 영업시간이_없으면_휴무일도_null() {
        assertThat(OpeningHoursText.closedDays(null)).isNull();
        assertThat(OpeningHoursText.closedDays(new OpeningHours(null))).isNull();
        // 빈 목록 = 열지 않는 곳(문서) -> 모든 요일
        assertThat(OpeningHoursText.closedDays(new OpeningHours(List.of())))
                .containsExactly("월", "화", "수", "목", "금", "토", "일");
    }

    @Test
    void 열두시간제_시각() {
        assertThat(OpeningHoursText.time(new Point(1, 0, 0))).isEqualTo("오전 12:00");
        assertThat(OpeningHoursText.time(new Point(1, 9, 5))).isEqualTo("오전 09:05");
        assertThat(OpeningHoursText.time(new Point(1, 12, 0))).isEqualTo("오후 12:00");
        assertThat(OpeningHoursText.time(new Point(1, 14, 5))).isEqualTo("오후 02:05");
        assertThat(OpeningHoursText.time(new Point(1, 23, 59))).isEqualTo("오후 11:59");
    }
}
