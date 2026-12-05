package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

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

/**
 * PUB-03 공개 목록·검색·정렬, PUB-04 공개 상세 서버 확인.
 * DB·A 체커·B 여행 상태는 가짜(Mock)로 둔다. 쿼리 문법은 서버를 켤 때 Hibernate가 검사한다.
 */
class PublicPostQueryServiceTest {

    private static final Long ME = 1L;

    private PublicPostRepository repository;
    private AccountStatusChecker account;
    private PostLikeRepository likes;
    private PostBookmarkRepository bookmarks;
    private TripService tripService;
    private ObjectProvider<TripStatusReader> readerProvider;
    private final Set<Long> trashedTrips = new HashSet<>(); // 휴지통에 있는 원래 여행
    private PublicScheduleReader scheduleReader;
    private CommunityNicknames nicknames;
    private PublicPostQueryService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(PublicPostRepository.class);
        account = mock(AccountStatusChecker.class);
        when(account.findLoginMemberId()).thenReturn(Optional.empty()); // 기본은 비회원
        // 가짜 B: trashedTrips에 있으면 TRASHED, 0 이하는 없는 여행, 나머지는 ACTIVE
        TripStatusReader reader = tripId -> tripId <= 0 ? Optional.empty()
                : Optional.of(trashedTrips.contains(tripId) ? TripStatus.TRASHED : TripStatus.ACTIVE);
        readerProvider = mock(ObjectProvider.class);
        when(readerProvider.getIfAvailable()).thenReturn(reader);
        likes = mock(PostLikeRepository.class);
        bookmarks = mock(PostBookmarkRepository.class);
        tripService = mock(TripService.class); // 기본: 원래 여행 정보 없음 → 일수 null
        scheduleReader = mock(PublicScheduleReader.class); // 기본: 빈 일정
        when(account.isCommunityWritable(anyLong())).thenReturn(true); // 기본: 이용 제한 아님 (A 참·거짓 조회)
        nicknames = mock(CommunityNicknames.class); // 가짜 A 닉네임: 기본은 아무도 없음 → "탈퇴한 회원"
        when(nicknames.nameOf(any())).thenReturn(CommunityNicknames.WITHDRAWN);
        when(nicknames.namesOf(any())).thenReturn(Map.of());
        service = new PublicPostQueryService(repository, account, readerProvider, likes, bookmarks, tripService,
                scheduleReader, nicknames);
    }

    // 게시물 한 개 (여행 ID = postId + 1000, 게시 시각은 postId가 클수록 늦게)
    private static PublicPost post(long postId, int likes, boolean isPublic, boolean adminHidden, Long authorId) {
        PublicPost p = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(p, "postId", postId);
        ReflectionTestUtils.setField(p, "tripId", postId + 1000);
        ReflectionTestUtils.setField(p, "authorId", authorId);
        ReflectionTestUtils.setField(p, "postTitle", "여행 " + postId);
        ReflectionTestUtils.setField(p, "postIntro", "소개 " + postId);
        ReflectionTestUtils.setField(p, "isPublic", isPublic);
        ReflectionTestUtils.setField(p, "adminHidden", adminHidden);
        ReflectionTestUtils.setField(p, "likeCount", likes);
        ReflectionTestUtils.setField(p, "publishedAt", LocalDateTime.of(2026, 11, 1, 0, 0).plusHours(postId));
        return p;
    }

    private static PublicPost open(long postId) {
        return post(postId, 0, true, false, 99L);
    }

    // postId from부터 하나씩 줄어드는 공개 게시물 n개 (최신순 순서)
    private static List<PublicPost> openPosts(long from, int n) {
        return IntStream.range(0, n).mapToObj(i -> open(from - i)).toList();
    }

    private static PostSearchRequest search(String sort, String q, Long after) {
        return new PostSearchRequest(sort, q, null, null, after, null);
    }

    private static List<Long> ids(PageResponse<PostListResponse> res) {
        return res.content().stream().map(PostListResponse::postId).toList();
    }

    private static void assertError(ErrorCode expected, Executable action) {
        BusinessException e = assertThrows(BusinessException.class, action);
        assertEquals(expected, e.getErrorCode());
    }

    // ---- PUB-03-02 제목 검색어 ----

    @Test
    void 검색어가_없거나_공백뿐이면_모두_일치() {
        assertEquals("%", PublicPostQueryService.titlePattern(null));
        assertEquals("%", PublicPostQueryService.titlePattern("   "));
    }

    @Test
    void 검색어는_소문자로_일부_일치하고_특수문자는_글자_그대로() {
        assertEquals("%tokyo%", PublicPostQueryService.titlePattern("  TOKYO "));
        assertEquals("%100\\%\\_\\\\%", PublicPostQueryService.titlePattern("100%_\\"));
    }

    @Test
    void 검색어는_50자까지_이모지도_한_글자() {
        assertEquals("%" + "가".repeat(49) + "😀%", PublicPostQueryService.titlePattern("가".repeat(49) + "😀"));
        assertError(ErrorCode.INVALID_INPUT, () -> PublicPostQueryService.titlePattern("가".repeat(51)));
    }

    @Test
    void 정렬_일수_page가_이상하면_INVALID_INPUT() {
        assertError(ErrorCode.INVALID_INPUT, () -> service.getPublicPosts(search("OLD", null, null)));
        assertError(ErrorCode.INVALID_INPUT,
                () -> service.getPublicPosts(new PostSearchRequest(null, null, null, 8, null, null)));
        assertError(ErrorCode.INVALID_INPUT,
                () -> service.getPublicPosts(new PostSearchRequest(null, null, 0L, null, null, null)));
        assertError(ErrorCode.INVALID_INPUT,
                () -> service.getPublicPosts(new PostSearchRequest(null, null, null, null, null, -1)));
    }

    // ---- PUB-03-01·03 목록·이어 받기 ----

    @Test
    void 최신순_첫_10개와_다음이_있는지() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(openPosts(30, 11));
        when(repository.findOpenTripIds("%")).thenReturn(IntStream.rangeClosed(1, 24).mapToObj(i -> i + 1000L).toList());

        PageResponse<PostListResponse> res = service.getPublicPosts(search(null, null, null));

        assertEquals(List.of(30L, 29L, 28L, 27L, 26L, 25L, 24L, 23L, 22L, 21L), ids(res));
        assertTrue(res.hasNext());
        assertEquals(24, res.totalElements()); // "검색 결과 24개"
        assertEquals(3, res.totalPages());
        assertEquals(0, res.page());
        assertEquals(10, res.size());
    }

    @Test
    void 마지막_묶음이면_다음이_없다() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(openPosts(4, 4));
        when(repository.findOpenTripIds("%")).thenReturn(List.of());

        PageResponse<PostListResponse> res = service.getPublicPosts(search("LATEST", null, null));

        assertEquals(4, res.content().size());
        assertFalse(res.hasNext());
    }

    @Test
    void 이어_받기는_마지막_카드의_정렬_값_다음부터() {
        PublicPost last = post(21, 5, true, false, 99L);
        when(repository.findById(21L)).thenReturn(Optional.of(last));
        when(repository.findMostLikedAfter(eq("%"), eq(5), eq(last.getPublishedAt()), eq(21L), any(Limit.class)))
                .thenReturn(openPosts(20, 3));

        PageResponse<PostListResponse> res = service.getPublicPosts(new PostSearchRequest("LIKES", null, null, null, 21L, 2));

        assertEquals(List.of(20L, 19L, 18L), ids(res));
        assertEquals(2, res.page()); // 화면이 보낸 page를 그대로 돌려줌
        verify(repository, never()).findMostLiked(any(), any());
    }

    @Test
    void 이어_받을_마지막_카드가_없으면_INVALID_INPUT() {
        when(repository.findById(77L)).thenReturn(Optional.empty());

        assertError(ErrorCode.INVALID_INPUT, () -> service.getPublicPosts(search(null, null, 77L)));
    }

    @Test
    void 휴지통_여행은_빼고_10개가_찰_때까지_더_읽는다() {
        List<PublicPost> first = openPosts(30, 11); // 30~20
        trashedTrips.add(1029L); // 29번 게시물의 여행
        trashedTrips.add(1025L); // 25번
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(first);
        PublicPost lastOfBatch = first.get(10); // 20번
        when(repository.findLatestAfter(eq("%"), eq(lastOfBatch.getPublishedAt()), eq(20L), any(Limit.class)))
                .thenReturn(openPosts(19, 5));
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1030L, 1029L, 1025L, 1019L, 0L)); // 0 = 없는 여행

        PageResponse<PostListResponse> res = service.getPublicPosts(search(null, null, null));

        assertEquals(List.of(30L, 28L, 27L, 26L, 24L, 23L, 22L, 21L, 20L, 19L), ids(res));
        assertTrue(res.hasNext()); // 18번이 남음
        assertEquals(2, res.totalElements()); // 휴지통·없는 여행 제외
    }

    @Test
    void 제목_검색어를_패턴으로_넘긴다() {
        when(repository.findLatest(eq("%도쿄%"), any(Limit.class))).thenReturn(List.of(open(3)));
        when(repository.findOpenTripIds("%도쿄%")).thenReturn(List.of(1003L));

        PageResponse<PostListResponse> res = service.getPublicPosts(search(null, " 도쿄 ", null));

        assertEquals(List.of(3L), ids(res));
        assertEquals(1, res.totalElements());
    }

    @Test
    void 목록_카드는_원래_여행의_도시_이름과_일수_도쿄_4일() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(List.of(open(3)));
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1003L));
        when(tripService.findBasicInfo(1003L)).thenReturn(Optional.of(tokyo4Days()));

        PostListResponse card = service.getPublicPosts(search(null, null, null)).content().get(0);

        assertEquals("여행 3", card.title());
        assertEquals("도쿄", card.cityName());
        assertEquals(4, card.days());
        assertEquals("탈퇴한 회원", card.authorNickname()); // 가짜 A에 닉네임이 없음
    }

    @Test
    void 원래_여행_정보를_못_읽으면_카드의_도시_일수는_null() {
        PostListResponse card = service.toCard(open(3));

        assertNull(card.cityName());
        assertNull(card.days());
    }

    @Test
    void B의_여행_상태_조회가_없으면_목록을_부를_때_오류() {
        when(readerProvider.getIfAvailable()).thenReturn(null);
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(List.of(open(3)));

        assertThrows(IllegalStateException.class, () -> service.getPublicPosts(search(null, null, null)));
    }

    // ---- PUB-04-01·03 상세 ----

    @Test
    void 비공개_관리자숨김_휴지통_없는_게시물은_볼_수_없다() {
        when(repository.findById(1L)).thenReturn(Optional.of(post(1, 0, false, false, 99L)));
        when(repository.findById(2L)).thenReturn(Optional.of(post(2, 0, true, true, 99L)));
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));
        trashedTrips.add(1003L);
        when(repository.findById(4L)).thenReturn(Optional.empty());

        for (long id = 1; id <= 4; id++) {
            long postId = id;
            assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.getPublicPostDetail(postId));
        }
        assertEquals("볼 수 없는 게시물이에요.", ErrorCode.PUBLIC_POST_NOT_VISIBLE.getMessage());
    }

    @Test
    void 휴지통에서_복원되면_다시_보인다_IS_PUBLIC은_그대로() {
        PublicPost p = open(3);
        when(repository.findById(3L)).thenReturn(Optional.of(p));
        trashedTrips.add(1003L);
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.getPublicPostDetail(3L));

        trashedTrips.remove(1003L); // 복원
        assertEquals(3L, service.getPublicPostDetail(3L).postId());
        assertTrue(p.getIsPublic());
    }

    @Test
    void 비회원이_보면_viewer는_모두_false() {
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));

        PostDetailResponse r = service.getPublicPostDetail(3L);

        assertEquals(PostDetailResponse.Viewer.GUEST, r.viewer());
        assertEquals("소개 3", r.intro());
        assertTrue(r.schedule().isEmpty()); // 가짜 B 시간표가 비어 있음
        verify(account, never()).isCommunityWritable(anyLong());
    }

    @Test
    void 상세_일정은_원래_여행의_공개_일정() {
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));
        List<PostDetailResponse.PublicDay> days = List.of(new PostDetailResponse.PublicDay(1, List.of()));
        when(scheduleReader.read(1003L)).thenReturn(days); // 게시물 3의 원래 여행

        assertEquals(days, service.getPublicPostDetail(3L).schedule());
    }

    @Test
    void 내_게시물이면_mine() {
        when(account.findLoginMemberId()).thenReturn(Optional.of(ME));
        when(repository.findById(3L)).thenReturn(Optional.of(post(3, 0, true, false, ME)));

        PostDetailResponse.Viewer v = service.getPublicPostDetail(3L).viewer();

        assertTrue(v.loggedIn());
        assertTrue(v.mine());
        assertTrue(v.communityWritable());
    }

    @Test
    void 이용_제한_회원이면_communityWritable이_false() {
        when(account.findLoginMemberId()).thenReturn(Optional.of(ME));
        when(account.isCommunityWritable(ME)).thenReturn(false); // A: 이용 제한 중
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));

        PostDetailResponse.Viewer v = service.getPublicPostDetail(3L).viewer();

        assertTrue(v.loggedIn());
        assertFalse(v.mine());
        assertFalse(v.communityWritable());
    }

    @Test
    void 로그인_회원이면_내_좋아요_북마크_여부를_채운다() {
        when(account.findLoginMemberId()).thenReturn(Optional.of(ME));
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));
        when(likes.existsByPostIdAndMemberId(3L, ME)).thenReturn(true);
        when(bookmarks.existsByPostIdAndMemberId(3L, ME)).thenReturn(false);

        PostDetailResponse.Viewer v = service.getPublicPostDetail(3L).viewer();

        assertTrue(v.liked());
        assertFalse(v.bookmarked());
    }

    @Test
    void 보이는지_검사는_공개_숨김_휴지통을_모두_본다() {
        trashedTrips.add(1004L);
        assertTrue(service.isVisible(open(3)));
        assertFalse(service.isVisible(post(3, 0, false, false, 99L)));
        assertFalse(service.isVisible(post(3, 0, true, true, 99L)));
        assertFalse(service.isVisible(open(4)));
    }

    @Test
    void 상세는_원래_여행의_도시_이름_지도_제공자_일수() {
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));
        when(tripService.findBasicInfo(1003L)).thenReturn(Optional.of(tokyo4Days()));

        PostDetailResponse r = service.getPublicPostDetail(3L);

        assertEquals("도쿄", r.cityName());
        assertEquals("GOOGLE", r.mapProvider());
        assertEquals(4, r.days()); // 3박 4일
    }

    @Test
    void 원래_여행_정보를_못_읽으면_상세의_도시_지도_일수는_null() {
        when(repository.findById(3L)).thenReturn(Optional.of(open(3)));

        PostDetailResponse r = service.getPublicPostDetail(3L);

        assertNull(r.cityName());
        assertNull(r.mapProvider());
        assertNull(r.days());
    }

    // 원래 여행: 도쿄(구글 지도) 11/20~11/23
    private static TripBasicInfo tokyo4Days() {
        return new TripBasicInfo(2, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 23), "JP",
                3L, "도쿄", "GOOGLE", "TRANSIT_WALK");
    }

    // ---- PUB-03-02 도시·일수 검색 (원래 여행에서 찾음) ----

    // 원래 여행: 도시 cityId, 11/20부터 days일
    private static Optional<TripBasicInfo> trip(long cityId, int days) {
        return Optional.of(new TripBasicInfo(2, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 20).plusDays(days - 1L),
                "JP", cityId, "도시" + cityId, "GOOGLE", "TRANSIT_WALK"));
    }

    private static PostSearchRequest filter(Long cityId, Integer days) {
        return new PostSearchRequest(null, null, cityId, days, null, null);
    }

    // 게시물 3·2·1 (여행 1003·1002·1001): 도쿄(3번) 4일 / 오사카(5번) 4일 / 도쿄(3번) 2일
    private void threePosts() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(openPosts(3, 3));
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1003L, 1002L, 1001L));
        when(tripService.findBasicInfo(1003L)).thenReturn(trip(3, 4));
        when(tripService.findBasicInfo(1002L)).thenReturn(trip(5, 4));
        when(tripService.findBasicInfo(1001L)).thenReturn(trip(3, 2));
    }

    @Test
    void 도시로_거른다() {
        threePosts();

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(3L, null));

        assertEquals(List.of(3L, 1L), ids(res));
        assertEquals(2, res.totalElements()); // "검색 결과 2개"
    }

    @Test
    void 일수로_거른다_고른_일수와_같은_여행만() {
        threePosts();

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(null, 4));

        assertEquals(List.of(3L, 2L), ids(res));
        assertEquals(2, res.totalElements());
    }

    @Test
    void 도시와_일수는_모두_만족해야_한다() {
        threePosts();

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(3L, 2));

        assertEquals(List.of(1L), ids(res));
        assertEquals(1, res.totalElements());
        assertEquals("도시3", res.content().get(0).cityName());
        assertEquals(2, res.content().get(0).days());
    }

    @Test
    void 조건에_맞는_게_없으면_빈_목록과_0개() {
        threePosts();

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(9L, null));

        assertTrue(res.content().isEmpty());
        assertEquals(0, res.totalElements());
        assertFalse(res.hasNext());
    }

    @Test
    void 조건이_있는데_원래_여행을_못_읽으면_뺀다() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(openPosts(3, 1));
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1003L)); // findBasicInfo는 빈 값

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(3L, null));

        assertTrue(res.content().isEmpty());
        assertEquals(0, res.totalElements());
    }

    @Test
    void 조건에_맞는_10개가_찰_때까지_다음_묶음을_더_읽는다() {
        List<PublicPost> first = openPosts(30, 11); // 30~20
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(first);
        when(repository.findLatestAfter(eq("%"), eq(first.get(10).getPublishedAt()), eq(20L), any(Limit.class)))
                .thenReturn(openPosts(19, 11)); // 19~9
        // 짝수 번호 게시물만 도쿄 3일
        for (long id = 9; id <= 30; id++) {
            when(tripService.findBasicInfo(id + 1000)).thenReturn(id % 2 == 0 ? trip(3, 3) : trip(5, 3));
        }
        when(repository.findOpenTripIds("%")).thenReturn(List.of());

        PageResponse<PostListResponse> res = service.getPublicPosts(filter(3L, 3));

        assertEquals(List.of(30L, 28L, 26L, 24L, 22L, 20L, 18L, 16L, 14L, 12L), ids(res));
        assertTrue(res.hasNext()); // 10번이 남음
    }

    @Test
    void 도시_일수_조건이_없으면_전체_수를_셀_때_원래_여행을_읽지_않는다() {
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(List.of());
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1003L, 1002L));

        assertEquals(2, service.getPublicPosts(search(null, null, null)).totalElements());
        verify(tripService, never()).findBasicInfo(anyLong());
    }

    @Test
    void 조건_검사() {
        assertTrue(PublicPostQueryService.matches(Optional.empty(), null, null)); // 조건 없음
        assertTrue(PublicPostQueryService.matches(trip(3, 4), 3L, 4));
        assertFalse(PublicPostQueryService.matches(trip(3, 4), 3L, 3));
        assertFalse(PublicPostQueryService.matches(trip(3, 4), 5L, null));
        assertFalse(PublicPostQueryService.matches(Optional.empty(), null, 4));
    }

    // ---- 작성자 닉네임 (A MemberService, ACC-05-01·ACC-06-03) ----

    @Test
    void 상세_작성자_닉네임은_A에서_읽는다() {
        when(repository.findById(3L)).thenReturn(Optional.of(post(3, 0, true, false, 77L)));
        when(nicknames.nameOf(77L)).thenReturn("여행자");

        assertEquals("여행자", service.getPublicPostDetail(3L).authorNickname());
    }

    @Test
    void 목록_닉네임은_한_번에_읽고_없으면_탈퇴한_회원() {
        PublicPost a = post(5, 0, true, false, 77L);
        PublicPost b = post(4, 0, true, false, 88L); // 탈퇴 처리 중 → A 결과에 없음
        when(repository.findLatest(eq("%"), any(Limit.class))).thenReturn(List.of(a, b));
        when(repository.findOpenTripIds("%")).thenReturn(List.of(1005L, 1004L));
        when(nicknames.namesOf(List.of(77L, 88L))).thenReturn(Map.of(77L, "여행자"));

        List<PostListResponse> cards = service.getPublicPosts(new PostSearchRequest(null, null, null, null, null, null)).content();

        assertEquals("여행자", cards.get(0).authorNickname());
        assertEquals("탈퇴한 회원", cards.get(1).authorNickname());
        verify(nicknames).namesOf(List.of(77L, 88L)); // 카드마다 따로 읽지 않음
    }

    // ---- PUB-03-02 [도시 ▼] 목록 ----

    private static TripBasicInfo city(Long cityId, String name) {
        return new TripBasicInfo(2, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), "KR", cityId, name, "KAKAO", "CAR");
    }

    @Test
    void 도시_목록은_공개_중인_게시물의_도시만_한_번씩_가나다순() {
        when(repository.findOpenTripIds("%")).thenReturn(List.of(11L, 12L, 13L, 14L, 15L, 16L, 17L));
        when(tripService.findBasicInfo(11L)).thenReturn(Optional.of(city(5L, "광주")));
        when(tripService.findBasicInfo(12L)).thenReturn(Optional.of(city(3L, "강릉")));
        when(tripService.findBasicInfo(13L)).thenReturn(Optional.of(city(5L, "광주"))); // 같은 도시는 한 번만
        when(tripService.findBasicInfo(14L)).thenReturn(Optional.of(city(4L, "경주")));
        when(tripService.findBasicInfo(15L)).thenReturn(Optional.of(city(9L, "Osaka")));
        when(tripService.findBasicInfo(16L)).thenReturn(Optional.empty()); // 원래 여행을 못 읽으면 뺌
        when(tripService.findBasicInfo(17L)).thenReturn(Optional.of(city(7L, "제주")));
        trashedTrips.add(17L); // 휴지통 여행의 도시는 뺌

        List<CityOptionResponse> r = service.getCityOptions();

        assertEquals(List.of(new CityOptionResponse(9L, "Osaka"), new CityOptionResponse(3L, "강릉"),
                new CityOptionResponse(4L, "경주"), new CityOptionResponse(5L, "광주")), r);
    }

    @Test
    void 공개_중인_게시물이_없으면_빈_목록() {
        when(repository.findOpenTripIds("%")).thenReturn(List.of());

        assertTrue(service.getCityOptions().isEmpty());
    }

    // ===== ADM-02-02 관리자 신고 상세의 게시물 지금 내용 (권한은 A) =====

    @Test
    void 관리자_게시물_미리보기는_비공개_관리자_비공개도_보여_주고_없으면_빈_값() {
        PublicPost hidden = post(5, 0, false, true, 77L);
        ReflectionTestUtils.setField(hidden, "postImageUrl", "/api/images/post/a.jpg");
        ReflectionTestUtils.setField(hidden, "updatedAt", LocalDateTime.of(2026, 12, 1, 10, 0));
        when(repository.findById(5L)).thenReturn(Optional.of(hidden));
        when(repository.findById(404L)).thenReturn(Optional.empty());
        when(nicknames.nameOf(77L)).thenReturn("여행자");

        PostAdminPreviewResponse res = service.previewForAdmin(5L).orElseThrow();

        assertEquals("여행 5", res.title());
        assertEquals("소개 5", res.intro());
        assertEquals("/api/images/post/a.jpg", res.imageUrl());
        assertEquals(77L, res.authorId());
        assertEquals("여행자", res.authorNickname());
        assertEquals(false, res.isPublic());
        assertEquals(true, res.adminHidden());
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 0), res.updatedAt());
        assertEquals(Optional.empty(), service.previewForAdmin(404L));
    }
}
