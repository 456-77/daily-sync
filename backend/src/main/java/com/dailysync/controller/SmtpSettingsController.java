package com.dailysync.controller;

import com.dailysync.auth.AdminOnly;
import com.dailysync.auth.UserContext;
import com.dailysync.common.ApiResponse;
import com.dailysync.common.BizException;
import com.dailysync.common.ClientIp;
import com.dailysync.dto.SmtpSettingsResponse;
import com.dailysync.dto.SmtpSettingsUpdateRequest;
import com.dailysync.dto.SmtpTestRequest;
import com.dailysync.dto.SmtpTestResponse;
import com.dailysync.entity.User;
import com.dailysync.mapper.UserMapper;
import com.dailysync.service.AuditService;
import com.dailysync.service.MailService;
import com.dailysync.service.SmtpConfigService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * 服务端邮件发送（SMTP）配置接口（0.40.25，仅管理员）：让管理员在 quick-note
 * 设置里直接配置恢复邮箱验证码的发信通道，不再需要手改服务器 .env 重启容器。
 *
 * <p>GET 查看配置（密码不回显，只给 hasPassword）；PUT 保存/清除（host 空=清除回落
 * 环境变量 SMTP_*）；POST /test 发一封测试邮件验证凭据。写操作记审计。
 */
@AdminOnly
@RestController
@RequestMapping("/api/v1/admin/smtp")
@RequiredArgsConstructor
public class SmtpSettingsController {

    private final SmtpConfigService smtpConfigService;
    private final MailService mailService;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final ClientIp clientIp;

    @GetMapping
    public ApiResponse<SmtpSettingsResponse> get() {
        return ApiResponse.ok(smtpConfigService.view());
    }

    @PutMapping
    public ApiResponse<SmtpSettingsResponse> update(@RequestBody SmtpSettingsUpdateRequest req,
                                                    HttpServletRequest request) {
        SmtpSettingsResponse res = smtpConfigService.update(req.host(), req.port(), req.username(),
                req.password(), req.from(), req.ssl(), req.starttls());
        String detail = res.configured()
                ? "邮件发送配置已更新: " + res.host() + ":" + res.port()
                        + "（来源 " + res.source() + (res.hasPassword() ? "，含密码" : "") + "）"
                : "清除软件内邮件发送配置（回落服务器环境变量/未配置）";
        auditService.record(UserContext.userId(), null, AuditService.Action.SMTP_CONFIG, detail, clientIp.of(request));
        return ApiResponse.ok(res);
    }

    /** 发一封测试邮件（to 省略时用管理员账号已填的邮箱）。错误：400 缺收件邮箱；503 未配置；500 发送失败。 */
    @PostMapping("/test")
    public ApiResponse<SmtpTestResponse> test(@RequestBody(required = false) SmtpTestRequest req,
                                              HttpServletRequest request) {
        String to = req != null && req.to() != null ? req.to().trim() : "";
        if (to.isEmpty()) {
            User user = userMapper.selectById(UserContext.userId());
            if (user != null && user.getEmail() != null) {
                to = user.getEmail().trim();
            }
        }
        if (to.isEmpty() || !to.contains("@")) {
            throw new BizException(HttpStatus.BAD_REQUEST, "请填写测试收件邮箱");
        }
        mailService.send(to, "Quick Note SMTP 测试邮件",
                "这是一封测试邮件：Quick Note 加密仓库恢复邮箱验证码的邮件发送通道配置成功。\n"
                        + "收到这封邮件说明 SMTP 配置可用，忘记仓库密码时可通过邮箱验证码重置。");
        return ApiResponse.ok(new SmtpTestResponse(true, MailService.maskEmail(to)));
    }
}
