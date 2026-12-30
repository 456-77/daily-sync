package com.dailysync.service;

import com.dailysync.common.BizException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.util.Properties;

/**
 * 验证码邮件的发信通道（0.40.24 仓库加密访问的邮箱托管恢复用）。
 *
 * <p>0.40.25 起配置来源改为 {@link SmtpConfigService}：管理员可在 quick-note 软件内
 * 配置 SMTP（存服务端 app_settings 表、即时生效），环境变量 SMTP_* 作为兜底。
 * 每次发送按当前配置现建 JavaMailSenderImpl（发信频率低，省去缓存失效问题）。
 * 未配置（DB 与环境变量都空）时抛 503「服务端尚未配置邮件发送（SMTP）」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailService {

    private final SmtpConfigService smtpConfig;

    public boolean isConfigured() {
        SmtpConfigService.Config c = smtpConfig.current();
        return c != null && c.host() != null && !c.host().isBlank();
    }

    /** 发一封纯文本（UTF-8）邮件；未配置或发送失败抛 BizException（HTTP 503/500）。 */
    public void send(String to, String subject, String body) {
        SmtpConfigService.Config cfg = smtpConfig.current();
        if (cfg == null || cfg.host() == null || cfg.host().isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "服务端尚未配置邮件发送（SMTP），无法发送验证码");
        }
        try {
            JavaMailSenderImpl sender = new JavaMailSenderImpl();
            sender.setHost(cfg.host());
            sender.setPort(cfg.port());
            sender.setUsername(cfg.username());
            sender.setPassword(cfg.password());
            sender.setDefaultEncoding("UTF-8");
            Properties props = sender.getJavaMailProperties();
            props.put("mail.smtp.auth", "true");
            props.put("mail.smtp.connectiontimeout", "10000");
            props.put("mail.smtp.timeout", "15000");
            props.put("mail.smtp.writetimeout", "15000");
            if (cfg.ssl()) {
                props.put("mail.smtp.ssl.enable", "true");
            }
            if (cfg.starttls() && !cfg.ssl()) {
                props.put("mail.smtp.starttls.enable", "true");
            }
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(cfg.from());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            sender.send(message);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("发送验证码邮件失败 to={}", maskEmail(to), e);
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "验证码邮件发送失败，请稍后重试");
        }
    }

    /** 日志里不落完整邮箱：ab***@domain 形式脱敏。 */
    public static String maskEmail(String email) {
        if (email == null) {
            return "***";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        String masked = local.length() <= 1 ? "*" : local.charAt(0) + "***";
        return masked + email.substring(at);
    }
}
