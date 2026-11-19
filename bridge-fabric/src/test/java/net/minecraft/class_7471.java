package net.minecraft;

/** Minimal Minecraft stand-in; Fabric's event interfaces/implementation are the real published JAR. */
public final class class_7471 {
    private final String text;
    public class_7471(String text) { this.text = text; }
    public String method_44862() {
        if (text == null) throw new IllegalStateException("bad test message");
        return text;
    }
    public class_2561 method_46291() { return new class_2561("decorated, not original"); }
    @Override public String toString() { throw new AssertionError("must not stringify signed message"); }
}
