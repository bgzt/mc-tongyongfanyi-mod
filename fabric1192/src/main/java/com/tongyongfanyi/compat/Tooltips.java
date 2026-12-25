package com.tongyongfanyi.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.TooltipAccessor;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 1.19.2 的控件悬停气泡：26.x 有 {@code widget.setTooltip(Tooltip)}，1.19.2 没有 Tooltip 类，
 * 这里用 WeakHashMap 记下控件对应的提示文字，并在 Screen.render 末尾统一画出来。
 */
public final class Tooltips {
    private static final Map<AbstractWidget, Component> TIPS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private Tooltips() {
    }

    public static void set(AbstractWidget widget, Component tip) {
        if (widget == null) {
            return;
        }
        if (tip == null) {
            TIPS.remove(widget);
        } else {
            TIPS.put(widget, tip);
        }
    }

    public static Component get(AbstractWidget widget) {
        return TIPS.get(widget);
    }

    /** 在 Screen.render 末尾调用：按悬停控件画气泡 */
    public static void render(Screen screen, PoseStack pose, int mouseX, int mouseY) {
        if (screen == null) {
            return;
        }
        List<? extends GuiEventListener> children = screen.children();
        for (int i = children.size() - 1; i >= 0; i--) {
            GuiEventListener el = children.get(i);
            if (!(el instanceof AbstractWidget w) || !w.visible) {
                continue;
            }
            if (!w.isMouseOver(mouseX, mouseY)) {
                continue;
            }
            if (el instanceof TooltipAccessor ta) {
                List<FormattedCharSequence> tip = ta.getTooltip();
                if (tip != null && !tip.isEmpty()) {
                    screen.renderTooltip(pose, tip, mouseX, mouseY);
                    return;
                }
            }
            Component tip = TIPS.get(w);
            if (tip != null) {
                screen.renderTooltip(pose, tip, mouseX, mouseY);
                return;
            }
            // 悬停在顶层可见控件上：不再往下找
            return;
        }
    }
}
