package dev.mcs.bridge.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.zip.ZipFile;

/** Verify the packaged mod metadata, not just the build script's version table. */
public final class FabricProfilesProbe {
    public static void main(String[] paths) throws Exception {
        Set<String> games = new HashSet<>();
        for (String file : paths) {
            Path manifest = Path.of(file);
            JsonObject m = JsonParser.parseString(Files.readString(manifest)).getAsJsonObject();
            Path artifact = manifest.resolveSibling(m.get("file").getAsString());
            try (ZipFile jar = new ZipFile(artifact.toFile());
                 var reader = new InputStreamReader(jar.getInputStream(jar.getEntry("fabric.mod.json")), StandardCharsets.UTF_8)) {
                JsonObject mod = JsonParser.parseReader(reader).getAsJsonObject();
                JsonObject deps = mod.getAsJsonObject("depends");
                int java = m.get("java_major").getAsInt();
                check(mod.get("version").equals(m.get("bridge_version")), mod);
                check(m.get("size").getAsLong() == Files.size(artifact), m);
                check(m.get("sha256").getAsString().equals(HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(artifact)))), m);
                boolean wildcard = mod.get("version").getAsString().equals("0.3.1");
                JsonArray mc = m.getAsJsonArray("mc_versions");
                if (wildcard) {
                    for (String id : Set.of("minecraft", "java", "fabricloader")) {
                        String value = deps.get(id).getAsString();
                        check(value.equals("*") && VersionPredicate.parse(value).test(Version.parse("1.0-beta.1")), deps);
                    }
                } else check(mc.equals(deps.get("minecraft")), deps);
                for (var item : mc) {
                    String game = item.getAsString();
                    check(game.matches("\\d+(\\.\\d+)+") && games.add(game), game);
                    int expected = game.startsWith("26.") ? 25 : game.matches("1\\.20(\\.[1-4])?") ? 17 : 21;
                    check(java == expected && (wildcard || deps.get("java").getAsString().equals(">=" + expected)), deps);
                }
                String range = deps.get("fabricloader").getAsString();
                if (wildcard) {
                    check(!m.has("schema") && !m.has("loader_versions"), m);
                    continue;
                }
                check(m.getAsJsonArray("loader_versions").size() == 1, m);
                VersionPredicate bounds = VersionPredicate.parse(range);
                String[] floor = switch (java) {
                    case 17 -> new String[]{"0.14.20", "0.14.21"};
                    case 21 -> new String[]{"0.16.13", "0.16.14"};
                    case 25 -> new String[]{"0.18.3", "0.18.4"};
                    default -> throw new AssertionError(java);
                };
                check(m.getAsJsonArray("loader_versions").get(0).getAsString().equals(">=" + floor[1] + " <=0.20.1"), m);
                check(!bounds.test(Version.parse(floor[0])) && bounds.test(Version.parse(floor[1]))
                        && bounds.test(Version.parse("0.20.1")) && bounds.test(Version.parse("0.20.2"))
                        && !bounds.test(Version.parse("0.21.0-beta.1")) && !bounds.test(Version.parse("0.21.0")), range);
            }
        }
        Set<String> expected = new HashSet<>(Set.of("1.20", "1.21", "26.1", "26.1.1", "26.1.2", "26.2", "26.3"));
        for (int i = 1; i <= 6; i++) expected.add("1.20." + i);
        for (int i = 1; i <= 11; i++) expected.add("1.21." + i);
        check(games.equals(expected), games);
        System.out.println("FabricProfilesProbe PASS: 3 disjoint build profiles; 24 MC targets; runtime predicates validated");
    }

    private static void check(boolean ok, Object detail) { if (!ok) throw new AssertionError(detail); }
}
