package com.planmate.trip.entity;

import com.planmate.common.util.DateTimeUtil;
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
import org.hibernate.type.YesNoConverter;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * TRIP (여행) — 여행 기본 정보·상태 (TRP-01~05).
 * 도시는 같은 B 파트지만 단순하게 ID 값(cityId)으로 들고 있는다.
 */
@Entity
@Table(name = "TRIP")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Trip {

    /** 여행 상태 (DB설계서 허용값: ACTIVE, TRASHED) */
    public enum Status {
        ACTIVE, TRASHED
    }

    /** 기본 이동수단 (DB설계서 허용값: TRANSIT_WALK, CAR). 처음은 TRANSIT_WALK (RTE-01-01) */
    public enum TravelMode {
        TRANSIT_WALK, CAR
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_TRIP_GEN")
    @SequenceGenerator(name = "SEQ_TRIP_GEN", sequenceName = "SEQ_TRIP", allocationSize = 1)
    @Column(name = "TRIP_ID")
    private Long tripId;

    // TRP-01-01 제목 1~50자, 제어문자 불가
    @Column(name = "TITLE", nullable = false, length = 50)
    private String title;

    // 생성 후 변경 불가 (TRP-01-02)
    @Column(name = "CITY_ID", nullable = false, updatable = false)
    private Long cityId;

    // 현지 날짜, 시간대 변환 없음
    @Column(name = "START_DATE", nullable = false)
    private LocalDate startDate;

    @Column(name = "END_DATE", nullable = false)
    private LocalDate endDate;

    // 여행 인원 1~20, 참여자 수와 별개
    @Column(name = "PEOPLE_COUNT", nullable = false)
    private Integer peopleCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "TRAVEL_MODE", nullable = false, length = 15)
    private TravelMode travelMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS", nullable = false, length = 10)
    private Status status;

    // 만든 사람. 회원 삭제 시 DB가 비울 수 있어 null 허용
    @Column(name = "CREATED_BY", updatable = false)
    private Long createdBy;

    // JPA가 NULL을 넣으면 DB 기본값(SYSTIMESTAMP)이 적용되지 않으므로 코드에서 채운다
    @Column(name = "CREATED_AT", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "UPDATED_BY")
    private Long updatedBy;

    // 휴지통으로 옮긴 시각 (TRP-05-01)
    @Column(name = "DELETED_AT")
    private LocalDateTime deletedAt;

    // 회원 탈퇴로 지운 여행인지 (ACC-06-03). 상태는 TRASHED 그대로 두어 참여자 접근·공개 게시물·초대는 휴지통과 같이 막히고,
    // 휴지통 목록·비우기·복원·개별 영구 삭제에서는 빠진다. 2주 안에 재가입하면 TrashService.restoreForWithdrawal로 되살린다
    @Convert(converter = YesNoConverter.class)
    @Column(name = "WITHDRAWAL_DELETED", nullable = false, length = 1)
    private Boolean withdrawalDeleted;

    private Trip(String title, Long cityId, LocalDate startDate, LocalDate endDate,
                 Integer peopleCount, TravelMode travelMode, Long createdBy) {
        this.title = title;
        this.cityId = cityId;
        this.startDate = startDate;
        this.endDate = endDate;
        this.peopleCount = peopleCount;
        this.travelMode = travelMode;
        this.status = Status.ACTIVE;
        this.withdrawalDeleted = false;
        this.createdBy = createdBy;
        this.createdAt = DateTimeUtil.now();
    }

    /** TRP-01-03 새 여행 (상태 ACTIVE, 이동수단 TRANSIT_WALK). 값 검사는 서비스에서 끝낸 뒤 부른다 */
    public static Trip create(String title, Long cityId, LocalDate startDate, LocalDate endDate,
                              Integer peopleCount, Long createdBy) {
        return create(title, cityId, startDate, endDate, peopleCount, TravelMode.TRANSIT_WALK, createdBy);
    }

    /** 이동수단을 정해서 만드는 새 여행 (D 파트 공개 여행 복제 PUB-07: 공개본 이동수단 그대로) */
    public static Trip create(String title, Long cityId, LocalDate startDate, LocalDate endDate,
                              Integer peopleCount, TravelMode travelMode, Long createdBy) {
        return new Trip(title, cityId, startDate, endDate, peopleCount, travelMode, createdBy);
    }

    /** TRP-03-01 제목·인원 수정. 값 검사는 서비스에서 끝낸 뒤 부른다 */
    public void updateInfo(String title, Integer peopleCount, Long updatedBy) {
        this.title = title;
        this.peopleCount = peopleCount;
        this.updatedBy = updatedBy;
    }

    /** TRP-03-03 기간 변경. 일차(TRIP_DAY)는 서비스가 새 기간으로 다시 만든다 */
    public void changePeriod(LocalDate startDate, LocalDate endDate, Long updatedBy) {
        this.startDate = startDate;
        this.endDate = endDate;
        this.updatedBy = updatedBy;
    }

    /** RTE-01-01 기본 이동수단 변경 (C 파트가 TripService.changeTravelMode로 부름) */
    public void changeTravelMode(TravelMode travelMode, Long updatedBy) {
        this.travelMode = travelMode;
        this.updatedBy = updatedBy;
    }

    /**
     * TRP-05-01 휴지통으로 옮기기. 영구 삭제 시각은 따로 저장하지 않고 삭제 시각 + 7일로 계산한다(11/23 결정).
     */
    public void moveToTrash(LocalDateTime deletedAt, Long updatedBy) {
        this.status = Status.TRASHED;
        this.deletedAt = deletedAt;
        this.withdrawalDeleted = false;
        this.updatedBy = updatedBy;
    }

    /**
     * ACC-06-03 회원 탈퇴로 삭제: 휴지통과 같은 TRASHED 상태 + 탈퇴 삭제 표시.
     * 휴지통 목록에는 보이지 않고, 7일 자동 삭제는 소유자가 탈퇴 처리 중인 동안 빠진다(TrashService.purgeExpired).
     */
    public void deleteForWithdrawal(LocalDateTime deletedAt, Long updatedBy) {
        this.status = Status.TRASHED;
        this.deletedAt = deletedAt;
        this.withdrawalDeleted = true;
        this.updatedBy = updatedBy;
    }

    /** TRP-05-03 휴지통에서 복원, ACC-06 재가입 복원: 다시 활성, 삭제 시각·탈퇴 삭제 표시는 비운다 */
    public void restore(Long updatedBy) {
        this.status = Status.ACTIVE;
        this.deletedAt = null;
        this.withdrawalDeleted = false;
        this.updatedBy = updatedBy;
    }

    /**
     * ACC-06 재가입: 탈퇴 전에 이미 휴지통에 있던 여행의 삭제 시각을 탈퇴 기간만큼 뒤로 미룬다.
     * 영구 삭제 예정 시각(삭제 시각 + 7일)도 같이 밀려서, 탈퇴할 때 남아 있던 보관 기간이 그대로 남는다.
     */
    public void postponeDeletedAt(Duration period) {
        this.deletedAt = this.deletedAt.plus(period);
    }

    /** 회원 탈퇴로 지운 여행인지 (휴지통 목록·복원·영구 삭제에서 뺄 때 쓴다) */
    public boolean isWithdrawalDeleted() {
        return Boolean.TRUE.equals(withdrawalDeleted);
    }
}
