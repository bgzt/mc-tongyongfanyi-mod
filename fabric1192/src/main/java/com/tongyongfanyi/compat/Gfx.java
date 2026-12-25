package com.tongyongfanyi.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.function.Supplier;

/**
 * 1.19.2 绘制适配层：对应当前 26.x 版本里 {@code Gfx} 在本模组用到的子集。
 *
 * <p>只封装 fill / text / centeredText，底层是 {@link GuiComponent#fill} 与
 * {@link Font#drawShadow}；所有自定义界面即可沿用 26.x 的绘制写法。
 */
public final class Gfx {
    public final PoseStack pose;
    public final Screen screen;

    public Gfx(PoseStack pose, Screen screen) {
        this.pose = pose;
        this.screen = screen;
    }

    public PoseStack pose() {
        return pose;
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        GuiComponent.fill(pose, x1, y1, x2, y2, color);
    }

    public void text(Font font, String s, int x, int y, int color) {
        font.drawShadow(pose, s == null ? "" : s, x, y, color);
    }

    public void text(Font font, Component c, int x, int y, int color) {
        font.drawShadow(pose, c, x, y, color);
    }

    public void text(Font font, FormattedCharSequence c, int x, int y, int color) {
        font.drawShadow(pose, c, x, y, color);
    }

    public void text(Font font, Supplier<FormattedCharSequence> s, int x, int y, int color) {
        font.drawShadow(pose, s.get(), x, y, color);
    }

    public void centeredText(Font font, Component c, int centerX, int y, int color) {
        font.drawShadow(pose, c, centerX - font.width(c) / 2f, y, color);
    }

    public void centeredText(Font font, String s, int centerX, int y, int color) {
        font.drawShadow(pose, s == null ? "" : s, centerX - font.width(s) / 2f, y, color);
    }

    public void centeredText(Font font, FormattedCharSequence c, int centerX, int y, int color) {
        font.drawShadow(pose, c, centerX - font.width(c) / 2f, y, color);
    }
}
