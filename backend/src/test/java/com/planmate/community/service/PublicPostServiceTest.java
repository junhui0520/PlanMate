package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageStorage;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.AdminPostStateResponse;
import com.planmate.community.dto.MyPostResponse;
import com.planmate.community.dto.PostCreateRequest;
import com.planmate.community.dto.PostImageAction;
import com.planmate.community.dto.PostPreviewResponse;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.dto.PostUpdateRequest;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostCommentRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.schedule.dto.ShareBlockingWarning;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.service.ScheduleWarningService;
import com.planmate.schedule.entity.Visit;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;

/**
 * PUB-01 공유하기·미리보기·게시, PUB-02-02 비공개 전환, PUB-02-05 제목·소개 수정 서버 확인.
 * DB·A 체커·B 여행 상태·같은 요청 확인은 가짜(Mock)로 둔다.
 */
class PublicPostServiceTest {

    private static final Long ME = 1L;
    private static final Long TRIP = 50L;
    private static final String KEY = "3f8c2a9e-1b47-4c6d-9a0e-5d2f7b8c1e34";

    private PublicPostRepository posts;
    private AccountStatusChecker account;
    private TripAccessChecker tripAccess;
    private TripStatusReader tripStatus;
    private TripService tripService;
    private DuplicateRequestChecker duplicate;
    private PublicPostQueryService query;
    private PostCommentRepository comments;
    private PublicScheduleReader scheduleReader;
    private CommunityNicknames nicknames;
    private ImageStorage images;
    private PostImageService postImages;
    private ScheduleWarningService scheduleWarnings;
    private PublicPostService service;

    @BeforeEach
    void setUp() {
        posts = mock(PublicPostRepository.class);
        account = mock(AccountStatusChecker.class);
        tripAccess = mock(TripAccessChecker.class); // 기본: 소유자 검사 통과
        tripStatus = mock(TripStatusReader.class);
        tripService = mock(TripService.class);
        duplicate = mock(DuplicateRequestChecker.class);
        query = mock(PublicPostQueryService.class);
        when(account.requireLoginMemberId()).thenReturn(ME);
        when(tripStatus.findStatus(TRIP)).thenReturn(Optional.of(TripStatus.ACTIVE));
        when(posts.findByTripId(TRIP)).thenReturn(Optional.empty());
        when(posts.saveAndFlush(any(PublicPost.class))).thenAnswer(inv -> {
            PublicPost p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "postId", 7L);
            return p;
        });
        comments = mock(PostCommentRepository.class);
        when(query.isCommunityWritable(ME)).thenReturn(true);
        admin = mock(AdminAccessChecker.class);
        when(admin.requireAdmin()).thenReturn(99L);
        scheduleReader = mock(PublicScheduleReader.class); // 기본: 원래 여행 1일차에 방문 1개
        when(scheduleReader.readTimetable(TRIP)).thenReturn(timetable(true));
        nicknames = mock(CommunityNicknames.class);
        when(nicknames.nameOf(ME)).thenReturn("여행자");
        when(nicknames.withdrawnIdsForQuery()).thenReturn(Set.of(CommunityNicknames.NO_MEMBER));
        images = mock(ImageStorage.class); // 예전 방식 사진 파일 지우기만
        postImages = mock(PostImageService.class); // 기본: 검사 통과, 저장하면 새 주소
        when(postImages.check(any())).thenReturn(new PostImageService.CheckedImage(new byte[] {1}, "image/png"));
        when(postImages.save(anyLong(), any())).thenAnswer(inv -> NEW_URL_PREFIX + inv.getArgument(0) + "/image?v=1");
        scheduleWarnings = mock(ScheduleWarningService.class); // 기본: 공유를 막는 경고 없음 (B)
        when(scheduleWarnings.findShareBlockingWarning(TRIP)).thenReturn(ShareBlockingWarning.of(List.of()));
        service = new PublicPostService(posts, account, tripAccess, tripStatus, tripService, duplicate, query, comments, admin,
                scheduleReader, nicknames, postImages, scheduleWarnings, images);
    }

    // 원래 여행 시간표 (B): 2일. withVisit이면 1일차에 카카오 장소 방문 1개(메모 있음)
    private static TimetableResponse timetable(boolean withVisit) {
        List<TimetableResponse.VisitItem> visits = withVisit
                ? List.of(new TimetableResponse.VisitItem(1L, 2L, "09:00", 60, Visit.PinType.NONE, 0,
                        new TimetableResponse.Place(PlaceResponse.Provider.KAKAO, "123", "경복궁", "서울", null, null,
                                PlaceResponse.Category.ATTRACTION, true),
                        new TimetableResponse.Memo("메모", ME, LocalDateTime.of(2026, 11, 1, 9, 0), 0)))
                : List.of();
        return new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), visits),
                new TimetableResponse.Day(2, LocalDate.of(2026, 11, 21), List.of())));
    }

    // 이미 있는 게시물 (likeCount 12, 처음 게시 10.20)
    private static PublicPost existing(long postId, boolean isPublic, boolean adminHidden) {
        PublicPost p = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(p, "postId", postId);
        ReflectionTestUtils.setField(p, "tripId", TRIP);
        ReflectionTestUtils.setField(p, "authorId", ME);
        ReflectionTestUtils.setField(p, "postTitle", "예전 제목");
        ReflectionTestUtils.setField(p, "postIntro", "예전 소개");
        ReflectionTestUtils.setField(p, "isPublic", isPublic);
        ReflectionTestUtils.setField(p, "adminHidden", adminHidden);
        ReflectionTestUtils.setField(p, "likeCount", 12);
        ReflectionTestUtils.setField(p, "publishedAt", LocalDate.of(2026, 10, 20).atStartOfDay());
        return p;
    }

    private static PostCreateRequest create(String title, String intro) {
        return new PostCreateRequest(KEY, title, intro, null);
    }

    private static void assertError(ErrorCode expected, Executable action) {
        BusinessException e = assertThrows(BusinessException.class, action);
        assertEquals(expected, e.getErrorCode());
    }

    // ---- PUB-01-01 공개용 제목·소개 규칙 ----

    @Test
    void 제목은_앞뒤_공백을_지우고_제어문자는_공백_1칸() {
        assertEquals("도쿄 가족 여행", PublicPostService.checkTitle("  도쿄\n\n가족\t여행 "));
    }

    @Test
    void 제목이_비거나_공백뿐이면_공개용_제목을_입력해_주세요() {
        assertError(ErrorCode.POST_TITLE_REQUIRED, () -> PublicPostService.checkTitle(null));
        assertError(ErrorCode.POST_TITLE_REQUIRED, () -> PublicPostService.checkTitle("   "));
        assertEquals("공개용 제목을 입력해 주세요.", ErrorCode.POST_TITLE_REQUIRED.getMessage());
    }

    @Test
    void 제목은_40자까지_이모지도_한_글자() {
        assertEquals(40, PublicPostService.checkTitle("가".repeat(39) + "😀").codePointCount(0, 41));
        assertError(ErrorCode.INVALID_INPUT, () -> PublicPostService.checkTitle("가".repeat(41)));
    }

    @Test
    void 소개는_줄바꿈만_허용하고_비면_null() {
        assertEquals("오전엔 관광\n오후엔 공원", PublicPostService.checkIntro(" 오전엔 관광\r\n오후엔 공원 "));
        assertEquals("줄 바꿈 아님", PublicPostService.checkIntro("줄\t바꿈 아님"));
        assertNull(PublicPostService.checkIntro("  \n "));
        assertNull(PublicPostService.checkIntro(null));
        assertError(ErrorCode.INVALID_INPUT, () -> PublicPostService.checkIntro("가".repeat(101)));
    }

    // ---- PUB-01-01 공유하기 상태 ----

    @Test
    void 공유한_적_없으면_NONE() {
        assertEquals(PostShareStatusResponse.Status.NONE, service.getShareStatus(TRIP).status());
        verify(tripAccess).requireOwner(TRIP, ME, ErrorCode.POST_OWNER_ONLY);
    }

    @Test
    void 비공개로_바꾼_게시물이면_PRIVATE와_예전_제목_소개() {
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, false, false)));

        PostShareStatusResponse r = service.getShareStatus(TRIP);

        assertEquals(PostShareStatusResponse.Status.PRIVATE, r.status());
        assertEquals("예전 제목", r.title());
        assertEquals("예전 소개", r.intro());
    }

    @Test
    void 공개_중이면_PUBLIC_관리자_비공개면_ADMIN_HIDDEN() {
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, true, false)));
        assertEquals(PostShareStatusResponse.Status.PUBLIC, service.findShareStatus(TRIP).status());

        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, true, true)));
        assertEquals(PostShareStatusResponse.Status.ADMIN_HIDDEN, service.findShareStatus(TRIP).status());
    }

    @Test
    void 소유자가_아니면_공유_상태도_볼_수_없다() {
        doThrow(new BusinessException(ErrorCode.POST_OWNER_ONLY)).when(tripAccess).requireOwner(TRIP, ME, ErrorCode.POST_OWNER_ONLY);

        assertError(ErrorCode.POST_OWNER_ONLY, () -> service.getShareStatus(TRIP));
        assertEquals("여행 소유자만 공개할 수 있어요.", ErrorCode.POST_OWNER_ONLY.getMessage());
    }

    // ---- PUB-01-02 미리보기 ----

    @Test
    void 미리보기는_도시_이름_지도_제공자_일수를_채우고_저장하지_않는다() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(4, LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 23), "JP", 3L, "도쿄", "GOOGLE", "TRANSIT_WALK")));

        PostPreviewResponse r = service.getPreview(TRIP);

        assertEquals("도쿄", r.cityName());
        assertEquals("GOOGLE", r.mapProvider());
        assertEquals(4, r.days());
        verify(posts, never()).saveAndFlush(any());
    }

    @Test
    void 미리보기_일정은_원래_여행_시간표에서_공개_값만_고른_것() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 21), "KR", 1L, "서울", "KAKAO", "CAR")));
        List<PostDetailResponse.PublicDay> days = List.of(new PostDetailResponse.PublicDay(1, List.of()));
        when(scheduleReader.toPublic(any(TimetableResponse.class))).thenReturn(days);

        assertEquals(days, service.getPreview(TRIP).schedule());
        assertEquals("여행자", service.getPreview(TRIP).authorNickname()); // 게시할 사람(나)의 닉네임
    }

    @Test
    void 방문_일정이_없으면_미리보기도_게시도_막는다() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 21), "KR", 1L, "서울", "KAKAO", "CAR")));
        when(scheduleReader.readTimetable(TRIP)).thenReturn(timetable(false));

        assertError(ErrorCode.POST_SCHEDULE_EMPTY, () -> service.getPreview(TRIP));
        assertError(ErrorCode.POST_SCHEDULE_EMPTY, () -> service.publish(TRIP, create("제목", null), null));
        assertEquals("일정을 추가한 뒤 공유할 수 있어요.", ErrorCode.POST_SCHEDULE_EMPTY.getMessage());
        verify(posts, never()).saveAndFlush(any());
        verify(duplicate, never()).record(any(), any(), any());
    }

    // ---- PUB-01-03 게시 ----

    @Test
    void 처음_게시하면_공개_게시물을_만들고_요청을_기록한다() {
        assertEquals(7L, service.publish(TRIP, create("  도쿄 여행 ", "소개"), null).postId());

        verify(posts).saveAndFlush(any(PublicPost.class));
        verify(duplicate).record(KEY, ME, TRIP);
    }

    @Test
    void 처음_게시한_게시물은_공개_좋아요_0_처음_게시_시각_있음() {
        PublicPost p = PublicPost.publish(TRIP, ME, "제목", null);

        assertTrue(p.getIsPublic());
        assertFalse(p.getAdminHidden());
        assertEquals(0, p.getLikeCount());
        assertNotNull(p.getPublishedAt());
        assertNull(p.getUpdatedAt());
        assertNull(p.getPostImageUrl()); // 사진 없이 게시
    }

    @Test
    void 비공개였던_게시물은_같은_게시물을_다시_공개한다_좋아요_유지() {
        PublicPost old = existing(7, false, false);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(old));

        assertEquals(7L, service.publish(TRIP, create("새 제목", "새 소개"), null).postId());

        assertTrue(old.getIsPublic());
        assertEquals("새 제목", old.getPostTitle());
        assertEquals("새 소개", old.getPostIntro());
        assertEquals(12, old.getLikeCount());
        assertEquals(LocalDate.of(2026, 10, 20).atStartOfDay(), old.getPublishedAt()); // 처음 게시 시각 그대로
        assertNotNull(old.getUpdatedAt());
        verify(posts, never()).saveAndFlush(any());
    }

    @Test
    void 이미_공개_중이면_다시_게시할_수_없다() {
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, true, false)));

        assertError(ErrorCode.POST_ALREADY_PUBLIC, () -> service.publish(TRIP, create("제목", null), null));
        verify(duplicate, never()).record(any(), any(), any());
        assertEquals("이미 공개한 여행이에요.", ErrorCode.POST_ALREADY_PUBLIC.getMessage());
    }

    @Test
    void 관리자가_비공개로_바꾼_게시물은_다시_공유할_수_없다() {
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, false, true)));

        assertError(ErrorCode.POST_ADMIN_HIDDEN, () -> service.publish(TRIP, create("제목", null), null));
    }

    @Test
    void 동시에_같은_여행을_게시해_유일_조건에_걸리면_이미_공개() {
        when(posts.saveAndFlush(any(PublicPost.class))).thenThrow(new DataIntegrityViolationException("UQ_PUBLIC_POST_01"));

        assertError(ErrorCode.POST_ALREADY_PUBLIC, () -> service.publish(TRIP, create("제목", null), null));
    }

    @Test
    void 같은_요청을_다시_보내면_이전_게시물을_그대로_돌려준다() {
        RequestLog log = RequestLog.success(KEY, ME, TRIP);
        when(duplicate.findProcessed(KEY, ME)).thenReturn(Optional.of(log));
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, true, false)));

        assertEquals(7L, service.publish(TRIP, create("제목", null), null).postId());
        verify(posts, never()).saveAndFlush(any());
    }

    @Test
    void 휴지통_여행은_게시할_수_없다() {
        when(tripStatus.findStatus(TRIP)).thenReturn(Optional.of(TripStatus.TRASHED));

        assertError(ErrorCode.POST_TRIP_TRASHED, () -> service.publish(TRIP, create("제목", null), null));
        assertError(ErrorCode.POST_TRIP_TRASHED, () -> service.getPreview(TRIP));
        assertEquals("휴지통에 있는 여행은 게시할 수 없어요.", ErrorCode.POST_TRIP_TRASHED.getMessage());
    }

    @Test
    void 이용_제한_회원은_게시할_수_없다() {
        doThrow(new BusinessException(ErrorCode.POST_RESTRICTED)).when(account).requireCommunityWritable(ME, ErrorCode.POST_RESTRICTED);

        assertError(ErrorCode.POST_RESTRICTED, () -> service.publish(TRIP, create("제목", null), null));
        assertError(ErrorCode.POST_RESTRICTED, () -> service.getPreview(TRIP));
        assertEquals("이용 제한 중에는 게시할 수 없어요.", ErrorCode.POST_RESTRICTED.getMessage());
    }

    @Test
    void 소유자가_아니면_게시할_수_없다() {
        doThrow(new BusinessException(ErrorCode.POST_OWNER_ONLY)).when(tripAccess).requireOwner(TRIP, ME, ErrorCode.POST_OWNER_ONLY);

        assertError(ErrorCode.POST_OWNER_ONLY, () -> service.publish(TRIP, create("제목", null), null));
        verify(posts, never()).saveAndFlush(any());
    }

    @Test
    void 제목이_비면_게시할_수_없다() {
        assertError(ErrorCode.POST_TITLE_REQUIRED, () -> service.publish(TRIP, create(" ", null), null));
    }

    // ---- PUB-02-05 제목·소개 수정 ----

    @Test
    void 제목_소개만_고치고_수정_시각을_기록한다() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        service.updateInfo(7L, new PostUpdateRequest(" 고친 제목 ", null, null), null);

        assertEquals("고친 제목", p.getPostTitle());
        assertNull(p.getPostIntro());
        assertNotNull(p.getUpdatedAt());
        assertEquals(12, p.getLikeCount());
        assertEquals(LocalDate.of(2026, 10, 20).atStartOfDay(), p.getPublishedAt());
        verify(tripAccess).requireOwner(TRIP, ME, ErrorCode.EDIT_PERMISSION_DENIED);
        verify(query).getPublicPostDetail(7L); // 고친 뒤의 상세를 돌려줌
    }

    @Test
    void 공개_중이_아니면_수정할_수_없다() {
        when(posts.findById(7L)).thenReturn(Optional.of(existing(7, false, false)));
        when(posts.findById(8L)).thenReturn(Optional.of(existing(8, true, true)));

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.updateInfo(7L, new PostUpdateRequest("제목", null, null), null));
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.updateInfo(8L, new PostUpdateRequest("제목", null, null), null));
    }

    @Test
    void 소유자가_아니면_편집_권한이_없어요() {
        when(posts.findById(7L)).thenReturn(Optional.of(existing(7, true, false)));
        doThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED)).when(tripAccess)
                .requireOwner(TRIP, ME, ErrorCode.EDIT_PERMISSION_DENIED);

        assertError(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.updateInfo(7L, new PostUpdateRequest("제목", null, null), null));
        assertError(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.makePrivate(7L));
    }

    @Test
    void 이용_제한_회원은_수정도_비공개_전환도_불가() {
        doThrow(new BusinessException(ErrorCode.COMMUNITY_FEATURE_RESTRICTED)).when(account)
                .requireCommunityWritable(ME, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);

        assertError(ErrorCode.COMMUNITY_FEATURE_RESTRICTED, () -> service.updateInfo(7L, new PostUpdateRequest("제목", null, null), null));
        assertError(ErrorCode.COMMUNITY_FEATURE_RESTRICTED, () -> service.makePrivate(7L));
        verify(posts, never()).findById(anyLong());
    }

    // ---- PUB-02-02 비공개 전환 ----

    @Test
    void 비공개로_바꿔도_좋아요_제목은_그대로() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        service.makePrivate(7L);

        assertFalse(p.getIsPublic());
        assertEquals(12, p.getLikeCount());
        assertEquals("예전 제목", p.getPostTitle());
    }

    @Test
    void 관리자_숨김이어도_비공개_전환은_된다_이미_비공개면_그대로() {
        PublicPost hidden = existing(7, true, true);
        PublicPost already = existing(8, false, false);
        when(posts.findById(7L)).thenReturn(Optional.of(hidden));
        when(posts.findById(8L)).thenReturn(Optional.of(already));

        service.makePrivate(7L);
        service.makePrivate(8L);

        assertFalse(hidden.getIsPublic());
        assertFalse(already.getIsPublic());
    }

    @Test
    void 없는_게시물은_볼_수_없는_게시물() {
        when(posts.findById(eq(99L))).thenReturn(Optional.empty());

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.makePrivate(99L));
    }

    // ---- 대표 사진 (PUB-01-01·02-05, 12/06 조장 결정: 글과 사진을 한 번에, DB 저장) ----

    // 예전 방식(common/file) 사진 주소 — 공용 DB에 남아 있을 수 있음
    private static final String IMG_A = "/api/images/post/11111111-1111-1111-1111-111111111111.jpg";
    private static final String NEW_URL_PREFIX = "/api/community/posts/";
    private static final MockMultipartFile PNG = new MockMultipartFile("image", "a.png", "image/png", new byte[] {1, 2, 3});

    private static PostUpdateRequest update(PostImageAction action) {
        return new PostUpdateRequest("제목", null, action);
    }

    @Test
    void 처음_게시할_때_사진을_보내면_게시물_ID로_저장하고_새_주소를_넣는다() {
        service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), PNG);

        ArgumentCaptor<PublicPost> saved = ArgumentCaptor.forClass(PublicPost.class);
        verify(posts).saveAndFlush(saved.capture());
        verify(postImages).check(PNG);
        verify(postImages).save(eq(7L), any());
        assertEquals(NEW_URL_PREFIX + "7/image?v=1", saved.getValue().getPostImageUrl());
        verify(images, never()).deleteAfterCommit(any());
    }

    @Test
    void 사진_처리_값을_비우면_파일이_있을_때_바꾸기_없을_때_그대로() {
        service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, null), PNG);
        verify(postImages).save(eq(7L), any());

        PublicPost p = existing(8, true, false);
        ReflectionTestUtils.setField(p, "postImageUrl", NEW_URL_PREFIX + "8/image?v=0");
        when(posts.findById(8L)).thenReturn(Optional.of(p));
        service.updateInfo(8L, update(null), null);

        assertEquals(NEW_URL_PREFIX + "8/image?v=0", p.getPostImageUrl());
        verify(postImages, never()).remove(any());
    }

    @Test
    void 사진_없이_게시하면_사진을_저장하지_않는다() {
        service.publish(TRIP, create("도쿄", null), null);

        verify(postImages, never()).check(any());
        verify(postImages, never()).save(any(), any());
        ArgumentCaptor<PublicPost> saved = ArgumentCaptor.forClass(PublicPost.class);
        verify(posts).saveAndFlush(saved.capture());
        assertNull(saved.getValue().getPostImageUrl());
    }

    @Test
    void 처리_값과_파일이_맞지_않으면_INVALID_INPUT_아무것도_저장하지_않음() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));
        MockMultipartFile empty = new MockMultipartFile("image", "a.png", "image/png", new byte[0]);

        assertError(ErrorCode.INVALID_INPUT, () -> service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), null));
        assertError(ErrorCode.INVALID_INPUT, () -> service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), empty));
        assertError(ErrorCode.INVALID_INPUT, () -> service.updateInfo(7L, update(PostImageAction.KEEP), PNG));
        assertError(ErrorCode.INVALID_INPUT, () -> service.updateInfo(7L, update(PostImageAction.REMOVE), PNG));
        verify(posts, never()).saveAndFlush(any(PublicPost.class));
        verify(postImages, never()).save(any(), any());
        assertEquals("예전 제목", p.getPostTitle()); // 글도 그대로
    }

    @Test
    void 사진_형식이_틀리면_글보다_먼저_막혀_게시물을_만들지_않는다() {
        when(postImages.check(any())).thenThrow(new BusinessException(ErrorCode.IMAGE_INVALID_TYPE));

        assertError(ErrorCode.IMAGE_INVALID_TYPE, () -> service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), PNG));
        verify(posts, never()).saveAndFlush(any(PublicPost.class));
        verify(duplicate, never()).record(any(), any(), any());
    }

    @Test
    void 사진_저장이_실패하면_예외가_그대로_올라가_트랜잭션이_되돌려진다() {
        // 같은 트랜잭션: 예외가 publish 밖으로 나가면 @Transactional이 게시물 저장까지 되돌린다
        when(postImages.save(anyLong(), any())).thenThrow(new IllegalStateException("DB 오류"));

        assertThrows(IllegalStateException.class,
                () -> service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), PNG));
        verify(duplicate, never()).record(any(), any(), any()); // 처리 기록도 남기지 않음
    }

    @Test
    void 수정에서_사진을_바꾸면_새_주소_예전_방식_파일은_저장_뒤_지운다() {
        PublicPost p = existing(7, true, false);
        ReflectionTestUtils.setField(p, "postImageUrl", IMG_A);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        service.updateInfo(7L, update(PostImageAction.REPLACE), PNG);

        assertEquals(NEW_URL_PREFIX + "7/image?v=1", p.getPostImageUrl());
        verify(images).deleteAfterCommit(IMG_A);
    }

    @Test
    void 수정에서_사진을_빼면_행을_지우고_주소를_비운다_그대로면_건드리지_않는다() {
        PublicPost removed = existing(7, true, false);
        ReflectionTestUtils.setField(removed, "postImageUrl", NEW_URL_PREFIX + "7/image?v=0");
        PublicPost same = existing(8, true, false);
        ReflectionTestUtils.setField(same, "postImageUrl", NEW_URL_PREFIX + "8/image?v=0");
        when(posts.findById(7L)).thenReturn(Optional.of(removed));
        when(posts.findById(8L)).thenReturn(Optional.of(same));

        service.updateInfo(7L, update(PostImageAction.REMOVE), null);
        service.updateInfo(8L, update(PostImageAction.KEEP), null);

        assertNull(removed.getPostImageUrl());
        verify(postImages).remove(7L);
        assertEquals(NEW_URL_PREFIX + "8/image?v=0", same.getPostImageUrl());
        verify(postImages, never()).remove(8L);
        verify(postImages, never()).save(any(), any());
    }

    @Test
    void 다시_공개할_때_KEEP이면_예전_사진_그대로_상태_응답에_예전_사진() {
        PublicPost p = existing(7, false, false);
        String old = NEW_URL_PREFIX + "7/image?v=0";
        ReflectionTestUtils.setField(p, "postImageUrl", old);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(p));

        assertEquals(old, service.getShareStatus(TRIP).imageUrl()); // 다시 공유할 때 사진 칸에 넣음
        service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.KEEP), null);

        assertEquals(old, p.getPostImageUrl());
        verify(postImages, never()).save(any(), any());
        verify(postImages, never()).remove(any());
    }

    @Test
    void 다시_공개할_때_사진을_바꾸면_같은_게시물_ID로_교체한다() {
        PublicPost p = existing(7, false, false);
        ReflectionTestUtils.setField(p, "postImageUrl", IMG_A);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(p));

        service.publish(TRIP, new PostCreateRequest(KEY, "도쿄", null, PostImageAction.REPLACE), PNG);

        assertEquals(NEW_URL_PREFIX + "7/image?v=1", p.getPostImageUrl());
        verify(posts, never()).saveAndFlush(any(PublicPost.class));
        verify(images).deleteAfterCommit(IMG_A);
    }

    @Test
    void 제목_검사에서_실패하면_사진도_그대로() {
        PublicPost p = existing(7, true, false);
        ReflectionTestUtils.setField(p, "postImageUrl", IMG_A);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        assertError(ErrorCode.POST_TITLE_REQUIRED,
                () -> service.updateInfo(7L, new PostUpdateRequest(" ", null, PostImageAction.REPLACE), PNG));
        assertEquals(IMG_A, p.getPostImageUrl());
        verify(postImages, never()).save(any(), any());
        verify(images, never()).deleteAfterCommit(any());
    }

    // ---- PUB-01-01·02·03 겹침·자정 넘김 경고가 있으면 공유 불가 (12/07 B·D 결정) ----

    private static final String BLOCKED_2_4 =
            "2·4일차 일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. 일정을 고친 뒤 다시 시도해 주세요.";

    private void blockDays(Integer... days) {
        when(scheduleWarnings.findShareBlockingWarning(TRIP)).thenReturn(ShareBlockingWarning.of(List.of(days)));
    }

    private static void assertBlocked(String message, Executable action) {
        BusinessException e = assertThrows(BusinessException.class, action);
        assertEquals(ErrorCode.POST_SCHEDULE_WARNING, e.getErrorCode());
        assertEquals(1, e.getFieldErrors().size());
        assertEquals("dayNos", e.getFieldErrors().get(0).field());
        assertEquals(message, e.getFieldErrors().get(0).message());
    }

    @Test
    void 경고가_있으면_게시하지_않고_일차를_넣은_문구로_막는다() {
        blockDays(2, 4);

        assertBlocked(BLOCKED_2_4, () -> service.publish(TRIP, create("도쿄", null), null));
        verify(posts, never()).saveAndFlush(any(PublicPost.class));
        verify(duplicate, never()).record(any(), any(), any());
        verify(postImages, never()).save(any(), any());
    }

    @Test
    void 비공개였던_게시물을_다시_공개할_때도_막는다() {
        PublicPost p = existing(7, false, false);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(p));
        blockDays(3);

        assertBlocked("3일차 일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. 일정을 고친 뒤 다시 시도해 주세요.",
                () -> service.publish(TRIP, create("다시 올린 제목", null), null));
        assertFalse(p.getIsPublic());
        assertEquals("예전 제목", p.getPostTitle());
    }

    @Test
    void 미리보기도_막는다() {
        blockDays(2, 4);
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 21), "KR", 1L, "서울", "KAKAO", "CAR")));

        assertBlocked(BLOCKED_2_4, () -> service.getPreview(TRIP));
    }

    @Test
    void 공유_창을_열기_전_상태_확인에서_처음_게시_다시_공개면_막는다() {
        blockDays(2, 4);
        assertBlocked(BLOCKED_2_4, () -> service.getShareStatus(TRIP)); // 게시물 없음

        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, false, false)));
        assertBlocked(BLOCKED_2_4, () -> service.getShareStatus(TRIP)); // 비공개
    }

    @Test
    void 공개_중이나_관리자_비공개면_그_안내가_먼저_경고는_보지_않는다() {
        blockDays(2);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(7, true, false)));
        assertEquals(PostShareStatusResponse.Status.PUBLIC, service.getShareStatus(TRIP).status());

        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(existing(8, false, true)));
        assertEquals(PostShareStatusResponse.Status.ADMIN_HIDDEN, service.getShareStatus(TRIP).status());
        verify(scheduleWarnings, never()).findShareBlockingWarning(any());
    }

    @Test
    void 권한_검사가_먼저_소유자_아님_이용_제한_휴지통이면_경고를_부르지_않는다() {
        blockDays(2);
        doThrow(new BusinessException(ErrorCode.POST_OWNER_ONLY)).when(tripAccess)
                .requireOwner(TRIP, ME, ErrorCode.POST_OWNER_ONLY);
        assertError(ErrorCode.POST_OWNER_ONLY, () -> service.publish(TRIP, create("제목", null), null));
        assertError(ErrorCode.POST_OWNER_ONLY, () -> service.getShareStatus(TRIP));

        doThrow(new BusinessException(ErrorCode.POST_RESTRICTED)).when(account)
                .requireCommunityWritable(ME, ErrorCode.POST_RESTRICTED);
        assertError(ErrorCode.POST_RESTRICTED, () -> service.publish(TRIP, create("제목", null), null));

        when(tripStatus.findStatus(TRIP)).thenReturn(Optional.of(TripStatus.TRASHED));
        assertError(ErrorCode.POST_RESTRICTED, () -> service.publish(TRIP, create("제목", null), null));
        verify(scheduleWarnings, never()).findShareBlockingWarning(any());
    }

    @Test
    void 경고가_없으면_그대로_게시한다_제목_소개_수정은_경고를_보지_않는다() {
        assertEquals(7L, service.publish(TRIP, create("도쿄", null), null).postId());
        verify(scheduleWarnings).findShareBlockingWarning(TRIP);

        blockDays(2);
        when(posts.findById(7L)).thenReturn(Optional.of(existing(7, true, false)));
        service.updateInfo(7L, new PostUpdateRequest("고친 제목", null, null), null); // 다시 공개만 막음 (12/07 결정)
        verify(scheduleWarnings).findShareBlockingWarning(TRIP); // 위 게시 때 1번뿐
    }

    @Test
    void 일차가_하나면_그_일차만_비어_있으면_일차_없는_문구() {
        assertEquals("5일차 일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. 일정을 고친 뒤 다시 시도해 주세요.",
                PublicPostService.shareBlockedMessage(List.of(5)));
        assertEquals(ErrorCode.POST_SCHEDULE_WARNING.getMessage(), PublicPostService.shareBlockedMessage(List.of()));
    }

    // ---- PUB-02-06 내 게시글 삭제 ----

    @Test
    void 작성자는_게시물을_지운다_공개_비공개_관리자_비공개_모두() {
        PublicPost open = existing(7, true, false);
        PublicPost closed = existing(8, false, false);
        PublicPost hidden = existing(9, true, true);
        when(posts.findById(7L)).thenReturn(Optional.of(open));
        when(posts.findById(8L)).thenReturn(Optional.of(closed));
        when(posts.findById(9L)).thenReturn(Optional.of(hidden));

        service.delete(7L);
        service.delete(8L);
        service.delete(9L);

        verify(posts).delete(open);
        verify(posts).delete(closed);
        verify(posts).delete(hidden);
        // 원래 여행은 건드리지 않음 (여행 상태·소유자 검사도 부르지 않음)
        verifyNoInteractions(tripService);
    }

    @Test
    void 남의_게시물은_편집_권한이_없어요() {
        PublicPost others = existing(7, true, false);
        ReflectionTestUtils.setField(others, "authorId", 2L);
        PublicPost withdrawn = existing(8, true, false);
        ReflectionTestUtils.setField(withdrawn, "authorId", null); // 작성자 회원 행이 지워진 경우
        when(posts.findById(7L)).thenReturn(Optional.of(others));
        when(posts.findById(8L)).thenReturn(Optional.of(withdrawn));

        assertError(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.delete(7L));
        assertError(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.delete(8L));
        verify(posts, never()).delete(any(PublicPost.class));
    }

    @Test
    void 이용_제한_회원은_삭제_불가() {
        doThrow(new BusinessException(ErrorCode.COMMUNITY_FEATURE_RESTRICTED)).when(account)
                .requireCommunityWritable(ME, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);

        assertError(ErrorCode.COMMUNITY_FEATURE_RESTRICTED, () -> service.delete(7L));
        verify(posts, never()).findById(anyLong());
        verify(posts, never()).delete(any(PublicPost.class));
    }

    @Test
    void 게시글을_지우면_예전_방식_사진_파일도_저장_뒤_지운다_사진_없으면_null() {
        PublicPost withImage = existing(7, true, false);
        ReflectionTestUtils.setField(withImage, "postImageUrl", IMG_A);
        PublicPost noImage = existing(8, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(withImage));
        when(posts.findById(8L)).thenReturn(Optional.of(noImage));

        service.delete(7L);
        service.delete(8L);

        verify(images).deleteAfterCommit(IMG_A);
        verify(images).deleteAfterCommit(null); // 저장소가 null은 무시
    }

    @Test
    void 남의_게시물_삭제가_막히면_사진도_그대로() {
        PublicPost others = existing(7, true, false);
        ReflectionTestUtils.setField(others, "authorId", 2L);
        ReflectionTestUtils.setField(others, "postImageUrl", IMG_A);
        when(posts.findById(7L)).thenReturn(Optional.of(others));

        assertError(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.delete(7L));
        verify(images, never()).deleteAfterCommit(any());
    }

    @Test
    void 이미_지워진_게시물은_RESOURCE_NOT_ACCESSIBLE() {
        when(posts.findById(99L)).thenReturn(Optional.empty());

        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.delete(99L));
    }

    @Test
    void 지운_뒤_같은_여행을_다시_공유하면_새_게시물() {
        // 지운 뒤에는 여행의 게시물이 없음 → 게시하면 새 행 저장
        when(posts.findByTripId(TRIP)).thenReturn(Optional.empty());

        service.publish(TRIP, create("다시 올린 제목", null), null);

        verify(posts).saveAndFlush(any(PublicPost.class));
    }

    // ---- PUB-02-04 내 게시글 ----

    // 내 게시물 (여행 ID = postId + 1000, 게시 시각은 postId가 클수록 늦게)
    private static PublicPost mine(long postId, boolean isPublic, boolean adminHidden, LocalDateTime updatedAt) {
        PublicPost p = existing(postId, isPublic, adminHidden);
        ReflectionTestUtils.setField(p, "tripId", postId + 1000);
        ReflectionTestUtils.setField(p, "postTitle", "여행 " + postId);
        ReflectionTestUtils.setField(p, "publishedAt", LocalDateTime.of(2026, 11, 1, 0, 0).plusHours(postId));
        ReflectionTestUtils.setField(p, "updatedAt", updatedAt);
        return p;
    }

    @Test
    void 내_게시글은_상태_좋아요_댓글_수와_여행_ID를_준다() {
        when(posts.findMine(eq(ME), any(Limit.class))).thenReturn(List.of(
                mine(3, true, false, LocalDateTime.of(2026, 11, 20, 0, 0)),
                mine(2, false, false, null),
                mine(1, true, true, null)));
        when(posts.findTripIdsByAuthorId(ME)).thenReturn(List.of(1003L, 1002L, 1001L));
        when(comments.countShown(eq(3L), any())).thenReturn(3L);

        PageResponse<MyPostResponse> res = service.getMyPosts(null, null);

        List<MyPostResponse> c = res.content();
        assertEquals(PostShareStatusResponse.Status.PUBLIC, c.get(0).status());
        assertEquals(PostShareStatusResponse.Status.PRIVATE, c.get(1).status());
        assertEquals(PostShareStatusResponse.Status.ADMIN_HIDDEN, c.get(2).status());
        assertEquals(1003L, c.get(0).tripId()); // [공개 전환] → 그 여행의 공유하기
        assertEquals(12, c.get(0).likeCount());
        assertEquals(3L, c.get(0).commentCount());
        assertEquals(0L, c.get(1).commentCount());
        assertTrue(c.get(0).communityWritable());
        assertEquals(3, res.totalElements());
        assertFalse(res.hasNext());
        assertEquals(10, res.size());
    }

    @Test
    void 휴지통_여행의_게시물은_빼고_10개가_찰_때까지_더_읽는다() {
        List<PublicPost> first = LongStream.rangeClosed(1, 11).map(i -> 30 - i)
                .mapToObj(id -> mine(id, true, false, null)).toList(); // 29~19
        when(posts.findMine(eq(ME), any(Limit.class))).thenReturn(first);
        when(query.isTrashed(1028L)).thenReturn(true);
        PublicPost last = first.get(10); // 19번
        when(posts.findMineAfter(eq(ME), eq(last.getPublishedAt()), eq(19L), any(Limit.class)))
                .thenReturn(List.of(mine(18, true, false, null), mine(17, true, false, null)));
        when(posts.findTripIdsByAuthorId(ME)).thenReturn(List.of(1029L, 1028L));

        PageResponse<MyPostResponse> res = service.getMyPosts(null, 0);

        assertEquals(List.of(29L, 27L, 26L, 25L, 24L, 23L, 22L, 21L, 20L, 19L),
                res.content().stream().map(MyPostResponse::postId).toList());
        assertTrue(res.hasNext()); // 18번이 남음
        assertEquals(1, res.totalElements()); // 휴지통 제외
    }

    @Test
    void 이어_받기는_수정_시각_또는_게시_시각_기준() {
        LocalDateTime edited = LocalDateTime.of(2026, 11, 25, 9, 0);
        PublicPost cursor = mine(5, true, false, edited);
        when(posts.findById(5L)).thenReturn(Optional.of(cursor));
        when(posts.findMineAfter(eq(ME), eq(edited), eq(5L), any(Limit.class))).thenReturn(List.of(mine(4, false, false, null)));
        when(posts.findTripIdsByAuthorId(ME)).thenReturn(List.of());

        PageResponse<MyPostResponse> res = service.getMyPosts(5L, 1);

        assertEquals(4L, res.content().get(0).postId());
        assertEquals(1, res.page());
    }

    @Test
    void 이어_받기_기준이_남의_게시물이거나_없으면_INVALID_INPUT() {
        PublicPost others = mine(5, true, false, null);
        ReflectionTestUtils.setField(others, "authorId", 2L);
        when(posts.findById(5L)).thenReturn(Optional.of(others));
        when(posts.findById(6L)).thenReturn(Optional.empty());

        assertError(ErrorCode.INVALID_INPUT, () -> service.getMyPosts(5L, 1));
        assertError(ErrorCode.INVALID_INPUT, () -> service.getMyPosts(6L, 1));
        assertError(ErrorCode.INVALID_INPUT, () -> service.getMyPosts(null, -1));
    }

    @Test
    void 이용_제한_회원도_목록은_보고_버튼은_비활성() {
        when(query.isCommunityWritable(ME)).thenReturn(false);
        when(posts.findMine(eq(ME), any(Limit.class))).thenReturn(List.of(mine(3, true, false, null)));
        when(posts.findTripIdsByAuthorId(ME)).thenReturn(List.of(1003L));

        assertFalse(service.getMyPosts(null, null).content().get(0).communityWritable());
    }

    // ---- PUB-09-02 관리자 비공개·해제 (A가 부름) ----

    private AdminAccessChecker admin;

    @Test
    void 관리자_비공개하면_숨김만_켜고_공개_여부는_그대로() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        AdminPostStateResponse r = service.hideByAdmin(7L);

        assertTrue(r.adminHidden());
        assertTrue(r.isPublic()); // IS_PUBLIC은 관리자 조치로 바뀌지 않음
        assertEquals(ME, r.authorId()); // A가 알림 받을 사람으로 씀
        assertEquals(TRIP, r.tripId());
        assertTrue(p.getAdminHidden());
        verify(admin).requireAdmin();
    }

    @Test
    void 관리자_비공개한_게시물은_공유_상태가_ADMIN_HIDDEN이고_다시_게시할_수_없다() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(p));

        service.hideByAdmin(7L);

        assertEquals(PostShareStatusResponse.Status.ADMIN_HIDDEN, service.findShareStatus(TRIP).status());
        assertError(ErrorCode.POST_ADMIN_HIDDEN, () -> service.publish(TRIP, create("제목", null), null));
        assertFalse(p.isOpen()); // 목록·상세·북마크·복제의 보이는지 검사에서 빠짐
    }

    @Test
    void 관리자_비공개한_게시물은_제목_수정으로_우회할_수_없다() {
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));
        service.hideByAdmin(7L);

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.updateInfo(7L, new PostUpdateRequest("우회", null, null), null));
    }

    @Test
    void 해제하면_숨김만_끄고_소유자가_비공개로_둔_게시물은_비공개_유지() {
        PublicPost ownerPrivate = existing(7, false, true);
        PublicPost ownerPublic = existing(8, true, true);
        when(posts.findById(7L)).thenReturn(Optional.of(ownerPrivate));
        when(posts.findById(8L)).thenReturn(Optional.of(ownerPublic));

        AdminPostStateResponse r7 = service.unhideByAdmin(7L);
        AdminPostStateResponse r8 = service.unhideByAdmin(8L);

        assertFalse(r7.adminHidden());
        assertFalse(r7.isPublic()); // "관리자 비공개 해제 · 비공개 유지"
        assertFalse(r8.adminHidden());
        assertTrue(r8.isPublic()); // 다시 공개 목록에 보임
        assertTrue(ownerPublic.isOpen());
    }

    @Test
    void 이미_숨김이면_그대로_성공_숨김이_아니면_해제도_그대로_성공() {
        when(posts.findById(7L)).thenReturn(Optional.of(existing(7, true, true)));
        when(posts.findById(8L)).thenReturn(Optional.of(existing(8, true, false)));

        assertTrue(service.hideByAdmin(7L).adminHidden());
        assertFalse(service.unhideByAdmin(8L).adminHidden());
    }

    @Test
    void 없는_게시물이면_볼_수_없는_내용_A는_대상_없음으로_종료() {
        when(posts.findById(99L)).thenReturn(Optional.empty());

        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.hideByAdmin(99L));
        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.unhideByAdmin(99L));
    }

    @Test
    void 관리자가_아니면_숨김도_해제도_못_한다() {
        when(admin.requireAdmin()).thenThrow(new BusinessException(ErrorCode.ADMIN_ONLY));
        PublicPost p = existing(7, true, false);
        when(posts.findById(7L)).thenReturn(Optional.of(p));

        assertError(ErrorCode.ADMIN_ONLY, () -> service.hideByAdmin(7L));
        assertError(ErrorCode.ADMIN_ONLY, () -> service.unhideByAdmin(7L));
        assertFalse(p.getAdminHidden());
    }

    // ==================== ACC-06-03 탈퇴: 공개 게시물 비공개 / COL-05-02 소유권 이전 ====================

    @Test
    void 탈퇴하면_그_회원의_공개_게시물을_모두_비공개로() {
        PublicPost open = existing(1L, true, false);
        PublicPost hidden = existing(2L, true, true); // 관리자 숨김이어도 공개 여부는 N으로
        when(posts.findPublicByAuthorId(ME)).thenReturn(List.of(open, hidden));

        assertEquals(List.of(1L, 2L), service.makePrivateByWithdrawal(ME));

        assertFalse(open.getIsPublic());
        assertFalse(hidden.getIsPublic());
        assertTrue(hidden.getAdminHidden()); // 관리자 숨김은 그대로
        assertEquals(12, open.getLikeCount()); // 좋아요는 그대로
        verify(account, never()).requireLoginMemberId(); // 권한 검사는 A가 함
    }

    @Test
    void 공개_게시물이_없으면_빈_목록() {
        when(posts.findPublicByAuthorId(ME)).thenReturn(List.of());

        assertEquals(List.of(), service.makePrivateByWithdrawal(ME));
    }

    @Test
    void 소유권을_넘기면_게시물_작성자도_새_소유자로() {
        PublicPost post = existing(1L, true, false);
        when(posts.findByTripId(TRIP)).thenReturn(Optional.of(post));

        assertTrue(service.changeAuthor(TRIP, 7L));

        assertEquals(7L, post.getAuthorId());
        assertTrue(post.getIsPublic()); // 공개 상태·제목은 그대로
        assertEquals("예전 제목", post.getPostTitle());
        assertNull(post.getUpdatedAt()); // 수정 시각은 바뀌지 않음
    }

    @Test
    void 게시물이_없는_여행이면_아무것도_안_한다() {
        when(posts.findByTripId(TRIP)).thenReturn(Optional.empty());

        assertFalse(service.changeAuthor(TRIP, 7L));
    }
}
