package cn.zhuatech.cleaning;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 禁止业务响应被缓存、跨站嵌入和执行外部脚本。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Component
class WebHeaders extends OncePerRequestFilter {
    private final ApplicationAvailability lifecycle;
    WebHeaders(ApplicationAvailability lifecycle) { this.lifecycle=lifecycle; }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; "
                + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; "
                + "object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        if (request.getRequestURI().startsWith("/api/") || request.getRequestURI().equals("/")) {
            response.setHeader("Cache-Control", "no-store");
        }
        // 端口监听早于引导管理员事务提交。未就绪时不把正确密码当成登录失败，也不接受业务写入。
        if(request.getRequestURI().startsWith("/api/") && lifecycle.getReadinessState()!=ReadinessState.ACCEPTING_TRAFFIC) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader("Retry-After","1");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"status\":\"NOT_READY\",\"error\":\"服务尚未就绪，请稍后重试\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
