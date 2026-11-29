package com.dailysync.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记「仅 ADMIN 可访问」的控制器。
 *
 * <p>为什么用注解而不是只按 URL 前缀判断（2026-11-29 安全审计实锤）：
 * {@link AuthInterceptor} 原来拿 {@code request.getRequestURI()} 做
 * {@code startsWith("/api/v1/admin/")}，而 {@code getRequestURI()} 是**未解码**的
 * 原始 URI；Spring MVC 的路由匹配用的是解码后的路径。普通用户只要把路径里的一个
 * 字符写成百分号编码（{@code /api/v1/%61dmin/users}），请求就会命中 AdminController，
 * 鉴权判定却因为前缀对不上而放行——审计时用演示账号实测拿到了全站用户列表，
 * 同类写法还能重置任意用户密码（账号接管）。
 *
 * <p>控制器类上的注解跟着 handler 走，与 URL 长什么样无关，这类「同一个路径两种
 * 解释」的绕过从根上失效。解码后的路径前缀检查保留在拦截器里作双保险。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AdminOnly {
}
