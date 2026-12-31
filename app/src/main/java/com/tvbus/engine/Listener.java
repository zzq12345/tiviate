package com.tvbus.engine;

/** Callbacks from a user-supplied tvbus/sop P2P engine library. */
public interface Listener {
    void onInited(String result);
    void onStart(String result);
    void onPrepared(String result);
    void onInfo(String result);
    void onStop(String result);
    void onQuit(String result);
}
