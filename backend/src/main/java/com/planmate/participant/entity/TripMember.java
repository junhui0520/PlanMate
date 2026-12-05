package com.planmate.participant.entity;

import jakarta.persistence.Column;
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
 * TRIP_MEMBER (여행 참여자). schema.sql 그대로 전체 칼럼.
 * TRIP·MEMBER와 @ManyToOne으로 묶지 않고 ID 값만 들고 있는다 (AGENTS §6).
 * 소유자 등록(createOwner)은 B 여행 생성용, 조회 참여자 등록(createViewer)은 COL-02-02 초대 참여용,
 * 편집 ↔ 조회 변경(changeRole)은 COL-03-02용. 소유권 교체는 COL-05(3단계)에서 추가한다.
 */
@Entity
@Table(name = "TRIP_MEMBER")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TripMember {

    /** 여행 역할. 초대 참여 시 VIEWER, OWNER는 여행당 1명 */
    public enum Role { OWNER, EDITOR, VIEWER }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_TRIP_MEMBER_GENERATOR")
    @SequenceGenerator(name = "SEQ_TRIP_MEMBER_GENERATOR", sequenceName = "SEQ_TRIP_MEMBER", allocationSize = 1)
    @Column(name = "TRIP_MEMBER_ID")
    private Long tripMemberId;

    @Column(name = "TRIP_ID", nullable = false)
    private Long tripId;

    @Column(name = "MEMBER_ID", nullable = false)
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @Column(name = "ROLE", nullable = false, length = 10)
    private Role role;

    /** 소유자 행 생성 (TRP-01-03 여행 생성). ROLE = OWNER, 여행당 1명(UQ_TRIP_MEMBER_02) */
    public static TripMember createOwner(Long tripId, Long memberId) {
        TripMember tripMember = new TripMember();
        tripMember.tripId = tripId;
        tripMember.memberId = memberId;
        tripMember.role = Role.OWNER;
        return tripMember;
    }

    /** 초대 링크로 참여 (COL-02-02). ROLE = VIEWER, 역할 직접 입력 없음 */
    public static TripMember createViewer(Long tripId, Long memberId) {
        TripMember tripMember = new TripMember();
        tripMember.tripId = tripId;
        tripMember.memberId = memberId;
        tripMember.role = Role.VIEWER;
        return tripMember;
    }

    /**
     * COL-03-02 역할 변경 (편집 ↔ 조회). OWNER로 바꾸거나 OWNER를 바꾸는 것은 소유권 이전(COL-05)으로만.
     * 바꾼 사람·시각은 기록하지 않는다(정의서).
     */
    public void changeRole(Role newRole) {
        if (newRole == Role.OWNER || role == Role.OWNER) {
            throw new IllegalStateException("OWNER 역할은 소유권 이전으로만 바뀐다");
        }
        this.role = newRole;
    }
}
