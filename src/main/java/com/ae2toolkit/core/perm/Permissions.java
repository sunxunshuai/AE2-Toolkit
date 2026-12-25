package com.ae2toolkit.core.perm;

import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

/**
 * 服务端权限校验：网络查看、修改与全服视图权限判定。
 * 依据 docs/API_NOTES.md §3 使用 IGridNode#getOwningPlayerId / getOwningPlayerProfileId 与 IPlayerRegistry。
 */
public final class Permissions {
    private Permissions() {
    }

    /**
     * 玩家是否具有查看全服所有网络的权限（OP）。
     */
    public static boolean canViewAll(ServerPlayer player) {
        return player != null && player.hasPermissions(Ae2ToolkitConfig.getViewOpLevel());
    }

    /**
     * 命令源是否具有查看全服所有网络的权限（控制台或 OP）。
     */
    public static boolean canViewAll(CommandSourceStack source) {
        return source != null && source.hasPermission(Ae2ToolkitConfig.getViewOpLevel());
    }

    /**
     * 玩家是否可以查看指定网络：OP、全员只读开关、网络所有者、FTB Teams 同队成员，或网络无显式所有者（公共/指令生成网络）。
     */
    public static boolean canView(ServerPlayer player, IGrid grid) {
        if (player == null || grid == null || grid.isEmpty()) {
            return false;
        }
        if (canViewAll(player) || Ae2ToolkitConfig.isAllowAllPlayersView()) {
            return true;
        }
        OwnershipCheck ownership = inspectOwnership(player, grid);
        if (ownership.isOwner() || !ownership.hasAnyOwner()) {
            return true;
        }
        if (Ae2ToolkitConfig.isAllowTeamView() && !ownership.ownerUuids().isEmpty()) {
            return isSameFtbTeamWithAny(player.getUUID(), ownership.ownerUuids());
        }
        return false;
    }

    /**
     * 玩家是否可以对指定网络执行修改类操作（P2P 重命名、样板批量替换等）。
     */
    public static boolean canModify(ServerPlayer player, IGrid grid) {
        if (player == null || grid == null || grid.isEmpty() || player.isRemoved()) {
            return false;
        }
        if (player.hasPermissions(Ae2ToolkitConfig.getModifyOpLevel())) {
            return true;
        }
        return inspectOwnership(player, grid).isOwner();
    }

    /**
     * 校验非 OP 玩家修改操作时的维度与距离限制。
     */
    public static boolean isWithinModifyRange(ServerPlayer player, ServerLevel targetLevel, BlockPos targetPos) {
        if (player == null || targetLevel == null || targetPos == null) {
            return false;
        }
        if (player.hasPermissions(Ae2ToolkitConfig.getModifyOpLevel())) {
            return true;
        }
        int maxDistance = Ae2ToolkitConfig.getModifyMaxDistance();
        if (maxDistance <= 0) {
            return true;
        }
        if (!player.serverLevel().dimension().equals(targetLevel.dimension())) {
            return false;
        }
        double distSq = player.blockPosition().distSqr(targetPos);
        return distSq <= (double) maxDistance * (double) maxDistance;
    }

    private record OwnershipCheck(boolean isOwner, boolean hasAnyOwner, Set<UUID> ownerUuids) {
    }

    private static OwnershipCheck inspectOwnership(ServerPlayer player, IGrid grid) {
        int playerAeId = -1;
        if (player.getServer() != null) {
            playerAeId = IPlayerRegistry.getPlayerId(player);
        }
        UUID playerUuid = player.getUUID();
        boolean hasAnyOwner = false;
        Set<UUID> ownerUuids = new HashSet<>();

        for (IGridNode node : grid.getNodes()) {
            int ownerId = node.getOwningPlayerId();
            if (ownerId >= 0) {
                hasAnyOwner = true;
                if (playerAeId >= 0 && ownerId == playerAeId) {
                    return new OwnershipCheck(true, true, ownerUuids);
                }
            }
            UUID ownerUuid = node.getOwningPlayerProfileId();
            if (ownerUuid != null) {
                hasAnyOwner = true;
                if (ownerUuid.equals(playerUuid)) {
                    return new OwnershipCheck(true, true, ownerUuids);
                }
                ownerUuids.add(ownerUuid);
            }
        }
        return new OwnershipCheck(false, hasAnyOwner, ownerUuids);
    }

    private static volatile boolean ftbTeamsChecked = false;
    private static volatile Method ftbApiMethod;
    private static volatile Method ftbIsManagerLoadedMethod;
    private static volatile Method ftbGetManagerMethod;
    private static volatile Method ftbAreSameTeamMethod;

    private static boolean isSameFtbTeamWithAny(UUID playerUuid, Set<UUID> ownerUuids) {
        if (playerUuid == null || ownerUuids == null || ownerUuids.isEmpty()) {
            return false;
        }
        try {
            if (!ftbTeamsChecked) {
                synchronized (Permissions.class) {
                    if (!ftbTeamsChecked) {
                        if (ModList.get() != null && ModList.get().isLoaded("ftbteams")) {
                            Class<?> apiCls = Class.forName("dev.ftb.mods.ftbteams.api.FTBTeamsAPI");
                            Class<?> apiIface = Class.forName("dev.ftb.mods.ftbteams.api.FTBTeamsAPI$API");
                            Class<?> mgrCls = Class.forName("dev.ftb.mods.ftbteams.api.TeamManager");
                            ftbApiMethod = apiCls.getMethod("api");
                            ftbIsManagerLoadedMethod = apiIface.getMethod("isManagerLoaded");
                            ftbGetManagerMethod = apiIface.getMethod("getManager");
                            ftbAreSameTeamMethod = mgrCls.getMethod("arePlayersInSameTeam", UUID.class, UUID.class);
                        }
                        ftbTeamsChecked = true;
                    }
                }
            }
            if (ftbApiMethod == null || ftbIsManagerLoadedMethod == null
                    || ftbGetManagerMethod == null || ftbAreSameTeamMethod == null) {
                return false;
            }
            Object api = ftbApiMethod.invoke(null);
            if (api == null || !Boolean.TRUE.equals(ftbIsManagerLoadedMethod.invoke(api))) {
                return false;
            }
            Object manager = ftbGetManagerMethod.invoke(api);
            if (manager == null) {
                return false;
            }
            for (UUID ownerUuid : ownerUuids) {
                if (Boolean.TRUE.equals(ftbAreSameTeamMethod.invoke(manager, playerUuid, ownerUuid))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            return false;
        }
        return false;
    }
}
