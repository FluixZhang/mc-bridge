import java.lang.reflect.Method;

/** Exercise the actual Maven or legacy FML implementation on its own classpath. */
public class RangeParserProbe {
    public static void main(String[] args) throws Exception {
        String pkg = args[0];
        Class<?> range = Class.forName(pkg + ".VersionRange");
        Class<?> version = Class.forName(pkg + ".ArtifactVersion");
        var constructor = Class.forName(pkg + ".DefaultArtifactVersion").getConstructor(String.class);
        Method parse = range.getMethod("createFromVersionSpec", String.class);
        Method contains = range.getMethod("containsVersion", version);
        Object unrestricted = parse.invoke(null, args[1]);
        Object exact = parse.invoke(null, "[1.7.10]");
        for (String value : new String[]{"0", "1", "1.7.10", "0.18.3", "26.1.0.19-beta", "9999.99"}) {
            Object v = constructor.newInstance(value);
            if (!Boolean.TRUE.equals(contains.invoke(unrestricted, v)) ||
                    !Boolean.valueOf(value.equals("1.7.10")).equals(contains.invoke(exact, v)))
                throw new AssertionError(pkg + " on " + value);
        }
        System.out.println("PASS " + pkg + " from " + range.getProtectionDomain().getCodeSource().getLocation());
    }
}
