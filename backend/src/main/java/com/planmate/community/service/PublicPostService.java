package com.planmate.community.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageStorage;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.PostCreateRequest;
import com.planmate.community.dto.AdminPostStateResponse;
import com.planmate.community.dto.MyPostResponse;
import com.planmate.community.dto.PostCreateResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostImageAction;
import com.planmate.community.dto.PostPreviewResponse;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.dto.PostUpdateRequest;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostCommentRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.schedule.dto.ShareBlockingWarning;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.service.ScheduleWarningService;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;

import lombok.RequiredArgsConstructor;

/**
 * 공유하기·미리보기·게시·비공개 전환·제목·소개 수정 (PUB-01, PUB-02).
 * 권한: 요청 시점의 여행 소유자, 이용 제한 회원 불가, 여행이 휴지통이 아님.
 * 공개 일정은 따로 복사하지 않고 원래 여행의 현재 일정을 그대로 보여 준다(PUB-01-03).
 * 대표 사진(12/06 조장 결정): 게시·수정 요청에 사진 파일을 함께 받아 PostImageService로 DB(PUBLIC_POST_IMAGE)에 넣는다.
 * 글과 사진은 한 트랜잭션이라 사진 저장이 실패하면 글도 저장되지 않는다. 게시글을 지우면 사진 행은 DB가 함께 지운다.
 * 예전 방식 사진(common/file "/api/images/post/...")이 남아 있으면 바꾸거나 빼거나 게시글을 지울 때 그 파일을 저장 성공 뒤 지운다.
 */
@Service
@RequiredArgsConstructor
public class PublicPostService {

    static final int TITLE_MAX = 40; // PUB-01-01 공개용 제목 1~40자
    static final int INTRO_MAX = 100; // PUB-01-01 소개 0~100자
    static final int MY_POSTS_PAGE_SIZE = 10; // PUB-02-04 10개씩

    private final PublicPostRepository publicPostRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final TripAccessChecker tripAccessChecker;
    private final TripStatusReader tripStatusReader; // B: TRIP.STATUS
    private final TripService tripService; // B: 여행 일수 (findBasicInfo)
    private final DuplicateRequestChecker duplicateRequestChecker;
    private final PublicPostQueryService publicPostQueryService;
    private final PostCommentRepository postCommentRepository;
    private final AdminAccessChecker adminAccessChecker; // A: 관리자 다시 확인
    private final PublicScheduleReader publicScheduleReader; // 원래 여행의 현재 일정 중 공개 허용 값 (B 시간표)
    private final CommunityNicknames communityNicknames; // A: 작성자 닉네임·탈퇴 처리 중 회원
    private final PostImageService postImageService; // 대표 사진 DB 저장·교체·삭제
    private final ScheduleWarningService scheduleWarningService; // B: 공유를 막는 경고(겹침·자정 넘김) 확인
    private final ImageStorage imageStorage; // 공통: 예전 방식 사진 파일 지우기 (새 주소는 그냥 넘어감)

    /**
     * 여행의 게시 상태 (권한 검사 없음). PUB-02-03 내 여행 카드 표시용으로 B가 부른다.
     * PUBLIC은 공개이고 관리자 숨김이 아닐 때만(휴지통 여행 카드는 B가 보여 주지 않음).
     */
    @Transactional(readOnly = true)
    public PostShareStatusResponse findShareStatus(Long tripId) {
        return publicPostRepository.findByTripId(tripId)
                .map(PublicPostService::statusOf)
                .orElse(PostShareStatusResponse.NONE);
    }

    /**
     * PUB-01-01 공유하기 창을 열기 전: 버튼 상태와 입력 칸에 넣을 값.
     * 비공개로 바꾼 게시물이면 예전 공개용 제목·소개를 준다(처음이면 두 칸 모두 빈칸).
     * 권한: 소유자(이용 제한 회원도 상태는 볼 수 있고, 게시할 때 막힌다).
     */
    @Transactional(readOnly = true)
    public PostShareStatusResponse getShareStatus(Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.POST_OWNER_ONLY);
        PostShareStatusResponse status = findShareStatus(tripId);
        // [공유하기]를 누르면 공유 창을 열기 전에 알려 준다: 처음 게시·다시 공개할 수 있는 상태일 때만
        // (공개 중·관리자 비공개면 그 안내가 먼저)
        if (status.status() == PostShareStatusResponse.Status.NONE
                || status.status() == PostShareStatusResponse.Status.PRIVATE) {
            requireNoBlockingWarning(tripId);
        }
        return status;
    }

    /**
     * PUB-01-02 공개 미리보기: 원래 여행에서 공개 허용 값만. 열기만 해서는 아무것도 저장하지 않는다.
     * 시간표에 방문 일정이 하나도 없으면 미리보기를 만들지 않고 "일정을 추가한 뒤 공유할 수 있어요."
     * 도시 이름·지도 제공자·일수는 B의 여행 기본 정보(findBasicInfo)에서 읽는다.
     * 작성자 닉네임은 게시할 사람(지금 로그인한 소유자)의 닉네임(A MemberService).
     */
    @Transactional(readOnly = true)
    public PostPreviewResponse getPreview(Long tripId) {
        Long memberId = checkCanPublish(tripId);
        TripBasicInfo trip = tripService.findBasicInfo(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        TimetableResponse timetable = publicScheduleReader.readTimetable(tripId);
        requireVisits(timetable);
        requireNoBlockingWarning(tripId);
        return new PostPreviewResponse(trip.cityName(), trip.mapProvider(), PublicPostQueryService.daysOf(trip),
                communityNicknames.nameOf(memberId), publicScheduleReader.toPublic(timetable));
    }

    /**
     * PUB-01-03 게시. 서버가 권한·여행 상태·게시물 개수를 다시 검사한다.
     * - 여행당 게시물 1개. 공개 중이면 "이미 공개한 여행이에요.", 관리자 비공개면 다시 공유 불가.
     * - 비공개로 바꾼 게시물이 있으면 새로 만들지 않고 그 게시물을 다시 공개(좋아요·댓글 유지).
     * - 같은 요청 식별값은 한 번만 처리(두 번 눌러도 게시물 1개).
     * - 시간표에 방문 일정이 없으면 게시하지 않는다(미리보기와 같은 검사, 그사이 일정을 모두 지운 경우).
     */
    @Transactional
    public PostCreateResponse publish(Long tripId, PostCreateRequest req, MultipartFile image) {
        Long memberId = checkCanPublish(tripId);
        Optional<RequestLog> done = duplicateRequestChecker.findProcessed(req.requestKey(), memberId);
        if (done.isPresent()) {
            return publicPostRepository.findByTripId(done.get().getTripId())
                    .map(post -> new PostCreateResponse(post.getPostId()))
                    .orElseThrow(() -> new BusinessException(ErrorCode.DUPLICATE_REQUEST));
        }
        String title = checkTitle(req.title());
        String intro = checkIntro(req.intro());
        PostImageAction imageAction = imageActionOf(req.imageAction(), image);
        PostImageService.CheckedImage checked = checkImage(imageAction, image);
        requireVisits(publicScheduleReader.readTimetable(tripId));
        requireNoBlockingWarning(tripId); // 처음 게시·다시 공개 모두 (권한 검사 뒤)

        Optional<PublicPost> existing = publicPostRepository.findByTripId(tripId);
        PublicPost post;
        if (existing.isPresent()) {
            post = existing.get();
            if (Boolean.TRUE.equals(post.getAdminHidden())) {
                throw new BusinessException(ErrorCode.POST_ADMIN_HIDDEN);
            }
            if (Boolean.TRUE.equals(post.getIsPublic())) {
                throw new BusinessException(ErrorCode.POST_ALREADY_PUBLIC);
            }
            String oldImage = post.getPostImageUrl();
            post.republish(memberId, title, intro);
            applyImage(post, imageAction, checked);
            dropOldImage(oldImage, post.getPostImageUrl());
        } else {
            try {
                post = publicPostRepository.saveAndFlush(PublicPost.publish(tripId, memberId, title, intro));
            } catch (DataIntegrityViolationException e) {
                // 같은 여행을 동시에 게시하면 UQ_PUBLIC_POST_01 위반 (AGENTS §6: 맞는 ErrorCode로 바꿈)
                throw new BusinessException(ErrorCode.POST_ALREADY_PUBLIC);
            }
            applyImage(post, imageAction, checked); // 게시물 ID가 생긴 뒤 사진 저장
        }
        duplicateRequestChecker.record(req.requestKey(), memberId, tripId);
        return new PostCreateResponse(post.getPostId());
    }

    /**
     * PUB-02-05 공개용 제목·소개 수정. 공개 중인 게시물만, 일정·좋아요·처음 게시 시각은 그대로.
     * 저장하면 수정 시각이 바뀐다. 결과는 고친 뒤의 공개 상세.
     * 정한 내용(11/27): 소유자가 아니면 공통 "편집 권한이 없어요."
     */
    @Transactional
    public PostDetailResponse updateInfo(Long postId, PostUpdateRequest req, MultipartFile image) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        PublicPost post = publicPostRepository.findById(postId)
                .filter(PublicPost::isOpen)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));
        tripAccessChecker.requireOwner(post.getTripId(), memberId, ErrorCode.EDIT_PERMISSION_DENIED);
        String oldImage = post.getPostImageUrl();
        String title = checkTitle(req.title());
        String intro = checkIntro(req.intro());
        PostImageAction imageAction = imageActionOf(req.imageAction(), image);
        PostImageService.CheckedImage checked = checkImage(imageAction, image);
        post.updateInfo(title, intro);
        applyImage(post, imageAction, checked);
        dropOldImage(oldImage, post.getPostImageUrl());
        return publicPostQueryService.getPublicPostDetail(postId);
    }

    /**
     * PUB-02-02 비공개 전환. 원래 여행·좋아요·댓글·북마크는 그대로, 이미 복제된 여행도 그대로.
     * 관리자 숨김 상태여도 할 수 있고, 이미 비공개면 그대로 성공.
     */
    @Transactional
    public void makePrivate(Long postId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        PublicPost post = publicPostRepository.findById(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));
        tripAccessChecker.requireOwner(post.getTripId(), memberId, ErrorCode.EDIT_PERMISSION_DENIED);
        post.makePrivate();
    }

    /**
     * PUB-02-06 내 게시글 삭제. 되돌릴 수 없음.
     * - 작성자 본인만(AUTHOR_ID). 남의 글이면 비공개 전환·제목 수정과 같은 "편집 권한이 없어요."
     * - 이용 제한 회원 불가(댓글 삭제와 같음). 공개·비공개·관리자 비공개 모두 작성자는 지울 수 있음.
     * - 게시물 행만 지운다. 댓글·좋아요·북마크는 DB가 함께 지우고(ON DELETE CASCADE),
     *   신고·조치 기록의 게시물 칸은 DB가 비운다(ON DELETE SET NULL). 원래 여행은 그대로.
     * - 대표 사진 파일도 삭제가 성공한 뒤 지운다(common/file).
 * - 이미 지워진 글이면 RESOURCE_NOT_ACCESSIBLE. 같은 여행을 다시 공유하면 새 게시물로 올라간다.
     */
    @Transactional
    public void delete(Long postId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        PublicPost post = publicPostRepository.findById(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (!memberId.equals(post.getAuthorId())) {
            throw new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED);
        }
        publicPostRepository.delete(post);
        imageStorage.deleteAfterCommit(post.getPostImageUrl()); // 예전 방식 사진 파일만 지움 (삭제 성공 뒤). DB 사진 행은 FK로 함께 지워짐
    }

    /**
     * PUB-09-02 관리자 비공개 (A의 ADM-02-03 신고 처리 HIDE가 부른다). ADMIN_HIDDEN = Y, 공개 여부는 그대로.
     * 이미 숨김이면 그대로 성공하고 지금 상태를 돌려준다. 원래 여행이 휴지통이어도 할 수 있다.
     * 없는 게시물이면 RESOURCE_NOT_ACCESSIBLE → A는 '대상 없음으로 종료(TARGET_GONE)'로 처리한다.
     * 관리자 검사: A가 부르기 전에 확인하지만, 화면을 거치지 않은 호출 대비로 여기서도 다시 확인한다(본인 재확인은 A 몫).
     * "관리자에 의해 비공개 처리되었습니다." 알림은 A가 보낸다(ADM-02-03 처리 뒤 결과 알림, 팀 결정). D는 보내지 않는다.
     *   A가 받는 사람으로 쓰도록 돌려주는 값에 게시물 작성자(authorId)를 담는다.
     */
    @Transactional
    public AdminPostStateResponse hideByAdmin(Long postId) {
        adminAccessChecker.requireAdmin();
        PublicPost post = findForAdmin(postId);
        post.hideByAdmin();
        return adminState(post);
    }

    /**
     * PUB-09-02 관리자 비공개 해제 (A의 ADM-02-04가 부른다). ADMIN_HIDDEN = N.
     * 소유자가 비공개로 바꿔 둔 게시물은 강제로 공개하지 않는다("관리자 비공개 해제 · 비공개 유지").
     * 숨김이 아니면 그대로 성공. 없는 게시물이면 RESOURCE_NOT_ACCESSIBLE(지워진 콘텐츠는 복구 불가).
     */
    @Transactional
    public AdminPostStateResponse unhideByAdmin(Long postId) {
        adminAccessChecker.requireAdmin();
        PublicPost post = findForAdmin(postId);
        post.unhideByAdmin();
        return adminState(post);
    }

    private PublicPost findForAdmin(Long postId) {
        return publicPostRepository.findById(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    private static AdminPostStateResponse adminState(PublicPost post) {
        return new AdminPostStateResponse(post.getPostId(), post.getTripId(), post.getAuthorId(),
                Boolean.TRUE.equals(post.getIsPublic()), Boolean.TRUE.equals(post.getAdminHidden()));
    }

    /**
     * ACC-06-03 탈퇴: 그 회원이 작성자인 공개 게시물을 모두 비공개로 바꾼다(IS_PUBLIC = 'N').
     * 좋아요·댓글·북마크·관리자 숨김은 그대로(PUB-02-02 비공개 전환과 같음). 휴지통 여행의 게시물도 바꾼다.
     * 권한 검사 없음: A의 탈퇴 처리 안에서(같은 트랜잭션) 부른다.
     * 돌려주는 값: 비공개로 바꾼 게시물 ID (2주 안에 재가입해 복원할 때 A가 쓸 수 있게)
     */
    @Transactional
    public List<Long> makePrivateByWithdrawal(Long memberId) {
        List<PublicPost> posts = publicPostRepository.findPublicByAuthorId(memberId);
        posts.forEach(PublicPost::makePrivate);
        return posts.stream().map(PublicPost::getPostId).toList();
    }

    /**
     * COL-05-02 소유권 이전 수락: 그 여행의 공개 게시물 작성자·수정 권한을 새 소유자에게 넘긴다.
     * 게시물이 없으면 아무것도 하지 않는다. 제목·공개 상태·좋아요·댓글·수정 시각은 그대로.
     * 권한 검사 없음: A의 소유권 이전 처리 안에서(같은 트랜잭션) 부른다.
     * 돌려주는 값: 작성자를 바꾼 게시물이 있었는지
     */
    @Transactional
    public boolean changeAuthor(Long tripId, Long newOwnerId) {
        return publicPostRepository.findByTripId(tripId).map(post -> {
            post.changeAuthor(newOwnerId);
            return true;
        }).orElse(false);
    }

    /**
     * PUB-02-04 내 게시글: 내가 작성자인 게시물(휴지통 여행 제외), 게시·수정 시각 최신순 10개.
     * 마지막 카드(after) 다음부터 이어 받는다. page는 화면이 몇 번째로 불렀는지(0부터) 그대로 돌려준다.
     * 이용 제한 회원도 목록은 볼 수 있고, 카드의 communityWritable = false로 버튼을 비활성으로 보여 준다.
     */
    @Transactional(readOnly = true)
    public PageResponse<MyPostResponse> getMyPosts(Long after, Integer page) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        if (page != null && page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        // 이어 받기 기준은 내 게시물만 (없거나 남의 게시물이면 INVALID_INPUT)
        PublicPost cursor = after == null ? null
                : publicPostRepository.findById(after)
                        .filter(p -> memberId.equals(p.getAuthorId()))
                        .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        // 10개 + 1개(다음이 있는지 확인용)가 찰 때까지 읽으면서 휴지통 여행은 뺀다
        Limit limit = Limit.of(MY_POSTS_PAGE_SIZE + 1);
        List<PublicPost> picked = new ArrayList<>();
        while (picked.size() <= MY_POSTS_PAGE_SIZE) {
            List<PublicPost> batch = cursor == null
                    ? publicPostRepository.findMine(memberId, limit)
                    : publicPostRepository.findMineAfter(memberId, sortAt(cursor), cursor.getPostId(), limit);
            for (PublicPost post : batch) {
                if (picked.size() > MY_POSTS_PAGE_SIZE) break;
                if (!publicPostQueryService.isTrashed(post.getTripId())) picked.add(post);
            }
            if (batch.size() < MY_POSTS_PAGE_SIZE + 1) break;
            cursor = batch.get(batch.size() - 1);
        }
        boolean hasNext = picked.size() > MY_POSTS_PAGE_SIZE;
        boolean writable = publicPostQueryService.isCommunityWritable(memberId);
        Set<Long> hidden = communityNicknames.withdrawnIdsForQuery(); // ACC-06-03 탈퇴 처리 중 회원 댓글은 수에서 뺌
        List<MyPostResponse> content = picked.stream().limit(MY_POSTS_PAGE_SIZE)
                .map(post -> new MyPostResponse(post.getPostId(), post.getTripId(), post.getPostTitle(),
                        statusOf(post).status(), post.getPublishedAt(), post.getUpdatedAt(), post.getLikeCount(),
                        postCommentRepository.countShown(post.getPostId(), hidden), writable))
                .toList();

        long total = publicPostRepository.findTripIdsByAuthorId(memberId).stream()
                .filter(tripId -> !publicPostQueryService.isTrashed(tripId))
                .count();
        int totalPages = (int) ((total + MY_POSTS_PAGE_SIZE - 1) / MY_POSTS_PAGE_SIZE);
        return new PageResponse<>(content, page == null ? 0 : page, MY_POSTS_PAGE_SIZE, total, totalPages, hasNext);
    }

    // PUB-02-04 정렬 기준: 고쳤으면 수정 시각, 아니면 처음 게시 시각
    private static LocalDateTime sortAt(PublicPost post) {
        return post.getUpdatedAt() != null ? post.getUpdatedAt() : post.getPublishedAt();
    }

    // 공유·미리보기·게시 공통 검사: 로그인 → 이용 제한 → 휴지통 → 소유자. 통과하면 로그인 회원 ID
    private Long checkCanPublish(Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.POST_RESTRICTED);
        TripStatus status = tripStatusReader.findStatus(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (status == TripStatus.TRASHED) {
            throw new BusinessException(ErrorCode.POST_TRIP_TRASHED);
        }
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.POST_OWNER_ONLY);
        return memberId;
    }

    /**
     * PUB-01-01·02-05 사진 처리 값과 파일이 맞는지. 비우면 파일이 있을 때 REPLACE, 없을 때 KEEP.
     * REPLACE인데 파일이 없거나, KEEP·REMOVE인데 파일이 있으면 INVALID_INPUT.
     */
    private static PostImageAction imageActionOf(PostImageAction action, MultipartFile image) {
        boolean hasFile = image != null && !image.isEmpty();
        if (action == null) return hasFile ? PostImageAction.REPLACE : PostImageAction.KEEP;
        if ((action == PostImageAction.REPLACE) != hasFile) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return action;
    }

    // REPLACE면 DB에 쓰기 전에 형식·크기부터 검사 (아니면 null)
    private PostImageService.CheckedImage checkImage(PostImageAction action, MultipartFile image) {
        return action == PostImageAction.REPLACE ? postImageService.check(image) : null;
    }

    // 사진 저장·빼기 → 게시물의 사진 주소. 같은 트랜잭션이라 실패하면 글도 되돌려진다
    private void applyImage(PublicPost post, PostImageAction action, PostImageService.CheckedImage checked) {
        switch (action) {
            case KEEP -> {
                // 그대로 (처음 게시면 사진 없음)
            }
            case REPLACE -> post.changeImageUrl(postImageService.save(post.getPostId(), checked));
            case REMOVE -> {
                postImageService.remove(post.getPostId());
                post.changeImageUrl(null);
            }
        }
    }

    // 예전 방식 사진 파일(common/file)을 바꾸거나 뺐으면 저장이 성공한 뒤 지운다(실패해 되돌려지면 옛 사진이 남아야 함).
    // 새 주소(/api/community/...)는 ImageStorage가 자기 주소가 아니라서 아무것도 하지 않는다
    private void dropOldImage(String oldImage, String newImage) {
        if (oldImage != null && !oldImage.equals(newImage)) {
            imageStorage.deleteAfterCommit(oldImage);
        }
    }

    /**
     * PUB-01-01·02·03 겹침(5분 초과)·자정 넘김 방문이 있으면 공유할 수 없음 (12/07 B·D 결정).
     * 판단은 B의 ScheduleWarningService. 권한·여행 상태 검사를 마친 뒤에 부른다.
     * 응답 message는 ErrorCode 문구, fieldErrors[0].message는 일차를 넣은 문장("2·4일차 일정에 …").
     */
    private void requireNoBlockingWarning(Long tripId) {
        ShareBlockingWarning warning = scheduleWarningService.findShareBlockingWarning(tripId);
        if (warning == null || !warning.blocked()) return;
        throw new BusinessException(ErrorCode.POST_SCHEDULE_WARNING,
                List.of(new FieldErrorData("dayNos", shareBlockedMessage(warning.dayNos()))));
    }

    // "2·4일차 일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. 일정을 고친 뒤 다시 시도해 주세요."
    static String shareBlockedMessage(List<Integer> dayNos) {
        if (dayNos == null || dayNos.isEmpty()) return ErrorCode.POST_SCHEDULE_WARNING.getMessage();
        String days = dayNos.stream().map(String::valueOf).collect(Collectors.joining("·"));
        return days + "일차 " + ErrorCode.POST_SCHEDULE_WARNING.getMessage();
    }

    // PUB-01-02·03 방문 일정이 하나도 없으면 공유할 수 없음
    private static void requireVisits(TimetableResponse timetable) {
        if (!PublicScheduleReader.hasVisits(timetable)) {
            throw new BusinessException(ErrorCode.POST_SCHEDULE_EMPTY);
        }
    }

    private static PostShareStatusResponse statusOf(PublicPost post) {
        PostShareStatusResponse.Status status = Boolean.TRUE.equals(post.getAdminHidden())
                ? PostShareStatusResponse.Status.ADMIN_HIDDEN
                : Boolean.TRUE.equals(post.getIsPublic())
                        ? PostShareStatusResponse.Status.PUBLIC
                        : PostShareStatusResponse.Status.PRIVATE;
        return new PostShareStatusResponse(status, post.getPostId(), post.getPostTitle(), post.getPostIntro(),
                post.getPostImageUrl());
    }

    /**
     * PUB-01-01 공개용 제목: 제어문자(줄바꿈·탭 등)는 공백 1칸으로 바꾸고 앞뒤 공백을 지운다(TRP-01-01 규칙과 같음).
     * 비면 "공개용 제목을 입력해 주세요.", 40자(이모지 1글자) 넘으면 INVALID_INPUT(화면에서 막는 값).
     */
    static String checkTitle(String raw) {
        String title = raw == null ? "" : raw.replaceAll("\\p{Cc}+", " ").strip();
        if (title.isEmpty()) {
            throw new BusinessException(ErrorCode.POST_TITLE_REQUIRED);
        }
        if (title.codePointCount(0, title.length()) > TITLE_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return title;
    }

    /**
     * PUB-01-01 소개: 줄바꿈만 허용하고 다른 제어문자는 공백 1칸으로, 앞뒤 공백 제거, 비면 null.
     * 100자(이모지 1글자) 넘으면 INVALID_INPUT.
     */
    static String checkIntro(String raw) {
        if (raw == null) {
            return null;
        }
        String intro = raw.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cc}&&[^\\n]]+", " ")
                .strip();
        if (intro.isEmpty()) {
            return null;
        }
        if (intro.codePointCount(0, intro.length()) > INTRO_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return intro;
    }
}
