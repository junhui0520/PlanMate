package com.planmate.checklist.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 체크리스트 항목 (SUP-02-01~04). 공동(SHARED)과 개인(PERSONAL)이 같은 표를 쓴다.
 * - 정렬은 항목 ID 순(넣은 순서, 순서 칸 없음). 완료해도 자리를 옮기지 않는다(12/07 D 결정)
 * - 완료 여부(IS_COMPLETED)는 개인 항목만 쓴다. 공동 항목은 사람별 체크(CHECKLIST_CHECK) 수로 계산(DB설계서 v8)
 * - 개인 항목 주인은 만든 사람(CREATED_BY). 회원이 지워지면 DB가 비움(ON DELETE SET NULL)
 * - 동시 수정은 나중에 저장한 값으로 덮어씀(버전 칸 없음)
 */
@Entity
@Table(name = "CHECKLIST_ITEM")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChecklistItem {

    /** 항목 타입: SHARED 공동 / PERSONAL 개인 */
    public enum ItemType {
        SHARED, PERSONAL
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_CHECKLIST_ITEM_GENERATOR")
    @SequenceGenerator(name = "SEQ_CHECKLIST_ITEM_GENERATOR", sequenceName = "SEQ_CHECKLIST_ITEM", allocationSize = 1)
    @Column(name = "CHECKLIST_ITEM_ID")
    private Long itemId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    @Enumerated(EnumType.STRING)
    @Column(name = "ITEM_TYPE", nullable = false, updatable = false)
    private ItemType itemType;

    // 1~100자 한 줄
    @Column(name = "CONTENT", nullable = false)
    private String content;

    // 개인 항목만 사용 (처음 N)
    @Convert(converter = org.hibernate.type.YesNoConverter.class)
    @Column(name = "IS_COMPLETED", nullable = false)
    private Boolean completed;

    @Column(name = "CREATED_BY", updatable = false)
    private Long createdBy;

    public static ChecklistItem create(Long tripId, ItemType itemType, String content, Long createdBy) {
        ChecklistItem item = new ChecklistItem();
        item.tripId = tripId;
        item.itemType = itemType;
        item.content = content;
        item.completed = false;
        item.createdBy = createdBy;
        return item;
    }

    /** SUP-02-02 내용 수정 */
    public void changeContent(String content) {
        this.content = content;
    }

    /** SUP-02-04 개인 항목 체크 */
    public void changeCompleted(boolean completed) {
        this.completed = completed;
    }

    public boolean isShared() {
        return itemType == ItemType.SHARED;
    }
}
