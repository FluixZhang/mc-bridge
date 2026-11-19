package net.minecraft.entity.player;

/** Named-member fixture, not a Minecraft replacement and never packaged into the bridge. */
public class EntityPlayerMP {
    public final World world = new World();
    public int dimension;
    public double posX = 1, posY = 64, posZ = 2;
    public java.util.UUID getUniqueID() { return new java.util.UUID(0, 1); }
    public String getName() { return "Alex"; }
    public static class World {
        public final Rules rules = new Rules();
        public Rules getGameRules() { return rules; }
    }
    public static class Rules {
        public boolean death = true, advancement = true;
        public boolean getBoolean(String key) { return "showDeathMessages".equals(key) ? death : advancement; }
    }
}
