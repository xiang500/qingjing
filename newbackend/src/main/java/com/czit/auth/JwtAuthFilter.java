package com.czit.auth;

import com.czit.common.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 从 Authorization: Bearer 中解析用户，写入 UserContext。
 *
 * 未建立身份的业务请求交由 MVC 拦截器处理。
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            JwtService.JwtUser user = jwtService.parse(header.substring(7).trim());
            if (user != null) {
                UserContext.set(user.userId(), user.role());
            }
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 事务/异步线程之外统一清理，避免线程复用导致的身份串号
            UserContext.clear();
        }
    }
}