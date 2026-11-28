package org.jetzeto.pocketwalkerwear;

final class Native {
    static { System.loadLibrary("pocketwalker_wear"); }
    static synchronized native void start(String firmware, String save);
    static synchronized native void stop();
    static synchronized native short[] audio();
    static synchronized native boolean isRunning();
    static synchronized native void checkpoint();
    static synchronized native void motion(boolean enabled,float x,float y,float z,boolean pulse);
    static synchronized native long accelerometerReads();
    static synchronized native long[] audioStats();
    static native void validateSave(String path);
    static native void button(int button, boolean down);
    static synchronized native void host(int port);
    static synchronized native void hostPeer(int port,String expectedAddress);
    static synchronized native void connect(String address, int port);
    static synchronized native int status();
    static native int[] frame();
}
