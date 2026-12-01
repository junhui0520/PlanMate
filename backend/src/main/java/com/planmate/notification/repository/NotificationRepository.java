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

/** NOTIFICATION (알림) 넣기·꺼내기 (SUP-03-02) */
public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /** 같은 받는 회원 + 종류 + 대상 종류 + 대상 ID의 알림 (UQ_NOTIFICATION_01, 있으면 renew) */
    Optional<Notification> findByReceiverIdAndTypeAndTargetTypeAndTargetId(
            Long receiverId, Notification.Type type, Notification.TargetType targetType, Long targetId);

    /** 안 읽은 알림 수, 보관 기간 안(만든 시각 > since)만 (SUP-03-01 배지, SUP-03-02) */
    @Query("select count(n) from Notification n"
            + " where n.receiverId = :receiverId and n.isRead = false and n.createdAt > :since")
    long countUnreadSince(@Param("receiverId") Long receiverId, @Param("since") LocalDateTime since);

    /** 이 여행의 이 종류 안 읽은 알림, 보관 기간 안(만든 시각 > since)만 (COL-06-01 바뀐 항목 점) */
    @Query("select n from Notification n"
            + " where n.receiverId = :receiverId and n.tripId = :tripId and n.type = :type"
            + " and n.isRead = false and n.createdAt > :since order by n.notificationId")
    List<Notification> findUnreadInTripSince(@Param("receiverId") Long receiverId, @Param("tripId") Long tripId,
                                             @Param("type") Notification.Type type,
                                             @Param("since") LocalDateTime since);

    /** 이 여행의 알림 일괄 삭제 (TRP-05-04 영구 삭제 전). 지운 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("delete from Notification n where n.tripId = :tripId")
    int deleteByTripId(@Param("tripId") Long tripId);

    /**
     * 만든 시각이 cutoff 이하(createdAt <= cutoff)인 알림 일괄 삭제 (SUP-03-02 30일 보관). 지운 행 수.
     * 안 읽은 수는 createdAt > since로 세므로 같은 기준 시각이면 경계가 겹치지 않는다.
     * NotificationScheduler가 트랜잭션 없이 불러도 저장까지 이 호출 안에서 끝나도록 여기에 @Transactional을 둔다.
     */
    @Transactional
    @Modifying
    @Query("delete from Notification n where n.createdAt <= :cutoff")
    int deleteByCreatedAtLessThanEqual(@Param("cutoff") LocalDateTime cutoff);
}
