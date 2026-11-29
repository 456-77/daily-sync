package com.dailysync.config;

import com.dailysync.common.ApiResponse;
import com.dailysync.common.RequestPaths;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 非附件接口的请求体上限（2026-11-29 安全审计补的可用性防线）。
 *
 * <p>为什么需要：正文推送接口把整包 JSON 反序列化成 Java 对象，内存占用与请求体
 * 同量级；协议允许 200 条 × 1MB（约 200MB），而容器只给 JVM 约 290M 堆——注册是
 * 开放的，任何注册用户发一个极限批次就能把进程打到 OOM，反复触发即全站不可用。
 * 附件上传是原始流式写盘、边读边计数，不受这里影响，所以单独豁免。
 *
 * <p>上限取 64MB：200 条 × 约 320KB 的平均正文才够得着，正常增量同步差得很远；
 * 同时保证整包解析的堆占用远低于容器内存。超限返回 413（JSON 信封，与其他错误
 * 同形状），客户端看到明确原因而不是连接被掐。
 *
 * <p>分块传输（chunked，没有 Content-Length）也要挡：只查头会被一条
 * {@code Transfer-Encoding: chunked} 绕过，所以没有长度声明时给输入流包一层
 * 计数上限，读到超限立即抛错中断解析。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class ApiBodyLimitFilter extends OncePerRequestFilter {

    /** 64MB：见类注释的取值理由 */
    private static final long JSON_BODY_MAX = 64L * 1024 * 1024;

    private final ObjectMapper objectMapper;

    /** 只保护 /api/v1/**；附件上传是流式落盘，单独豁免。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = RequestPaths.decodedPath(request);
        return !path.startsWith("/api/v1/") || path.startsWith("/api/v1/sync/attachments");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long declared = request.getContentLengthLong();
        if (declared > JSON_BODY_MAX) {
            reject(response);
            return;
        }
        // declared >= 0：容器会按声明的长度读取，天然有界；只有分块传输需要包一层计数流
        HttpServletRequest effective = declared >= 0 ? request : new LimitedBodyRequest(request, JSON_BODY_MAX);
        filterChain.doFilter(effective, response);
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json;charset=UTF-8");
        byte[] body = objectMapper.writeValueAsBytes(
                ApiResponse.error(413, "请求体超过上限（单次接口请求合计 64MB）"));
        response.getOutputStream().write(body);
        response.setContentLength(body.length);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    }

    /** 没有 Content-Length 的请求：用计数流兜住大小，超限即在读取处中断。 */
    private static final class LimitedBodyRequest extends HttpServletRequestWrapper {

        private final long limit;

        LimitedBodyRequest(HttpServletRequest request, long limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new LimitedServletInputStream(super.getInputStream(), limit);
        }

        /** 走 Reader 的解析器同样受字节上限约束（基于被包装后的 InputStream 构造）。 */
        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    /** 边读边计数，超过上限抛 IOException（解析器会转成 4xx，进程内存不会被撑爆）。 */
    private static final class LimitedServletInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private final long limit;
        private long count;

        LimitedServletInputStream(ServletInputStream delegate, long limit) {
            this.delegate = delegate;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b != -1) {
                count++;
                ensureWithinLimit();
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = delegate.read(buffer, offset, length);
            if (n > 0) {
                count += n;
                ensureWithinLimit();
            }
            return n;
        }

        private void ensureWithinLimit() throws IOException {
            if (count > limit) {
                throw new IOException("请求体超过上限（" + (limit / 1024 / 1024) + "MB）");
            }
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }

        @Override
        public int available() throws IOException {
            return delegate.available();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
