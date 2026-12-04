package com.planmate.participant.entity;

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
 * TRIP_INVITE (초대 링크). schema.sql 그대로 전체 칼럼 (COL-01-01·02).
 * - 토큰 원문은 저장하지 않는다. 찾을 때는 해시(TOKEN_HASH), 소유자에게 다시 보여 줄 때는 암호문(TOKEN_CIPHERTEXT)을 푼다.
 * - 여행당 링크 1개는 DB 유일 조건이 없어서 InviteService가 소유자 행을 잠근 뒤 지킨다.
 * - 폐기하면 행을 지운다(폐기 시각·폐기한 사람은 기록하지 않음, 11/23 결정). 여행이 지워지면 DB가 함께 지운다.
 * 여행과 @ManyToOne으로 묶지 않고 ID 값만 들고 있는다 (AGENTS §6).
 */
@Entity
@Table(name = "TRIP_INVITE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TripInvite {

    /** COL-01-01 발급부터 7일(168시간, 고정값 F01) */
    public static final int VALID_DAYS = 7;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_TRIP_INVITE_GENERATOR")
    @SequenceGenerator(name = "SEQ_TRIP_INVITE_GENERATOR", sequenceName = "SEQ_TRIP_INVITE", allocationSize = 1)
    @Column(name = "INVITE_ID")
    private Long inviteId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    @Column(name = "TOKEN_HASH", nullable = false, updatable = false, length = 128)
    private String tokenHash;

    @Column(name = "TOKEN_CIPHERTEXT", nullable = false, updatable = false, length = 512)
    private String tokenCiphertext;

    // 발급 + 7일 (서버가 발급할 때 계산)
    @Column(name = "EXPIRES_AT", updatable = false)
    private LocalDateTime expiresAt;

    /** COL-01-01 새 링크. 만료 시각은 지금 + 7일 */
    public static TripInvite create(Long tripId, String tokenHash, String tokenCiphertext, LocalDateTime now) {
        TripInvite invite = new TripInvite();
        invite.tripId = tripId;
        invite.tokenHash = tokenHash;
        invite.tokenCiphertext = tokenCiphertext;
        invite.expiresAt = now.plusDays(VALID_DAYS);
        return invite;
    }

    /** COL-01-01 "만료시각 이상 신규 참여 불가". 만료 시각이 비었으면(있을 수 없는 값) 만료로 본다 */
    public boolean isExpired(LocalDateTime now) {
        return expiresAt == null || !now.isBefore(expiresAt);
    }
}
