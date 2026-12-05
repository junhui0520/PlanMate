package com.planmate.notification.repository;

import com.planmate.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * NOTIFICATION (알림) 넣기·꺼내기 (SUP-03-01·02).
 * 읽음 여부(IS_READ, YesNoConverter)는 JPQL 리터럴 대신 Boolean 파라미터(:read)로 비교·저장한다('Y'/'N' 변환을 확실히 하려고).
 * 보관 기간은 만든 시각 > since(지금 − 30일)인 행만 본다. 삭제 job이 늦어도 같다(SUP-03-01).
 */
public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /** 같은 받는 회원 + 종류 + 대상 종류 + 대상 ID의 알림 (UQ_NOTIFICATION_01, 있으면 renew) */
    Optional<Notification> findByReceiverIdAndTypeAndTargetTypeAndTargetId(
            Long receiverId, Notification.Type type, Notification.TargetType targetType, Long targetId);

    /** 받는 사람의 보관 기간 안 알림 전부, 만든 시각 최신·ID 큰 순 (SUP-03-01 목록, IX_NOTIFICATION_LIST) */
    @Query("select n from Notification n where n.receiverId = :receiverId and n.createdAt > :since"
            + " order by n.createdAt desc, n.notificationId desc")
    List<Notification> findAllSince(@Param("receiverId") Long receiverId, @Param("since") LocalDateTime since);

    /** 받는 사람의 보관 기간 안 알림 중 이 읽음 여부인 것, 만든 시각 최신·ID 큰 순 (SUP-03-01 안 읽은 수) */
    @Query("select n from Notification n where n.receiverId = :receiverId and n.isRead = :read and n.createdAt > :since"
            + " order by n.createdAt desc, n.notificationId desc")
    List<Notification> findByReadSince(@Param("receiverId") Long receiverId, @Param("read") Boolean read,
                                       @Param("since") LocalDateTime since);

    /** 이 여행의 이 종류 알림 중 이 읽음 여부인 것, 보관 기간 안만 (COL-06-01 바뀐 항목 점) */
    @Query("select n from Notification n"
            + " where n.receiverId = :receiverId and n.tripId = :tripId and n.type = :type"
            + " and n.isRead = :read and n.createdAt > :since order by n.notificationId")
    List<Notification> findInTripByReadSince(@Param("receiverId") Long receiverId, @Param("tripId") Long tripId,
                                             @Param("type") Notification.Type type, @Param("read") Boolean read,
                                             @Param("since") LocalDateTime since);

    /**
     * 일정 변경 묶음 읽음 (SUP-03-01): 같은 받는 사람·여행·종류 중 since < 만든 시각 <= until이고 읽음 여부가 :read가 아닌 행을 :read로.
     * 고친 행 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Notification n set n.isRead = :read"
            + " where n.receiverId = :receiverId and n.tripId = :tripId and n.type = :type and n.isRead <> :read"
            + " and n.createdAt > :since and n.createdAt <= :until")
    int updateReadInTripBetween(@Param("receiverId") Long receiverId, @Param("tripId") Long tripId,
                                @Param("type") Notification.Type type, @Param("read") Boolean read,
                                @Param("since") LocalDateTime since, @Param("until") LocalDateTime until);

    /** 알림 한 행 읽음 (SUP-03-01, 본인 알림만). 고친 행 수 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Notification n set n.isRead = :read"
            + " where n.notificationId = :notificationId and n.receiverId = :receiverId and n.isRead <> :read")
    int updateReadById(@Param("receiverId") Long receiverId, @Param("notificationId") Long notificationId,
                       @Param("read") Boolean read);

    /** 모두 읽음 (SUP-03-01): 본인 알림 중 만든 시각 <= until(요청 시각)인 것. 고친 행 수 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Notification n set n.isRead = :read"
            + " where n.receiverId = :receiverId and n.isRead <> :read and n.createdAt <= :until")
    int updateReadUntil(@Param("receiverId") Long receiverId, @Param("read") Boolean read,
                        @Param("until") LocalDateTime until);

    /** 이 회원이 받은 알림 일괄 삭제 (ACC-06-03 탈퇴: 알림은 바로 지우고 복원하지 않음, 12/1 결정). 지운 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("delete from Notification n where n.receiverId = :receiverId")
    int deleteByReceiverId(@Param("receiverId") Long receiverId);

    /** 이 여행의 알림 일괄 삭제 (TRP-05-04 영구 삭제 전). 지운 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("delete from Notification n where n.tripId = :tripId")
    int deleteByTripId(@Param("tripId") Long tripId);

    /**
     * 만든 시각이 cutoff 이하(createdAt <= cutoff)인 알림 일괄 삭제 (SUP-03-02 30일 보관). 지운 행 수.
     * 조회는 createdAt > since로 보므로 같은 기준 시각이면 경계가 겹치지 않는다.
     * NotificationScheduler가 트랜잭션 없이 불러도 저장까지 이 호출 안에서 끝나도록 여기에 @Transactional을 둔다.
     */
    @Transactional
    @Modifying
    @Query("delete from Notification n where n.createdAt <= :cutoff")
    int deleteByCreatedAtLessThanEqual(@Param("cutoff") LocalDateTime cutoff);
}
