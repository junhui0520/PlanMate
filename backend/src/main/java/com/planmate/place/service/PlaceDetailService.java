package com.planmate.place.service;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.GooglePlace;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.RecommendedStayResponse;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.place.entity.RecommendedStay;
import com.planmate.place.repository.RecommendedStayRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 장소 상세(저장 없이 조회만)·권장 체류시간 (PLC-02-01).
 * 지금은 A·B·D가 쓰는 "구글 장소 다시 조회"만 있다(V05: 구글 장소 이름·주소는 저장하지 않으므로 보여 줄 때 다시 받는다).
 * 장소 상세 화면·권장 체류시간은 PLC-02-01을 만들 때 이 파일에 더한다.
 *
 * - 카카오 장소는 장소 ID로 조회하는 API가 없어서(카카오맵 REST API의 장소 검색은 키워드·카테고리 검색뿐) 여기서 다루지 않는다.
 * - 결과는 저장하지 않는다. 받은 값을 어디에 저장할지는 부르는 쪽(A 보관함·B 공동 후보·D 공개 화면)이 V05 규칙대로 정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlaceDetailService {

    /** 한 번에 다시 조회할 수 있는 최대 장소 수. 공동 후보 최대 개수(100)에 맞춘 값 */
    public static final int MAX_GOOGLE_LOOKUP = 100;

    private final GoogleMapClient googleMapClient;
    private final PlaceSearchService placeSearchService;
    private final ApiCallLogRepository apiCallLogRepository;
    private final RecommendedStayRepository recommendedStayRepository;

    /**
     * 구글 장소 여러 개를 다시 조회해 공통 장소 형식으로 돌려준다.
     *
     * - 돌려주는 목록은 넘긴 목록과 길이·순서가 같다. 같은 ID가 여러 번 있으면 한 번만 조회한다.
     * - 장소 하나가 실패해도 목록 전체를 실패시키지 않는다. 실패한 장소는 provider·placeId만 있고
     *   나머지(placeName·address·lat·lng·category·fetchedAt)는 null이다. fetchedAt이 null이면 받아 오지 못한 것.
     * - 카테고리는 저장하지 않고 구글 유형에서 매번 만든다(카테고리 대응표, PlaceSearchService).
     *
     * 외부 호출 중에 DB 연결을 잡고 있지 않도록 트랜잭션 밖에서 실행한다.
     * (부르는 쪽 트랜잭션이 readOnly여도 외부 호출 기록은 따로 저장된다)
     *
     * @param googlePlaceIds 구글 장소 ID 목록 (최대 MAX_GOOGLE_LOOKUP개). 화면에 보이는 것만 넘긴다(예: 펼친 날짜의 장소)
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PlaceResponse> getGooglePlaces(List<String> googlePlaceIds) {
        if (googlePlaceIds == null || googlePlaceIds.isEmpty()) {
            return List.of();
        }
        if (googlePlaceIds.size() > MAX_GOOGLE_LOOKUP) {
            // 부르는 쪽 코드의 실수(화면 입력이 아님): 한 번에 넘기는 수를 줄여야 한다
            throw new IllegalArgumentException("구글 장소 다시 조회는 한 번에 최대 " + MAX_GOOGLE_LOOKUP + "개");
        }

        Map<String, PlaceResponse> byId = new LinkedHashMap<>();
        if (!googleMapClient.isConfigured()) {
            // 키가 없으면 구글을 부르지 않는다(외부 호출이 없으니 호출 기록도 남기지 않는다)
            log.warn("구글 키가 없어 장소 {}개를 다시 조회하지 못함", googlePlaceIds.size());
        } else {
            for (String placeId : googlePlaceIds) {
                // 잘못된 ID는 구글을 부르지 않는다(외부 호출이 없으니 기록도 없음)
                if (!byId.containsKey(placeId) && GoogleMapClient.isValidPlaceId(placeId)) {
                    byId.put(placeId, fetchOne(placeId));
                }
            }
        }

        List<PlaceResponse> result = new ArrayList<>(googlePlaceIds.size());
        for (String placeId : googlePlaceIds) {
            PlaceResponse found = byId.get(placeId);
            result.add(found != null ? found : notFetched(placeId));
        }
        return result;
    }

    // 장소 하나 조회 + 외부 호출 기록 1줄. 실패하면 null
    private PlaceResponse fetchOne(String placeId) {
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        Optional<GooglePlace> place = googleMapClient.getPlace(placeId);
        long responseMs = (System.nanoTime() - startNanos) / 1_000_000L;

        apiCallLogRepository.save(ApiCallLog.record(
                CallType.PLACE, ApiCallLog.Provider.GOOGLE,
                place.isPresent() ? Result.OK : Result.FAIL,
                null, 1, responseMs, calledAt));

        return place.map(p -> placeSearchService.standardizeGoogle(
                        placeId, p.placeName(), p.formattedAddress(),
                        p.latitude(), p.longitude(),
                        p.primaryType(), p.types(),
                        calledAt))
                .orElse(null);
    }

    // 받아 오지 못한 장소: provider·placeId만 채운다
    private static PlaceResponse notFetched(String placeId) {
        return new PlaceResponse(Provider.GOOGLE, placeId, null, null, null, null, null, null);
    }

    // ===== 권장 체류시간 (PLC-02-01) =====

    /** 권장값이 없는 장소(숙소·교통)의 일정 기본 체류시간 (기능정의서 PLC-02-01 "권장값이 없는 숙소·교통은 30분") */
    public static final int FALLBACK_STAY_MINUTES = 30;
    /** 체류시간 규칙 (SCH-04-01과 같음): 10~720분, 5분 단위 */
    public static final int MIN_STAY_MINUTES = 10;
    public static final int MAX_STAY_MINUTES = 720;
    public static final int STAY_MINUTES_STEP = 5;

    /**
     * 장소 상세에 보여 줄 권장 체류시간(분). 숙소·교통이거나 기준 값이 없으면 null(표시 안 함).
     * 카테고리가 비어 있거나 모르는 값이면 기타(ETC)로 본다(구글 후보는 카테고리를 저장하지 않음).
     */
    @Transactional(readOnly = true)
    public Integer getRecommendedStayMinutes(String category) {
        return recommendedStayRepository.findById(categoryOrEtc(category))
                .map(stay -> stay.getStayMinutes())
                .filter(PlaceDetailService::isValidStayMinutes)
                .orElse(null);
    }

    /**
     * 카테고리 7개의 권장 체류시간 (화면이 한 번 받아 두고 쓴다). 카테고리 순서 그대로.
     * 숙소·교통이거나 기준 값이 없으면 stayMinutes = null
     */
    @Transactional(readOnly = true)
    public List<RecommendedStayResponse> getRecommendedStays() {
        Map<String, Integer> byCategory = new LinkedHashMap<>();
        for (RecommendedStay stay : recommendedStayRepository.findAll()) {
            byCategory.put(stay.getCategory(), stay.getStayMinutes());
        }
        List<RecommendedStayResponse> stays = new ArrayList<>();
        for (PlaceResponse.Category category : PlaceResponse.Category.values()) {
            Integer minutes = byCategory.get(category.name());
            stays.add(new RecommendedStayResponse(category, isValidStayMinutes(minutes) ? minutes : null));
        }
        return stays;
    }

    /** {@link #getRecommendedStayMinutes(String)}와 같음 (카테고리를 enum으로 가진 곳용) */
    @Transactional(readOnly = true)
    public Integer getRecommendedStayMinutes(PlaceResponse.Category category) {
        return getRecommendedStayMinutes(category == null ? null : category.name());
    }

    /**
     * 일정에 넣을 때 미리 채워 둘 체류시간(분). B 수동 일정 추가(SCH-02-01)·C AI 일정 계산이 쓴다.
     * 권장값이 있으면 그 값, 없으면(숙소·교통) 30분. 사용자는 일정 추가 창에서 바꿀 수 있다.
     */
    @Transactional(readOnly = true)
    public int getDefaultStayMinutes(String category) {
        Integer recommended = getRecommendedStayMinutes(category);
        return recommended != null ? recommended : FALLBACK_STAY_MINUTES;
    }

    /** {@link #getDefaultStayMinutes(String)}와 같음 (카테고리를 enum으로 가진 곳용) */
    @Transactional(readOnly = true)
    public int getDefaultStayMinutes(PlaceResponse.Category category) {
        return getDefaultStayMinutes(category == null ? null : category.name());
    }

    // 카테고리 코드 확인. 비었거나 모르는 값이면 기타
    private static String categoryOrEtc(String category) {
        if (category == null || category.isBlank()) {
            return PlaceResponse.Category.ETC.name();
        }
        String code = category.strip();
        for (PlaceResponse.Category known : PlaceResponse.Category.values()) {
            if (known.name().equals(code)) {
                return code;
            }
        }
        return PlaceResponse.Category.ETC.name();
    }

    // 체류시간 규칙(10~720분, 5분 단위) 안의 값만 쓴다. 기준 데이터가 잘못 들어가도 그대로 내보내지 않음
    static boolean isValidStayMinutes(Integer minutes) {
        return minutes != null && minutes >= MIN_STAY_MINUTES && minutes <= MAX_STAY_MINUTES
                && minutes % STAY_MINUTES_STEP == 0;
    }
}
