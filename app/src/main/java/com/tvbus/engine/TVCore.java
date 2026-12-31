package com.tvbus.engine;

import android.content.Context;

import java.util.List;

/**
 * Thin JNI bridge to a user-supplied tvbus/sop P2P engine (.so placed by the
 * user under Download/Xivimate/engine/). No engine library is bundled with
 * the app; without one, tvbus:// and sop:// links simply do not resolve.
 * The native method names are the engine's published JNI surface.
 */
public class TVCore implements Runnable {

    private final Thread thread;
    private final long handle;
    private Context context;

    public TVCore(String path) {
        System.load(path);
        handle = initialise();
        thread = new Thread(this);
    }

    public TVCore listener(Listener listener) {
        try { setListener(handle, listener); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore play(int port) {
        try { setPlayPort(handle, port); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore serv(int port) {
        try { setServPort(handle, port); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore mode(int mode) {
        try { setRunningMode(handle, mode); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore auth(String str) {
        try { if (str != null && !str.isEmpty()) setAuthUrl(handle, str); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore domain(String str) {
        try { if (str != null && !str.isEmpty()) setDomainSuffix(handle, str); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore broker(String str) {
        try { if (str != null && !str.isEmpty()) setMKBroker(handle, str); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore name(String str) {
        try { if (str != null && !str.isEmpty()) setUsername(handle, str); } catch (Throwable ignored) {}
        return this;
    }

    public TVCore pass(String str) {
        try { if (str != null && !str.isEmpty()) setPassword(handle, str); } catch (Throwable ignored) {}
        return this;
    }

    public void option(String key, List<String> values) {
        try {
            for (String value : values) setOption(handle, key, value);
        } catch (Throwable ignored) {}
    }

    public void init(Context context) {
        this.context = context;
        thread.start();
    }

    public void start(String url) {
        try { start(handle, url); } catch (Throwable ignored) {}
    }

    public void stop() {
        try { stop(handle); } catch (Throwable ignored) {}
    }

    public void quit() {
        try {
            quit(handle);
            thread.interrupt();
        } catch (Throwable ignored) {}
    }

    @Override
    public void run() {
        try {
            init(handle, context);
            run(handle);
        } catch (Throwable ignored) {}
    }

    private native long initialise();
    private native int init(long handle, Context context);
    private native int run(long handle);
    private native void start(long handle, String url);
    private native void stop(long handle);
    private native void quit(long handle);
    private native void setServPort(long handle, int iPort);
    private native void setPlayPort(long handle, int iPort);
    private native void setRunningMode(long handle, int mode);
    private native void setAuthUrl(long handle, String str);
    private native void setDomainSuffix(long handle, String str);
    private native void setMKBroker(long handle, String str);
    private native void setPassword(long handle, String str);
    private native void setUsername(long handle, String str);
    private native void setListener(long handle, Listener listener);
    private native void setOption(long handle, String key, String value);
}
