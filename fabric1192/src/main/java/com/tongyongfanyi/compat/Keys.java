package com.tongyongfanyi.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 1.19.2 的 KeyMapping 没有按名字查表的方法；模组自己登记一份（改键页 / 设置页用）。 */
public final class Keys {
    private static final Map<String, KeyMapping> BY_NAME = new ConcurrentHashMap<>();

    private Keys() {
    }

    public static void register(String name, KeyMapping mapping) {
        BY_NAME.put(name, mapping);
    }

    public static KeyMapping get(String name) {
        return name == null ? null : BY_NAME.get(name);
    }

    /** 26.x 的 KeyMapping.matches(Key) 在 1.19.2 拆成了 matches(int,int) / matchesMouse(int) */
    public static boolean matches(KeyMapping mapping, InputConstants.Key key) {
        if (mapping == null || key == null) {
            return false;
        }
        if (key.getType() == InputConstants.Type.MOUSE) {
            return mapping.matchesMouse(key.getValue());
        }
        if (key.getType() == InputConstants.Type.SCANCODE) {
            return mapping.matches(InputConstants.UNKNOWN.getValue(), key.getValue());
        }
        return mapping.matches(key.getValue(), -1);
    }
}
