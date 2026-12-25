package com.tongyongfanyi.compat;

import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * 对应 26.x 的 {@code Tooltip.create(...)}：1.19.2 没有 Tooltip 类，
 * 这里 create 直接返回 Component；lines(...) 供 CycleButton.withTooltip 使用。
 */
public final class Tooltip {
    private Tooltip() {
    }

    public static Component create(Component text) {
        return text;
    }

    public static List<FormattedCharSequence> lines(Component text) {
        return text == null ? List.of() : List.of(text.getVisualOrderText());
    }
}
