package com.planmate.member.repository;

import com.planmate.member.entity.WithdrawalJob;
import org.springframework.data.jpa.repository.JpaRepository;

/** WITHDRAWAL_JOB (탈퇴 처리 작업) 넣기·꺼내기 */
public interface WithdrawalJobRepository extends JpaRepository<WithdrawalJob, Long> {
}
