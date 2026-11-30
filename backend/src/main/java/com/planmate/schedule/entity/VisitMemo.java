package com.planmate.schedule.entity;

import com.planmate.common.util.DateTimeUtil;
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
 * VISIT_MEMO (메모) — 방문 항목당 메모 1개, 참여자 공동 메모 (SCH-05-01).
 * - 장소별이 아니라 방문별: 같은 장소를 두 번 방문하면 메모도 따로 2개
 * - 방문 항목을 지우면 DB가 함께 지운다(ON DELETE CASCADE)
 * - 처음 쓴 사람·시각은 두지 않는다(11/23 결정). 마지막 수정자·시각만
 * - 마지막 수정자가 탈퇴하면 UPDATED_BY가 비고 화면은 "탈퇴한 회원"(A가 처리)
 * - VERSION은 저장할 때마다 직접 +1 (Visit과 같음)
 */
@Entity
@Table(name = "VISIT_MEMO")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VisitMemo {

    /** SCH-05-01 메모 최대 글자 수 */
    public static final int MAX_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_VISIT_MEMO_GEN")
    @SequenceGenerator(name = "SEQ_VISIT_MEMO_GEN", sequenceName = "SEQ_VISIT_MEMO", allocationSize = 1)
    @Column(name = "MEMO_ID")
    private Long memoId;

    // 방문 항목 하나에 메모 하나 (UQ_VISIT_MEMO_01)
    @Column(name = "VISIT_ID", nullable = false, updatable = false)
    private Long visitId;

    // 1~1,000자, 줄바꿈 허용. HTML은 글자 그대로 저장(화면도 글자로만 표시)
    @Column(name = "CONTENT", nullable = false, length = MAX_LENGTH)
    private String content;

    @Column(name = "UPDATED_BY")
    private Long updatedBy;

    @Column(name = "UPDATED_AT")
    private LocalDateTime updatedAt;

    @Column(name = "VERSION", nullable = false)
    private Integer version;

    private VisitMemo(Long visitId, String content, Long updatedBy) {
        this.visitId = visitId;
        this.content = content;
        this.updatedBy = updatedBy;
        this.updatedAt = DateTimeUtil.now();
        this.version = 1;
    }

    /** SCH-05-01 메모 처음 작성 */
    public static VisitMemo create(Long visitId, String content, Long memberId) {
        return new VisitMemo(visitId, content, memberId);
    }

    /** SCH-05-01 메모 수정. 버전 +1 (다른 참여자 값도 덮어씀, COL-06-02) */
    public void change(String content, Long memberId) {
        this.content = content;
        this.updatedBy = memberId;
        this.updatedAt = DateTimeUtil.now();
        this.version = this.version + 1;
    }
}
