package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.CitySearchResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.CityName;
import com.planmate.trip.repository.CityNameRepository;
import com.planmate.trip.repository.CityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 도시 검색·선택 (TRP-01-02). 도시는 GeoNames 목록을 미리 넣어 두고(CityDataLoader) 우리 DB에서만 찾는다(12/01 결정).
 * 구글 도시 검색·시간대 호출은 하지 않는다(GeoNames에 국가 코드·좌표·시간대가 들어 있음).
 * C 파트도 이 서비스로 도시(지도 제공자·시간대)를 조회한다.
 */
@Service
@RequiredArgsConstructor
public class CityService {

    /** TRP-01-02 검색 결과 최대 개수 */
    static final int MAX_RESULTS = 3;
    // 한 도시에 맞는 별칭이 여러 개일 수 있어서 넉넉히 읽은 뒤 도시별로 묶는다
    static final int NAME_LOOKUP_SIZE = 50;

    private final CityRepository cityRepository;
    private final CityNameRepository cityNameRepository;

    /**
     * TRP-01-02 도시 검색 (최대 3개, 결과 없으면 빈 목록 -> "일치하는 도시가 없어요.").
     * - 한국어 이름 전부 + 영어 이름에서 검색어로 시작하는 이름을 찾는다(공백·대소문자 무시). 같은 이름이면 큰 도시가 먼저
     * - 도시 이름으로 3개가 안 차면 나라 이름(한국어)으로도 찾아 큰 도시부터 채운다 (도시와 국가를 함께 검색, 12/03)
     *   예) "일본" -> 도쿄 · 일본 / 요코하마 시 · 일본 / 오사카 시 · 일본
     * - 보여 줄 이름은 CITY.NAME_KO. 검색어가 다른 한국어 이름에 맞았으면 괄호로 같이: "냐짱(나트랑)"
     * - DB 조회가 실패하면 CITY_SEARCH_FAILED ("도시를 검색하지 못했어요. 다시 시도해 주세요.")
     */
    @Transactional(readOnly = true)
    public List<CitySearchResponse> search(String keyword) {
        String prefix = CityName.toSearchKey(keyword).replace("%", "").replace("_", "");
        if (prefix.isEmpty()) {
            return List.of();
        }
        try {
            // 도시 ID -> 그 도시에서 맞은 별칭들 (큰 도시 순서 유지)
            Map<Long, List<CityName>> matched = cityNameRepository
                    .findByPrefix(prefix, PageRequest.of(0, NAME_LOOKUP_SIZE)).stream()
                    .collect(Collectors.groupingBy(CityName::getCityId, LinkedHashMap::new, Collectors.toList()));
            List<Long> cityIds = matched.keySet().stream().limit(MAX_RESULTS).toList();
            Map<Long, City> cities = cityRepository.findAllById(cityIds).stream()
                    .collect(Collectors.toMap(City::getCityId, Function.identity()));

            List<CitySearchResponse> results = new ArrayList<>(cityIds.size());
            for (Long cityId : cityIds) {
                City city = cities.get(cityId);
                if (city != null) {
                    results.add(new CitySearchResponse(cityId, displayName(city, matched.get(cityId)), city.getCountryNameKo()));
                }
            }
            if (results.size() < MAX_RESULTS) {
                addCountryMatches(prefix, results);
            }
            return results;
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.CITY_SEARCH_FAILED);
        }
    }

    // 나라 이름이 검색어로 시작하는 큰 도시로 남은 자리 채우기 (이미 들어간 도시는 빼고, 보여 줄 이름은 NAME_KO 그대로)
    private void addCountryMatches(String prefix, List<CitySearchResponse> results) {
        List<City> byCountry = cityRepository.findByCountryPrefix(prefix, PageRequest.of(0, MAX_RESULTS * 2));
        for (City city : byCountry) {
            if (results.size() >= MAX_RESULTS) {
                return;
            }
            boolean already = results.stream().anyMatch(r -> r.cityId().equals(city.getCityId()));
            if (!already) {
                results.add(new CitySearchResponse(city.getCityId(), city.getNameKo(), city.getCountryNameKo()));
            }
        }
    }

    /**
     * TRP-01-02 도시 선택: 고른 도시의 시간대·지도 정보 (등록하지 않고 조회만).
     * 목록에 없는 도시 ID면 INVALID_INPUT, DB 조회가 실패하면 CITY_INFO_FAILED
     */
    @Transactional(readOnly = true)
    public CityResponse select(Long cityId) {
        try {
            return CityResponse.from(getCity(cityId));
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.CITY_INFO_FAILED);
        }
    }

    /**
     * 도시 1개 조회 (TripService의 여행 생성·C 파트가 사용).
     * 없는 도시 ID면 INVALID_INPUT (화면을 거치지 않고 잘못된 ID를 보낸 경우).
     */
    @Transactional(readOnly = true)
    public City getCity(Long cityId) {
        return cityRepository.findById(cityId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
    }

    /*
     * 보여 줄 이름. 맞은 이름 중에 보여 줄 이름(NAME_KO)과 같은 게 있거나, 한국어 이름이 맞지 않았으면(영어로 검색) 그대로.
     * 다른 한국어 이름에만 맞았으면 가장 짧은 것을 괄호로: 냐짱(나트랑)
     */
    static String displayName(City city, List<CityName> matchedNames) {
        String shownKey = CityName.toSearchKey(city.getNameKo());
        boolean shownMatched = matchedNames.stream().anyMatch(name -> name.getSearchKey().equals(shownKey));
        if (shownMatched) {
            return city.getNameKo();
        }
        return matchedNames.stream()
                .map(CityName::getName)
                .filter(CityService::hasHangul)
                .min((a, b) -> Integer.compare(a.codePointCount(0, a.length()), b.codePointCount(0, b.length())))
                .map(alias -> city.getNameKo() + "(" + alias + ")")
                .orElse(city.getNameKo());
    }

    private static boolean hasHangul(String text) {
        return text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL);
    }
}
