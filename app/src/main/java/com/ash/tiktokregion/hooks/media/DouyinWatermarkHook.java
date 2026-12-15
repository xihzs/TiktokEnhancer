package com.ash.tiktokregion.hooks.media;

import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import com.ash.tiktokregion.core.BaseHook;
import com.ash.tiktokregion.core.ModuleConfig;
import com.ash.tiktokregion.hooks.network.UrlSanitizer;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Watermark removal, outro bypass, and download restriction unlock for Douyin
 * (com.ss.android.ugc.aweme), supporting both v41.5.0 and legacy v40.6.0.
 */
public class DouyinWatermarkHook implements BaseHook {

    private static final String TAG = "DouyinWatermark";

    private static final BoundedIdentitySet sUnlockedAwemes = new BoundedIdentitySet(1024);
    private static final BoundedIdentitySet sCleanedVideos = new BoundedIdentitySet(1024);
    private static final BoundedIdentitySet sCleanedUrlModels = new BoundedIdentitySet(1024);
    private static final ThreadLocal<Boolean> sInUnlock = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile Object sCurrentAweme = null;
    private static volatile Object sLastPlayedPlayAddr = null;

    private static volatile boolean sHooked = false;
    private static volatile boolean sAwemeHooked = false;
    private static volatile boolean sVideoHooked = false;
    private static volatile boolean sUrlModelHooked = false;
    private static volatile boolean sWatermarkServiceHooked = false;
    private static volatile boolean sWatermarkBuilderHooked = false;
    private static volatile boolean sDownloadRestrictionHooked = false;
    private static volatile boolean sWrapperActionHooked = false;
    private static volatile boolean sDownloadActionHooked = false;
    private static volatile boolean sPermBeanHooked = false;
    private static volatile boolean sMultiStateHolderHooked = false;
    private static volatile boolean sSocialActionsVmHooked = false;
    private static volatile boolean sConsumerServiceHooked = false;
    private static volatile boolean sConsumerImpHooked = false;
    private static volatile boolean sPrivacyServiceHooked = false;
    private static volatile boolean sDownloadControllerHooked = false;
    private static volatile boolean sDownloadCallbackHooked = false;
    private static volatile boolean sWatermarkComposerHooked = false;
    private static volatile boolean sPrivacyCheckHooked = false;

    public static final class BoundedIdentitySet {
        private final int capacity;
        private final IdentityHashMap<Object, Boolean> map;
        private final Object[] ring;
        private int ringIndex = 0;

        public BoundedIdentitySet(int capacity) {
            this.capacity = capacity;
            this.map = new IdentityHashMap<>(capacity);
            this.ring = new Object[capacity];
        }

        public synchronized boolean contains(Object obj) {
            return obj != null && map.containsKey(obj);
        }

        public synchronized boolean add(Object obj) {
            if (obj == null || map.containsKey(obj)) return false;
            if (ring[ringIndex] != null) {
                map.remove(ring[ringIndex]);
            }
            ring[ringIndex] = obj;
            ringIndex = (ringIndex + 1) % capacity;
            map.put(obj, Boolean.TRUE);
            return true;
        }
    }

    @Override
    public void hook(ClassLoader classLoader) {
        installHooks(classLoader);
    }

    public static void installHooks(ClassLoader classLoader) {
        if (classLoader == null) return;
        sHooked = true;
        tryHookImmediate(classLoader);
    }

    public static Object getCurrentAweme() {
        return sCurrentAweme;
    }

    public static void onClassLoaded(Class<?> clazz) {
        if (clazz == null || !sHooked) return;
        String name = clazz.getName();

        if (!sAwemeHooked && "com.ss.android.ugc.aweme.feed.model.Aweme".equals(name)) {
            hookAwemeClass(clazz);
        } else if (!sVideoHooked && "com.ss.android.ugc.aweme.feed.model.Video".equals(name)) {
            hookVideoClass(clazz);
        } else if (!sUrlModelHooked && "com.ss.android.ugc.aweme.base.model.UrlModel".equals(name)) {
            hookUrlModelClass(clazz);
        } else if (!sWatermarkServiceHooked && "com.ss.android.ugc.aweme.watermark.WaterMarkServiceImpl".equals(name)) {
            hookWatermarkServiceClass(clazz);
        } else if (!sWatermarkBuilderHooked
                && ("X.1L31".equals(name) || "LX.1L31".equals(name)
                || "com.ss.android.ugc.aweme.services.watermark.WaterMarkBuilder".equals(name))) {
            hookWatermarkServiceClass(clazz);
        } else if (!sMultiStateHolderHooked
                && "com.ss.android.ugc.aweme.share.socialpanel.viewholder.MultiStateDownloadViewHolder".equals(name)) {
            hookMultiStateDownloadViewHolder(clazz);
        } else if (!sSocialActionsVmHooked
                && "com.ss.android.ugc.aweme.share.socialpanel.viewmodel.SocialActionsPanelVM".equals(name)) {
            hookSocialActionsPanelVM(clazz);
        } else if (!sDownloadControllerHooked
                && ("X.1L4Z".equals(name) || "LX.1L4Z".equals(name)
                || "X.1W4H".equals(name) || "LX.1W4H".equals(name)
                || "X.1Nym".equals(name) || "LX.1Nym".equals(name))) {
            hookDownloadController(clazz);
        } else if (!sDownloadCallbackHooked
                && ("X.1L4a".equals(name) || "LX.1L4a".equals(name)
                || "X.1W4I".equals(name) || "LX.1W4I".equals(name)
                || "X.1Nyo".equals(name) || "LX.1Nyo".equals(name))) {
            hookDownloadCallback(clazz);
        } else if (!sWatermarkComposerHooked
                && ("X.1L4b".equals(name) || "LX.1L4b".equals(name)
                || "X.1W4J".equals(name) || "LX.1W4J".equals(name))) {
            hookWatermarkComposer(clazz);
        } else if (!sPermBeanHooked
                && ("X.0SDN".equals(name) || "LX.0SDN".equals(name)
                || "X.0xFq".equals(name) || "LX.0xFq".equals(name))) {
            hookPermissionBeanClass(clazz);
        } else if (!sPrivacyCheckHooked
                && ("X.1WDj".equals(name) || "LX.1WDj".equals(name))) {
            hookPrivacyBaseGuard(clazz);
        } else if (!sConsumerServiceHooked
                && "com.ss.android.ugc.aweme.privacy.service.ConsumerPermissionService".equals(name)) {
            hookPermissionServiceClass(clazz);
        } else if (!sConsumerImpHooked
                && "com.ss.android.ugc.aweme.spi.ConsumerPermissionServiceImp".equals(name)) {
            hookPermissionServiceClass(clazz);
        } else if (!sPrivacyServiceHooked
                && "com.ss.android.ugc.aweme.spi.PrivacyPermissionServiceImpl".equals(name)) {
            hookPermissionServiceClass(clazz);
        } else if ("com.ss.android.ugc.aweme.sharer.ui.SheetAction$DefaultImpls".equals(name)
                || "X.0SQd".equals(name) || "LX.0SQd".equals(name)
                || "X.0SRh".equals(name) || "LX.0SRh".equals(name)
                || "X.0xEd".equals(name) || "LX.0xEd".equals(name)
                || "X.0xMa".equals(name) || "LX.0xMa".equals(name)
                || "X.1Ny3".equals(name) || "LX.1Ny3".equals(name)
                || "X.0muS".equals(name) || "LX.0muS".equals(name)
                || "X.0GcZ".equals(name) || "LX.0GcZ".equals(name)) {
            hookActionOrSheetClass(clazz);
        }
    }

    private static void tryHookImmediate(ClassLoader cl) {
        String[] coreClasses = {
                "com.ss.android.ugc.aweme.feed.model.Aweme",
                "com.ss.android.ugc.aweme.feed.model.Video",
                "com.ss.android.ugc.aweme.base.model.UrlModel",
                "com.ss.android.ugc.aweme.watermark.WaterMarkServiceImpl",
                "com.ss.android.ugc.aweme.services.watermark.WaterMarkBuilder",
                "X.1L31",
                "com.ss.android.ugc.aweme.share.socialpanel.viewholder.MultiStateDownloadViewHolder",
                "com.ss.android.ugc.aweme.share.socialpanel.viewmodel.SocialActionsPanelVM",
                "com.ss.android.ugc.aweme.sharer.ui.SheetAction$DefaultImpls",
                "X.0SQd", "X.0SRh", "X.0xEd", "X.0xMa", "X.1Ny3", "X.0muS", "X.0GcZ",
                "X.1L4Z", "X.1L4a", "X.1L4b", "X.1W4H", "X.1W4I", "X.1W4J", "X.1Nym", "X.1Nyo",
                "X.0SDN", "X.0xFq", "X.1WDj",
                "com.ss.android.ugc.aweme.privacy.service.ConsumerPermissionService",
                "com.ss.android.ugc.aweme.spi.ConsumerPermissionServiceImp",
                "com.ss.android.ugc.aweme.spi.PrivacyPermissionServiceImpl"
        };
        for (String name : coreClasses) {
            Class<?> c = XposedHelpers.findClassIfExists(name, cl);
            if (c != null) {
                onClassLoaded(c);
            }
        }
        hookDownloadRestrictions(cl);
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Aweme / Video / UrlModel
    // ──────────────────────────────────────────────────────────────────────────

    public static synchronized void hookAwemeClass(Class<?> awemeClass) {
        if (awemeClass == null || sAwemeHooked) return;
        sAwemeHooked = true;

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "getDownloadWithoutWatermark", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.noWatermark) param.setResult(true);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "isPreventDownload", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(false);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "getDownloadStatus", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(0);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "isDownloadIgnoreVisibility", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(true);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "isShareIgnoreVisibility", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(true);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "needTTSWatermarkWhenDownload", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.noWatermark) param.setResult(false);
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "getVideoControl", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.bypassDownloadRestriction && !ModuleConfig.noWatermark) return;
                    cleanVideoControlObject(param.getResult());
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "getAwemeControl", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.bypassDownloadRestriction) return;
                    cleanAwemeControlObject(param.getResult());
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClass, "getVideo", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object aweme = param.thisObject;
                    if (aweme != null) {
                        sCurrentAweme = aweme;
                        if (!sInUnlock.get()) {
                            unlockDouyinAweme(aweme);
                        }
                    }
                    Object video = param.getResult();
                    if (video != null && !sInUnlock.get()) {
                        cleanDouyinVideo(video);
                    }
                }
            });
        } catch (Throwable ignored) {}

        XposedBridge.log(TAG + ": Hooked Aweme class -> " + awemeClass.getName());
    }

    public static synchronized void hookVideoClass(Class<?> videoClass) {
        if (videoClass == null || sVideoHooked) return;
        sVideoHooked = true;

        XC_MethodHook trackPlayHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object res = param.getResult();
                if (res != null) {
                    sLastPlayedPlayAddr = res;
                    if (ModuleConfig.noWatermark) {
                        cleanUrlModel(res);
                    }
                }
            }
        };

        // v41.5.0 obfuscated play getters + legacy v40.6.0 getters
        String[] playMethods = {
                "LJIIL", "LJIILIIL", "LJIILJJIL", "LJIIIIZZ", "LJIILL",
                "getPlayAddr", "getProperPlayAddr", "getPlayAddrH264", "getH264PlayAddr", "getPlayAddrBytevc1"
        };
        for (String m : playMethods) {
            try {
                XposedHelpers.findAndHookMethod(videoClass, m, trackPlayHook);
            } catch (Throwable ignored) {}
        }

        XC_MethodHook redirectHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.noWatermark) return;
                Object video = param.thisObject;
                if (video == null) return;
                Object cleanPlay = getCleanPlayAddr(video);
                if (cleanPlay != null) {
                    param.setResult(cleanPlay);
                }
            }
        };

        String[] dlMethods = {
                "getDownloadAddr", "getNewDownloadAddr", "getDownloadNoWatermarkAddr",
                "getUIAlikeDownloadAddr", "getCaptionDownloadAddr"
        };
        for (String m : dlMethods) {
            try {
                XposedHelpers.findAndHookMethod(videoClass, m, redirectHook);
            } catch (Throwable ignored) {}
        }

        XposedBridge.log(TAG + ": Hooked Video class -> " + videoClass.getName());
    }

    public static synchronized void hookUrlModelClass(Class<?> urlModelClass) {
        if (urlModelClass == null || sUrlModelHooked) return;
        sUrlModelHooked = true;

        XC_MethodHook listCleanerHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.noWatermark) return;
                Object res = param.getResult();
                if (res instanceof List) {
                    List<String> cleaned = cleanUrlStringList((List<?>) res);
                    if (cleaned != null) {
                        param.setResult(cleaned);
                    }
                    if (param.thisObject != null) {
                        sCleanedUrlModels.add(param.thisObject);
                    }
                }
            }
        };

        for (String method : new String[]{"getUrlList", "getDownUrlList"}) {
            try {
                XposedHelpers.findAndHookMethod(urlModelClass, method, listCleanerHook);
            } catch (Throwable ignored) {}
        }

        XposedBridge.log(TAG + ": Hooked UrlModel class");
    }

    // ──────────────────────────────────────────────────────────────────────────
    // WaterMarkServiceImpl & WaterMarkBuilder / X.1L31
    // ──────────────────────────────────────────────────────────────────────────

    public static synchronized void hookWatermarkServiceClass(Class<?> clazz) {
        if (clazz == null) return;
        String name = clazz.getName();

        if ("com.ss.android.ugc.aweme.watermark.WaterMarkServiceImpl".equals(name)) {
            if (sWatermarkServiceHooked) return;
            sWatermarkServiceHooked = true;
            hookWaterMarkServiceImplInternal(clazz);
        } else if ("X.1L31".equals(name) || "LX.1L31".equals(name)
                || "com.ss.android.ugc.aweme.services.watermark.WaterMarkBuilder".equals(name)) {
            if (sWatermarkBuilderHooked) return;
            sWatermarkBuilderHooked = true;
            hookWaterMarkBuilderInternal(clazz);
        }
    }

    private static void hookWaterMarkServiceImplInternal(Class<?> clazz) {
        XC_MethodHook builderSynthesisHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.noWatermark) return;
                if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
                Object builder = param.args[0];

                clearBuilderWatermarkFlags(builder);

                String inputPath = getFirstStringField(builder, "LIZ", "inputPath");
                String outPath = getFirstStringField(builder, "LIZIZ", "outPath");
                Object listener = getFirstObjectField(builder, "LJI", "listener");

                if (inputPath != null && outPath != null) {
                    File inFile = new File(inputPath);
                    if (inFile.exists() && inFile.length() > 0) {
                        try {
                            File outFile = new File(outPath);
                            if (outFile.exists()) outFile.delete();
                            MediaDownloader.copyFile(inFile, outFile);
                            if (outFile.exists() && outFile.length() > 0) {
                                notifyBuilderListener(listener, outPath);
                                param.setResult(null);
                                XposedBridge.log(TAG + ": Bypassed WaterMarkServiceImpl."
                                        + param.method.getName() + " -> direct clean copy");
                            }
                        } catch (Throwable t) {
                            Log.d(TAG, "Builder direct copy error: " + t.getMessage());
                        }
                    }
                }
            }
        };

        XC_MethodHook direct5ArgHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.noWatermark) return;
                if (param.args == null || param.args.length < 2) return;

                String inputPath = null;
                String outPath = null;
                Object callback = param.args[param.args.length - 1];
                for (int i = 0; i < param.args.length - 1; i++) {
                    if (param.args[i] instanceof String) {
                        if (inputPath == null) inputPath = (String) param.args[i];
                        else if (outPath == null) {
                            outPath = (String) param.args[i];
                            break;
                        }
                    }
                }

                if (inputPath != null && outPath != null) {
                    File inFile = new File(inputPath);
                    if (inFile.exists() && inFile.length() > 0) {
                        try {
                            File outFile = new File(outPath);
                            if (outFile.exists()) outFile.delete();
                            MediaDownloader.copyFile(inFile, outFile);
                            if (outFile.exists() && outFile.length() > 0) {
                                notify5ArgCallback(callback);
                                param.setResult(null);
                                XposedBridge.log(TAG + ": Bypassed WaterMarkServiceImpl."
                                        + param.method.getName() + " (5-arg) -> direct clean copy");
                            }
                        } catch (Throwable t) {
                            Log.d(TAG, "5-arg direct copy error: " + t.getMessage());
                        }
                    }
                }
            }
        };

        for (Method m : clazz.getDeclaredMethods()) {
            String mName = m.getName();
            Class<?>[] params = m.getParameterTypes();
            try {
                // v41.5.0: e1(X.1L31) | v40.6.0: O0/i5(WaterMarkBuilder) | standard: waterMark
                if (("e1".equals(mName) || "O0".equals(mName) || "i5".equals(mName) || "waterMark".equals(mName))
                        && params.length == 1) {
                    XposedBridge.hookMethod(m, builderSynthesisHook);
                    XposedBridge.log(TAG + ": Hooked WaterMarkServiceImpl." + mName + "(" + params[0].getSimpleName() + ")");
                } else if (("P5".equals(mName) || "LIZIZ".equals(mName) || "q6".equals(mName) || "s2".equals(mName))
                        && params.length == 5) {
                    XposedBridge.hookMethod(m, direct5ArgHook);
                    XposedBridge.log(TAG + ": Hooked WaterMarkServiceImpl." + mName + "(5 args)");
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void hookWaterMarkBuilderInternal(Class<?> builderClass) {
        try {
            XposedBridge.hookAllConstructors(builderClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.noWatermark && param.thisObject != null) {
                        clearBuilderWatermarkFlags(param.thisObject);
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked watermark builder constructors -> " + builderClass.getName());
        } catch (Throwable ignored) {}
    }

    private static void clearBuilderWatermarkFlags(Object builder) {
        if (builder == null) return;
        for (String field : new String[]{
                "LJ", "LJFF", "isWaterMark", "addWatermark",
                "addEndMark", "addInterMark", "forceAIGCWatermark",
                "isAddAiChatWatermark", "isAddAiLiveWatermark", "containC2PA", "showWatermark"
        }) {
            try { XposedHelpers.setBooleanField(builder, field, false); } catch (Throwable ignored) {}
        }
        try { XposedHelpers.callMethod(builder, "setAddEndMark", false); } catch (Throwable ignored) {}
        try { XposedHelpers.callMethod(builder, "setAddInterMark", false); } catch (Throwable ignored) {}
        try { XposedHelpers.callMethod(builder, "setShowWatermark", false); } catch (Throwable ignored) {}
    }

    // ──────────────────────────────────────────────────────────────────────────
    // SocialActionsPanelVM / MultiStateDownloadViewHolder / SheetAction
    // ──────────────────────────────────────────────────────────────────────────

    private static synchronized void hookSocialActionsPanelVM(Class<?> vmClass) {
        if (vmClass == null || sSocialActionsVmHooked) return;
        sSocialActionsVmHooked = true;

        // v41.5.0: LF() -> X.0SJC (LIZLLL = download allowed, LJFF = feature enabled, LJII = restricted)
        try {
            XposedHelpers.findAndHookMethod(vmClass, "LF", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.bypassDownloadRestriction) return;
                    Object sjc = param.getResult();
                    if (sjc != null) {
                        try { XposedHelpers.setBooleanField(sjc, "LIZLLL", true); } catch (Throwable ignored) {}
                        try { XposedHelpers.setBooleanField(sjc, "LJ", true); } catch (Throwable ignored) {}
                        try { XposedHelpers.setBooleanField(sjc, "LJFF", true); } catch (Throwable ignored) {}
                        try { XposedHelpers.setBooleanField(sjc, "LJII", false); } catch (Throwable ignored) {}
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked SocialActionsPanelVM.LF()");
        } catch (Throwable ignored) {}

        // v41.5.0: MF() -> X.0SQg | v40.6.0: rA() -> X.0lv
        XC_MethodHook mapResetHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.bypassDownloadRestriction) return;
                Object stateHolder = param.getResult();
                if (stateHolder == null) return;
                try {
                    Object mapObj = XposedHelpers.getObjectField(stateHolder, "LIZ");
                    if (mapObj instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<Object, Object> stateMap = (Map<Object, Object>) mapObj;
                        for (String key : new String[]{"download", "share", "share_offsite", "share_offsite_direct"}) {
                            Object val = stateMap.get(key);
                            if (val instanceof Integer && ((Integer) val) >= 1) {
                                stateMap.put(key, 0);
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
        };

        for (String method : new String[]{"MF", "rA"}) {
            try {
                XposedHelpers.findAndHookMethod(vmClass, method, mapResetHook);
                XposedBridge.log(TAG + ": Hooked SocialActionsPanelVM." + method + "()");
            } catch (Throwable ignored) {}
        }
    }

    private static synchronized void hookMultiStateDownloadViewHolder(Class<?> holderClass) {
        if (holderClass == null || sMultiStateHolderHooked) return;
        sMultiStateHolderHooked = true;

        try {
            XposedBridge.hookAllConstructors(holderClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction && param.thisObject != null) {
                        makeMultiStateDownloadViewHolderEnabled(param.thisObject);
                    }
                }
            });
        } catch (Throwable ignored) {}

        // v41.5.0: A3(int, int, boolean) | v40.6.0: F3(int, int, boolean), B3(int, int, boolean)
        for (String method : new String[]{"A3", "F3", "B3"}) {
            try {
                XposedHelpers.findAndHookMethod(holderClass, method, int.class, int.class, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction) return;
                        Object holder = param.thisObject;
                        if (holder == null) return;
                        try {
                            int arg1 = (int) param.args[1];
                            if (arg1 != 0) {
                                param.args[1] = 0;
                            }
                        } catch (Throwable ignored) {}
                        makeMultiStateDownloadViewHolderEnabled(holder);
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (ModuleConfig.bypassDownloadRestriction && param.thisObject != null) {
                            makeMultiStateDownloadViewHolderEnabled(param.thisObject);
                        }
                    }
                });
                XposedBridge.log(TAG + ": Hooked MultiStateDownloadViewHolder." + method);
            } catch (Throwable ignored) {}
        }
    }

    private static void makeMultiStateDownloadViewHolderEnabled(Object holder) {
        if (holder == null) return;
        try { XposedHelpers.setIntField(holder, "i", 0); } catch (Throwable ignored) {}

        try {
            Object jObj = XposedHelpers.getObjectField(holder, "j");
            if (jObj != null) {
                Object downloadTextObj = XposedHelpers.getObjectField(holder, "f");
                CharSequence dlText = (downloadTextObj instanceof TextView) ? ((TextView) downloadTextObj).getText() : null;
                boolean isSaveLocal = dlText != null && dlText.toString().contains("\u4fdd\u5b58\u672c\u5730");

                try {
                    int bVal = XposedHelpers.getIntField(jObj, "b");
                    if (isSaveLocal && bVal == 0) {
                        XposedHelpers.setIntField(jObj, "b", 1);
                    }
                } catch (Throwable ignored) {}

                Object actionObj = getFirstObjectField(jObj, "e", "action");
                if (actionObj != null) {
                    try { XposedHelpers.setBooleanField(actionObj, "e", true); } catch (Throwable ignored) {}
                    Object aweme = getFirstObjectField(actionObj, "b", "aweme");
                    if (aweme != null) {
                        unlockDouyinAweme(aweme);
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Object itemView = XposedHelpers.getObjectField(holder, "itemView");
            if (itemView instanceof View) {
                View v = (View) itemView;
                v.setEnabled(true);
                v.setClickable(true);
                v.setAlpha(1.0f);
                if (v.getVisibility() != View.VISIBLE) {
                    v.setVisibility(View.VISIBLE);
                }
            }
        } catch (Throwable ignored) {}

        for (String field : new String[]{"b", "f"}) {
            try {
                Object child = XposedHelpers.getObjectField(holder, field);
                if (child instanceof View) {
                    ((View) child).setAlpha(1.0f);
                    ((View) child).setVisibility(View.VISIBLE);
                }
            } catch (Throwable ignored) {}
        }
        for (String field : new String[]{"e", "h", "d", "g"}) {
            try {
                Object child = XposedHelpers.getObjectField(holder, field);
                if (child instanceof View) {
                    ((View) child).setVisibility(View.GONE);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static synchronized void hookActionOrSheetClass(Class<?> clazz) {
        if (clazz == null) return;
        String name = clazz.getName();

        if ("com.ss.android.ugc.aweme.sharer.ui.SheetAction$DefaultImpls".equals(name)) {
            if (sDownloadRestrictionHooked) return;
            sDownloadRestrictionHooked = true;
            try {
                XposedBridge.hookAllMethods(clazz, "enable", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction) return;
                        if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                            Object arg = param.args[0];
                            String argClass = arg.getClass().getName();
                            if (argClass.endsWith("0SQd") || argClass.endsWith("0xEd")) {
                                try {
                                    if (XposedHelpers.getIntField(arg, "b") == 1) {
                                        // Douyin inverts DefaultImpls.enable(wrapper) check in MultiStateDownload click handler
                                        param.setResult(false);
                                    }
                                } catch (Throwable ignored) {}
                            } else if (isDownloadAction(arg)) {
                                param.setResult(true);
                            }
                        }
                    }
                });
                XposedBridge.hookAllMethods(clazz, "dismissForDisableAction", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction) return;
                        if (param.args != null && param.args.length > 0 && isDownloadAction(param.args[0])) {
                            param.setResult(false);
                        }
                    }
                });
                XposedBridge.log(TAG + ": Hooked SheetAction$DefaultImpls");
            } catch (Throwable ignored) {}
        } else if ("X.0SQd".equals(name) || "LX.0SQd".equals(name)
                || "X.0xEd".equals(name) || "LX.0xEd".equals(name)) {
            if (sWrapperActionHooked) return;
            sWrapperActionHooked = true;
            try {
                XposedHelpers.findAndHookMethod(clazz, "enable", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction || param.thisObject == null) return;
                        try {
                            if (XposedHelpers.getIntField(param.thisObject, "b") == 1) {
                                param.setResult(false);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
                XposedHelpers.findAndHookMethod(clazz, "dismissForDisableAction", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModuleConfig.bypassDownloadRestriction) param.setResult(false);
                    }
                });
                XposedBridge.log(TAG + ": Hooked wrapper action " + name);
            } catch (Throwable ignored) {}
        } else if ("X.0SRh".equals(name) || "LX.0SRh".equals(name)
                || "X.0xMa".equals(name) || "LX.0xMa".equals(name)) {
            if (sDownloadActionHooked) return;
            sDownloadActionHooked = true;
            try {
                XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction || param.thisObject == null) return;
                        try { XposedHelpers.setBooleanField(param.thisObject, "e", true); } catch (Throwable ignored) {}
                        Object aweme = getFirstObjectField(param.thisObject, "b", "aweme");
                        if (aweme != null) unlockDouyinAweme(aweme);
                    }
                });
                XposedHelpers.findAndHookMethod(clazz, "enable", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModuleConfig.bypassDownloadRestriction) {
                            try { XposedHelpers.setBooleanField(param.thisObject, "e", true); } catch (Throwable ignored) {}
                            Object aweme = getFirstObjectField(param.thisObject, "b", "aweme");
                            if (aweme != null) unlockDouyinAweme(aweme);
                            param.setResult(true);
                        }
                    }
                });
                XposedHelpers.findAndHookMethod(clazz, "dismissForDisableAction", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModuleConfig.bypassDownloadRestriction) param.setResult(false);
                    }
                });
                XposedBridge.hookAllMethods(clazz, "execute", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction && !ModuleConfig.noWatermark) return;
                        Object aweme = getFirstObjectField(param.thisObject, "b", "aweme");
                        if (aweme != null) {
                            unlockDouyinAweme(aweme);
                            Object video = getAwemeVideo(aweme);
                            if (video != null) cleanDouyinVideo(video);
                        }
                    }
                });
                XposedBridge.log(TAG + ": Hooked DownloadAction " + name);
            } catch (Throwable ignored) {}
        } else if ("X.1Ny3".equals(name) || "LX.1Ny3".equals(name)
                || "X.0muS".equals(name) || "LX.0muS".equals(name)) {
            try {
                XposedBridge.hookAllMethods(clazz, "execute", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModuleConfig.bypassDownloadRestriction && !ModuleConfig.noWatermark) return;
                        Object aweme = getFirstObjectField(param.thisObject, "LIZ", "aweme", "b");
                        if (aweme != null) {
                            unlockDouyinAweme(aweme);
                            Object video = getAwemeVideo(aweme);
                            if (video != null) cleanDouyinVideo(video);
                        }
                    }
                });
            } catch (Throwable ignored) {}
        } else if ("X.0GcZ".equals(name) || "LX.0GcZ".equals(name)) {
            try {
                XposedHelpers.findAndHookMethod(clazz, "LIZ", android.content.Context.class,
                        "com.ss.android.ugc.aweme.feed.model.Aweme", new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!ModuleConfig.bypassDownloadRestriction) return;
                                if (param.args != null && param.args.length > 1 && param.args[1] != null) {
                                    unlockDouyinAweme(param.args[1]);
                                }
                            }
                        });
            } catch (Throwable ignored) {}
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Download Pipeline (v41.5.0: X.1L4Z / X.1L4a / X.1L4b | v40.6.0: 1W4H / 1W4I / 1W4J)
    // ──────────────────────────────────────────────────────────────────────────

    private static synchronized void hookDownloadController(Class<?> ctrlClass) {
        if (ctrlClass == null || sDownloadControllerHooked) return;
        sDownloadControllerHooked = true;

        XC_MethodHook controllerHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length > 0 && param.args[0] != null
                        && (ModuleConfig.bypassDownloadRestriction || ModuleConfig.noWatermark)) {
                    Object aweme = param.args[0];
                    if (aweme.getClass().getName().endsWith("Aweme")) {
                        unlockDouyinAweme(aweme);
                        Object video = getAwemeVideo(aweme);
                        if (video != null) cleanDouyinVideo(video);
                    }
                }
                if (ModuleConfig.noWatermark && param.thisObject != null) {
                    clearControllerWatermarkFlags(param.thisObject);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (ModuleConfig.noWatermark && param.thisObject != null) {
                    clearControllerWatermarkFlags(param.thisObject);
                }
            }
        };

        for (String method : new String[]{"LJIJ", "LJIILL", "LJIJI"}) {
            try {
                XposedBridge.hookAllMethods(ctrlClass, method, controllerHook);
            } catch (Throwable ignored) {}
        }
        XposedBridge.log(TAG + ": Hooked DownloadController " + ctrlClass.getName());
    }

    private static synchronized void hookDownloadCallback(Class<?> cbClass) {
        if (cbClass == null || sDownloadCallbackHooked) return;
        sDownloadCallbackHooked = true;

        try {
            XposedBridge.hookAllMethods(cbClass, "LIZ", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.bypassDownloadRestriction && !ModuleConfig.noWatermark) return;
                    Object aweme = getFirstObjectField(param.thisObject, "LIZ", "aweme");
                    if (aweme != null) {
                        unlockDouyinAweme(aweme);
                        Object video = getAwemeVideo(aweme);
                        if (video != null) cleanDouyinVideo(video);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.noWatermark || param.thisObject == null) return;
                    Object controller = getFirstObjectField(param.thisObject, "LIZIZ", "LIZ");
                    Object aweme = getFirstObjectField(param.thisObject, "LIZ", "aweme");
                    if (controller == null || controller == aweme) return;

                    clearControllerWatermarkFlags(controller);

                    Object cleanPlay = getCleanPlayAddrFromAweme(aweme);
                    if (cleanPlay != null) {
                        try { XposedHelpers.setObjectField(controller, "LJJIL", cleanPlay); } catch (Throwable ignored) {}
                        String cleanUrl = getFirstUrlFromModel(cleanPlay);
                        if (cleanUrl != null && !cleanUrl.isEmpty()) {
                            try { XposedHelpers.setObjectField(controller, "LJJIZ", cleanUrl); } catch (Throwable ignored) {}
                        }
                    } else {
                        try {
                            String curUrl = (String) XposedHelpers.getObjectField(controller, "LJJIZ");
                            if (curUrl != null) {
                                String cleaned = UrlSanitizer.cleanDownloadUrl(curUrl);
                                if (!cleaned.equals(curUrl)) {
                                    XposedHelpers.setObjectField(controller, "LJJIZ", cleaned);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked DownloadCallback " + cbClass.getName());
        } catch (Throwable ignored) {}
    }

    private static synchronized void hookWatermarkComposer(Class<?> composerClass) {
        if (composerClass == null || sWatermarkComposerHooked) return;
        sWatermarkComposerHooked = true;

        XC_MethodHook clearParentFlags = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!ModuleConfig.noWatermark || param.thisObject == null) return;
                Object parent = getFirstObjectField(param.thisObject, "LIZIZ", "LIZ");
                if (parent != null) {
                    clearControllerWatermarkFlags(parent);
                }
            }
        };

        try {
            XposedBridge.hookAllConstructors(composerClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ModuleConfig.noWatermark || param.thisObject == null) return;
                    Object parent = getFirstObjectField(param.thisObject, "LIZIZ", "LIZ");
                    if (parent != null) clearControllerWatermarkFlags(parent);
                }
            });
            XposedBridge.hookAllMethods(composerClass, "LIZ", clearParentFlags);
            XposedBridge.log(TAG + ": Hooked WatermarkComposer " + composerClass.getName());
        } catch (Throwable ignored) {}
    }

    private static void clearControllerWatermarkFlags(Object controller) {
        if (controller == null) return;
        for (String flag : new String[]{"LJJJJLL", "LJJJJZ", "LJJJJZI"}) {
            try { XposedHelpers.setBooleanField(controller, flag, false); } catch (Throwable ignored) {}
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Permission & Privacy Evaluators
    // ──────────────────────────────────────────────────────────────────────────

    private static synchronized void hookPermissionBeanClass(Class<?> permBeanClass) {
        if (permBeanClass == null || sPermBeanHooked) return;
        sPermBeanHooked = true;
        try {
            XposedHelpers.findAndHookMethod(permBeanClass, "LIZ", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(true);
                }
            });
            XposedHelpers.findAndHookMethod(permBeanClass, "LIZIZ", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction) param.setResult(true);
                }
            });
            XposedBridge.hookAllConstructors(permBeanClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (ModuleConfig.bypassDownloadRestriction && param.thisObject != null) {
                        forcePermissionBeanNormal(param.thisObject);
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked permission bean " + permBeanClass.getName());
        } catch (Throwable ignored) {}
    }

    private static synchronized void hookPrivacyBaseGuard(Class<?> clazz) {
        if (clazz == null || sPrivacyCheckHooked) return;
        sPrivacyCheckHooked = true;
        try {
            // X.1WDj.LJFF(Aweme) / LIZLLL(Aweme) block download with "作品暂时无法保存" when true
            for (String m : new String[]{"LJFF", "LIZLLL"}) {
                XposedBridge.hookAllMethods(clazz, m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModuleConfig.bypassDownloadRestriction) param.setResult(false);
                    }
                });
            }
            XposedBridge.log(TAG + ": Hooked PrivacyBase guard " + clazz.getName());
        } catch (Throwable ignored) {}
    }

    private static synchronized void hookPermissionServiceClass(Class<?> clazz) {
        if (clazz == null) return;
        String name = clazz.getName();

        if ("com.ss.android.ugc.aweme.spi.PrivacyPermissionServiceImpl".equals(name)) {
            if (sPrivacyServiceHooked) return;
            sPrivacyServiceHooked = true;
            // v41.5.0: LLL() reads HAS_WATERMARK | v40.6.0: LJJJJJ()
            for (String m : new String[]{"LLL", "LJJJJJ", "LLLLLLZ"}) {
                try {
                    XposedBridge.hookAllMethods(clazz, m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (("LLL".equals(param.method.getName()) || "LJJJJJ".equals(param.method.getName()))
                                    && ModuleConfig.noWatermark) {
                                param.setResult(false);
                            } else if ("LLLLLLZ".equals(param.method.getName())
                                    && ModuleConfig.bypassDownloadRestriction) {
                                param.setResult(false);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }
            XposedBridge.log(TAG + ": Hooked PrivacyPermissionServiceImpl");
            return;
        }

        if ("com.ss.android.ugc.aweme.privacy.service.ConsumerPermissionService".equals(name)) {
            if (sConsumerServiceHooked) return;
            sConsumerServiceHooked = true;
        } else if ("com.ss.android.ugc.aweme.spi.ConsumerPermissionServiceImp".equals(name)) {
            if (sConsumerImpHooked) return;
            sConsumerImpHooked = true;
        } else {
            return;
        }

        XC_MethodHook forceNormalResultHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (ModuleConfig.bypassDownloadRestriction) {
                    Object res = param.getResult();
                    if (res != null) forcePermissionBeanNormal(res);
                }
            }
        };

        XC_MethodHook forceTrueHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (ModuleConfig.bypassDownloadRestriction) {
                    param.setResult(true);
                }
            }
        };

        for (Method m : clazz.getDeclaredMethods()) {
            String mName = m.getName();
            Class<?> ret = m.getReturnType();
            try {
                if (ret != null && ("X.0SDN".equals(ret.getName()) || "X.0xFq".equals(ret.getName()))) {
                    XposedBridge.hookMethod(m, forceNormalResultHook);
                } else if (ret == boolean.class && Arrays.asList("LIZJ", "LIZLLL", "LJ", "LJFF", "LJII", "LJIIIIZZ").contains(mName)) {
                    XposedBridge.hookMethod(m, forceTrueHook);
                }
            } catch (Throwable ignored) {}
        }
        XposedBridge.log(TAG + ": Hooked " + name);
    }

    private static void forcePermissionBeanNormal(Object permBean) {
        if (permBean == null) return;
        try {
            Field f = XposedHelpers.findFieldIfExists(permBean.getClass(), "LIZ");
            if (f == null) return;
            f.setAccessible(true);
            Class<?> enumCls = f.getType();
            if (enumCls.isEnum()) {
                Object[] constants = enumCls.getEnumConstants();
                if (constants != null) {
                    for (Object c : constants) {
                        if ("NORMAL".equals(c.toString())) {
                            f.set(permBean, c);
                            break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void hookDownloadRestrictions(ClassLoader cl) {
        try {
            Class<?> aclCommonClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.feed.model.ACLCommonShare", cl);
            if (aclCommonClass != null) {
                for (Method m : aclCommonClass.getDeclaredMethods()) {
                    String mName = m.getName();
                    if ("getCode".equals(mName) && m.getReturnType() == int.class) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (ModuleConfig.bypassDownloadRestriction) param.setResult(0);
                            }
                        });
                    } else if ("getShowType".equals(mName) && m.getReturnType() == int.class) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (ModuleConfig.bypassDownloadRestriction) param.setResult(2);
                            }
                        });
                    } else if ("getToastMsg".equals(mName) || "getPopupMsg".equals(mName)) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (ModuleConfig.bypassDownloadRestriction) param.setResult("");
                            }
                        });
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> awemeAclClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.feed.model.AwemeACLShare", cl);
            if (awemeAclClass != null) {
                for (String mName : new String[]{"getDownloadGeneral", "getDownloadMaskPanel", "getDownloadSharePanel"}) {
                    try {
                        XposedHelpers.findAndHookMethod(awemeAclClass, mName, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                if (!ModuleConfig.bypassDownloadRestriction) return;
                                Object acl = param.getResult();
                                if (acl != null) {
                                    try { XposedHelpers.setIntField(acl, "code", 0); } catch (Throwable ignored) {}
                                    try { XposedHelpers.setIntField(acl, "showType", 2); } catch (Throwable ignored) {}
                                    try { XposedHelpers.setObjectField(acl, "toastMsg", ""); } catch (Throwable ignored) {}
                                }
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Reflection Cleaners & Helpers
    // ──────────────────────────────────────────────────────────────────────────

    public static void unlockDouyinAweme(Object aweme) {
        if (aweme == null || sUnlockedAwemes.contains(aweme)) return;
        if (sInUnlock.get()) return;
        sInUnlock.set(Boolean.TRUE);
        try {
            if (ModuleConfig.noWatermark) {
                try { XposedHelpers.setBooleanField(aweme, "downloadWithoutWatermark", true); } catch (Throwable ignored) {}
                try { XposedHelpers.setBooleanField(aweme, "darkWatermarkEffect", false); } catch (Throwable ignored) {}
            }
            if (ModuleConfig.bypassDownloadRestriction) {
                try { XposedHelpers.setBooleanField(aweme, "preventDownload", false); } catch (Throwable ignored) {}
                try {
                    Object status = XposedHelpers.getObjectField(aweme, "status");
                    if (status != null) {
                        try { XposedHelpers.setIntField(status, "o", 0); } catch (Throwable ignored) {}
                        try { XposedHelpers.setIntField(status, "downloadStatus", 0); } catch (Throwable ignored) {}
                        try { XposedHelpers.setBooleanField(status, "isAllowShare", true); } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {}
                try {
                    Object author = XposedHelpers.getObjectField(aweme, "author");
                    if (author != null) {
                        try { XposedHelpers.setIntField(author, "downloadSetting", 0); } catch (Throwable ignored) {}
                        try { XposedHelpers.setBooleanField(author, "preventDownload", false); } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {}
            }

            try {
                Object vc = XposedHelpers.getObjectField(aweme, "videoControl");
                if (vc != null) cleanVideoControlObject(vc);
            } catch (Throwable ignored) {}

            try {
                Object ac = XposedHelpers.getObjectField(aweme, "awemeControl");
                if (ac != null) cleanAwemeControlObject(ac);
            } catch (Throwable ignored) {}

            try {
                Object video = XposedHelpers.getObjectField(aweme, "video");
                if (video != null) cleanDouyinVideo(video);
            } catch (Throwable ignored) {}

            sUnlockedAwemes.add(aweme);
        } catch (Throwable t) {
            Log.d(TAG, "unlockDouyinAweme error: " + t.getMessage());
        } finally {
            sInUnlock.set(Boolean.FALSE);
        }
    }

    public static void cleanDouyinVideo(Object video) {
        if (video == null || !ModuleConfig.noWatermark || sCleanedVideos.contains(video)) return;
        try {
            Object cleanPlay = getCleanPlayAddr(video);
            if (cleanPlay != null) {
                for (String dlField : new String[]{
                        "v", "z", "A", "B", "D",
                        "downloadAddr", "newDownloadAddr", "downloadNoWatermarkAddr", "uiAlikeDownloadAddr"
                }) {
                    try { XposedHelpers.setObjectField(video, dlField, cleanPlay); } catch (Throwable ignored) {}
                }
            }
            for (String wmBool : new String[]{"w", "C", "hasWaterMark", "hasSuffixWaterMark"}) {
                try { XposedHelpers.setBooleanField(video, wmBool, false); } catch (Throwable ignored) {}
            }
            sCleanedVideos.add(video);
        } catch (Throwable t) {
            Log.d(TAG, "cleanDouyinVideo error: " + t.getMessage());
        }
    }

    private static void cleanVideoControlObject(Object vc) {
        if (vc == null) return;
        if (ModuleConfig.bypassDownloadRestriction) {
            try { XposedHelpers.setObjectField(vc, "allowDownload", Boolean.TRUE); } catch (Throwable ignored) {}
            try { XposedHelpers.setIntField(vc, "preventDownloadType", 0); } catch (Throwable ignored) {}
            try { XposedHelpers.setObjectField(vc, "shareGrayed", Boolean.FALSE); } catch (Throwable ignored) {}
            try { XposedHelpers.setObjectField(vc, "downloadIgnoreVisibility", Boolean.TRUE); } catch (Throwable ignored) {}
            try { XposedHelpers.setObjectField(vc, "shareIgnoreVisibility", Boolean.TRUE); } catch (Throwable ignored) {}
            try { XposedHelpers.setIntField(vc, "downloadSetting", 0); } catch (Throwable ignored) {}
            try { XposedHelpers.setObjectField(vc, "allowShare", Boolean.TRUE); } catch (Throwable ignored) {}
        }
        if (ModuleConfig.noWatermark) {
            try { XposedHelpers.setBooleanField(vc, "showWatermark", false); } catch (Throwable ignored) {}
        }
    }

    private static void cleanAwemeControlObject(Object ac) {
        if (ac == null) return;
        try { XposedHelpers.setBooleanField(ac, "a", true); } catch (Throwable ignored) {}
        try { XposedHelpers.setBooleanField(ac, "b", true); } catch (Throwable ignored) {}
        try { XposedHelpers.setBooleanField(ac, "d", false); } catch (Throwable ignored) {}
        try { XposedHelpers.setBooleanField(ac, "e", true); } catch (Throwable ignored) {}
        try { XposedHelpers.setBooleanField(ac, "canShare", true); } catch (Throwable ignored) {}
    }

    private static Object getCleanPlayAddr(Object video) {
        if (video == null) return null;
        Object playAddr = getFirstObjectField(video, "a", "d", "b", "T", "playAddr", "playAddrH264");
        if (playAddr == null) {
            for (String m : new String[]{"LJIILIIL", "LJIIL", "LJIIIIZZ", "LJIILJJIL", "getPlayAddr", "getProperPlayAddr"}) {
                try {
                    playAddr = XposedHelpers.callMethod(video, m);
                    if (playAddr != null) break;
                } catch (Throwable ignored) {}
            }
        }
        if (playAddr != null) {
            sLastPlayedPlayAddr = playAddr;
            cleanUrlModel(playAddr);
        }
        return playAddr;
    }

    private static Object getCleanPlayAddrFromAweme(Object aweme) {
        if (aweme == null) return null;
        Object video = getAwemeVideo(aweme);
        Object cleanPlay = getCleanPlayAddr(video);
        if (cleanPlay == null) {
            cleanPlay = sLastPlayedPlayAddr;
            if (cleanPlay != null) cleanUrlModel(cleanPlay);
        }
        return cleanPlay;
    }

    private static Object getAwemeVideo(Object aweme) {
        if (aweme == null) return null;
        Object video = null;
        try { video = XposedHelpers.getObjectField(aweme, "video"); } catch (Throwable ignored) {}
        if (video == null && !sInUnlock.get()) {
            try { video = XposedHelpers.callMethod(aweme, "getVideo"); } catch (Throwable ignored) {}
        }
        return video;
    }

    private static void cleanUrlModel(Object urlModel) {
        if (urlModel == null || sCleanedUrlModels.contains(urlModel)) return;
        try {
            for (String field : new String[]{"urlList", "downUrlList"}) {
                try {
                    Object listObj = XposedHelpers.getObjectField(urlModel, field);
                    if (listObj instanceof List) {
                        List<String> cleaned = cleanUrlStringList((List<?>) listObj);
                        if (cleaned != null) {
                            XposedHelpers.setObjectField(urlModel, field, cleaned);
                        }
                    }
                } catch (Throwable ignored) {}
            }
            sCleanedUrlModels.add(urlModel);
        } catch (Throwable ignored) {}
    }

    private static List<String> cleanUrlStringList(List<?> rawList) {
        if (rawList == null || rawList.isEmpty()) return null;
        List<String> cleanList = new ArrayList<>(rawList.size());
        boolean modified = false;
        for (Object item : rawList) {
            if (item instanceof String) {
                String orig = (String) item;
                String clean = UrlSanitizer.cleanDownloadUrl(orig);
                if (!clean.equals(orig)) modified = true;
                cleanList.add(clean);
            } else if (item != null) {
                cleanList.add(item.toString());
            }
        }
        return modified ? cleanList : null;
    }

    private static String getFirstUrlFromModel(Object urlModel) {
        if (urlModel == null) return null;
        try {
            Object listObj = getFirstObjectField(urlModel, "urlList", "downUrlList");
            if (!(listObj instanceof List)) {
                listObj = XposedHelpers.callMethod(urlModel, "getUrlList");
            }
            if (listObj instanceof List && !((List<?>) listObj).isEmpty()) {
                Object first = ((List<?>) listObj).get(0);
                if (first instanceof String) {
                    return UrlSanitizer.cleanDownloadUrl((String) first);
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean isDownloadAction(Object obj) {
        if (obj == null) return false;
        try {
            String key = (String) XposedHelpers.callMethod(obj, "key");
            if ("download".equals(key)) return true;
        } catch (Throwable ignored) {}
        String cls = obj.getClass().getName();
        return cls.endsWith("0SRh") || cls.endsWith("0xMa");
    }

    private static void notifyBuilderListener(Object listener, String outPath) {
        if (listener == null) return;
        try {
            Method onProgress = listener.getClass().getMethod("onProgress", int.class);
            onProgress.invoke(listener, 100);
        } catch (Throwable ignored) {}
        for (Method m : listener.getClass().getMethods()) {
            if ("onSuccess".equals(m.getName())) {
                try {
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 1 && pts[0] == String.class) {
                        m.invoke(listener, outPath);
                        return;
                    } else if (pts.length == 0) {
                        m.invoke(listener);
                        return;
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void notify5ArgCallback(Object callback) {
        if (callback == null) return;
        try {
            XposedHelpers.callMethod(callback, "LIZ", 0);
            return;
        } catch (Throwable ignored) {}
        for (Method m : callback.getClass().getMethods()) {
            if (m.getParameterTypes().length == 1 && m.getParameterTypes()[0] == int.class) {
                try {
                    m.invoke(callback, 0);
                    return;
                } catch (Throwable ignored) {}
            }
        }
    }

    private static String getFirstStringField(Object obj, String... names) {
        Object val = getFirstObjectField(obj, names);
        return (val instanceof String) ? (String) val : null;
    }

    private static Object getFirstObjectField(Object obj, String... names) {
        if (obj == null) return null;
        for (String name : names) {
            try {
                Object val = XposedHelpers.getObjectField(obj, name);
                if (val != null) return val;
            } catch (Throwable ignored) {}
        }
        return null;
    }
}
