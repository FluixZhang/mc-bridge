package dev.mcs.bridge.neoforge.chat;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Observe completed public broadcasts, not logs, command strings or feedback. */
public final class PublicChat {
    public interface PanelSource extends CommandSource {}
    private record Sink(MinecraftServer server, BiConsumer<ServerPlayer, Component> player, Consumer<String> console) {}
    private static volatile Sink sink;
    private static final AtomicBoolean warned = new AtomicBoolean();

    public static void start(MinecraftServer server, BiConsumer<ServerPlayer, Component> player, Consumer<String> console) {
        sink = new Sink(server, player, console);
        warned.set(false);
    }

    public static void stop(MinecraftServer server) {
        Sink current = sink;
        if (current != null && current.server == server) sink = null;
    }

    // Keep source identity scoped to this one call. No guessed display name, thread-local
    // or mutable message tag that could leak to a later or nested broadcast. The predicate's
    // behavior is identical to the original for every player, including modded filters.
    private record ConsoleSay(Predicate<ServerPlayer> original) implements Predicate<ServerPlayer> {
        public boolean test(ServerPlayer recipient) { return original.test(recipient); }
    }

    public static Predicate<ServerPlayer> tag(Predicate<ServerPlayer> original, CommandSourceStack source, ChatType.Bound type) {
        try {
            Sink current = sink;
            if (current != null && current.server == source.getServer() && source.getEntity() == null
                    && (source.source == current.server || source.source instanceof PanelSource)
                    && type.chatType() == ChatType.bind(ChatType.SAY_COMMAND, source).chatType()) {
                return new ConsoleSay(original);
            }
        } catch (RuntimeException | LinkageError e) { warn(e); }
        return original;
    }

    public static void delivered(MinecraftServer server, PlayerChatMessage message, Predicate<ServerPlayer> filter,
                                 ServerPlayer actor, ChatType.Bound type) {
        try {
            Sink current = sink;
            if (current == null || current.server != server || message.isFullyFiltered()) return;
            if (actor != null) {
                // The old lines store a ChatType, newer ones its canonical Holder.
                // Compare registry identity, never a translated or decorated string.
                var key = type.chatType();
                if (key == ChatType.bind(ChatType.CHAT, actor).chatType()
                        || key == ChatType.bind(ChatType.SAY_COMMAND, actor).chatType()
                        || key == ChatType.bind(ChatType.EMOTE_COMMAND, actor).chatType()) {
                    current.player.accept(actor, message.decoratedContent());
                }
            } else if (filter instanceof ConsoleSay) {
                current.console.accept(message.decoratedContent().getString());
            }
        } catch (RuntimeException | LinkageError e) { warn(e); }
    }

    private static void warn(Throwable e) {
        // Do not dump potentially private message content/exception parameters or spam the log.
        if (warned.compareAndSet(false, true)) LogUtils.getLogger().warn("MCS chat observation skipped ({})", e.getClass().getName());
    }
}
