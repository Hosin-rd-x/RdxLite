package com.rdx.lite;

/** Xray core in libxray.so. Empty string = success, otherwise the error. */
public final class Core {
    static { System.loadLibrary("xray"); }
    public static native String start(String link, int socksPort);
    public static native String check(String link);
    public static native void stop();
    /** Real delay through the link (own throwaway instance), ms or -1. */
    public static native int delay(String link, int timeoutMs);
}
