package com.dailysync.service;

import com.dailysync.common.BizException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 邮箱验证码（内存态，0.40.24 仓库加密访问的恢复链路）：
 * 「绑定恢复邮箱」与「忘记仓库密码」共用一个实现。
 *
 * <p>规则：6 位数字、10 分钟有效、60 秒重发冷却、最多试 5 次、验证成功一次性消费。
 * 当前是单实例部署，内存足够；服务重启丢码是预期语义（重新发一次即可）。
 */
@Service
public class VerificationCodeService {

    private static final long TTL_MS = 10 * 60 * 1000;
    private static final long COOLDOWN_MS = 60 * 1000;
    private static final int MAX_ATTEMPTS = 5;
    private static final int MAX_ENTRIES = 2048;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final class Entry {
        final String code;
        final String target;
        final long expiresAt;
        final long cooldownUntil;
        int attempts;

        Entry(String code, String target, long expiresAt, long cooldownUntil) {
            this.code = code;
            this.target = target;
            this.expiresAt = expiresAt;
            this.cooldownUntil = cooldownUntil;
        }
    }

    private final Map<String, Entry> codes = new ConcurrentHashMap<>();

    /**
     * 生成并登记一个验证码，返回 6 位数字码（由调用方发邮件）。
     * 同一 key 在 60 秒冷却期内再次请求 → 400「发送过于频繁」。
     */
    public String issue(String key, String target) {
        long now = System.currentTimeMillis();
        if (codes.size() > MAX_ENTRIES) {
            codes.entrySet().removeIf(e -> e.getValue().expiresAt < now);
            if (codes.size() > MAX_ENTRIES) {
                codes.clear(); // 异常洪水兜底：宁可让少量验证码失效，也不无限占内存
            }
        }
        Entry existing = codes.get(key);
        if (existing != null && now < existing.cooldownUntil) {
            throw new BizException(HttpStatus.BAD_REQUEST, "验证码发送过于频繁，请稍后再试");
        }
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        codes.put(key, new Entry(code, target, now + TTL_MS, now + COOLDOWN_MS));
        return code;
    }

    /**
     * 校验验证码：目标（邮箱）一致、未过期、未超尝试次数且一致 → 消费并返回 true；
     * 否则累计失败次数（超限作废）返回 false。
     */
    public boolean verify(String key, String target, String code) {
        long now = System.currentTimeMillis();
        Entry entry = codes.get(key);
        if (entry == null) {
            return false;
        }
        if (entry.expiresAt < now) {
            codes.remove(key, entry);
            return false;
        }
        if (entry.target == null || !entry.target.equalsIgnoreCase(target == null ? "" : target.trim())) {
            return false;
        }
        entry.attempts += 1;
        if (entry.attempts > MAX_ATTEMPTS) {
            codes.remove(key, entry);
            return false;
        }
        if (!entry.code.equals(code == null ? "" : code.trim())) {
            return false;
        }
        codes.remove(key, entry);
        return true;
    }
}
