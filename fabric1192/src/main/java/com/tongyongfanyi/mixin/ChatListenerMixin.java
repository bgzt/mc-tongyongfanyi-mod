package com.tongyongfanyi.mixin;

import com.tongyongfanyi.MessageInterceptor;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 1.19.2 客户端收到消息的入口：系统消息与玩家聊天都在这里换成可切换原文/译文的组件。 */
@Mixin(ChatListener.class)
public abstract class ChatListenerMixin {
    @ModifyVariable(method = "handleSystemMessage", at = @At("HEAD"), argsOnly = true)
    private Component tyfy$wrapGameMessage(Component message) {
        MessageInterceptor mi = MessageInterceptor.get();
        return mi == null ? message : mi.wrapGame(message);
    }

    @ModifyVariable(method = "showMessageToPlayer", at = @At("HEAD"), argsOnly = true, index = 3)
    private Component tyfy$wrapChatMessage(Component component) {
        MessageInterceptor mi = MessageInterceptor.get();
        return mi == null ? component : mi.wrapChat(component);
    }
}
