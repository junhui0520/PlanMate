package com.planmate.common.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

/**
 * 로그인이 필요한 주소·세션·CSRF·CORS 설정 (ACC-07).
 * 서버 세션(Spring Session JDBC) + HttpOnly 쿠키, JWT 쓰지 않음. 로그인·로그아웃은 ACC-02 API로 한다.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityErrorHandler securityErrorHandler,
                                                   CsrfTokenRepository csrfTokenRepository) throws Exception {
        http
                // WebConfig의 corsConfigurationSource 빈 사용 (프론트 주소만, 쿠키 포함)
                .cors(Customizer.withDefaults())
                // SPA용 CSRF: XSRF-TOKEN 쿠키를 화면이 읽어 X-XSRF-TOKEN 헤더로 보낸다.
                // spa()를 먼저 부르고 저장소만 빈으로 바꾼다(spa()의 요청 처리기는 그대로). 순서를 바꾸면 spa()가 저장소를 덮어쓴다
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokenRepository))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/auth/**").permitAll()
                        // 커뮤니티 비회원 열람 (PUB-03-01 목록·PUB-04-01 상세·PUB-08-02 댓글 목록, 12/1 D 요청,
                        // PUB-03-02 [도시 ▼] 목록, 12/3 D 요청).
                        // 정확한 경로의 GET만 연다: clone-check·my-posts·bookmarks·쓰기 동작·하위 경로는 그대로 로그인 필요.
                        // 로그인했으면 서비스가 accountStatusChecker.findLoginMemberId()로 회원 ID를 얻는다
                        .requestMatchers(HttpMethod.GET, "/api/community/posts", "/api/community/posts/{postId}",
                                "/api/community/posts/{postId}/comments", "/api/community/cities").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/community/posts/{postId}/image").permitAll()
                        // 사진 보기 (common/file, 12/04 D 요청): 비회원 목록 카드의 게시글 사진·프로필 사진. 올리기(POST)는 로그인 필요
                        .requestMatchers(HttpMethod.GET, "/api/images/*/*").permitAll()
                        // FAQ 보기 (ADM-03-01 "로그인 없이 가능", 12/04 E 요청). 정확한 경로의 GET만. 관리(/api/admin/faqs)는 관리자만
                        .requestMatchers(HttpMethod.GET, "/api/cs/faqs").permitAll()
                        // 초대 정보 (COL-02-01 "로그인 전 여행 제목만"). 토큰이 주소에 남지 않게 본문으로 받는 POST 하나만 연다.
                        // 참여(/api/invites/join)는 로그인 필요
                        .requestMatchers(HttpMethod.POST, "/api/invites/preview").permitAll()
                        // 관리자는 두 겹으로 막는다: 여기서는 세션의 권한으로 빠르게 거르고,
                        // 실제 조치 전에는 AdminAccessChecker.requireAdmin()이 DB의 SYSTEM_ROLE을 다시 확인한다
                        // (로그인 뒤 관리자 권한이 빠져도 세션 권한은 다시 로그인할 때까지 남기 때문, ACC-07-03)
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // 공개 API가 더 필요하면 각 파트 contracts 확정 후 A가 여기에 추가 (PUB-03·04, ADM-03, COL-02-01 등)
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler))
                // 세션 시간 정책 (A-P08). 세션 고정 보호는 기본값(changeSessionId)
                .addFilterAfter(new SessionPolicyFilter(), SecurityContextHolderFilter.class);
        return http.build();
    }

    /**
     * CSRF 토큰 저장소 (spa()와 같은 설정: 쿠키 XSRF-TOKEN, 헤더 X-XSRF-TOKEN, 화면이 읽을 수 있게 HttpOnly 끔).
     * csrf 설정과 LoginService(로그인·로그아웃 때 토큰 교체, ACC-02)가 같은 저장소를 쓴다.
     */
    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    /**
     * 비밀번호 해시 (A-P02): bcrypt(위임 인코더 기본값).
     * Argon2는 BouncyCastle 의존성이 필요해서 쓰지 않는다.
     * 비밀번호는 ASCII 최대 64자라 bcrypt 72바이트 제한에 걸리지 않는다 (A-F01).
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
