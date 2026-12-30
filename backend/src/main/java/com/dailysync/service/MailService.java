package com.dailysync.service;

import com.dailysync.common.BizException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.util.Properties;

/**
 * 验证码邮件的发信通道（0.40.24「仓库加密访问」的邮箱托管恢复用）。
 *
 * <p>配置来自环境变量（见 application.yml 的 daily-sync.mail.*）：SMTP_HOST /
 * SMTP_PORT / SMTP_USERNAME / SMTP_PASSWORD / SMTP_FROM / SMTP_STARTTLS / SMTP_SSL。
 * 凭据只走服务器 .env，不进仓库；host 为空 = 未配置，相关接口返回 503 友好提示——
 * 客户端仍可开启加密，但「忘记密码」的邮箱恢复要等服务端配好 SMTP 才可用
 *（所以开启加密时若未配 SMTP，是否拒绝？不拒绝——先用密码包，恢复链路配好后再生效）。
 *
 * <p>不用 Spring Boot 的自动配置 JavaMailSender bean：没配 spring.mail.host 时那个
 * bean 不存在，混用两套配置反而让「未配置」变得不可判断。
 */
@Slf4j
@Service
public class MailService {

    private final JavaMailSenderImpl sender;
    private final String from;

    public MailService(
            @Value("${daily-sync.mail.host:}") String host,
            @Value("${daily-sync.mail.port:465}") int port,
            @Value("${daily-sync.mail.username:}") String username,
            @Value("${daily-sync.mail.password:}") String password,
            @Value("${daily-sync.mail.from:}") String fromAddr,
            @Value("${daily-sync.mail.starttls:true}") boolean starttls,
            @Value("${daily-sync.mail.ssl:true}") boolean ssl) {
        if (host == null || host.isBlank()) {
            this.sender = null;
            this.from = "";
            log.info("邮件通道未配置（SMTP_HOST 为空）：恢复邮箱验证码接口不可用");
            return;
        }
        JavaMailSenderImpl s = new JavaMailSenderImpl();
        s.setHost(host.trim());
        s.setPort(port);
        s.setUsername(username);
        s.setPassword(password);
        s.setDefaultEncoding("UTF-8");
        Properties props = s.getJavaMailProperties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "15000");
        props.put("mail.smtp.writetimeout", "15000");
        if (ssl) {
            props.put("mail.smtp.ssl.enable", "true");
        }
        if (starttls && !ssl) {
            props.put("mail.smtp.starttls.enable", "true");
        }
        this.sender = s;
        this.from = (fromAddr == null || fromAddr.isBlank()) ? username : fromAddr.trim();
        log.info("邮件通道已配置: host={} port={} ssl={} starttls={}", host, port, ssl, starttls);
    }

    public boolean isConfigured() {
        return sender != null;
    }

    /** 发一封纯文本（UTF-8）邮件；未配置或发送失败抛 BizException（HTTP 503/500）。 */
    public void send(String to, String subject, String body) {
        if (sender == null) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "服务端尚未配置邮件发送（SMTP），无法发送验证码");
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            sender.send(message);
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
