package com.dailysync.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dailysync.common.BizException;
import com.dailysync.dto.SmtpSettingsResponse;
import com.dailysync.entity.AppSetting;
import com.dailysync.mapper.AppSettingMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 服务端邮件发送（SMTP）配置（0.40.25 用户需求「这个不能够在软件中配置吗？」）：
 * 管理员在 quick-note 设置里填 SMTP 信息 → 客户端 PUT /api/v1/admin/smtp → 存
 * app_settings 表（key=smtp 的 JSON）→ 内存即时生效，无需重启容器/改 .env。
 *
 * <p>优先级：软件内保存的 DB 配置 &gt; 服务器环境变量 `SMTP_*`（兼容旧部署）。
 * DB 里 host 留空保存 = 删掉 DB 配置回落环境变量/未配置。
 * 密码（授权码）明文存在服务端 DB——与 .env 同级机密，接口只回 hasPassword 不回显。
 */
@Slf4j
@Service
public class SmtpConfigService {

    private static final String ROW_KEY = "smtp";

    /** 当前生效的 SMTP 配置（null = 未配置）。 */
    public record Config(String host, int port, String username, String password,
                         String from, boolean ssl, boolean starttls) {
    }

    private final AppSettingMapper mapper;
    private final ObjectMapper objectMapper;
    /** 环境变量提供的兜底配置（没配 SMTP_HOST 时为 null）。 */
    private final Config envConfig;

    private volatile Config current;
    private volatile boolean dbBacked;

    public SmtpConfigService(
            AppSettingMapper mapper,
            ObjectMapper objectMapper,
            @Value("${daily-sync.mail.host:}") String host,
            @Value("${daily-sync.mail.port:465}") int port,
            @Value("${daily-sync.mail.username:}") String username,
            @Value("${daily-sync.mail.password:}") String password,
            @Value("${daily-sync.mail.from:}") String from,
            @Value("${daily-sync.mail.starttls:true}") boolean starttls,
            @Value("${daily-sync.mail.ssl:true}") boolean ssl) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        String u = username == null ? "" : username.trim();
        this.envConfig = (host == null || host.isBlank())
                ? null
                : new Config(host.trim(), port, u, password == null ? "" : password,
                        (from == null || from.isBlank()) ? u : from.trim(), ssl, starttls);
        reload();
    }

    /** 重新读 DB 配置（启动时与保存后调用）。 */
    public synchronized void reload() {
        Config db = null;
        try {
            AppSetting row = mapper.selectById(ROW_KEY);
            if (row != null && row.getV() != null && !row.getV().isBlank()) {
                Config parsed = objectMapper.readValue(row.getV(), Config.class);
                if (parsed.host() != null && !parsed.host().isBlank()) {
                    db = parsed;
                }
            }
        } catch (Exception e) {
            // app_settings 表没建/数据损坏：忽略 DB，回落环境变量（不阻塞启动）
            log.warn("读取 app_settings.smtp 失败（回落环境变量）: {}", e.toString());
        }
        this.dbBacked = db != null;
        this.current = db != null ? db : envConfig;
        if (this.current == null) {
            log.info("邮件通道未配置（SMTP_HOST 为空且软件内未保存）：恢复邮箱验证码接口不可用");
        } else {
            log.info("邮件通道已配置: host={} port={} ssl={} starttls={} source={}",
                    current.host(), current.port(), current.ssl(), current.starttls(),
                    dbBacked ? "db" : "env");
        }
    }

    /** 当前生效配置；null = 未配置。 */
    public Config current() {
        return current;
    }

    /** 管理端视图（不带密码）。 */
    public SmtpSettingsResponse view() {
        Config c = current;
        String source = dbBacked ? "db" : (envConfig != null ? "env" : "none");
        if (c == null) {
            return new SmtpSettingsResponse(false, "none", "", 465, "", "", true, false, false);
        }
        return new SmtpSettingsResponse(true, source, c.host(), c.port(), c.username(), c.from(),
                c.ssl(), c.starttls(), c.password() != null && !c.password().isBlank());
    }

    /**
     * 保存/清除软件内 SMTP 配置（管理员）。
     * host 留空 → 删除 DB 行（回落环境变量/未配置）；password 留空 → 沿用现有密码。
     */
    public synchronized SmtpSettingsResponse update(String host, Integer port, String username,
                                                    String password, String from, Boolean ssl,
                                                    Boolean starttls) {
        String h = host == null ? "" : host.trim();
        if (h.isEmpty()) {
            try {
                mapper.deleteById(ROW_KEY);
            } catch (Exception e) {
                throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "清除 SMTP 配置失败: " + e.getMessage());
            }
            reload();
            return view();
        }
        int p = port == null ? 465 : port;
        if (p < 1 || p > 65535) {
            throw new BizException(HttpStatus.BAD_REQUEST, "SMTP 端口必须在 1-65535 之间");
        }
        String u = username == null ? "" : username.trim();
        String pass = password == null ? "" : password;
        if (pass.isBlank()) {
            // 接口不回显密码：编辑时留空 = 沿用已保存的（DB 或 env 的）密码
            Config old = current;
            if (old != null && old.password() != null) {
                pass = old.password();
            }
        }
        String f = (from == null || from.isBlank()) ? u : from.trim();
        boolean useSsl = ssl == null || ssl;
        boolean useStarttls = starttls != null ? starttls : !useSsl;
        Config cfg = new Config(h, p, u, pass, f, useSsl, useStarttls);
        try {
            String json = objectMapper.writeValueAsString(cfg);
            String existing = null;
            try {
                AppSetting row = mapper.selectById(ROW_KEY);
                existing = row == null ? null : row.getK();
            } catch (Exception ignored) {
                // 表不存在时下面 insert/update 会给出明确错误
            }
            if (existing == null) {
                AppSetting row = new AppSetting();
                row.setK(ROW_KEY);
                row.setV(json);
                row.setUpdatedAt(LocalDateTime.now());
                mapper.insert(row);
            } else {
                mapper.update(null, Wrappers.<AppSetting>lambdaUpdate()
                        .eq(AppSetting::getK, ROW_KEY)
                        .set(AppSetting::getV, json)
                        .set(AppSetting::getUpdatedAt, LocalDateTime.now()));
            }
        } catch (Exception e) {
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "保存 SMTP 配置失败（服务端 app_settings 表是否已创建？）: " + e.getMessage());
        }
        this.current = cfg;
        this.dbBacked = true;
        return view();
    }
}
