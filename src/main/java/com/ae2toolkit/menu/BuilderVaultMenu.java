package com.ae2toolkit.menu;

import com.ae2toolkit.item.ModDataComponents;
import com.ae2toolkit.item.MultiblockBuilderItem;
import net.minecraft.core.NonNullList;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * 多方块搭建器工具库容器菜单（18 格专属搭建器存放空间 + 36 格玩家背包）：
 * - 玩家可将各模组的特定多方块搭建器（如工程师锤、轮椅星渊仪/星霓穹仪/浑天仪搭建器、配置器等）存入构筑器内部；
 * - 实时同步保存至 ME 多方块构筑器物品的 STORED_BUILDERS DataComponent 中；
 * - 禁止嵌套放入 ME 多方块构筑器自身，避免物品丢失或递归嵌套。
 */
public class BuilderVaultMenu extends AbstractContainerMenu {
    public static final int VAULT_ROWS = 2;
    public static final int VAULT_COLS = 9;
    public static final int VAULT_SIZE = VAULT_ROWS * VAULT_COLS; // 18 格

    private final InteractionHand hand;
    private final int lockedHotbarSlot;
    private final SimpleContainer vault;

    public static BuilderVaultMenu fromNetwork(int containerId, Inventory playerInv, FriendlyByteBuf buf) {
        boolean offhand = buf.readBoolean();
        return new BuilderVaultMenu(containerId, playerInv, offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
    }

    public BuilderVaultMenu(int containerId, Inventory playerInv, InteractionHand hand) {
        super(ModMenus.BUILDER_VAULT.get(), containerId);
        this.hand = hand;
        this.lockedHotbarSlot = (hand == InteractionHand.MAIN_HAND) ? playerInv.selected : -1;
        this.vault = new SimpleContainer(VAULT_SIZE) {
            @Override
            public void setChanged() {
                super.setChanged();
                saveToBuilderItem(playerInv.player);
            }
        };

        loadFromBuilderItem(playerInv.player);

        // 1. 顶部 2×9 搭建器存放槽位
        int vaultStartX = 8;
        int vaultStartY = 22;
        for (int row = 0; row < VAULT_ROWS; row++) {
            for (int col = 0; col < VAULT_COLS; col++) {
                int idx = row * VAULT_COLS + col;
                addSlot(new Slot(this.vault, idx, vaultStartX + col * 18, vaultStartY + row * 18) {
                    @Override
                    public boolean mayPlace(ItemStack stack) {
                        return !(stack.getItem() instanceof MultiblockBuilderItem);
                    }
                });
            }
        }

        // 2. 玩家背包 3×9
        int invStartY = 74;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col + row * 9 + 9, 8 + col * 18, invStartY + row * 18));
            }
        }

        // 3. 玩家快捷栏 1×9（锁定当前手持的构筑器槽位防止误移）
        int hotbarY = 132;
        for (int col = 0; col < 9; col++) {
            final int hotbarIdx = col;
            addSlot(new Slot(playerInv, col, 8 + col * 18, hotbarY) {
                @Override
                public boolean mayPickup(Player player) {
                    return hotbarIdx != lockedHotbarSlot;
                }
            });
        }
    }

    private ItemStack getBuilderStack(Player player) {
        return player.getItemInHand(this.hand);
    }

    private void loadFromBuilderItem(Player player) {
        ItemStack tool = getBuilderStack(player);
        if (!(tool.getItem() instanceof MultiblockBuilderItem)) {
            return;
        }
        ItemContainerContents contents = tool.get(ModDataComponents.STORED_BUILDERS.get());
        if (contents != null) {
            NonNullList<ItemStack> items = NonNullList.withSize(VAULT_SIZE, ItemStack.EMPTY);
            contents.copyInto(items);
            for (int i = 0; i < VAULT_SIZE; i++) {
                this.vault.setItem(i, items.get(i));
            }
        }
    }

    private void saveToBuilderItem(Player player) {
        ItemStack tool = getBuilderStack(player);
        if (!(tool.getItem() instanceof MultiblockBuilderItem)) {
            return;
        }
        NonNullList<ItemStack> items = NonNullList.withSize(VAULT_SIZE, ItemStack.EMPTY);
        for (int i = 0; i < VAULT_SIZE; i++) {
            items.set(i, this.vault.getItem(i).copy());
        }
        tool.set(ModDataComponents.STORED_BUILDERS.get(), ItemContainerContents.fromItems(items));
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        saveToBuilderItem(player);
    }

    @Override
    public boolean stillValid(Player player) {
        return getBuilderStack(player).getItem() instanceof MultiblockBuilderItem;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack raw = slot.getItem();
        if (raw.getItem() instanceof MultiblockBuilderItem) {
            return ItemStack.EMPTY;
        }
        ItemStack copy = raw.copy();
        if (index < VAULT_SIZE) {
            if (!this.moveItemStackTo(raw, VAULT_SIZE, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else {
            if (!this.moveItemStackTo(raw, 0, VAULT_SIZE, false)) {
                return ItemStack.EMPTY;
            }
        }
        if (raw.isEmpty()) {
            slot.set(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        saveToBuilderItem(player);
        return copy;
    }

    public Container getVaultContainer() {
        return this.vault;
    }
}
