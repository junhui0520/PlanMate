package com.planmate.community.service;

import java.text.Collator;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.CityOptionResponse;
import com.planmate.community.dto.PostAdminPreviewResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostListResponse;
import com.planmate.community.dto.PostSearchRequest;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostBookmarkRepository;
import com.planmate.community.repository.PostLikeRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;

import lombok.RequiredArgsConstructor;

/**
 * 공개 목록·검색·정렬·상세 (PUB-03·04). 로그인 없이 볼 수 있다.
 * 보이는 조건(목록·상세 같음): 공개이고, 관리자 숨김이 아니고, 원래 여행이 휴지통에 있지 않을 때만.
 * - 공개·관리자 숨김은 PUBLIC_POST(D)에서 고른다.
 * - 휴지통 여부는 TRIP(B)이라 B의 TripStatusReader로 묻고 거른다. IS_PUBLIC은 바꾸지 않는다
 *   (11/20 ERD 결정: 휴지통 숨김 칸을 따로 두지 않음, 복원되면 그대로 다시 보임).
 */
@Service
@RequiredArgsConstructor
public class PublicPostQueryService {

    static final int PAGE_SIZE = 10; // PUB-03-01 한 번에 10개
    static final int KEYWORD_MAX = 50; // PUB-03-02 제목 검색어 0~50자
    static final int DAYS_MAX = 7; // PUB-03-02 일수 1~7

    private final PublicPostRepository publicPostRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final ObjectProvider<TripStatusReader> tripStatusReaderProvider;
    private final PostLikeRepository postLikeRepository;
    private final PostBookmarkRepository postBookmarkRepository;
    private final TripService tripService; // B: 원래 여행 도시·지도 제공자·날짜 (카드·상세의 "도쿄 · 4일")
    private final PublicScheduleReader publicScheduleReader; // 원래 여행의 현재 일정 중 공개 허용 값 (B 시간표)
    private final CommunityNicknames communityNicknames; // A: 작성자 닉네임 (없으면 "탈퇴한 회원")

    private enum Sort { LATEST, LIKES }

    /**
     * ADM-02-02 관리자 신고 상세의 게시물 지금 내용 (A가 부름, 권한 검사는 A).
     * 공개·비공개·관리자 비공개·원래 여행 휴지통과 관계없이 보여 준다. 게시물이 지워졌으면 빈 값 → A가 "삭제된 대상".
     */
    @Transactional(readOnly = true)
    public Optional<PostAdminPreviewResponse> previewForAdmin(Long postId) {
        return publicPostRepository.findById(postId)
                .map(p -> new PostAdminPreviewResponse(p.getPostId(), p.getPostTitle(), p.getPostIntro(),
                        p.getPostImageUrl(), p.getAuthorId(), communityNicknames.nameOf(p.getAuthorId()),
                        Boolean.TRUE.equals(p.getIsPublic()), Boolean.TRUE.equals(p.getAdminHidden()),
                        p.getUpdatedAt()));
    }

    /**
     * PUB-03-01·02·03 공개 목록 10개.
     * 마지막 카드(after)의 정렬 값 다음부터 이어 받아, 그사이 새 게시물이 생겨도 같은 카드가 두 번 나오지 않는다.
     * 휴지통 여행·도시/일수 조건에 맞지 않는 게시물은 읽은 뒤 빼므로, 10개가 찰 때까지 다음 묶음을 더 읽는다.
     * PUB-03-02 도시·일수는 원래 여행에서 찾는다(B findBasicInfo). 조건끼리는 모두 만족(그리고),
     *   일수는 고른 값과 같은 여행만("3일" = 3일짜리 여행). 원래 여행을 못 읽으면 도시·일수 조건이 있을 때 뺀다.
     */
    @Transactional(readOnly = true)
    public PageResponse<PostListResponse> getPublicPosts(PostSearchRequest req) {
        Sort sort = readSort(req.sort());
        String titlePattern = titlePattern(req.q());
        checkRange(req.cityId(), req.days(), req.page());
        int page = req.page() == null ? 0 : req.page();

        // 이어 받기 기준: 마지막 카드 (없는 게시물이면 처음부터 주면 겹칠 수 있어 INVALID_INPUT, 정한 내용 11/26)
        PublicPost cursor = req.after() == null ? null
                : publicPostRepository.findById(req.after())
                        .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        // 10개 + 1개(다음이 있는지 확인용)가 찰 때까지 읽으면서 휴지통 여행·도시/일수 조건 밖은 뺀다
        List<Picked> picked = new ArrayList<>();
        while (picked.size() <= PAGE_SIZE) {
            List<PublicPost> batch = fetch(sort, titlePattern, cursor);
            for (PublicPost post : batch) {
                if (picked.size() > PAGE_SIZE) break;
                if (isTrashed(post.getTripId())) continue;
                Optional<TripBasicInfo> trip = tripService.findBasicInfo(post.getTripId());
                if (matches(trip, req.cityId(), req.days())) picked.add(new Picked(post, trip));
            }
            if (batch.size() < PAGE_SIZE + 1) break; // 더 읽을 게시물 없음
            cursor = batch.get(batch.size() - 1);
        }
        boolean hasNext = picked.size() > PAGE_SIZE;
        List<Picked> shown = picked.stream().limit(PAGE_SIZE).toList();
        // 작성자 닉네임은 10개를 한 번에 읽는다 (A findNicknames)
        Map<Long, String> names = communityNicknames.namesOf(shown.stream().map(p -> p.post().getAuthorId()).toList());
        List<PostListResponse> content = shown.stream()
                .map(p -> toCard(p.post(), p.trip(), CommunityNicknames.nameIn(names, p.post().getAuthorId())))
                .toList();

        // "검색 결과 n개": 지금 조건(제목·도시·일수)에 맞는 전체 수 (휴지통 여행 제외)
        // 정한 내용(11/29): 도시·일수 조건이 있을 때만 게시물마다 원래 여행을 읽는다(게시물 수가 적은 동안은 이대로)
        boolean byTrip = req.cityId() != null || req.days() != null;
        long total = publicPostRepository.findOpenTripIds(titlePattern).stream()
                .filter(tripId -> !isTrashed(tripId))
                .filter(tripId -> !byTrip || matches(tripService.findBasicInfo(tripId), req.cityId(), req.days()))
                .count();
        int totalPages = (int) ((total + PAGE_SIZE - 1) / PAGE_SIZE);
        return new PageResponse<>(content, page, PAGE_SIZE, total, totalPages, hasNext);
    }

    /**
     * PUB-03-02 [도시 ▼] 목록: 지금 공개 중인 게시물(공개·관리자 숨김 아님·원래 여행 휴지통 아님)의 원래 여행 도시만, 가나다순.
     * 도시 이름은 B의 여행 기본 정보(findBasicInfo().cityName). 같은 도시는 한 번만. 원래 여행을 못 읽으면 뺀다.
     * 가나다순은 한국어 정렬(Collator, 같은 이름이면 도시 ID 순). 영어 이름은 한글보다 앞에 온다.
     */
    @Transactional(readOnly = true)
    public List<CityOptionResponse> getCityOptions() {
        Map<Long, String> cities = new LinkedHashMap<>();
        for (Long tripId : publicPostRepository.findOpenTripIds("%")) {
            if (isTrashed(tripId)) continue;
            tripService.findBasicInfo(tripId)
                    .filter(t -> t.cityId() != null && t.cityName() != null && !t.cityName().isBlank())
                    .ifPresent(t -> cities.putIfAbsent(t.cityId(), t.cityName()));
        }
        Collator korean = Collator.getInstance(Locale.KOREAN);
        return cities.entrySet().stream()
                .map(e -> new CityOptionResponse(e.getKey(), e.getValue()))
                .sorted(Comparator.comparing(CityOptionResponse::name, korean).thenComparing(CityOptionResponse::cityId))
                .toList();
    }

    /**
     * PUB-04-01·03 공개 여행 상세.
     * 보이는 조건에 맞지 않거나 없는 게시물이면 "볼 수 없는 게시물이에요."
     * 로그인한 회원이면 viewer에 내 게시물·이용 제한 여부를 채운다(비회원이면 모두 false).
     * 일정은 원래 여행의 현재 시간표에서 공개 허용 값만 골라 담는다(PUB-01-03, PublicScheduleReader).
     */
    @Transactional(readOnly = true)
    public PostDetailResponse getPublicPostDetail(Long postId) {
        PublicPost post = publicPostRepository.findById(postId)
                .filter(this::isVisible)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));
        Optional<TripBasicInfo> trip = tripService.findBasicInfo(post.getTripId());
        return PostDetailResponse.of(post, trip.map(TripBasicInfo::cityName).orElse(null),
                trip.map(TripBasicInfo::mapProvider).orElse(null), trip.map(PublicPostQueryService::daysOf).orElse(null),
                viewer(post), publicScheduleReader.read(post.getTripId()), communityNicknames.nameOf(post.getAuthorId()));
    }

    /**
     * 공개 게시물로 보이는지: 공개이고, 관리자 숨김이 아니고, 원래 여행이 휴지통에 있지 않음.
     * 좋아요(PUB-05-01)·북마크 저장(PUB-06-01)·내 북마크 카드(PUB-06-02)도 같은 조건을 쓴다.
     */
    public boolean isVisible(PublicPost post) {
        return post.isOpen() && !isTrashed(post.getTripId());
    }

    /**
     * PUB-03-01·PUB-06-02 공개 목록·내 북마크 카드: "도쿄 · 3일"은 원래 여행에서 읽는다(B findBasicInfo).
     * 못 읽으면 도시·일수는 null(화면은 그 값만 빼고 표시).
     */
    public PostListResponse toCard(PublicPost post) {
        return toCard(post, tripService.findBasicInfo(post.getTripId()), communityNicknames.nameOf(post.getAuthorId()));
    }

    private static PostListResponse toCard(PublicPost post, Optional<TripBasicInfo> trip, String authorNickname) {
        return PostListResponse.from(post, trip.map(TripBasicInfo::cityName).orElse(null),
                trip.map(PublicPostQueryService::daysOf).orElse(null), authorNickname);
    }

    // 목록에 넣기로 고른 게시물과 그 원래 여행 정보 (닉네임은 다 고른 뒤 한 번에 읽는다)
    private record Picked(PublicPost post, Optional<TripBasicInfo> trip) {
    }

    // PUB-03-02 도시·일수 조건 (없는 조건은 통과). 조건이 있는데 원래 여행을 못 읽으면 맞지 않는 것으로 본다
    static boolean matches(Optional<TripBasicInfo> trip, Long cityId, Integer days) {
        if (cityId == null && days == null) {
            return true;
        }
        return trip.filter(t -> cityId == null || cityId.equals(t.cityId()))
                .filter(t -> days == null || days == daysOf(t))
                .isPresent();
    }

    // PUB-03·04 일수 "4일" = 원래 여행 종료일 - 시작일 + 1 (PUB-07-01 복제 창 종료일 계산에도 씀)
    static int daysOf(TripBasicInfo trip) {
        return (int) ChronoUnit.DAYS.between(trip.startDate(), trip.endDate()) + 1;
    }

    // PUB-04-03 보는 사람 기준 표시 값
    private PostDetailResponse.Viewer viewer(PublicPost post) {
        Optional<Long> memberId = accountStatusChecker.findLoginMemberId();
        if (memberId.isEmpty()) {
            return PostDetailResponse.Viewer.GUEST;
        }
        Long me = memberId.get();
        boolean mine = me.equals(post.getAuthorId());
        boolean liked = postLikeRepository.existsByPostIdAndMemberId(post.getPostId(), me); // 채워진 [좋아요]
        boolean bookmarked = postBookmarkRepository.existsByPostIdAndMemberId(post.getPostId(), me); // 채워진 책갈피
        return new PostDetailResponse.Viewer(true, mine, liked, bookmarked, isCommunityWritable(me));
    }

    // 이용 제한 회원이면 false (버튼 모두 비활성, 커뮤니티는 보기만). A의 참·거짓 조회(ACC-07-01)
    boolean isCommunityWritable(Long memberId) {
        return accountStatusChecker.isCommunityWritable(memberId);
    }

    // 원래 여행이 휴지통(또는 없는 여행)이면 true → 목록·상세·내 게시글에서 뺀다
    boolean isTrashed(Long tripId) {
        TripStatusReader reader = tripStatusReaderProvider.getIfAvailable();
        if (reader == null) {
            throw new IllegalStateException("TripStatusReader 구현 없음 — B 파트");
        }
        return reader.findStatus(tripId).map(status -> status != TripStatus.ACTIVE).orElse(true);
    }

    private List<PublicPost> fetch(Sort sort, String titlePattern, PublicPost cursor) {
        Limit limit = Limit.of(PAGE_SIZE + 1);
        if (sort == Sort.LIKES) {
            return cursor == null
                    ? publicPostRepository.findMostLiked(titlePattern, limit)
                    : publicPostRepository.findMostLikedAfter(titlePattern, cursor.getLikeCount(),
                            cursor.getPublishedAt(), cursor.getPostId(), limit);
        }
        return cursor == null
                ? publicPostRepository.findLatest(titlePattern, limit)
                : publicPostRepository.findLatestAfter(titlePattern, cursor.getPublishedAt(), cursor.getPostId(), limit);
    }

    // PUB-03-03 정렬: 없으면 최신순, 그 밖의 값은 INVALID_INPUT
    private static Sort readSort(String raw) {
        if (raw == null || raw.isEmpty()) return Sort.LATEST;
        try {
            return Sort.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    /**
     * PUB-03-02 제목 검색어 → LIKE 패턴.
     * 앞뒤 공백 제거 후 비면 검색어 없음("%"), 50자 초과면 INVALID_INPUT(화면은 50자에서 막음).
     * 일부 일치·대소문자 구분 안 함, %·_는 글자 그대로 찾는다(앞에 \).
     */
    static String titlePattern(String raw) {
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

    // 도시 ID 1 이상, 일수 1~7, page 0 이상
    private static void checkRange(Long cityId, Integer days, Integer page) {
        if ((cityId != null && cityId < 1) || (days != null && (days < 1 || days > DAYS_MAX))
                || (page != null && page < 0)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
