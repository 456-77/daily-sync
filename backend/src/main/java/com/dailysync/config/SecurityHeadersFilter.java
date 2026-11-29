package com.dailysync.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 全站安全响应头（2026-11-29 安全审计补齐）。
 *
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff}——禁止浏览器按内容嗅探改判类型。
 *       附件与安装包下载端点原本各自挂了这一条，提到全站后静态页、API 也一并覆盖；</li>
 *   <li>{@code X-Frame-Options: SAMEORIGIN} + CSP {@code frame-ancestors 'self'}——
 *       防点击劫持。登录态在 localStorage 而不是 Cookie，被第三方页面套 iframe 后
 *       诱导管理员点「禁用/删除用户」照样生效，认证方式本身不挡点击劫持；</li>
 *   <li>{@code Referrer-Policy: no-referrer}——日记路径与库名会出现在 /app/ 的地址里，
 *       点开外链（GitHub 等）时默认 Referrer 会把当前地址泄给外站；</li>
 *   <li>CSP 其余两项是最小集：{@code object-src 'none'} 关掉插件对象，
 *       {@code base-uri 'self'} 防注入的 base 标签劫持相对路径。刻意不限制
 *       script/style/img——门户与 OmoFun 页面是内联脚本 + 远程封面图，
 *       收窄这些会直接打坏页面，需要另做一轮 CSP 改造再上。</li>
 * </ul>
 *
 * <p>刻意不加 HSTS：当前站点是明文 HTTP（无域名证书），浏览器只在 HTTPS 响应上认
 * Strict-Transport-Security，加了也是空转。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    private static final String CSP = "frame-ancestors 'self'; object-src 'none'; base-uri 'self'";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", CSP);
        filterChain.doFilter(request, response);
    }
}
