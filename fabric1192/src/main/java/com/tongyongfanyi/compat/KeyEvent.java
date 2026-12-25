package com.tongyongfanyi.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.Screen;

/** 1.19.2 键盘事件容器（对应 26.x 的同名事件对象）。 */
public final class KeyEvent {
    private final int key;
    private final int scanCode;
    private final int modifiers;

    public KeyEvent(int key, int scanCode, int modifiers) {
        this.key = key;
        this.scanCode = scanCode;
        this.modifiers = modifiers;
    }

    public int key() {
        return key;
    }

    public int scanCode() {
        return scanCode;
    }

    public int modifiers() {
        return modifiers;
    }

    public boolean isEscape() {
        return key == InputConstants.KEY_ESCAPE;
    }

    public boolean isConfirmation() {
        return key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER;
    }

    public boolean isCopy() {
        return key == InputConstants.KEY_C && Screen.hasControlDown();
    }

    public boolean isPaste() {
        return key == InputConstants.KEY_V && Screen.hasControlDown();
    }

    public boolean isSelectAll() {
        return key == InputConstants.KEY_A && Screen.hasControlDown();
    }

    /** 转成原版 InputConstants.Key，用于改键记录 */
    public InputConstants.Key asInputKey() {
        return InputConstants.getKey(key, scanCode);
    }
}
