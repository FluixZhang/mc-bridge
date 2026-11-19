import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import java.lang.reflect.Method;

/** Resolve real 1.20.4 Minecraft components; no server/world is constructed. */
public final class ComponentStyleProbe {
    public static void main(String[] args) throws Exception {
        Class<?> adapter = Class.forName("dev.mcs.bridge.neoforge.McsBridge");
        Method render = adapter.getDeclaredMethod("legacyText", Component.class);
        render.setAccessible(true);
        Component text = Component.literal("red").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                .append(Component.literal(" inherited"))
                .append(Component.literal(" aqua").withStyle(ChatFormatting.AQUA, ChatFormatting.ITALIC))
                .withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/secret-action")));
        String output = (String) render.invoke(null, text);
        if (!output.contains("\u00a7r\u00a7c\u00a7lred")) throw new AssertionError(output);
        if (!output.contains("\u00a7r\u00a7c\u00a7l inherited")) throw new AssertionError("lost inherited style: " + output);
        if (!output.contains("\u00a7r\u00a7b\u00a7l\u00a7o aqua")) throw new AssertionError("lost child style: " + output);
        if (output.contains("secret-action")) throw new AssertionError("click action escaped into text");
        if (!output.replaceAll("\u00a7[0-9a-fklmnor]", "").equals(text.getString())) throw new AssertionError("visible text mismatch");
        System.out.println("PASS NeoForge 1.20.4 component legacy styles, inheritance, plain fallback and click-action omission (5 assertions)");
    }
}
