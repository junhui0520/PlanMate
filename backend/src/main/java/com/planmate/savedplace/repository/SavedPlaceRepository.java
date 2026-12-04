package com.planmate.savedplace.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.savedplace.entity.SavedPlace;

/**
 * SAVED_PLACE (찜) 넣기·꺼내기.
 * 목록(PLC-04-02)은 담은 시각 최신순(같으면 보관 ID 큰 것 먼저), 마지막 카드(시각·ID) 다음부터 이어 받는다.
 * - provider: "ALL" 또는 KAKAO / GOOGLE (지역 필터 전체·국내·해외)
 * - category: "ALL" 또는 C 카테고리 코드 (구글 장소는 카테고리가 없어 코드를 고르면 빠진다)
 * - namePattern: 서비스가 만든 "%검색어%"(소문자, %·_·\는 글자 그대로). 검색어가 없으면 "%"이고 조건을 걸지 않는다
 *   (구글 장소는 이름이 없어 검색어가 있으면 빠진다)
 */
public interface SavedPlaceRepository extends JpaRepository<SavedPlace, Long> {

    // PLC-04-01 회원당 최대 500개
    long countByMemberId(Long memberId);

    // PLC-04-01 같은 장소인지 (제공자 + 장소 ID)
    Optional<SavedPlace> findByMemberIdAndProviderAndPlaceId(Long memberId, String provider, String placeId);

    // PLC-04-01 하트 표시용 내 보관함 전체 (최대 500개), ACC-06-03 탈퇴 정리
    List<SavedPlace> findByMemberId(Long memberId);

    // V05 구글 위경도 정리: 담은 지 30일이 지난 구글 장소의 위경도를 비운다 (돌려주는 값: 바뀐 줄 수)
    @Modifying
    @Query("""
            update SavedPlace s set s.lat = null, s.lng = null
            where s.provider = 'GOOGLE' and s.savedAt < :before
              and (s.lat is not null or s.lng is not null)
            """)
    int clearGoogleLocationsSavedBefore(@Param("before") LocalDateTime before);

    // 조건에 맞는 전체 수 (목록 응답의 totalElements)
    @Query("""
            select count(s) from SavedPlace s
            where s.memberId = :memberId
              and (:provider = 'ALL' or s.provider = :provider)
              and (:category = 'ALL' or s.category = :category)
              and (:namePattern = '%' or lower(s.placeName) like :namePattern escape '\\')
            """)
    long countMine(@Param("memberId") Long memberId, @Param("provider") String provider,
            @Param("category") String category, @Param("namePattern") String namePattern);

    @Query("""
            select s from SavedPlace s
            where s.memberId = :memberId
              and (:provider = 'ALL' or s.provider = :provider)
              and (:category = 'ALL' or s.category = :category)
              and (:namePattern = '%' or lower(s.placeName) like :namePattern escape '\\')
            order by s.savedAt desc, s.savedId desc
            """)
    List<SavedPlace> findMine(@Param("memberId") Long memberId, @Param("provider") String provider,
            @Param("category") String category, @Param("namePattern") String namePattern, Limit limit);

    @Query("""
            select s from SavedPlace s
            where s.memberId = :memberId
              and (:provider = 'ALL' or s.provider = :provider)
              and (:category = 'ALL' or s.category = :category)
              and (:namePattern = '%' or lower(s.placeName) like :namePattern escape '\\')
              and (s.savedAt < :savedAt or (s.savedAt = :savedAt and s.savedId < :savedId))
            order by s.savedAt desc, s.savedId desc
            """)
    List<SavedPlace> findMineAfter(@Param("memberId") Long memberId, @Param("provider") String provider,
            @Param("category") String category, @Param("namePattern") String namePattern,
            @Param("savedAt") LocalDateTime savedAt, @Param("savedId") Long savedId, Limit limit);
}
