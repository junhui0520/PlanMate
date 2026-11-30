package com.planmate.place.service;

import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.RecommendedStayResponse;
import com.planmate.place.entity.RecommendedStay;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.place.repository.RecommendedStayRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/** 권장 체류시간 (PLC-02-01): 카테고리별 기준값, 숙소·교통은 표시 안 함·일정 기본 30분, 모르는 카테고리는 기타 */
class PlaceDetailServiceStayTest {

    private RecommendedStayRepository repository;
    private PlaceDetailService service;
    private final Map<String, Integer> rows = new HashMap<>();

    @BeforeEach
    void setUp() {
        // schema.sql 기준 데이터와 같은 값
        rows.put("ATTRACTION", 180);
        rows.put("FOOD", 90);
        rows.put("CAFE", 60);
        rows.put("SHOPPING", 90);
        rows.put("ETC", 60);
        rows.put("LODGING", null);
        rows.put("TRANSPORT", null);
        repository = mock(RecommendedStayRepository.class);
        given(repository.findAll()).willAnswer(call -> {
            List<RecommendedStay> all = new ArrayList<>();
            for (Map.Entry<String, Integer> row : rows.entrySet()) {
                all.add(stay(row.getKey(), row.getValue()));
            }
            return all;
        });
        given(repository.findById(anyString())).willAnswer(call -> {
            String category = call.getArgument(0);
            return rows.containsKey(category) ? Optional.of(stay(category, rows.get(category))) : Optional.empty();
        });
        service = new PlaceDetailService(mock(GoogleMapClient.class), mock(PlaceSearchService.class),
                mock(ApiCallLogRepository.class), repository);
    }

    @Test
    void 카테고리별_권장_체류시간() {
        assertThat(service.getRecommendedStayMinutes("ATTRACTION")).isEqualTo(180);
        assertThat(service.getRecommendedStayMinutes("FOOD")).isEqualTo(90);
        assertThat(service.getRecommendedStayMinutes(Category.CAFE)).isEqualTo(60);
        assertThat(service.getRecommendedStayMinutes(Category.SHOPPING)).isEqualTo(90);
        assertThat(service.getRecommendedStayMinutes("ETC")).isEqualTo(60);
    }

    @Test
    void 숙소_교통은_표시하지_않고_일정_기본값은_30분() {
        assertThat(service.getRecommendedStayMinutes("LODGING")).isNull();
        assertThat(service.getRecommendedStayMinutes(Category.TRANSPORT)).isNull();
        assertThat(service.getDefaultStayMinutes("LODGING")).isEqualTo(30);
        assertThat(service.getDefaultStayMinutes(Category.TRANSPORT)).isEqualTo(30);
        assertThat(service.getDefaultStayMinutes("ATTRACTION")).isEqualTo(180);
    }

    @Test
    void 카테고리가_없거나_모르는_값이면_기타() {
        assertThat(service.getRecommendedStayMinutes((String) null)).isEqualTo(60);
        assertThat(service.getRecommendedStayMinutes(" ")).isEqualTo(60);
        assertThat(service.getRecommendedStayMinutes("MUSEUM")).isEqualTo(60);
        assertThat(service.getDefaultStayMinutes((Category) null)).isEqualTo(60);
    }

    @Test
    void 기준_데이터가_없거나_규칙_밖이면_쓰지_않는다() {
        rows.clear(); // 아직 기준 데이터를 넣지 않은 DB
        assertThat(service.getRecommendedStayMinutes("ATTRACTION")).isNull();
        assertThat(service.getDefaultStayMinutes("ATTRACTION")).isEqualTo(30);

        rows.put("FOOD", 7);    // 10분 미만
        rows.put("CAFE", 63);   // 5분 단위 아님
        rows.put("SHOPPING", 900); // 720분 초과
        assertThat(service.getRecommendedStayMinutes("FOOD")).isNull();
        assertThat(service.getRecommendedStayMinutes("CAFE")).isNull();
        assertThat(service.getRecommendedStayMinutes("SHOPPING")).isNull();
    }

    @Test
    void 카테고리_7개를_순서대로_돌려주고_숙소_교통은_비운다() {
        List<RecommendedStayResponse> stays = service.getRecommendedStays();

        assertThat(stays).extracting(RecommendedStayResponse::category).containsExactly(Category.values());
        assertThat(stays).extracting(RecommendedStayResponse::stayMinutes)
                .containsExactly(180, 90, 60, 90, null, null, 60);
    }

    // 기준 데이터 한 줄 (엔티티는 읽기 전용이라 생성자가 없어 리플렉션으로 만든다)
    private static RecommendedStay stay(String category, Integer minutes) throws Exception {
        Constructor<RecommendedStay> constructor = RecommendedStay.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        RecommendedStay stay = constructor.newInstance();
        set(stay, "category", category);
        set(stay, "stayMinutes", minutes);
        return stay;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}