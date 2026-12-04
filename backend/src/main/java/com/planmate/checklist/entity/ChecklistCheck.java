package com.planmate.checklist.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 공동 체크리스트 항목의 사람별 체크 (SUP-02-03). 항목 + 회원당 1행(UQ_CHECKLIST_CHECK_01).
 * 처음 체크하면 행을 만들고(Y), 끄면 N으로 바꾼다. 항목이 지워지면 DB가 함께 지움(ON DELETE CASCADE).
 */
@Entity
@Table(name = "CHECKLIST_CHECK")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChecklistCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_CHECKLIST_CHECK_GENERATOR")
    @SequenceGenerator(name = "SEQ_CHECKLIST_CHECK_GENERATOR", sequenceName = "SEQ_CHECKLIST_CHECK", allocationSize = 1)
    @Column(name = "CHECK_ID")
    private Long checkId;

    @Column(name = "CHECKLIST_ITEM_ID", nullable = false, updatable = false)
    private Long itemId;

    @Column(name = "MEMBER_ID", nullable = false, updatable = false)
    private Long memberId;

    @Convert(converter = org.hibernate.type.YesNoConverter.class)
    @Column(name = "IS_CHECKED", nullable = false)
    private Boolean checked;

    public static ChecklistCheck create(Long itemId, Long memberId, boolean checked) {
        ChecklistCheck c = new ChecklistCheck();
        c.itemId = itemId;
        c.memberId = memberId;
        c.checked = checked;
        return c;
    }

    public void changeChecked(boolean checked) {
        this.checked = checked;
    }
}
