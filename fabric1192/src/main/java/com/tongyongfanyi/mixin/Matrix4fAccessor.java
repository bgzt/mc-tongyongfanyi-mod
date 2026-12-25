package com.tongyongfanyi.mixin;

import com.mojang.math.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 1.19.2 的 Matrix4f 字段是 protected、又没有 getter，这里开个只读口子给 HoverTextTracker 用 */
@Mixin(Matrix4f.class)
public interface Matrix4fAccessor {
    @Accessor("m00")
    float tyfy$m00();

    @Accessor("m01")
    float tyfy$m01();

    @Accessor("m10")
    float tyfy$m10();

    @Accessor("m11")
    float tyfy$m11();

    @Accessor("m30")
    float tyfy$m30();

    @Accessor("m31")
    float tyfy$m31();
}
