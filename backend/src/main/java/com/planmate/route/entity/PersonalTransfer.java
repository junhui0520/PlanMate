package com.planmate.route.entity;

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

import java.util.Arrays;
import java.util.Optional;

/**
 * PERSONAL_TRANSFER (개인 출발) — 여행 + 회원마다 1행, 본인만 열람 (RTE-04-01·04-02).
 * - 출발 공항만 저장한다. 출발 장소(주소)는 저장하지 않는다(카카오맵 길찾기 링크를 만들 때만 쓰고 버림, RTE-05-01).
 * - 여행·회원이 지워지면 DB가 함께 지운다(ON DELETE CASCADE). 나가기·내보내기는 A가 PersonalTransferService로 지운다(COL-04).
 * - 공동 일정·공개·복제·PNG·AI·로그·관리자 화면 어디에도 나가지 않는다(RTE-04-02).
 */
@Entity
@Table(name = "PERSONAL_TRANSFER")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PersonalTransfer {

    /**
     * 출발 공항 = 국내 공항 15곳 (DB설계서 허용값, 목록은 가나다순 = 이 순서).
     * kakaoPlaceName = 카카오맵에서 공항 좌표를 찾을 때 이름이 정확히 같아야 하는 장소명.
     * 카카오맵 웹 검색으로 12/01 확인했다. 김포·김해는 국내선 청사가 따로 나와서 국내선으로 맞췄다.
     */
    public enum Airport {
        KWJ("광주공항", "광주공항"),
        KUV("군산공항", "군산공항"),
        GMP("김포공항", "김포국제공항 국내선"),
        PUS("김해공항", "김해국제공항 국내선청사"),
        TAE("대구공항", "대구국제공항"),
        MWX("무안공항", "무안국제공항"),
        HIN("사천공항", "사천공항"),
        YNY("양양공항", "양양국제공항"),
        RSU("여수공항", "여수공항"),
        USN("울산공항", "울산공항"),
        WJU("원주공항", "원주공항"),
        ICN("인천공항", "인천국제공항"),
        CJU("제주공항", "제주국제공항"),
        CJJ("청주공항", "청주국제공항"),
        KPO("포항경주공항", "포항경주공항");

        private final String displayName;
        private final String kakaoPlaceName;

        Airport(String displayName, String kakaoPlaceName) {
            this.displayName = displayName;
            this.kakaoPlaceName = kakaoPlaceName;
        }

        /** 화면에 보이는 이름 (예: "인천공항") */
        public String displayName() {
            return displayName;
        }

        /** 카카오 장소명 (예: "인천국제공항") */
        public String kakaoPlaceName() {
            return kakaoPlaceName;
        }

        /** 공항 코드(대문자 3자리) -> 공항. 목록에 없으면 빈 값 */
        public static Optional<Airport> fromCode(String code) {
            if (code == null) {
                return Optional.empty();
            }
            String normalized = code.strip();
            return Arrays.stream(values()).filter(airport -> airport.name().equals(normalized)).findFirst();
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_PERSONAL_TRANSFER_GEN")
    @SequenceGenerator(name = "SEQ_PERSONAL_TRANSFER_GEN", sequenceName = "SEQ_PERSONAL_TRANSFER", allocationSize = 1)
    @Column(name = "TRANSFER_ID")
    private Long transferId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    @Column(name = "MEMBER_ID", nullable = false, updatable = false)
    private Long memberId;

    // CHAR(3) 공항 코드 (예: ICN). DB가 CHAR라 ddl-auto=validate가 통과하게 칸 모양을 알려 준다
    @Enumerated(EnumType.STRING)
    @Column(name = "AIRPORT_CODE", length = 3, columnDefinition = "CHAR(3)")
    private Airport airport;

    private PersonalTransfer(Long tripId, Long memberId, Airport airport) {
        this.tripId = tripId;
        this.memberId = memberId;
        this.airport = airport;
    }

    /** RTE-04-01 처음 저장 */
    public static PersonalTransfer create(Long tripId, Long memberId, Airport airport) {
        return new PersonalTransfer(tripId, memberId, airport);
    }

    /** RTE-04-01 출발 공항 바꾸기 */
    public void changeAirport(Airport airport) {
        this.airport = airport;
    }
}
