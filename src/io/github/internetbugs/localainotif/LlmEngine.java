/*
 * JNI bridge pinned to the upstream package and class name.
 *
 * The MNN engine bundled with the APK is prebuilt and exports its entry points as
 * Java_io_github_internetbugs_localainotif_LlmEngine_native*. The JVM resolves a native method by
 * the fully qualified name of its declaring class, so this holder must keep both the package and
 * the class name. Renaming either one silently breaks on-device inference.
 */
package io.github.internetbugs.localainotif;

/** Native declarations only; all engine logic lives in {@code io.github.an8andex.hyperdigest.LlmEngine}. */
public final class LlmEngine {
    private LlmEngine() {}

    public static native int nativeHexagonArch();

    public static native long nativeCreate(byte[] configPath, byte[] backend, byte[] options,
            boolean npuBody);

    public static native byte[] nativeGenerate(long ptr, byte[] systemPrompt, byte[] userPrompt,
            int maxNewTokens, int expectedJsonItems);

    public static native void nativeDestroy(long ptr);
}
