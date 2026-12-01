package com.planmate.trip.job;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 도시 목록 처음 채우기 (TRP-01-02, 12/01 GeoNames로 결정, A와 정한 (가) 방식).
 * 서버가 켜질 때 CITY가 비어 있으면 저장소의 geonames/cities.tsv(GeoNames cities15000을 걸러 둔 파일)로 CITY·CITY_NAME을 채운다.
 * 파일은 backend/tools/geonames/build-cities.mjs로 만든다. 데이터 출처: GeoNames (CC BY 4.0)
 *
 * A와 정한 조건
 * 1) 시험에서는 끈다: src/test/resources/application.properties의 planmate.city.fill-on-startup=false
 * 2) 한 트랜잭션으로 넣고, CITY에 한 행이라도 있으면 건너뛴다. 실패해도 서버는 켜진다(오류 기록만, 다음에 켤 때 다시 시도)
 * 3) 공용 DB는 A가 먼저 한 번 켜서 채운다(둘이 동시에 켜면 한쪽은 유일 조건에 걸려 그 트랜잭션만 되돌려짐)
 *
 * 파일 한 줄(탭 구분): GeoNames ID, 보여 줄 이름, 영어 이름, 국가 코드, 국가 이름(한국어), 시간대, 위도, 경도, 인구, 검색용 이름들("|")
 * 끄는 법: bootRun --args='--spring.profiles.active=local --planmate.city.fill-on-startup=false'
 */
@Slf4j
@Component
public class CityDataLoader implements ApplicationRunner {

    static final String DATA_FILE = "geonames/cities.tsv";
    private static final int BATCH_SIZE = 1000;

    private static final String INSERT_CITY = """
            INSERT INTO CITY (CITY_ID, GEONAME_ID, NAME_KO, NAME_EN, COUNTRY_CODE, COUNTRY_NAME_KO, TIMEZONE,
                              MAP_PROVIDER, CENTER_LAT, CENTER_LNG, POPULATION)
            VALUES (SEQ_CITY.NEXTVAL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    // 도시 ID는 방금 넣은 도시를 GeoNames ID로 찾는다(UQ_CITY_01)
    private static final String INSERT_NAME = """
            INSERT INTO CITY_NAME (CITY_NAME_ID, CITY_ID, NAME, SEARCH_KEY)
            VALUES (SEQ_CITY_NAME.NEXTVAL, (SELECT CITY_ID FROM CITY WHERE GEONAME_ID = ?), ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final boolean enabled;

    public CityDataLoader(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager,
                          @Value("${planmate.city.fill-on-startup:true}") boolean enabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        try {
            Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM CITY", Integer.class);
            if (count != null && count > 0) {
                return; // 이미 채워짐
            }
            List<CityRow> rows = readRows();
            transactionTemplate.executeWithoutResult(status -> insert(rows));
            log.info("도시 목록 채움: 도시 {}곳 (GeoNames)", rows.size());
        } catch (Exception e) {
            // 서버는 그대로 켠다. 도시 검색은 결과 없음으로 보이고, 다음에 켤 때 다시 채운다
            log.error("도시 목록을 채우지 못함: {}", e.getClass().getSimpleName(), e);
        }
    }

    /** 한 줄 = 도시 한 개 */
    record CityRow(long geonameId, String nameKo, String nameEn, String countryCode, String countryNameKo,
                   String timezone, BigDecimal lat, BigDecimal lng, long population, List<String> names) {
    }

    static List<CityRow> readRows() throws IOException {
        ClassPathResource resource = new ClassPathResource(DATA_FILE);
        List<CityRow> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    rows.add(parse(line));
                }
            }
        }
        return rows;
    }

    static CityRow parse(String line) {
        String[] c = line.split("\t", -1);
        // DB 칸 길이를 넘는 값은 자르거나 뺀다 (이름·국가 이름 100자, 검색용 이름 200자)
        List<String> names = c[9].isEmpty() ? List.of()
                : List.of(c[9].split("\\|")).stream().filter(n -> n.codePointCount(0, n.length()) <= 200).toList();
        return new CityRow(Long.parseLong(c[0]), cut(c[1]), cut(c[2]), c[3], cut(c[4]), c[5],
                new BigDecimal(c[6]).setScale(7, java.math.RoundingMode.HALF_UP),
                new BigDecimal(c[7]).setScale(7, java.math.RoundingMode.HALF_UP),
                Long.parseLong(c[8]), names);
    }

    private static String cut(String text) {
        return text.codePointCount(0, text.length()) <= 100 ? text
                : text.substring(0, text.offsetByCodePoints(0, 100));
    }

    private void insert(List<CityRow> rows) {
        jdbcTemplate.batchUpdate(INSERT_CITY, rows, BATCH_SIZE, (ps, row) -> {
            ps.setLong(1, row.geonameId());
            ps.setString(2, row.nameKo());
            ps.setString(3, row.nameEn());
            ps.setString(4, row.countryCode());
            ps.setString(5, row.countryNameKo());
            ps.setString(6, row.timezone());
            ps.setString(7, "KR".equals(row.countryCode()) ? "KAKAO" : "GOOGLE"); // City.mapProviderOf와 같은 규칙
            ps.setBigDecimal(8, row.lat());
            ps.setBigDecimal(9, row.lng());
            ps.setLong(10, row.population());
        });

        // 검색용 이름: 도시마다 같은 검색 글자는 한 번만
        List<Object[]> names = new ArrayList<>();
        for (CityRow row : rows) {
            Map<String, String> byKey = new LinkedHashMap<>();
            for (String name : row.names()) {
                String key = name.replaceAll("\\s+", "").toLowerCase(Locale.ROOT); // CityName.toSearchKey와 같음
                if (!key.isEmpty()) {
                    byKey.putIfAbsent(key, name);
                }
            }
            byKey.forEach((key, name) -> names.add(new Object[]{row.geonameId(), name, key}));
        }
        jdbcTemplate.batchUpdate(INSERT_NAME, names, BATCH_SIZE, (ps, values) -> {
            ps.setLong(1, (Long) values[0]);
            ps.setString(2, (String) values[1]);
            ps.setString(3, (String) values[2]);
        });
    }
}
