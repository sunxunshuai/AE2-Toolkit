package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckContext.WaitingItemView;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.craft.StuckRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * 规则：CPU 等待的物品在网络中无库存、无可用合成样板且无在途子任务（缺料或样板被移除）。
 */
public final class MissingIngredientRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        List<WaitingItemView> missing = new ArrayList<>();
        for (WaitingItemView item : ctx.waitingItems()) {
            if (isMissing(item)) {
                missing.add(item);
            }
        }

        if (missing.isEmpty()) {
            return Optional.empty();
        }

        StringJoiner itemList = new StringJoiner(", ");
        int limit = Math.min(missing.size(), 5);
        for (int i = 0; i < limit; i++) {
            WaitingItemView item = missing.get(i);
            itemList.add(item.displayName() + " x" + item.waitingAmount());
        }
        if (missing.size() > limit) {
            itemList.add("+" + (missing.size() - limit));
        }

        WaitingItemView first = missing.get(0);
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("item", itemList.toString());
        evidence.put("firstKey", first.keyId());
        evidence.put("waitingAmount", String.valueOf(first.waitingAmount()));
        evidence.put("missingCount", String.valueOf(missing.size()));

        return Optional.of(new Finding(
                StuckReason.MISSING_INGREDIENT,
                Severity.HIGH,
                evidence,
                StuckReason.MISSING_INGREDIENT.getSuggestionKey(),
                List.of()
        ));
    }

    /**
     * 判断单个等待回流物品是否属于缺失原料。
     */
    public static boolean isMissing(WaitingItemView item) {
        return item.waitingAmount() > 0
                && item.networkStored() <= 0
                && !item.hasCraftablePattern()
                && !item.hasPendingTask();
    }
}
