package com.planmate.admin.repository;

import com.planmate.admin.entity.MemberViewLog;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * MEMBER_VIEW_LOG (회원 정보 열람) 넣기·꺼내기 (ADM-01-01).
 * 고치거나 지우는 기능은 두지 않는다(저장만). 회원이 삭제되면 DB가 그 회원 칸만 비운다.
 */
public interface MemberViewLogRepository extends JpaRepository<MemberViewLog, Long> {
}
