package com.ae2toolkit.client.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * 纯反射实现的 JEI 书签集成助手：
 * - 零编译期硬依赖，兼容 JEI 19.x（IBookmarkManager + IIngredientManager）；
 * - 支持在多方块构筑器中一键将缺失方块或单个材料收藏至 JEI 书签。
 */
public final class JeiBookmarkHelper {

    public record Result(boolean available, int addedCount, int alreadyPresentCount) {
    }

    private JeiBookmarkHelper() {
    }

    public static boolean isJeiLoaded() {
        return ModList.get().isLoaded("jei");
    }

    public static Result addBookmarks(Collection<ItemStack> stacks) {
        if (!isJeiLoaded() || stacks == null || stacks.isEmpty()) {
            return new Result(isJeiLoaded(), 0, 0);
        }
        try {
            Class<?> internalCls = Class.forName("mezz.jei.common.Internal");
            Object optObj = internalCls.getMethod("getOptionalJeiRuntime").invoke(null);
            if (!(optObj instanceof Optional<?> optRuntime) || optRuntime.isEmpty()) {
                return new Result(false, 0, 0);
            }
            Object runtime = optRuntime.get();
            Object bookmarkManager = runtime.getClass().getMethod("getBookmarkManager").invoke(runtime);
            Object ingredientManager = runtime.getClass().getMethod("getIngredientManager").invoke(runtime);
            if (bookmarkManager == null || ingredientManager == null) {
                return new Result(false, 0, 0);
            }

            Class<?> vanillaTypesCls = Class.forName("mezz.jei.api.constants.VanillaTypes");
            Field itemStackTypeField = vanillaTypesCls.getField("ITEM_STACK");
            Object itemStackType = itemStackTypeField.get(null);

            Class<?> ingTypeIface = Class.forName("mezz.jei.api.ingredients.IIngredientType");
            Class<?> typedIngIface = Class.forName("mezz.jei.api.ingredients.ITypedIngredient");

            Method createTyped = ingredientManager.getClass().getMethod("createTypedIngredient", ingTypeIface, Object.class);
            Method containsMethod = bookmarkManager.getClass().getMethod("contains", typedIngIface);
            Method addMethod = bookmarkManager.getClass().getMethod("add", typedIngIface);

            int added = 0;
            int existed = 0;
            for (ItemStack raw : stacks) {
                if (raw == null || raw.isEmpty()) continue;
                ItemStack single = raw.copyWithCount(1);
                Object typedOptObj = createTyped.invoke(ingredientManager, itemStackType, single);
                if (typedOptObj instanceof Optional<?> typedOpt && typedOpt.isPresent()) {
                    Object typed = typedOpt.get();
                    if (Boolean.TRUE.equals(containsMethod.invoke(bookmarkManager, typed))) {
                        existed++;
                    } else if (Boolean.TRUE.equals(addMethod.invoke(bookmarkManager, typed))) {
                        added++;
                    }
                }
            }
            return new Result(true, added, existed);
        } catch (Throwable ignored) {
            return new Result(false, 0, 0);
        }
    }
}
