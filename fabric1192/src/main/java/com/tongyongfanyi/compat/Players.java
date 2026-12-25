package com.tongyongfanyi.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

/** 1.19.2 没有 getPlayerInfoIgnoreCase；按在线玩家列表忽略大小写找。 */
public final class Players {
    private Players() {
    }

    public static boolean isOnline(Minecraft mc, String name) {
        if (mc == null || mc.getConnection() == null || name == null || name.isEmpty()) {
            return false;
        }
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            if (info.getProfile().getName().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
