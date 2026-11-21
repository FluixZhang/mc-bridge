import java.io.File;
import java.nio.file.Path;
import net.minecraftforge.srgutils.IMappingFile;

// Join on obfuscated names/descriptors, not just a member-name lookup.
class ComposeMappings {
    public static void main(String[] args) throws Exception {
        var namedToObf = IMappingFile.load(new File(args[0]));
        var obfToSrg = IMappingFile.load(new File(args[1]));
        var namedToSrg = namedToObf.chain(obfToSrg);
        namedToSrg.write(Path.of(args[2]), IMappingFile.Format.TSRG2, false);
        namedToSrg.reverse().write(Path.of(args[3]), IMappingFile.Format.TSRG2, false);
    }
}
