package com.ae2toolkit.client.screen;

import com.ae2toolkit.menu.BuilderVaultMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/**
 * 多方块搭建器存放页面（工具库）客户端界面：
 * - 黑白像素极简风格，支持将各模组的特定多方块搭建器/工程师锤/权杖放入构筑器托管；
 * - 支持 E 键关闭与 Shift+左键快速存入/取出。
 */
public class BuilderVaultScreen extends AbstractContainerScreen<BuilderVaultMenu> {

    public BuilderVaultScreen(BuilderVaultMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 176;
        this.imageHeight = 158;
        this.titleLabelX = 8;
        this.titleLabelY = 7;
        this.inventoryLabelX = 8;
        this.inventoryLabelY = 62;
    }

    @Override
    protected void init() {
        super.init();
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                this.leftPos + this.imageWidth - 20, this.topPos + 4, 14, 14,
                Component.literal("×"),
                btn -> onClose()
        ));
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        DiagnosticTheme.drawPixelWindow(g, x, y, this.imageWidth, this.imageHeight);
        // 顶部标题条
        g.fill(x + 2, y + 2, x + this.imageWidth - 2, y + 19, DiagnosticTheme.BG_HEADER);
        g.fill(x + 2, y + 19, x + this.imageWidth - 2, y + 20, DiagnosticTheme.BORDER_INNER);

        // 说明提示栏（工具库与玩家背包之间）
        g.drawString(
                this.font,
                Component.translatable("ae2toolkit.builder.vault.hint"),
                x + 8,
                y + 61,
                DiagnosticTheme.TEXT_MUTED,
                false
        );

        // 绘制每一个物品槽位（跟随当前主题风格）
        for (Slot slot : this.menu.slots) {
            int sx = x + slot.x - 1;
            int sy = y + slot.y - 1;
            boolean isVaultSlot = slot.index < BuilderVaultMenu.VAULT_SIZE;
            int bg = isVaultSlot ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
            int border = isVaultSlot ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER;
            DiagnosticTheme.drawPanel(g, sx, sy, 18, 18, bg, border);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, DiagnosticTheme.TEXT_PRIMARY, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        this.renderTooltip(g, mouseX, mouseY);
    }
}
