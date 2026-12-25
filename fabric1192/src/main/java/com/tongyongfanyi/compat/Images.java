package com.tongyongfanyi.compat;

import com.mojang.blaze3d.platform.NativeImage;

/** 1.19.2 的 NativeImage 像素是 RGBA 字节序；界面 fill 要 0xAARRGGBB。 */
public final class Images {
    private Images() {
    }

    public static int argb(NativeImage img, int x, int y) {
        int p = img.getPixelRGBA(x, y);
        int r = p & 0xFF;
        int g = (p >>> 8) & 0xFF;
        int b = (p >>> 16) & 0xFF;
        int a = (p >>> 24) & 0xFF;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
