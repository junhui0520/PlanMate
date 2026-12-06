package com.planmate.admin.repository;

import com.planmate.admin.entity.ReportAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** REPORT_ACTION (신고·콘텐츠 조치) 넣기·꺼내기 */
public interface ReportActionRepository extends JpaRepository<ReportAction, Long> {

    /** ADM-02-02 이 신고의 처리 결과 (가장 나중 행. 신고 하나는 한 번만 처리하므로 보통 1행) */
    Optional<ReportAction> findFirstByReportIdOrderByActionIdDesc(Long reportId);

    /** ADM-02-02 이 게시물의 관리자 비공개 해제 중 그 처리 뒤에 생긴 가장 나중 행 ("관리자 비공개 해제 · 비공개 유지" 표시용) */
    Optional<ReportAction> findFirstByPostIdAndDecisionAndActionIdGreaterThanOrderByActionIdDesc(
            Long postId, ReportAction.Decision decision, Long actionId);

    /**
     * SUP-03-03 신고 결과 알림 문구용: 여러 신고의 처리 결과를 한 번에 (알림함 한 페이지 단위라 IN 한도를 넘지 않음).
     * 같은 신고에 행이 여러 개면 부르는 쪽이 가장 나중 행(ACTION_ID 큰 것)을 쓴다.
     */
    List<ReportAction> findByReportIdIn(Collection<Long> reportIds);
}
