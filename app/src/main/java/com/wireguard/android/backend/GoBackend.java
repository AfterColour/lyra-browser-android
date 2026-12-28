package com.wireguard.android.backend;

/**
 * The functions of libwg-go.so, WireGuard itself as WireGuard's library for Android has it. Their names lead to this
 * class. Lyra makes the VPN of Android by itself, since pages must not go around a tunnel that changes or ends.
 */
public final class GoBackend {
    static { System.loadLibrary("wg-go"); }

    private GoBackend() {}

    /** Takes over the file descriptor of the tunnel. Gives a handle, or a number below 0. */
    public static native int wgTurnOn(String name, int tunnel, String settings);
    public static native void wgTurnOff(int handle);
    public static native int wgGetSocketV4(int handle);
    public static native int wgGetSocketV6(int handle);
    /** The settings with what has happened since, the private key among them. */
    public static native String wgGetConfig(int handle);
    public static native String wgVersion();
}
