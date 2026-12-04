package com.planmate.cs.entity;

import java.time.LocalDateTime;

import com.planmate.common.util.DateTimeUtil;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 1:1 문의 (ADM-05-01 등록·수정·삭제, ADM-05-02 내 문의 내역, ADM-06 관리자 답변).
 * - 답변(ANSWER)이 비어 있으면 "접수", 있으면 "답변 완료". 답변 전에만 수정·삭제
 * - 문의한 회원(REQUESTER_ID)은 탈퇴하면 DB가 비움(ON DELETE SET NULL)
 * - 이용 제한 ID를 담을 칸은 없다(ADM-01-04에서 넘어와도 유형만 미리 고름)
 */
@Entity
@Table(name = "INQUIRY")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Inquiry {

    /** 문의 유형 (ADM-05-01): 계정 / 이용 제한 이의 / 오류 / 기타 */
    public enum Category {
        ACCOUNT, RESTRICTION, BUG, ETC
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_INQUIRY_GENERATOR")
    @SequenceGenerator(name = "SEQ_INQUIRY_GENERATOR", sequenceName = "SEQ_INQUIRY", allocationSize = 1)
    @Column(name = "INQUIRY_ID")
    private Long inquiryId;

    @Column(name = "REQUESTER_ID")
    private Long requesterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "CATEGORY", nullable = false)
    private Category category;

    // 제목 2~100자 (한 줄)
    @Column(name = "TITLE", nullable = false)
    private String title;

    // 본문 10~3,000자 (줄바꿈 허용)
    @Lob
    @Column(name = "BODY", nullable = false)
    private String body;

    @Column(name = "CREATED_AT", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // 관리자 답변 5~3,000자. 비어 있으면 답변 전(접수)
    @Lob
    @Column(name = "ANSWER")
    private String answer;

    /** ADM-05-01 등록 */
    public static Inquiry create(Long requesterId, Category category, String title, String body) {
        Inquiry i = new Inquiry();
        i.requesterId = requesterId;
        i.category = category;
        i.title = title;
        i.body = body;
        i.createdAt = DateTimeUtil.now();
        return i;
    }

    /** ADM-05-01 수정 (답변 전에만, 서비스가 먼저 확인). 등록 시각은 그대로 */
    public void update(Category category, String title, String body) {
        this.category = category;
        this.title = title;
        this.body = body;
    }

    /**
     * ADM-06-02 관리자 답변 등록·수정 (문의당 답변 1개, 이미 있으면 덮어씀). 답변한 관리자·시각은 저장하지 않는다.
     * 돌려주는 값: 처음 등록이면 true (알림은 처음 등록할 때만)
     */
    public boolean answer(String answer) {
        boolean first = !isAnswered();
        this.answer = answer;
        return first;
    }

    /** 답변이 달렸는지 (ADM-05-02 "답변 완료") */
    public boolean isAnswered() {
        return answer != null && !answer.isEmpty();
    }
}
