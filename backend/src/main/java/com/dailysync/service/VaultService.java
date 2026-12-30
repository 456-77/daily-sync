package com.dailysync.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dailysync.common.BizException;
import com.dailysync.dto.VaultResponse;
import com.dailysync.entity.Attachment;
import com.dailysync.entity.DailyRecord;
import com.dailysync.entity.Vault;
import com.dailysync.mapper.AttachmentMapper;
import com.dailysync.mapper.DailyRecordMapper;
import com.dailysync.mapper.VaultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 仓库管理。M5.1 起：仓库只能由插件同步时按 Obsidian 仓库名自动创建
 * （{@link #findOrCreateVault}），Web 端不再提供手动创建入口；
 * 读取接口（列表/按日查询）仍按用户隔离。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VaultService {

    private final VaultMapper vaultMapper;
    private final DailyRecordMapper dailyRecordMapper;
    private final AttachmentMapper attachmentMapper;
    private final AttachmentStore attachmentStore;
    private final AuditService auditService;

    /** 列出当前用户的所有仓库（按 id 升序），含各自最新 version。 */
    public List<VaultResponse> list(Long userId) {
        return vaultMapper.selectList(Wrappers.<Vault>lambdaQuery()
                        .eq(Vault::getUserId, userId).orderByAsc(Vault::getId)).stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * 按名取仓库，不存在则自动创建（插件首同步建仓的唯一入口）。
     *
     * <p>两台设备同时首同步同名仓库会先后撞 uk_user_name 唯一键，
     * 捕获 DuplicateKey 后重查即可拿到先插入的那行。新仓库 version=0（拉取游标起点），
     * 创建动作写审计（VAULT_CREATE，detail 注明插件自动创建）。
     *
     * @throws BizException 名称为空 / 超 64 字符
     */
    @Transactional
    public Vault findOrCreateVault(Long userId, String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            throw new BizException(HttpStatus.BAD_REQUEST, "vault: 仓库名长度需要 1-64");
        }
        String requested = trimmed;
        trimmed = normalizeVaultName(trimmed);
        if (!trimmed.equals(requested)) {
            // 2026-11-18/19「D:\study\inbox」事故的服务端兜底：老客户端把云端仓库名
            // 存成整条本地路径（quick-note 0.39.25 及更早的 syncVaultOnce 对反斜杠
            // 路径的 basename 提取是坏的），每次速记触发的同步都自动建出一个同名
            // 假仓库，数据进了错仓还静默分叉。这里与新版客户端 effectiveVaultName
            // 同一语义归一为最后一段目录名，任何版本的客户端都受益。
            log.warn("vault: 仓库名「{}」像本地路径，已归一为「{}」", requested, trimmed);
        }
        Vault existing = selectByName(userId, trimmed);
        if (existing != null) {
            return existing;
        }
        Vault vault = new Vault();
        vault.setUserId(userId);
        vault.setName(trimmed);
        vault.setVersion(0L);
        vault.setEncrypted(0);
        vault.setCreatedAt(LocalDateTime.now());
        try {
            vaultMapper.insert(vault);
            String detail = "插件同步自动创建仓库: " + trimmed
                    + (trimmed.equals(requested) ? "" : "（请求名「" + requested + "」像路径已归一）");
            auditService.record(userId, vault.getId(), AuditService.Action.VAULT_CREATE, detail, null);
            return vault;
        } catch (DuplicateKeyException e) {
            // 并发首同步：另一台设备先建了同名仓库，重查拿现成的
            return selectByName(userId, trimmed);
        }
    }

    private Vault selectByName(Long userId, String name) {
        return vaultMapper.selectOne(Wrappers.<Vault>lambdaQuery()
                .eq(Vault::getUserId, userId).eq(Vault::getName, name));
    }

    /** 取属于当前用户的仓库；不存在或不是本人的统一 404，不暴露仓库是否存在（供其他 Service 复用）。 */
    public Vault ownedVault(Long userId, Long vaultId) {
        Vault vault = vaultMapper.selectById(vaultId);
        if (vault == null || !vault.getUserId().equals(userId)) {
            throw new BizException(HttpStatus.NOT_FOUND, "仓库不存在");
        }
        return vault;
    }

    /** 仓库是否开启云端端到端加密（vaults 行不存在按未加密处理）。 */
    public boolean isEncrypted(Long vaultId) {
        return isEncrypted(vaultMapper.selectById(vaultId));
    }

    /** 同上，传已查出的 Vault 对象（免一次查询）。 */
    public static boolean isEncrypted(Vault vault) {
        return vault != null && vault.getEncrypted() != null && vault.getEncrypted() == 1;
    }

    /**
     * 网页端读取入口（0.40.24「仓库加密访问」）：加密仓库的正文/文件/待办在云端都是
     * 密文、网页端没有密钥——统一 403 提示去 Quick Note 客户端查看，而不是把密文
     * 当正文吐给页面（旧版网页端也能看到明确提示）。同步/附件下载通道不走这里。
     */
    public Vault ownedVaultForWeb(Long userId, Long vaultId) {
        Vault vault = ownedVault(userId, vaultId);
        if (isEncrypted(vault)) {
            throw new BizException(HttpStatus.FORBIDDEN, "该仓库已开启加密访问，请在 Quick Note 客户端查看");
        }
        return vault;
    }

    /**
     * 删除仓库（Web 端「仓库」页入口）：清掉该仓库的正文、附件元数据与 blob 文件，
     * 再删仓库行，最后审计。只允许仓库属主操作（ownedVault 统一 404）。
     *
     * <p>顺序刻意为「先行后文件」：文件删除放在事务最后、行删除之后——万一文件清理
     * 中途失败，留下的只是孤儿 blob（没有行指向它，无碍正确性，可手动清理）；
     * 反过来先删文件后删行，一旦回滚就会出现行在而 blob 没了的破图。
     *
     * <p>正在同步的设备随后一次推送会因仓库消失而收到服务端错误，重新建仓即恢复
     * （findOrCreateVault 的既有语义），不在此处做特殊保护。
     *
     * @return 被删的仓库名（响应与审计用）
     */
    @Transactional
    public String deleteVault(Long userId, Long vaultId) {
        Vault vault = ownedVault(userId, vaultId);
        attachmentMapper.delete(Wrappers.<Attachment>lambdaQuery()
                .eq(Attachment::getVaultId, vaultId));
        dailyRecordMapper.delete(Wrappers.<DailyRecord>lambdaQuery()
                .eq(DailyRecord::getVaultId, vaultId));
        vaultMapper.deleteById(vaultId);
        attachmentStore.deleteVaultDir(vaultId);
        auditService.record(userId, vaultId, AuditService.Action.VAULT_DELETE,
                "删除仓库: " + vault.getName() + "（含全部正文与附件）", null);
        return vault.getName();
    }

    /**
     * 按名取属于当前用户的仓库，<b>仅用于读取</b>（附件下载）。
     *
     * <p>刻意不走 {@link #findOrCreateVault}：上传路径"按名 find-or-create"是有意的
     * （插件首次同步建仓），但读接口不能建仓——否则仅仅一次库名拼错的下载请求，
     * 就会在账号下凭空多出一个空仓库。
     */
    public Vault ownedVaultByName(Long userId, String name) {
        String trimmed = name == null ? "" : name.trim();
        // 与 findOrCreateVault 同一道归一：老客户端按名下载附件时也会带上路径状仓库名
        if (!trimmed.isEmpty()) {
            trimmed = normalizeVaultName(trimmed);
        }
        Vault vault = trimmed.isEmpty() ? null : selectByName(userId, trimmed);
        if (vault == null) {
            throw new BizException(HttpStatus.NOT_FOUND, "仓库不存在");
        }
        return vault;
    }

    /**
     * 仓库名归一：含路径分隔符或盘符冒号的名字回落为最后一段目录名
     * （quick-note 的 isPathLikeVaultName/effectiveVaultName 同一语义）。
     * 归一后为空（名字以分隔符结尾）则保持原样，交给既有的空名校验报错。
     */
    static String normalizeVaultName(String name) {
        String unified = name.replace('\\', '/');
        int slash = unified.lastIndexOf('/');
        if (slash < 0) {
            return name;
        }
        String base = unified.substring(slash + 1);
        return base.isEmpty() ? name : base;
    }

    /**
     * 原子递增仓库版本号并返回新值。正文（{@link SyncService#push} 内联同一写法）
     * 与附件共用这一个计数器，两者因此落在同一条拉取游标上。
     * InnoDB 行锁保证并发自增各自拿到不同的版本号。
     */
    public long bumpVersion(Long vaultId) {
        vaultMapper.update(null, Wrappers.<Vault>lambdaUpdate()
                .eq(Vault::getId, vaultId)
                .setSql("version = version + 1"));
        return currentVersion(vaultId);
    }

    /** 读当前版本号（无变更场景回给客户端，供其判断是否推进游标）。 */
    public long currentVersion(Long vaultId) {
        Vault vault = vaultMapper.selectById(vaultId);
        return vault == null ? 0L : vault.getVersion();
    }

    private VaultResponse toResponse(Vault vault) {
        return new VaultResponse(vault.getId(), vault.getName(), vault.getVersion(),
                isEncrypted(vault), vault.getCreatedAt());
    }
}
