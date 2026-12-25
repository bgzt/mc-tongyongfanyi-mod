package com.tongyongfanyi.wiki;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wiki 问答坐标的「本地光柱」标记：点答案里的坐标后，在那一刻位置显示一道上升的光柱 30 秒。
 *
 * <p><b>绝对只在本机显示</b>：直接往客户端 {@link ParticleEngine} 里 add 粒子，
 * 不发任何网络包、不放/不碰方块、不生成实体——服务端和其它玩家完全不知道，
 * 不存在因此被封号的风险。粒子本身是原版客户端视觉，30 秒后自然消失。
 *
 * <p>26.2/26.3 的 {@code ParticleEngine.createParticle(...)} 与 {@code add(...)} 签名一致，
 * 已 javap 确认双版本可用，无需反射/版本分支。
 */
public final class BeaconMarker {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");

    /** 光柱持续 30 秒 */
    private static final long DURATION_MS = 30_000L;
    /** 每隔多少毫秒补一波粒子（粒子自身寿命短，要持续补才能形成常驻光柱） */
    private static final long EMIT_INTERVAL_MS = 60L;

    private static double targetX, targetY, targetZ;
    private static long endAt = 0L;
    private static long lastEmitAt = 0L;

    private BeaconMarker() {
    }

    /** 触发/重置光柱：在 (x, y, z) 显示 30 秒。可在任意线程调用。 */
    public static void show(double x, double y, double z) {
        targetX = x;
        targetY = y;
        targetZ = z;
        long now = System.currentTimeMillis();
        endAt = now + DURATION_MS;
        lastEmitAt = 0L;   // 立刻发射第一波
    }

    public static boolean isActive() {
        return System.currentTimeMillis() < endAt;
    }

    /**
     * 每个客户端 tick 调用一次：往目标位置补一抬升光柱粒子。
     * 只在当前维度/世界存在、且标记未过期时动作。
     */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (now >= endAt) {
            return;
        }
        if (now - lastEmitAt < EMIT_INTERVAL_MS) {
            return;
        }
        lastEmitAt = now;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        try {
            ParticleEngine engine = mc.particleEngine;
            if (engine == null) {
                return;
            }
            // 竖直方向布几层粒子，形成一道从脚下往上的光柱（END_ROD 会向上飘）
            for (int i = 0; i < 5; i++) {
                double y = targetY + i * 0.6;
                // 在柱子中心加一点水平抖动，视觉上更像光带而不是一个点
                double jx = (Math.random() - 0.5) * 0.25;
                double jz = (Math.random() - 0.5) * 0.25;
                Particle p = engine.createParticle(
                        ParticleTypes.END_ROD, targetX + jx, y, targetZ + jz, 0.0, 0.02, 0.0);
                if (p != null) {
                    engine.add(p);
                }
                // 混一点火焰粒子，光柱更显眼
                if (i % 2 == 0) {
                    Particle f = engine.createParticle(
                            ParticleTypes.FLAME, targetX + jx, y, targetZ + jz, 0.0, 0.01, 0.0);
                    if (f != null) {
                        engine.add(f);
                    }
                }
            }
        } catch (Throwable t) {
            // 粒子渲染出错绝不能影响问答面板/游戏主循环
            LOGGER.debug("光柱粒子渲染失败：{}", t.toString());
            endAt = 0L;
        }
    }
}
