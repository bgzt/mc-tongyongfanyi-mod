package com.tongyongfanyi.compat;


import com.tongyongfanyi.compat.FyButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * 兼容 26.x 的 {@code FyButton.builder(msg, press).bounds(x,y,w,h).tooltip(tip).build()} 写法，
 * 底层就是 1.19.2 的 {@link Button}；气泡由 {@link Tooltips} 统一绘制。
 */
public class FyButton extends Button {
    public FyButton(int x, int y, int width, int height, Component message, OnPress onPress) {
        super(x, y, width, height, message, onPress);
    }

    /** 1.19.2 的 AbstractWidget 没有 setHeight/setWidth；子类里补上 */
    public void setHeight(int height) {
        this.height = height;
    }

    public static Builder builder(Component message, OnPress onPress) {
        return new Builder(message, onPress);
    }

    public static final class Builder {
        private final Component message;
        private final OnPress onPress;
        private int x;
        private int y;
        private int width = 150;
        private int height = 20;
        private Component tooltip;

        Builder(Component message, OnPress onPress) {
            this.message = message;
            this.onPress = onPress;
        }

        public Builder bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            return this;
        }

        public Builder pos(int x, int y) {
            this.x = x;
            this.y = y;
            return this;
        }

        public Builder size(int width, int height) {
            this.width = width;
            this.height = height;
            return this;
        }

        public Builder width(int width) {
            this.width = width;
            return this;
        }

        public Builder tooltip(Component tooltip) {
            this.tooltip = tooltip;
            return this;
        }

        public FyButton build() {
            FyButton b = new FyButton(x, y, width, height, message, onPress);
            if (tooltip != null) {
                Tooltips.set(b, tooltip);
            }
            return b;
        }
    }
}
