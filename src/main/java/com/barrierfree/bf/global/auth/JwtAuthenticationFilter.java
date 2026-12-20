package com.barrierfree.bf.global.auth;

import com.barrierfree.bf.user.entity.User;
import com.barrierfree.bf.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

/** HTTP 요청이 들어올 때마다 헤더에서 JWT를 추출하고 검증하는 필터 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

  private final JwtProvider jwtProvider;
  private final ObjectProvider<UserRepository> userRepositoryProvider;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

    try {
      // 1. Request Header에서 토큰 추출
      String jwt = getJwtFromRequest(request);

      // 2. 토큰이 존재하고 유효한지 검사 (Access Token 전용 검증)
      if (StringUtils.hasText(jwt) && jwtProvider.validateAccessToken(jwt)) {

        // 3. 토큰에서 유저 ID 추출
        Long userId = jwtProvider.getUserIdFromToken(jwt);

        // 4. 탈퇴한 회원의 기존 토큰 차단: UserRepository가 있으면 활성 회원 여부를 확인합니다.
        UserRepository userRepository = userRepositoryProvider.getIfAvailable();
        String role = jwtProvider.getRoleFromToken(jwt);
        if (userRepository != null) {
          Optional<User> activeUser = userRepository.findByIdAndIsDeletedFalse(userId);
          if (activeUser.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
          }
          if (activeUser.get().getRole() != null) {
            role = activeUser.get().getRole().getKey();
          }
        }

        if (StringUtils.hasText(role)) {
          UsernamePasswordAuthenticationToken authentication =
              new UsernamePasswordAuthenticationToken(
                  userId, null, List.of(new SimpleGrantedAuthority(role)));

          authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

          // 5. Spring Security Context에 인증 정보 저장 (이후 컨트롤러에서 @AuthenticationPrincipal로 꺼내 씀)
          SecurityContextHolder.getContext().setAuthentication(authentication);
        }
      }
    } catch (Exception ex) {
      SecurityContextHolder.clearContext();
      log.error("Security Context에 사용자 인증을 설정할 수 없습니다.", ex);
    }

    // 5. 다음 필터로 요청 전달 (중요)
    filterChain.doFilter(request, response);
  }

  /** Authorization 헤더에서 'Bearer ' 접두사를 제거하고 순수 토큰만 추출합니다. */
  private String getJwtFromRequest(HttpServletRequest request) {
    String bearerToken = request.getHeader("Authorization");
    if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
      return bearerToken.substring(7); // "Bearer " 이후의 문자열
    }
    return null;
  }
}
