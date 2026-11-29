package com.dailysync.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;

/**
 * 请求路径取值：统一返回**解码后**的路径，与 Spring MVC 路由匹配的口径一致。
 *
 * <p>{@code getRequestURI()} 是请求行里的原始串（{@code %61} 不会变成 {@code a}），
 * 而 Spring 的 PathPattern 匹配的是解码后的路径段。任何「按原始 URI 做前缀判断」
 * 的安全逻辑（管理员路径、限流分桶）都会与真实路由产生解释差：
 * {@code /api/v1/%61dmin/users} 命中管理员控制器，前缀判断却看不到 admin。
 * 2026-11-29 安全审计用演示账号实测确认了管理员接口越权，修复即本类。
 */
public final class RequestPaths {

    private RequestPaths() {
    }

    /**
     * 解码后的请求路径。只解一层（与 Spring PathContainer 的行为一致）；
     * 畸形编码（孤立的 %）返回原始串，交给路由层自行拒绝。
     */
    public static String decodedPath(HttpServletRequest request) {
        String raw = request.getRequestURI();
        try {
            return UriUtils.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return raw;
        }
    }
}
