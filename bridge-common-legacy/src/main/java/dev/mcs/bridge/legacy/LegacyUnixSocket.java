package dev.mcs.bridge.legacy;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Java 8 Unix-domain-socket transport.
 *
 * <p>This class is deliberately separate from {@link LegacyIpcClient}: it is the
 * only class that references JNA, so it is loaded lazily, after
 * {@code LegacyIpcClient}'s static initializer has exposed the mod jar to the
 * system classloader. Forge's {@code LaunchClassLoader} permanently excludes the
 * {@code com.sun.jna.} package and delegates it to the system classloader, which
 * does not ship JNA; if the JNA types were referenced from the class that runs
 * the bootstrap, the JVM would resolve them during linking, before the bootstrap
 * could run.</p>
 */
final class LegacyUnixSocket {
    private static final int AF_UNIX = 1;
    private static final int SOCK_STREAM = 1;
    /** sizeof(struct sockaddr_un) on Linux x86-64: 2-byte family + 108-byte path. */
    private static final int SOCKADDR_UN_SIZE = 110;

    interface LibC extends Library {
        int socket(int domain, int type, int protocol);

        int connect(int sockfd, Pointer addr, int addrlen);

        int close(int fd);
    }

    /**
     * Resolve the C library through whichever JNA API the runtime links.
     *
     * <p>JNA 5.x renamed {@code Native.loadLibrary(String, Class)} to
     * {@code Native.load(String, Class)}. Forge's launch classloader permanently
     * delegates the whole {@code com.sun.jna.} package to the system classloader,
     * and some legacy Forge 1.12.2 builds put JNA 4.4.0 there — which then shadows
     * the JNA 5.x bundled in this mod jar and has no {@code load(String, Class)}.
     * Calling the modern name directly would throw {@code NoSuchMethodError} and
     * abort the IPC thread, so the name is resolved reflectively and the legacy
     * {@code loadLibrary} is used when the modern one is absent. Both JNA 4.x and
     * 5.x are therefore supported by the same jar.</p>
     */
    private static LibC loadLibC() {
        try {
            Method load = Native.class.getMethod("load", String.class, Class.class);
            return (LibC) load.invoke(null, "c", LibC.class);
        } catch (NoSuchMethodException modernNameAbsent) {
            try {
                Method loadLibrary = Native.class.getMethod("loadLibrary", String.class, Class.class);
                return (LibC) loadLibrary.invoke(null, "c", LibC.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final LibC LIBC = loadLibC();

    final InputStream in;
    final OutputStream out;

    private LegacyUnixSocket(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    static LegacyUnixSocket open(String path) throws IOException {
        int fd = LIBC.socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd < 0) throw new IOException("socket() failed: " + fd);
        boolean wrapped = false;
        try {
            Memory address = new Memory(SOCKADDR_UN_SIZE);
            address.setShort(0, (short) AF_UNIX);
            address.setString(2, path);
            if (LIBC.connect(fd, address, SOCKADDR_UN_SIZE) != 0) {
                throw new IOException("connect() failed for " + path);
            }
            FileDescriptor descriptor = new FileDescriptor();
            Field field = FileDescriptor.class.getDeclaredField("fd");
            field.setAccessible(true);
            field.setInt(descriptor, fd);
            wrapped = true;
            return new LegacyUnixSocket(new FileInputStream(descriptor), new FileOutputStream(descriptor));
        } catch (ReflectiveOperationException e) {
            throw new IOException("FileDescriptor.fd is not accessible", e);
        } finally {
            // Closing the streams closes the descriptor; only close the raw fd
            // when it was never wrapped.
            if (!wrapped) LIBC.close(fd);
        }
    }
}
