package com.planmate.place.entity;

import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Provider;
import com.planmate.place.entity.ApiCallLog.Result;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** API_CALL_LOG 외부 호출 기록: 넘긴 값 그대로 기록, DB설계서 v8 허용값·칸 길이와 같은지 */
class ApiCallLogTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 23, 0, 0);

    @Test
    void 장소_검색_기록은_제외_건수까지_그대로_남긴다() {
        ApiCallLog log = ApiCallLog.record(CallType.PLACE_SEARCH, Provider.KAKAO, Result.OK, 2, 1, 340L, NOW);

        assertThat(log.getCallType()).isEqualTo(CallType.PLACE_SEARCH);
        assertThat(log.getProvider()).isEqualTo(Provider.KAKAO);
        assertThat(log.getResult()).isEqualTo(Result.OK);
        assertThat(log.getExcludedCount()).isEqualTo(2);
        assertThat(log.getCallCount()).isEqualTo(1);
        assertThat(log.getResponseMs()).isEqualTo(340L);
        assertThat(log.getCalledAt()).isEqualTo(NOW);
        assertThat(log.getCallId()).isNull(); // 저장할 때 시퀀스로 채움
    }

    @Test
    void 검색이_아닌_호출은_제외_건수를_비워_둔다() {
        ApiCallLog log = ApiCallLog.record(CallType.PLACE, Provider.GOOGLE, Result.FAIL, null, 1, 5000L, NOW);

        assertThat(log.getExcludedCount()).isNull();
        assertThat(log.getResult()).isEqualTo(Result.FAIL);
    }

    @Test
    void 재시도하면_호출_수가_2() {
        ApiCallLog log = ApiCallLog.record(CallType.AI, null, Result.OK, null, 2, 12000L, NOW);

        assertThat(log.getCallCount()).isEqualTo(2);
        assertThat(log.getProvider()).isNull(); // AI 서비스 제공자 값은 아직 정하지 않음
    }

    @Test
    void 호출_종류와_결과는_DB설계서_허용값과_같다() {
        assertThat(Arrays.stream(CallType.values()).map(Enum::name))
                .containsExactly("PLACE_SEARCH", "AUTOCOMPLETE", "AI", "PLACE", "ROUTE");
        assertThat(Arrays.stream(Result.values()).map(Enum::name))
                .containsExactly("OK", "EMPTY", "FAIL");
    }

    @Test
    void 값_이름이_DB_칸_길이를_넘지_않는다() {
        // CALL_TYPE VARCHAR2(15), PROVIDER VARCHAR2(20), RESULT VARCHAR2(10)
        assertThat(Arrays.stream(CallType.values())).allMatch(v -> v.name().length() <= 15);
        assertThat(Arrays.stream(Provider.values())).allMatch(v -> v.name().length() <= 20);
        assertThat(Arrays.stream(Result.values())).allMatch(v -> v.name().length() <= 10);
    }
}
