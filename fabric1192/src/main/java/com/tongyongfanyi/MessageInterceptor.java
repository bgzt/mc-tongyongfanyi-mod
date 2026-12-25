package com.tongyongfanyi;

import com.tongyongfanyi.config.ModConfig;
import com.tongyongfanyi.translate.BilingualComponent;
import com.tongyongfanyi.translate.TranslationHelper;
import com.tongyongfanyi.translate.TranslationManager;
import net.minecraft.network.chat.Component;

/**
 * 拦截服务器发来的消息进行翻译。只处理「收到」的消息，不改任何发包。
 *
 * <p>1.19.2 没有 Fabric 的客户端消息事件（ClientReceiveMessageEvents 是后续版本才有的），
 * 改由 {@code ChatListenerMixin} 在 ChatListener 入口处把消息组件替换成
 * {@link BilingualComponent}：首次显示原文，译文写进缓存后由聊天栏重新排版原地变成中文。
 */
public class MessageInterceptor {
    private static volatile MessageInterceptor INSTANCE;
    private final TranslationManager manager;

    public MessageInterceptor(TranslationManager manager) {
        this.manager = manager;
        INSTANCE = this;
    }

    public static MessageInterceptor get() {
        return INSTANCE;
    }

    public void register() {
        INSTANCE = this;
    }

    /** 游戏消息（系统消息 / NPC 对话 / 动作栏） */
    public Component wrapGame(Component message) {
        if (message == null) {
            return null;
        }
        ModConfig config = manager.config();
        if (!config.enabled || !config.translateGameMessages) {
            return message;
        }
        if (message instanceof BilingualComponent) {
            return message;
        }
        return TranslationHelper.wrapChatLine(message);
    }

    /** 玩家聊天消息 */
    public Component wrapChat(Component message) {
        if (message == null) {
            return null;
        }
        ModConfig config = manager.config();
        if (!config.enabled || !config.translateChatMessages) {
            return message;
        }
        if (message instanceof BilingualComponent) {
            return message;
        }
        return TranslationHelper.wrapChatLine(message);
    }
}
