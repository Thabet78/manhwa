package app.manhwa;

public final class NativeTranslator {

    static {
        System.loadLibrary("manhwa_jni");
    }

    public native boolean nativeLoad(String modelPath, int threads);

    public native String nativeTranslate(String input, int maxTokens);

    public native void nativeClose();
}
