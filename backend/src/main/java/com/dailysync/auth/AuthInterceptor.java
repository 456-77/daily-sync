package com.dailysync.auth;

import com.dailysync.common.ApiResponse;
import com.dailysync.common.RequestPaths;
import com.dailysync.entity.User;
import com.dailysync.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * JWT 鉴权拦截器：保护 /api/v1/**（auth 除外，见 {@link com.dailysync.config.WebMvcConfig}）。
 *
 * <p>验签通过后**再查一次库**，而不是只信令牌里的信息：一是让「禁用账号」立即生效
 * （无状态 JWT 一旦签发就管不了，否则要等 accessToken 自然过期才有反应），
 * 二是取到当前角色用于管理员接口的鉴权。users 表很小且走主键，这点开销可忽略。
 *
 * <p>访问控制：AdminController / OmofunController（{@link AdminOnly} 标注）需要 ADMIN 角色，
 * 其余接口只要求账号正常。OmoFun 存档是单个 OmoFun 账号的全局数据（手机+电脑共用），
 * 普通用户不能看到。
 *
 * <p>2026-11-29 安全修复：管理员判定不能再只看原始 URI——{@code getRequestURI()} 未解码，
 * 而 Spring 按解码后的路径路由，{@code /api/v1/%61dmin/users} 会命中管理员接口却绕过了
 * 前缀判断（审计时用演示账号实测越权成功）。主判定改为控制器上的 {@link AdminOnly} 注解，
 * 解码后的路径前缀保留作双保险。
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private static final String ADMIN_PREFIX = "/api/v1/admin/";
    private static final String OMOFUN_PREFIX = "/api/v1/omofun/";
    private static final String ROLE_ADMIN = "ADMIN";

    private final JwtUtil jwtUtil;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        // 放行非 Controller 请求（静态资源、异常转发等）
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return reject(response, 401, "未登录或令牌已失效");
        }

        Long userId;
        try {
            Claims claims = jwtUtil.parse(header.substring(7));
            userId = Long.valueOf(claims.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            return reject(response, 401, "未登录或令牌已失效");
        }

        User user = userMapper.selectById(userId);
        if (user == null) {
            return reject(response, 401, "未登录或令牌已失效");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            return reject(response, 403, "账号已被禁用");
        }
        if (isAdminRequest(handlerMethod, request) && !ROLE_ADMIN.equals(user.getRole())) {
            // 注意：这里在 set 之前就返回。Spring 只对 preHandle 返回 true 的拦截器
            // 调 afterCompletion，先 set 再拒会让 ThreadLocal 残留到同线程的下一个请求
            return reject(response, 403, "需要管理员权限");
        }
        UserContext.set(user.getId(), user.getUsername(), user.getRole());
        return true;
    }

    /**
     * 管理员接口判定，两道保险：
     * <ol>
     *   <li>控制器类上的 {@link AdminOnly} 注解——跟着 handler 走，与 URL 写法无关，
     *       这是主判定（修复 URL 百分号编码绕过，见 {@link RequestPaths}）；</li>
     *   <li><b>解码后</b>路径前缀——兜住「新加管理员控制器忘了标注解」的情况。
     *       不能用 {@code request.getRequestURI()}：它是未解码的原始串，与 Spring
     *       实际路由用的解码路径不是同一个东西。</li>
     * </ol>
     */
    private boolean isAdminRequest(HandlerMethod handler, HttpServletRequest request) {
        if (AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), AdminOnly.class)) {
            return true;
        }
        String path = RequestPaths.decodedPath(request);
        return path.startsWith(ADMIN_PREFIX) || path.startsWith(OMOFUN_PREFIX);
    }

    private boolean reject(HttpServletResponse response, int code, String message) throws Exception {
        response.setStatus(code);
        response.setContentType("application/json;charset=UTF-8");
        byte[] body = objectMapper.writeValueAsBytes(ApiResponse.error(code, message));
        response.getOutputStream().write(body);
        response.setContentLength(body.length);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        UserContext.clear();
    }
}
