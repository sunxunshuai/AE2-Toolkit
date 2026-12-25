package com.ae2toolkit.core.perm;

import com.ae2toolkit.Ae2Toolkit;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import net.minecraft.server.level.ServerPlayer;

/**
 * 修改类操作审计日志，追加写入 logs/ae2toolkit-ops.log（满足 AGENTS.md 规则 8）。
 */
public final class OpsAuditLog {
    private static final Path LOG_PATH = Path.of("logs", "ae2toolkit-ops.log");
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private OpsAuditLog() {
    }

    /**
     * 记录一次服务端修改操作。
     */
    public static synchronized void record(ServerPlayer actor, String action, int gridId, String detail) {
        String actorDesc = actor == null
                ? "CONSOLE"
                : actor.getGameProfile().getName() + "(" + actor.getUUID() + ")";
        String line = String.format(
                "[%s] actor=%s action=%s grid=%d detail=%s%n",
                FORMATTER.format(Instant.now()),
                actorDesc,
                action,
                gridId,
                detail
        );
        try {
            Path parent = LOG_PATH.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    LOG_PATH,
                    line,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException e) {
            Ae2Toolkit.LOGGER.warn("[ae2toolkit] Failed to write ops audit log to {}", LOG_PATH, e);
        }
    }
}
