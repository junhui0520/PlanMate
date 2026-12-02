package com.planmate.community.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import com.planmate.community.entity.PublicPost;
import com.planmate.route.dto.RouteSegmentResponse;

/**
 * PUB-04-01 공개 여행 상세 (contracts/community.yaml PostDetailResponse).
 * 공개 허용 값만 담는다: 실제 날짜·경비·참여자·메모·집<->공항·고정 상태·구간 요금·날씨는 칸 자체가 없다.
 */
public record PostDetailResponse(
        Long postId,
        String title,
        String intro,
        String imageUrl,
        String cityName,
        String mapProvider, // KAKAO / GOOGLE
        Integer days,
        String authorNickname,
        Integer likeCount,
        LocalDateTime publishedAt,
        LocalDateTime updatedAt,
        Viewer viewer,
        List<PublicDay> schedule) {

    /** 보는 사람 기준 표시 값 (PUB-04-03). 비회원이면 모두 false */
    public record Viewer(boolean loggedIn, boolean mine, boolean liked, boolean bookmarked, boolean communityWritable) {

        public static final Viewer GUEST = new Viewer(false, false, false, false, false);
    }

    /** N일차 (실제 날짜 없음) */
    public record PublicDay(int dayNo, List<PublicPlace> places) {
    }

    /**
     * 공개 장소 카드 한 개. 시각은 "HH:mm" 여행 도시 현지 시각.
     * name은 구글 장소를 다시 받지 못하면 null. placeKey는 지도 핀 묶기용 "provider:placeId"(PUB-04-02).
     * segmentToNext는 같은 날 다음 장소까지 구간(C 공통 구간 형식, RTE-02-02). 요금 칸은 forPublic()으로 비운다(R11).
     * 그날 마지막 장소면 null.
     */
    public record PublicPlace(int order, String name, String category, String startTime, String endTime,
            Integer stayMinutes, boolean lodging, BigDecimal lat, BigDecimal lng, RouteSegmentResponse segmentToNext,
            String placeKey) {
    }

    /**
     * cityName·mapProvider·days는 원래 여행에서 서비스가 읽어 넘긴다(B findBasicInfo, 못 읽으면 null).
     *   days는 PUB-07-01 복제 창 종료일 계산에도 쓴다.
     * schedule은 원래 여행의 현재 일정에서 공개 허용 값만 고른 것(PublicScheduleReader).
     * authorNickname은 A의 닉네임 조회(MemberService)로 서비스가 넘긴다. 정상 회원이 아니면 "탈퇴한 회원".
     */
    public static PostDetailResponse of(PublicPost post, String cityName, String mapProvider, Integer days, Viewer viewer,
            List<PublicDay> schedule, String authorNickname) {
        return new PostDetailResponse(post.getPostId(), post.getPostTitle(), post.getPostIntro(),
                post.getPostImageUrl(), cityName, mapProvider, days, authorNickname, post.getLikeCount(), post.getPublishedAt(),
                post.getUpdatedAt(), viewer, schedule);
    }
}
