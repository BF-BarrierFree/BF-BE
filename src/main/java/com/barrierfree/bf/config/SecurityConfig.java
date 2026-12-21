package com.barrierfree.bf.config;

import com.barrierfree.bf.global.auth.JwtAuthenticationFilter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

  @Value("${cors.allowed-origins}")
  private List<String> allowedOrigins;

  private final JwtAuthenticationFilter jwtAuthenticationFilter;

  // 비밀번호 암호화를 위한 필수 빈 (추후 로그인 구현 시 사용)
  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  // CORS(도메인 간 접근) 허용 설정 (환경별 설정 적용)
  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration config = new CorsConfiguration();

    // 환경별 설정 파일에서 허용 도메인 가져오기
    config.setAllowedOriginPatterns(List.of("*"));

    config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    config.setAllowedHeaders(List.of("*"));
    config.setAllowCredentials(true);

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", config);
    return source;
  }

  @Bean
  public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    http
        // 위에서 정의한 정교한 CORS 설정 적용
        .cors(cors -> cors.configurationSource(corsConfigurationSource()))
        // REST API이므로 CSRF 비활성화
        .csrf(csrf -> csrf.disable())
        // JWT를 사용할 예정이므로 세션을 생성하지 않음 (STATELESS)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // 경로별 접근 권한 설정
        .authorizeHttpRequests(
            auth ->
                auth
                    // 비동기 요청 처리 허용
                    .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC)
                    .permitAll()
                    // OPTIONS 요청(Preflight) 항상 허용 (가장 중요)
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    // 폐기된 개발용 테스트 로그인 경로는 모든 권한에서 차단합니다.
                    .requestMatchers("/api/v1/auth/test-login")
                    .denyAll()
                    // 로그아웃은 인증 필요
                    .requestMatchers("/api/v1/auth/logout")
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/kakao/login")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/places/**",
                        "/api/v1/reviews/**",
                        "/api/v1/notices",
                        "/api/v1/notices/**",
                        "/api/v1/terms",
                        "/api/v1/terms/**",
                        "/api/v1/policies",
                        "/api/v1/policies/**",
                        "/api/v1/users/check-nickname",
                        "/api/v1/taxis/centers/nearby")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/terms")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/v1/taxis/centers/sync")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/v1/notices", "/api/v1/notices/**")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.PUT, "/api/v1/notices", "/api/v1/notices/**")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.PATCH, "/api/v1/notices", "/api/v1/notices/**")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.PATCH, "/api/v1/policies", "/api/v1/policies/**")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.DELETE, "/api/v1/notices", "/api/v1/notices/**")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.PATCH, "/api/v1/inquiries/*/answer")
                    .hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/v1/inquiries")
                    .hasAnyAuthority("ROLE_USER", "ROLE_ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/inquiries/my", "/api/v1/inquiries/*")
                    .hasAnyAuthority("ROLE_USER", "ROLE_ADMIN")
                    // 외부 API 호출을 수행하는 테스트 엔드포인트는 운영에서 공개하지 않습니다.
                    .requestMatchers("/api/v1/test/places/**", "/api/v1/routes/test/**")
                    .hasAuthority("ROLE_ADMIN")
                    // 헬스체크 및 기타 공용 경로는 인증 없이 접근 허용
                    .requestMatchers(
                        "/",
                        "/api/health",
                        "/swagger-ui/**",
                        "/v3/api-docs/**",
                        "/api/v1/routes/**", // 로그인 없어도 가능한 기능이라 열어둠.
                        "/api/v1/test/mobility/**" // 교통약자 이동지원 테스트 API
                        )
                    .permitAll()
                    .anyRequest()
                    .authenticated());

    // SecurityFilterChain에 JWT 필터를 UsernamePasswordAuthenticationFilter 전에 끼워 넣음.
    http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

    return http.build();
  }
}
