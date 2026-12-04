package com.planmate.savedplace.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.place.service.PlaceSearchService;
import com.planmate.savedplace.dto.SavedPlaceKeysResponse;
import com.planmate.savedplace.dto.SavedPlaceRequest;
import com.planmate.savedplace.dto.SavedPlaceResponse;
import com.planmate.savedplace.entity.SavedPlace;
import com.planmate.savedplace.repository.SavedPlaceRepository;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.CityService;
import com.planmate.trip.service.TripService;

import lombok.RequiredArgsConstructor;

/**
 * 장소 보관함 (PLC-04-01 즐겨찾기 저장·삭제, PLC-04-02 목록·검색·삭제). 약속: contracts/savedplace.yaml
 * - 본인 보관함만 다룬다. 즐겨찾기는 여행 공동 후보와 별개(담아도 후보에 안 들어가고, 지워도 후보·일정은 그대로)
 * - V05: 구글 장소는 장소 ID와 위경도만 저장하고, 보여 줄 때 C(PlaceDetailService)에서 이름·주소·좌표를 다시 받는다.
 *   위경도는 담은 지 30일이 지나면 지운다(조회 시각 칸이 없어 담은 시각 기준, 지우기만 함. 12/04 결정)
 *   그래서 검색어·카테고리는 이름·카테고리가 저장된 카카오(국내) 장소에만 걸린다(12/04 결정)
 */
@Service
@RequiredArgsConstructor
public class SavedPlaceService {

    static final int MAX_SAVED = 500; // PLC-04-01 회원당 최대 500개
    static final int PAGE_SIZE = 10; // PLC-04-02 10개씩
    static final int KEYWORD_MAX = 50; // 검색어 길이 (정의서에 없음, 장소명이 길어도 충분한 값)
    static final int GOOGLE_LOCATION_DAYS = 30; // V05 구글 위경도 보관 기간

    /** PLC-04-02 지역 필터: 전체 / 국내(카카오) / 해외(구글) */
    public enum Region { ALL, DOMESTIC, ABROAD }

    private final SavedPlaceRepository savedPlaceRepository;
    private final AccountStatusChecker accountStatusChecker; // A: 로그인 회원
    private final TripAccessChecker tripAccessChecker; // A: 여행 참여자 (불러오기용)
    private final TripService tripService; // B: 여행 도시의 지도 제공자 (불러오기용)
    private final PlaceDetailService placeDetailService; // C: 구글 장소 다시 받기 (V05)
    private final CityService cityService; // B: 여행 도시 중심 좌표 (불러오기용)
    private final PlaceSearchService placeSearchService; // C: 도시 중심 100km 계산 (PLC-01-02와 같은 기준)

    /**
     * PLC-04-01 즐겨찾기 담기 (빈 하트). 이미 담은 장소면 오류 없이 그대로 돌려준다(같은 장소를 두 번 담는 동작이 없음).
     * 500개가 차 있으면 "보관함에는 최대 500개까지 담을 수 있어요.".
     * 주소(ADDRESS)이거나 장소 ID·장소명·위도·경도 중 하나라도 없으면 INVALID_INPUT (화면 하트 조건과 같음, 서버가 다시 검사).
     */
    @Transactional
    public SavedPlaceResponse save(SavedPlaceRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        if (req == null || req.provider() == null || req.provider() == PlaceResponse.Provider.ADDRESS
                || req.placeId() == null || req.placeId().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 장소 ID 없는 주소는 즐겨찾기 불가
        }
        if (req.placeName() == null || req.placeName().isBlank() || req.lat() == null || req.lng() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 하트는 이름·좌표가 다 있는 장소에만
        }
        boolean kakao = req.provider() == PlaceResponse.Provider.KAKAO;
        String placeId = req.placeId().strip();
        SavedPlace existing = savedPlaceRepository
                .findByMemberIdAndProviderAndPlaceId(memberId, req.provider().name(), placeId).orElse(null);
        if (existing != null) {
            return toResponse(existing, req);
        }
        if (savedPlaceRepository.countByMemberId(memberId) >= MAX_SAVED) {
            throw new BusinessException(ErrorCode.SAVED_PLACE_LIMIT);
        }
        SavedPlace place = kakao
                ? SavedPlace.kakao(memberId, placeId, req.placeName().strip(), blankToNull(req.address()),
                        req.category() == null ? null : req.category().name(), req.lat(), req.lng())
                : SavedPlace.google(memberId, placeId, req.lat(), req.lng());
        try {
            place = savedPlaceRepository.saveAndFlush(place);
        } catch (DataIntegrityViolationException e) {
            // 유일 조건(UQ_SAVED_PLACE_01): 확인 뒤 그사이 같은 장소가 담김(빠르게 두 번 누름 등) → 담긴 것으로 본다
            return savedPlaceRepository.findByMemberIdAndProviderAndPlaceId(memberId, req.provider().name(), placeId)
                    .map(s -> toResponse(s, req))
                    .orElseThrow(() -> e);
        }
        return toResponse(place, req);
    }

    // 담기 응답: 구글 장소는 화면이 보낸 값(방금 C 검색 결과)을 그대로 돌려준다(다시 부르지 않음, 저장도 안 함)
    private static SavedPlaceResponse toResponse(SavedPlace s, SavedPlaceRequest req) {
        if (!s.isGoogle()) {
            return SavedPlaceResponse.ofStored(s);
        }
        return SavedPlaceResponse.ofGoogle(s, new PlaceResponse(PlaceResponse.Provider.GOOGLE, s.getPlaceId(),
                req.placeName(), req.address(), req.lat(), req.lng(), req.category(), s.getSavedAt()));
    }

    /**
     * PLC-04-01·02 즐겨찾기 삭제 (확인 창에서 [삭제]를 누른 뒤). 이미 없으면 그대로 성공.
     * 공동 후보·방문 일정에는 영향 없음.
     */
    @Transactional
    public void delete(PlaceResponse.Provider provider, String placeId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        if (provider == null || placeId == null || placeId.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        savedPlaceRepository.findByMemberIdAndProviderAndPlaceId(memberId, provider.name(), placeId.strip())
                .ifPresent(savedPlaceRepository::delete);
    }

    /** PLC-04-01 하트 표시용: 내가 담은 장소 키 전체 (최대 500개) */
    @Transactional(readOnly = true)
    public SavedPlaceKeysResponse getKeys() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return new SavedPlaceKeysResponse(savedPlaceRepository.findByMemberId(memberId).stream()
                .map(SavedPlace::key)
                .toList());
    }

    /**
     * PLC-04-02 내 보관함 목록: 담은 시각 최신순 10개, 마지막 카드(after = 보관 ID) 다음부터 이어 받기.
     * 지역(전체·국내·해외)·카테고리·검색어(장소명 부분 일치)를 함께 건다. 검색어·카테고리는 카카오 장소에만 걸린다.
     * 구글 장소는 이 10개만 C에서 다시 받는다. 외부 호출 중 DB 연결을 잡지 않도록 트랜잭션을 걸지 않는다(B 후보와 같음).
     */
    public PageResponse<SavedPlaceResponse> getMyList(Region region, PlaceResponse.Category category, String q,
            Long after, Integer page) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return list(memberId, providerOf(region == null ? Region.ALL : region),
                category == null ? "ALL" : category.name(), namePattern(q), after, page);
    }

    /**
     * PLC-04-02 [다시 시도]: 정보를 받지 못한 구글 장소 한 줄만 C에서 다시 받는다. 카카오 장소는 저장값 그대로.
     * 내 보관함 장소가 아니거나 이미 지워졌으면 RESOURCE_NOT_ACCESSIBLE. 외부 호출이라 트랜잭션을 걸지 않는다.
     */
    public SavedPlaceResponse refreshOne(Long savedId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        SavedPlace s = savedPlaceRepository.findById(savedId)
                .filter(row -> row.getMemberId().equals(memberId))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (!s.isGoogle()) {
            return SavedPlaceResponse.ofStored(s);
        }
        List<PlaceResponse> fetched = placeDetailService.getGooglePlaces(List.of(s.getPlaceId()));
        return SavedPlaceResponse.ofGoogle(s, fetched.isEmpty() ? null : fetched.get(0));
    }

    /**
     * V05 매일 작업(SavedPlaceLocationScheduler): 담은 지 30일이 지난 구글 장소의 위경도를 비운다.
     * 조회 시각 칸이 없어서 담은 시각 기준으로 지우기만 하고 다시 채우지 않는다(화면은 볼 때마다 C에서 새로 받음).
     * 돌려주는 값: 비운 줄 수
     */
    @Transactional
    public int clearOldGoogleLocations(LocalDateTime now) {
        return savedPlaceRepository.clearGoogleLocationsSavedBefore(now.minusDays(GOOGLE_LOCATION_DAYS));
    }

    /**
     * PLC-05-01 [내 보관함에서 불러오기]용 (B 후보 탭): 그 여행 도시의 지도 제공자와 같고,
     * 도시 중심에서 100km 안(장소 검색 PLC-01-02 '100km 넘으면 경고'와 같은 기준, C 계산 함수 그대로)인 장소만 10개씩 최신순.
     * - 거리는 저장된 위경도로 잰다(외부 호출 없음). 위경도가 없는 구글 장소(30일 지나 비워짐)는 빼지 않고 그대로 준다.
     * - 거른 뒤 10개를 채운다: 회원 보관함은 최대 500개라 그 제공자 장소를 한 번에 읽어 거른 다음 이어 받기 위치부터 자른다.
     *   totalElements·totalPages도 거른 뒤 개수. 이어 받기(after)·응답 모양은 내 보관함 목록과 같다.
     * 권한: 로그인 + 그 여행 참여자(휴지통 여행은 막음). '추가됨' 표시는 B가 자기 후보 목록과 비교한다.
     */
    public PageResponse<SavedPlaceResponse> getForTrip(Long tripId, Long after, Integer page) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        tripAccessChecker.requireParticipant(tripId, memberId);
        if (page != null && page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        TripBasicInfo trip = tripService.findBasicInfo(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        String provider = "GOOGLE".equals(trip.mapProvider()) ? "GOOGLE" : "KAKAO";
        // 도시 중심 (도시 ID가 없거나 중심 좌표가 비면 거리로 거르지 않음)
        CityResponse city = trip.cityId() == null ? null : cityService.select(trip.cityId());
        BigDecimal centerLat = city == null ? null : city.centerLat();
        BigDecimal centerLng = city == null ? null : city.centerLng();

        // 이어 받기 기준은 내 보관함 장소만 (없거나 남의 것이면 INVALID_INPUT)
        SavedPlace last = after == null ? null
                : savedPlaceRepository.findById(after)
                        .filter(s -> s.getMemberId().equals(memberId))
                        .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        List<SavedPlace> near = savedPlaceRepository
                .findMine(memberId, provider, "ALL", "%", Limit.of(MAX_SAVED))
                .stream()
                .filter(s -> !placeSearchService.isFarFromCenter(storedLocation(s), centerLat, centerLng))
                .toList();
        List<SavedPlace> rest = last == null ? near
                : near.stream().filter(s -> isAfter(s, last)).toList();
        boolean hasNext = rest.size() > PAGE_SIZE;
        List<SavedPlace> pageRows = rest.stream().limit(PAGE_SIZE).toList();

        int totalPages = (near.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        return new PageResponse<>(toResponses(pageRows), page == null ? 0 : page, PAGE_SIZE, near.size(), totalPages,
                hasNext);
    }

    // 거리 계산용: 저장된 위경도만 담은 공통 장소 형식 (위경도가 없으면 C 함수가 '멀지 않음'으로 본다)
    private static PlaceResponse storedLocation(SavedPlace s) {
        return new PlaceResponse(PlaceResponse.Provider.valueOf(s.getProvider()), s.getPlaceId(), null, null,
                s.getLat(), s.getLng(), null, null);
    }

    // 목록 순서(담은 시각 최신순, 같으면 보관 ID 큰 것 먼저)에서 기준 장소보다 뒤인지
    private static boolean isAfter(SavedPlace s, SavedPlace last) {
        int byTime = s.getSavedAt().compareTo(last.getSavedAt());
        return byTime < 0 || (byTime == 0 && s.getSavedId() < last.getSavedId());
    }

    private PageResponse<SavedPlaceResponse> list(Long memberId, String provider, String category, String pattern,
            Long after, Integer page) {
        if (page != null && page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Limit limit = Limit.of(PAGE_SIZE + 1); // 1개 더 읽어 다음이 있는지 확인
        List<SavedPlace> rows;
        if (after == null) {
            rows = savedPlaceRepository.findMine(memberId, provider, category, pattern, limit);
        } else {
            // 이어 받기 기준은 내 보관함 장소만 (없거나 남의 것이면 INVALID_INPUT)
            SavedPlace last = savedPlaceRepository.findById(after)
                    .filter(s -> s.getMemberId().equals(memberId))
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
            rows = savedPlaceRepository.findMineAfter(memberId, provider, category, pattern,
                    last.getSavedAt(), last.getSavedId(), limit);
        }
        boolean hasNext = rows.size() > PAGE_SIZE;
        List<SavedPlace> pageRows = rows.stream().limit(PAGE_SIZE).toList();

        List<SavedPlaceResponse> content = toResponses(pageRows);

        long total = savedPlaceRepository.countMine(memberId, provider, category, pattern);
        int totalPages = (int) ((total + PAGE_SIZE - 1) / PAGE_SIZE);
        return new PageResponse<>(content, page == null ? 0 : page, PAGE_SIZE, total, totalPages, hasNext);
    }

    // 구글 장소만 모아 한 번에 C에서 다시 받는다 (돌려받는 목록은 넘긴 순서·길이 그대로). 카카오는 저장값
    private List<SavedPlaceResponse> toResponses(List<SavedPlace> pageRows) {
        List<SavedPlace> googles = pageRows.stream().filter(SavedPlace::isGoogle).toList();
        List<PlaceResponse> fetched = googles.isEmpty() ? List.of()
                : placeDetailService.getGooglePlaces(googles.stream().map(SavedPlace::getPlaceId).toList());
        Map<Long, PlaceResponse> googleById = new HashMap<>();
        for (int i = 0; i < googles.size() && i < fetched.size(); i++) {
            googleById.put(googles.get(i).getSavedId(), fetched.get(i));
        }
        return pageRows.stream()
                .map(s -> s.isGoogle() ? SavedPlaceResponse.ofGoogle(s, googleById.get(s.getSavedId()))
                        : SavedPlaceResponse.ofStored(s))
                .toList();
    }

    /**
     * ACC-06-03 탈퇴: 그 회원의 보관함을 모두 지운다 (A의 탈퇴 처리 안에서, 같은 트랜잭션). 권한 검사 없음.
     * 돌려주는 값: 지운 장소 수
     */
    @Transactional
    public int deleteAllByMember(Long memberId) {
        List<SavedPlace> rows = savedPlaceRepository.findByMemberId(memberId);
        savedPlaceRepository.deleteAll(rows);
        return rows.size();
    }

    // 지역 필터 → 제공자 (국내 = 카카오, 해외 = 구글)
    static String providerOf(Region region) {
        return switch (region) {
            case ALL -> "ALL";
            case DOMESTIC -> "KAKAO";
            case ABROAD -> "GOOGLE";
        };
    }

    // 장소명 검색: "%검색어%"(소문자, %·_·\는 글자 그대로). 없으면 "%"(조건 없음). 50자를 넘으면 INVALID_INPUT
    static String namePattern(String raw) {
        String q = raw == null ? "" : raw.strip();
        if (q.isEmpty()) return "%";
        if (q.codePointCount(0, q.length()) > KEYWORD_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String escaped = q.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
