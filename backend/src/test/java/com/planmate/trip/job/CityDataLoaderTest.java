package com.planmate.trip.job;

import com.planmate.trip.job.CityDataLoader.CityRow;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

/**
 * TRP-01-02 도시 목록 처음 채우기 (12/01 A와 정한 조건) 확인.
 */
class CityDataLoaderTest {

    @Test
    void 파일_한_줄을_도시로_읽는다() {
        CityRow row = CityDataLoader.parse(
                "1572151\t냐짱\tNha Trang\tVN\t베트남\tAsia/Ho_Chi_Minh\t12.24507\t109.19432\t392000\t냐짱|나트랑|Nha Trang");

        assertThat(row.geonameId()).isEqualTo(1572151L);
        assertThat(row.nameKo()).isEqualTo("냐짱");
        assertThat(row.countryNameKo()).isEqualTo("베트남");
        assertThat(row.lat()).isEqualByComparingTo(new BigDecimal("12.2450700"));
        assertThat(row.population()).isEqualTo(392000L);
        assertThat(row.names()).containsExactly("냐짱", "나트랑", "Nha Trang");
    }

    @Test
    void 칸_길이를_넘는_이름은_자르고_긴_별칭은_뺀다() {
        String longName = "가".repeat(120);
        CityRow row = CityDataLoader.parse(
                "1\t" + longName + "\tA\tKR\t대한민국\tAsia/Seoul\t1\t1\t1\t짧은이름|" + "나".repeat(201));

        assertThat(row.nameKo()).hasSize(100);
        assertThat(row.names()).containsExactly("짧은이름");
    }

    @Test
    void 저장소의_도시_파일을_모두_읽을_수_있다() throws Exception {
        assertThat(CityDataLoader.readRows()).isNotEmpty();
    }

    @Test
    void 이미_도시가_있으면_건너뛴다() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        given(jdbc.queryForObject("SELECT COUNT(*) FROM CITY", Integer.class)).willReturn(1);

        new CityDataLoader(jdbc, mock(PlatformTransactionManager.class), true).run(null);

        then(jdbc).should().queryForObject("SELECT COUNT(*) FROM CITY", Integer.class);
        then(jdbc).shouldHaveNoMoreInteractions(); // 넣기 없음
    }

    @Test
    void 꺼져_있으면_DB를_보지_않는다() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        new CityDataLoader(jdbc, mock(PlatformTransactionManager.class), false).run(null);

        then(jdbc).shouldHaveNoInteractions();
    }

    @Test
    void 실패해도_서버는_켜진다() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        given(jdbc.queryForObject("SELECT COUNT(*) FROM CITY", Integer.class)).willThrow(new IllegalStateException("x"));

        new CityDataLoader(jdbc, mock(PlatformTransactionManager.class), true).run(null); // 예외가 밖으로 나오지 않음
    }
}
