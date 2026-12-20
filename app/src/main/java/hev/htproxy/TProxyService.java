package hev.htproxy;

public final class TProxyService {
    static { System.loadLibrary("hev-socks5-tunnel"); }
    // hev-socks5-tunnel registers ALL four natives in JNI_OnLoad; a missing one
    // makes RegisterNatives fail and loading the library throws.
    public static native boolean TProxyStartService(String configPath, int fd);
    public static native boolean TProxyStopService();
    public static native boolean TProxyIsRunning();
    public static native long[] TProxyGetStats();
}
