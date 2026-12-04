package com.planmate.cs.entity;

import org.hibernate.type.YesNoConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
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
 * FAQ (ADM-03-01 보기, ADM-04-01 등록·수정·공개·비공개).
 * - 정렬은 FAQ ID 순서. 삭제 없음(비공개로만 내림). 새 FAQ는 처음 비공개(N)
 * - 두 관리자가 동시에 고치면 나중에 저장한 값으로 덮어씀(버전 칸 없음)
 * - 마지막 수정자(UPDATED_BY)는 관리자가 탈퇴하면 DB가 비움(ON DELETE SET NULL)
 */
@Entity
@Table(name = "FAQ")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Faq {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_FAQ_GENERATOR")
    @SequenceGenerator(name = "SEQ_FAQ_GENERATOR", sequenceName = "SEQ_FAQ", allocationSize = 1)
    @Column(name = "FAQ_ID")
    private Long faqId;

    // 질문 2~500자
    @Column(name = "QUESTION", nullable = false)
    private String question;

    // 답변 5~3,000자 (줄바꿈 허용)
    @Lob
    @Column(name = "ANSWER", nullable = false)
    private String answer;

    // 공개 여부 Y / N
    @Convert(converter = YesNoConverter.class)
    @Column(name = "IS_PUBLIC", nullable = false)
    private Boolean isPublic;

    // 마지막 수정자 (관리자 회원 ID)
    @Column(name = "UPDATED_BY")
    private Long updatedBy;

    /** ADM-04-01 등록 */
    public static Faq create(String question, String answer, boolean isPublic, Long adminId) {
        Faq f = new Faq();
        f.question = question;
        f.answer = answer;
        f.isPublic = isPublic;
        f.updatedBy = adminId;
        return f;
    }

    /** ADM-04-01 수정 (질문·답변·공개 여부 모두) */
    public void update(String question, String answer, boolean isPublic, Long adminId) {
        this.question = question;
        this.answer = answer;
        this.isPublic = isPublic;
        this.updatedBy = adminId;
    }

    /** ADM-04-01 목록에서 공개 여부만 바꾸기 */
    public void changePublic(boolean isPublic, Long adminId) {
        this.isPublic = isPublic;
        this.updatedBy = adminId;
    }
}
