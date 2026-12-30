package com.dailysync.controller;

import com.dailysync.auth.UserContext;
import com.dailysync.common.ApiResponse;
import com.dailysync.common.ClientIp;
import com.dailysync.dto.EmailCodeRequest;
import com.dailysync.dto.EmailVerifyRequest;
import com.dailysync.dto.UserInfoResponse;
import com.dailysync.dto.VaultRecoveryCodeResponse;
import com.dailysync.dto.VaultRecoveryRequest;
import com.dailysync.dto.VaultRecoveryVerifyRequest;
import com.dailysync.dto.VaultRecoveryVerifyResponse;
import com.dailysync.service.VaultSecurityService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 恢复邮箱绑定与「忘记仓库密码」邮箱托管恢复（0.40.24，JWT 保护）。
 *
 * <p>流程：
 * <ol>
 *   <li>绑定邮箱：POST /api/v1/me/email/send-code → 收到 6 位码 →
 *       POST /api/v1/me/email/verify（写入 users.email + email_verified=1）；</li>
 *   <li>忘记密码：POST /api/v1/me/vault-recovery/send-code → 校验验证码 →
 *       POST /api/v1/me/vault-recovery/verify → 返回服务端解出的 DEK（base64），
 *       客户端用新密码重新包裹成 keyBlob 后 PUT /api/v1/sync/vault-key。</li>
 * </ol>
 * 两个 send-code 端点挂 auth 限流桶（10/分钟/IP，见 WebMvcConfig / RateLimitInterceptor）。
 */
@RestController
@RequiredArgsConstructor
public class EmailRecoveryController {

    private final VaultSecurityService vaultSecurityService;
    private final ClientIp clientIp;

    /** 发送绑定恢复邮箱的验证码（发到待绑定邮箱）。 */
    @PostMapping("/api/v1/me/email/send-code")
    public ApiResponse<Void> sendEmailCode(@Valid @RequestBody EmailCodeRequest req) {
        vaultSecurityService.sendEmailBindCode(UserContext.userId(), req.email());
        return ApiResponse.ok(null);
    }

    /** 校验验证码并绑定恢复邮箱（email_verified=1）。 */
    @PostMapping("/api/v1/me/email/verify")
    public ApiResponse<UserInfoResponse> verifyEmail(@Valid @RequestBody EmailVerifyRequest req,
                                                     HttpServletRequest request) {
        return ApiResponse.ok(vaultSecurityService.verifyEmailBind(
                UserContext.userId(), req.email(), req.code(), clientIp.of(request)));
    }

    /** 向已验证的恢复邮箱发送重置仓库密码验证码；返回脱敏邮箱。 */
    @PostMapping("/api/v1/me/vault-recovery/send-code")
    public ApiResponse<VaultRecoveryCodeResponse> sendRecoveryCode(
            @Valid @RequestBody VaultRecoveryRequest req) {
        String masked = vaultSecurityService.sendRecoveryCode(UserContext.userId(), req.vault());
        return ApiResponse.ok(new VaultRecoveryCodeResponse(masked));
    }

    /** 校验恢复验证码，成功返回托管恢复包裹解出的 DEK（base64）。 */
    @PostMapping("/api/v1/me/vault-recovery/verify")
    public ApiResponse<VaultRecoveryVerifyResponse> verifyRecovery(
            @Valid @RequestBody VaultRecoveryVerifyRequest req,
            HttpServletRequest request) {
        String dek = vaultSecurityService.verifyRecovery(
                UserContext.userId(), req.vault(), req.code(), clientIp.of(request));
        return ApiResponse.ok(new VaultRecoveryVerifyResponse(dek));
    }
}
