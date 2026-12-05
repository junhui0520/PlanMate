package com.planmate.community.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import com.planmate.community.entity.Report;

/**
 * REPORT (신고) 넣기·꺼내기 (PUB-09). 관리자 신고 목록·처리 직전 잠금은 A의 신고 관리(ADM-02)가 ReportService로 쓴다.
 */
public interface ReportRepository extends JpaRepository<Report, Long> {

    // PUB-09-01 같은 회원이 같은 게시물을 처리 전에(접수 상태) 이미 신고했는지
    boolean existsByReporterIdAndPostIdAndStatus(Long reporterId, Long postId, Report.Status status);

    // PUB-09-01 같은 회원이 같은 댓글을 처리 전에(접수 상태) 이미 신고했는지
    boolean existsByReporterIdAndCommentIdAndStatus(Long reporterId, Long commentId, Report.Status status);

    // ADM-02-01 관리자 신고 목록: 상태(필수)·대상 종류·사유(비면 전체), 접수 오래된 순(같으면 신고 ID 순). IX_REPORT_STATUS
    @Query(value = """
            select r from Report r
            where r.status = :status
              and (:targetType is null or r.targetType = :targetType)
              and (:reason is null or r.reason = :reason)
            order by r.createdAt asc, r.reportId asc
            """, countQuery = """
            select count(r) from Report r
            where r.status = :status
              and (:targetType is null or r.targetType = :targetType)
              and (:reason is null or r.reason = :reason)
            """)
    Page<Report> findForAdmin(@Param("status") Report.Status status, @Param("targetType") Report.TargetType targetType,
            @Param("reason") Report.Reason reason, Pageable pageable);

    // ADM-02-03 처리 직전 신고 행 잠금 (같은 신고를 두 관리자가 동시에 처리하지 않게)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Report r where r.reportId = :reportId")
    Optional<Report> findByIdForUpdate(@Param("reportId") Long reportId);
}
