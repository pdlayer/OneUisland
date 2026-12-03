package com.pdlayer.dynamicisland.xposed;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class Entry implements IXposedHookLoadPackage {
    private static boolean systemUiInstalled;
    private static boolean voiceInstalled;
    private static boolean claudeInstalled;
    private static boolean gptInstalled;
    private static boolean nfcInstalled;
    private static boolean geminiInstalled;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if ("com.android.systemui".equals(lpparam.packageName)
                && "com.android.systemui".equals(lpparam.processName)
                && !systemUiInstalled) {
            systemUiInstalled = true;
            try {
                SystemUiHooks.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("install failed", t);
            }
        }
        if (VoiceRecorderHook.PACKAGE.equals(lpparam.packageName)
                && VoiceRecorderHook.PACKAGE.equals(lpparam.processName)
                && !voiceInstalled) {
            voiceInstalled = true;
            try {
                VoiceRecorderHook.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("voice recorder install failed", t);
            }
        }
        if (ClaudeHook.PACKAGE.equals(lpparam.packageName)
                && ClaudeHook.PACKAGE.equals(lpparam.processName)
                && !claudeInstalled) {
            claudeInstalled = true;
            try {
                ClaudeHook.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("claude install failed", t);
            }
        }
        if (GptHook.PACKAGE.equals(lpparam.packageName)
                && GptHook.PACKAGE.equals(lpparam.processName)
                && !gptInstalled) {
            gptInstalled = true;
            try {
                GptHook.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("chatgpt install failed", t);
            }
        }
        if (NfcPayHook.PACKAGE.equals(lpparam.packageName)
                && NfcPayHook.PACKAGE.equals(lpparam.processName)
                && !nfcInstalled) {
            nfcInstalled = true;
            try {
                NfcPayHook.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("nfc install failed", t);
            }
        }
        // Gemini runs in the Google app; installed in every process of it (the answer stream is in ":search"),
        // a process that never sees an answer never sends anything.
        if (GeminiHook.PACKAGE.equals(lpparam.packageName) && !geminiInstalled) {
            geminiInstalled = true;
            try {
                GeminiHook.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("gemini install failed", t);
            }
        }

    }
}
