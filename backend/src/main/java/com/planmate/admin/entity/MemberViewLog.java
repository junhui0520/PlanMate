package com.planmate.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * MEMBER_VIEW_LOG (회원 정보 열람, ADM-01-01). schema.sql 그대로 전체 칼럼.
 * 관리자가 회원 상세 화면을 열 때마다 1행. 고치거나 지울 수 없다(바꾸는 메서드 없음).
 * 관리자·회원이 삭제되면 DB가 그 칸만 비운다(ON DELETE SET NULL).
 */
@Entity
@Table(name = "MEMBER_VIEW_LOG")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberViewLog {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_MEMBER_VIEW_LOG_GENERATOR")
    @SequenceGenerator(name = "SEQ_MEMBER_VIEW_LOG_GENERATOR", sequenceName = "SEQ_MEMBER_VIEW_LOG", allocationSize = 1)
    @Column(name = "VIEW_ID")
    private Long viewId;

    @Column(name = "ADMIN_ID", updatable = false)
    private Long adminId;

    @Column(name = "MEMBER_ID", updatable = false)
    private Long memberId;

    @Column(name = "VIEWED_AT", nullable = false, updatable = false)
    private LocalDateTime viewedAt;

    /** 관리자 adminId가 회원 memberId의 상세 화면을 viewedAt에 열었다 */
    public static MemberViewLog of(Long adminId, Long memberId, LocalDateTime viewedAt) {
        MemberViewLog log = new MemberViewLog();
        log.adminId = adminId;
        log.memberId = memberId;
        log.viewedAt = viewedAt;
        return log;
    }
}
