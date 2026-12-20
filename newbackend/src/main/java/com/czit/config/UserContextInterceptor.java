package com.czit.config;

import com.czit.common.BizException;
import com.czit.common.ErrorCode;
import com.czit.common.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.util.Set;

public final class UserContextInterceptor implements AsyncHandlerInterceptor {
    private static final Set<String> LOCAL_ADDRESSES = Set.of(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1");
    private final boolean demoEnabled;

    public UserContextInterceptor(boolean demoEnabled) {
        this.demoEnabled = demoEnabled;
    }

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        if ("OPTIONS".equals(request.getMethod()) || UserContext.peek() != null) return true;
        if (demoEnabled && request.getHeader("Authorization") == null && LOCAL_ADDRESSES.contains(request.getRemoteAddr())) {
            UserContext.set(UserContext.DEMO_USER_ID);
            return true;
        }
        throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
    }

    @Override
    public void afterConcurrentHandlingStarted(@NonNull HttpServletRequest request,
                                               @NonNull HttpServletResponse response, @NonNull Object handler) {
        UserContext.clear();
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                @NonNull Object handler, Exception ex) {
        UserContext.clear();
    }
}
