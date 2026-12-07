package com.ash.tiktokregion.hooks.feed;

import android.util.Log;

import com.ash.tiktokregion.core.BaseHook;
import com.ash.tiktokregion.core.ModuleConfig;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Presentation-layer feed filtering hook for FullFeedFragmentPanel.
 * Strictly filters only the For You Page ("homepage_hot") recommendation feed,
 * guaranteeing 1:1 index alignment on profile grids, sound pages, and search.
 */
public class FeedFilterHook implements BaseHook {

    private static final String TAG = "TikTokFeedFilter";
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> sClassExistsCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public void hook(ClassLoader classLoader) {
        hookFeedItemList(classLoader);
        hookFeedFetchModel(classLoader);
        hookFullFeedPanel(classLoader);
        hookSearchFeeds(classLoader);
        hookAwemeModel(classLoader);
    }

    private static boolean hasBlockedCountries() {
        return ModuleConfig.blockCountries
                && ModuleConfig.blockedCountries != null
                && !ModuleConfig.blockedCountries.isEmpty();
    }

    private void hookFeedFetchModel(ClassLoader classLoader) {
        // v48.1.3 FeedFetchModel (X.05Xp.handleData(FeedItemList))
        Class<?> fetchModelClass = XposedHelpers.findClassIfExists("X.05Xp", classLoader);
        if (fetchModelClass == null) return;

        for (java.lang.reflect.Method m : fetchModelClass.getDeclaredMethods()) {
            if ("handleData".equals(m.getName()) && m.getParameterTypes().length == 1
                    && m.getParameterTypes()[0].getName().endsWith("FeedItemList")) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        Object fil = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        if (fil == null) return;

                        int origHasMore = 0;
                        try { origHasMore = XposedHelpers.getIntField(fil, "hasMore"); } catch (Throwable ignored) {}
                        param.setObjectExtra("origHasMore", origHasMore);

                        Object itemsObj = null;
                        try { itemsObj = XposedHelpers.getObjectField(fil, "items"); } catch (Throwable ignored) {}
                        if (!(itemsObj instanceof List)) return;

                        List<?> rawList = (List<?>) itemsObj;
                        if (rawList.isEmpty()) return;

                        boolean isProf = isProfileFeed(fil, null);
                        if (isProf && !hasBlockedCountries()) return;

                        List<Object> clean = filterList(rawList, fil);
                        if (clean.size() != rawList.size()) {
                            List<Object> mutableClean = new ArrayList<>(clean);
                            XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                            try { XposedHelpers.setBooleanField(fil, "hasAd", false); } catch (Throwable ignored) {}
                            try { XposedHelpers.setObjectField(fil, "preloadAds", null); } catch (Throwable ignored) {}
                            try { XposedHelpers.setObjectField(fil, "items", mutableClean); } catch (Throwable ignored) {}
                            param.setObjectExtra("filteredEmpty", mutableClean.isEmpty());
                            XposedBridge.log(TAG + ": FeedFetchModel.handleData filtered " + rawList.size() + " -> " + mutableClean.size() + " kept");
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object filteredEmpty = param.getObjectExtra("filteredEmpty");
                        if (!Boolean.TRUE.equals(filteredEmpty)) return;
                        Object origObj = param.getObjectExtra("origHasMore");
                        int origHasMore = origObj instanceof Integer ? (Integer) origObj : 0;
                        if (origHasMore <= 0) return;

                        // Keep mData.hasMore alive so Strict Force Region / Blocked Countries doesn't kill pagination
                        try {
                            Object mData = XposedHelpers.getObjectField(param.thisObject, "mData");
                            if (mData != null) {
                                XposedHelpers.setIntField(mData, "hasMore", origHasMore);
                            } else {
                                Object fil = param.args != null && param.args.length > 0 ? param.args[0] : null;
                                if (fil != null) {
                                    XposedHelpers.setObjectField(param.thisObject, "mData", fil);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                });
                XposedBridge.log(TAG + ": Hooked FeedFetchModel (X.05Xp.handleData)");
            }
        }
    }

    private void hookFeedItemList(ClassLoader classLoader) {
        String[] listClasses = {
                "com.ss.android.ugc.aweme.feed.model.FeedItemList",
                "com.ss.android.ugc.aweme.follow.presenter.FollowFeedList",
                "com.ss.android.ugc.aweme.detail.model.BatchDetailList",
                "com.ss.android.ugc.aweme.explore.data.ExploreAwemeList"
        };

        XC_MethodHook getListHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object feedItemList = param.thisObject;
                if (feedItemList == null) return;

                Object result = param.getResult();
                if (result instanceof List) {
                    List<?> list = (List<?>) result;
                    if (list.isEmpty()) return;
                    if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(list, "tiktok_enhancer_clean"))) {
                        return;
                    }

                    boolean isProf = isProfileFeed(feedItemList, list);
                    if (isProf && !hasBlockedCountries()) {
                        return;
                    }

                    List<Object> clean = filterList(list, feedItemList);
                    List<Object> mutableClean = new ArrayList<>(clean);
                    XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                    XposedHelpers.setAdditionalInstanceField(list, "tiktok_enhancer_clean", Boolean.TRUE);

                    if (mutableClean.size() != list.size()) {
                        try { XposedHelpers.setBooleanField(feedItemList, "hasAd", false); } catch (Throwable ignored) {}
                        try { XposedHelpers.setObjectField(feedItemList, "preloadAds", null); } catch (Throwable ignored) {}
                        try { XposedHelpers.setObjectField(feedItemList, "items", mutableClean); } catch (Throwable ignored) {}
                        param.setResult(mutableClean);
                    }
                }
            }
        };

        XC_MethodHook setListHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                    List<?> incoming = (List<?>) param.args[0];
                    if (incoming != null && !incoming.isEmpty()) {
                        if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(incoming, "tiktok_enhancer_clean"))) {
                            return;
                        }
                        boolean isProf = isProfileFeed(param.thisObject, incoming);
                        if (isProf && !hasBlockedCountries()) {
                            return;
                        }
                        List<Object> clean = filterList(incoming, param.thisObject);
                        List<Object> mutableClean = new ArrayList<>(clean);
                        XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                        XposedHelpers.setAdditionalInstanceField(incoming, "tiktok_enhancer_clean", Boolean.TRUE);
                        if (mutableClean.size() != incoming.size()) {
                            param.args[0] = mutableClean;
                        }
                    }
                }
            }
        };

        for (String clsName : listClasses) {
            try {
                Class<?> clazz = XposedHelpers.findClassIfExists(clsName, classLoader);
                if (clazz != null) {
                    try {
                        XposedHelpers.findAndHookMethod(clazz, "getItems", getListHook);
                    } catch (Throwable ignored) {}
                    try {
                        XposedHelpers.findAndHookMethod(clazz, "getAwemeList", getListHook);
                    } catch (Throwable ignored) {}
                    try {
                        XposedHelpers.findAndHookMethod(clazz, "setItems", List.class, setListHook);
                    } catch (Throwable ignored) {}
                    XposedBridge.log(TAG + ": Hooked " + clsName + " (getItems, getAwemeList, setItems)");
                }
            } catch (Throwable t) {
                Log.d(TAG, "Hook " + clsName + " failed: " + t.getMessage());
            }
        }
    }

    private void hookFullFeedPanel(ClassLoader classLoader) {
        final String panelClass = "com.ss.android.ugc.aweme.feed.panel.FullFeedFragmentPanel";
        final String recommendPanelClass = "com.ss.android.ugc.aweme.feed.panel.RecommendFeedFragmentPanel";
        final String detailPanelClass = "com.ss.android.ugc.aweme.detail.panel.DetailFragmentPanel";
        final String basePanelClass = "com.ss.android.ugc.aweme.feed.panel.BaseListFragmentPanel";

        XC_MethodHook feedListMethodHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                int listArgIdx = findFirstListArgIndex(param.args);
                if (listArgIdx < 0) return;

                List<?> list = (List<?>) param.args[listArgIdx];
                if (list.isEmpty()) return;
                if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(list, "tiktok_enhancer_clean"))) {
                    return;
                }

                boolean isFyp = isRecommendFeed(param.thisObject);
                boolean isProf = !isFyp && !isSearchContext(param.thisObject)
                        && (isProfileOrDetailContext(param.thisObject) || isSingleAuthorProfileFeed(list));
                boolean hasBlocked = hasBlockedCountries();

                if (!isFyp && !hasBlocked && !ModuleConfig.hideAds) return;

                List<Object> clean = filterList(list, param.thisObject);
                if (clean.size() != list.size()) {
                    List<Object> mutableClean = new ArrayList<>(clean);
                    XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                    // Sync caller's mutable list when safe (non-subList) so cumulative loadMore lists stay clean
                    if (list instanceof ArrayList) {
                        try {
                            @SuppressWarnings("unchecked")
                            List<Object> mut = (List<Object>) list;
                            mut.clear();
                            mut.addAll(mutableClean);
                            XposedHelpers.setAdditionalInstanceField(mut, "tiktok_enhancer_clean", Boolean.TRUE);
                        } catch (Throwable ignored) {
                            param.args[listArgIdx] = mutableClean;
                        }
                    } else {
                        param.args[listArgIdx] = mutableClean;
                    }
                    XposedBridge.log(TAG + ": feedListMethodHook (" + param.method.getName() + ") filtered " + list.size() + " -> " + mutableClean.size() + " kept (isFyp=" + isFyp + ", isProf=" + isProf + ")");
                } else {
                    XposedHelpers.setAdditionalInstanceField(list, "tiktok_enhancer_clean", Boolean.TRUE);
                }
            }
        };

        // Hook FullFeedFragmentPanel list pipeline
        String[] panelMethods = {"x", "Lk", "LLLFF", "rH", "nl", "LLLILZJ", "w", "y", "LLLLZIL", "zs", "ND", "h", "j"};
        List<String> hookedPanelMethods = new ArrayList<>();
        try {
            Class<?> panelClazz = XposedHelpers.findClassIfExists(panelClass, classLoader);
            if (panelClazz != null) {
                for (String mName : panelMethods) {
                    try {
                        XposedHelpers.findAndHookMethod(panelClazz, mName, List.class, boolean.class, feedListMethodHook);
                        hookedPanelMethods.add(mName);
                    } catch (Throwable ignored) {}
                }
            }
            XposedBridge.log(TAG + ": Hooked FullFeedFragmentPanel methods: " + hookedPanelMethods);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook FullFeedFragmentPanel failed: " + t.getMessage());
        }

        // Hook RecommendFeedFragmentPanel overrides & instant-feed dispatchers (LLLLZIL, R0, A, b2)
        try {
            Class<?> recPanelClazz = XposedHelpers.findClassIfExists(recommendPanelClass, classLoader);
            if (recPanelClazz != null) {
                for (String mName : new String[]{"LLLLZIL", "R0"}) {
                    try {
                        XposedBridge.hookAllMethods(recPanelClazz, mName, feedListMethodHook);
                    } catch (Throwable ignored) {}
                }
                try {
                    XposedHelpers.findAndHookMethod(recPanelClazz, "A", int.class, List.class, feedListMethodHook);
                } catch (Throwable ignored) {}
                for (java.lang.reflect.Method m : recPanelClazz.getDeclaredMethods()) {
                    if ("b2".equals(m.getName()) && m.getParameterTypes().length == 1) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                                Object holder = param.args != null && param.args.length > 0 ? param.args[0] : null;
                                if (holder == null) return;
                                for (String fieldName : new String[]{"LIZ", "LJFF"}) {
                                    try {
                                        Object val = XposedHelpers.getObjectField(holder, fieldName);
                                        if (val instanceof List && !((List<?>) val).isEmpty()) {
                                            List<?> raw = (List<?>) val;
                                            List<Object> clean = filterList(raw, param.thisObject);
                                            if (clean.size() != raw.size()) {
                                                List<Object> mutableClean = new ArrayList<>(clean);
                                                XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                                                XposedHelpers.setObjectField(holder, fieldName, mutableClean);
                                            }
                                        }
                                    } catch (Throwable ignored) {}
                                }
                            }
                        });
                    }
                }
                XposedBridge.log(TAG + ": Hooked RecommendFeedFragmentPanel methods (LLLLZIL, R0, A, b2)");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook RecommendFeedFragmentPanel failed: " + t.getMessage());
        }

        // Hook DetailFragmentPanel (search-to-video, explore-to-video, profile-to-video)
        try {
            Class<?> detailClazz = XposedHelpers.findClassIfExists(detailPanelClass, classLoader);
            if (detailClazz != null) {
                for (String mName : new String[]{"LLLLZIL", "zs", "Y"}) {
                    try {
                        XposedHelpers.findAndHookMethod(detailClazz, mName, List.class, boolean.class, feedListMethodHook);
                    } catch (Throwable ignored) {}
                }
                XposedBridge.log(TAG + ": Hooked DetailFragmentPanel (LLLLZIL, zs, Y)");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook DetailFragmentPanel failed: " + t.getMessage());
        }

        // Hook Feed Adapter (X.05V3: setData, LJJLL, LJJLIIIJLJLI, LJJLIIIJILLIZJL) as final boundary
        try {
            Class<?> adapterClazz = XposedHelpers.findClassIfExists("X.05V3", classLoader);
            if (adapterClazz != null) {
                XC_MethodHook adapterHook = new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        int listArgIdx = findFirstListArgIndex(param.args);
                        if (listArgIdx < 0) return;
                        List<?> list = (List<?>) param.args[listArgIdx];
                        if (list.isEmpty()) return;
                        if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(list, "tiktok_enhancer_clean"))) {
                            return;
                        }
                        Object pageParams = null;
                        try { pageParams = XposedHelpers.getObjectField(param.thisObject, "LLJJL"); } catch (Throwable ignored) {}
                        Object evalCtx = pageParams != null ? pageParams : param.thisObject;
                        boolean isFyp = isRecommendFeed(evalCtx);
                        boolean isProf = !isFyp && !isSearchContext(evalCtx) && isProfileOrDetailContext(evalCtx);
                        if (!isFyp && !hasBlockedCountries() && !ModuleConfig.hideAds) return;
                        if (isProf && !hasBlockedCountries()) return;

                        List<Object> clean = filterList(list, evalCtx);
                        if (clean.size() != list.size()) {
                            List<Object> mutableClean = new ArrayList<>(clean);
                            XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                            param.args[listArgIdx] = mutableClean;
                        }
                    }
                };
                for (String mName : new String[]{"setData", "LJJLL", "LJJLIIIJLJLI", "LJJLIIIJILLIZJL"}) {
                    XposedBridge.hookAllMethods(adapterClazz, mName, adapterHook);
                }
                XposedBridge.log(TAG + ": Hooked FeedAdapter (X.05V3)");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook X.05V3 failed: " + t.getMessage());
        }

        // Hook dynamic card insertion in BaseListFragmentPanel (LLJILJIL / v48.1.3: LLILII)
        try {
            Class<?> baseClass = XposedHelpers.findClassIfExists(basePanelClass, classLoader);
            if (baseClass != null) {
                for (java.lang.reflect.Method m : baseClass.getDeclaredMethods()) {
                    if (("LLJILJIL".equals(m.getName()) || "LLILII".equals(m.getName())) && m.getParameterTypes().length == 1) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                                if (!isRecommendFeed(param.thisObject)) return;

                                Object holder = param.args[0];
                                if (holder != null) {
                                    try {
                                        Object listObj = XposedHelpers.getObjectField(holder, "LIZ");
                                        if (listObj instanceof List) {
                                            List<?> list = (List<?>) listObj;
                                            List<Object> clean = filterList(list, param.thisObject);
                                            if (clean.size() != list.size()) {
                                                List<Object> mutableClean = new ArrayList<>(clean);
                                                XposedHelpers.setAdditionalInstanceField(mutableClean, "tiktok_enhancer_clean", Boolean.TRUE);
                                                XposedHelpers.setObjectField(holder, "LIZ", mutableClean);
                                            }
                                        }
                                    } catch (Throwable ignored) {}
                                }
                            }
                        });
                        XposedBridge.log(TAG + ": Hooked BaseListFragmentPanel.LLJILJIL(insertItemList)");
                        break;
                    }
                }
            } else {
                XposedBridge.log(TAG + ": BaseListFragmentPanel not found in classLoader");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook BaseListFragmentPanel.LLJILJIL failed: " + t.getMessage());
        }
    }

    private static int findFirstListArgIndex(Object[] args) {
        if (args == null) return -1;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof List) return i;
        }
        return -1;
    }

    private void hookSearchFeeds(ClassLoader classLoader) {
        // 1. Base search model (X.0GG1): covers Top (0GSC), Videos (1Ota), 0MYq, etc.
        Class<?> searchBaseModel = XposedHelpers.findClassIfExists("X.0GG1", classLoader);
        if (searchBaseModel != null) {
            XC_MethodHook searchModelListHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                        List<?> raw = (List<?>) param.args[0];
                        if (raw != null && !raw.isEmpty()) {
                            List<Object> clean = filterSearchList(raw);
                            if (clean.size() != raw.size()) {
                                param.args[0] = clean;
                                XposedBridge.log(TAG + ": Search model." + param.method.getName() + " filtered " + raw.size() + " -> " + clean.size());
                            }
                        }
                    }
                }
            };
            try { XposedHelpers.findAndHookMethod(searchBaseModel, "LJIIL", List.class, searchModelListHook); } catch (Throwable ignored) {}
            try { XposedHelpers.findAndHookMethod(searchBaseModel, "LJJ", List.class, searchModelListHook); } catch (Throwable ignored) {}
            try {
                XposedHelpers.findAndHookMethod(searchBaseModel, "getItems", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object res = param.getResult();
                        if (res instanceof List && !((List<?>) res).isEmpty()) {
                            List<?> raw = (List<?>) res;
                            List<Object> clean = filterSearchList(raw);
                            if (clean.size() != raw.size()) {
                                param.setResult(clean);
                            }
                        }
                    }
                });
            } catch (Throwable ignored) {}
            XposedBridge.log(TAG + ": Hooked Search base model (X.0GG1)");
        }

        // 2. Top search model (X.0GSC.handleData(SearchMixFeedList))
        Class<?> searchTopModel = XposedHelpers.findClassIfExists("X.0GSC", classLoader);
        if (searchTopModel != null) {
            for (java.lang.reflect.Method m : searchTopModel.getDeclaredMethods()) {
                if ("handleData".equals(m.getName()) && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0].getName().endsWith("SearchMixFeedList")) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            Object mixList = param.args != null && param.args.length > 0 ? param.args[0] : null;
                            if (mixList == null) return;
                            try {
                                Object items = XposedHelpers.getObjectField(mixList, "mItems");
                                if (items instanceof List && !((List<?>) items).isEmpty()) {
                                    List<?> raw = (List<?>) items;
                                    List<Object> clean = filterSearchList(raw);
                                    if (clean.size() != raw.size()) {
                                        XposedHelpers.setObjectField(mixList, "mItems", clean);
                                        XposedBridge.log(TAG + ": SearchMixFeedList filtered " + raw.size() + " -> " + clean.size());
                                    }
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                }
            }
        }

        // 3. Video search model (X.1Ota.handleData(SearchMix)) & SearchMix.getAwemeList()
        Class<?> searchMixClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.search.pages.result.topsearch.core.model.SearchMix", classLoader);
        if (searchMixClass != null) {
            try {
                XposedHelpers.findAndHookMethod(searchMixClass, "getAwemeList", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object res = param.getResult();
                        if (res instanceof List && !((List<?>) res).isEmpty()) {
                            List<?> raw = (List<?>) res;
                            List<Object> clean = filterSearchList(raw);
                            if (clean.size() != raw.size()) {
                                param.setResult(clean);
                            }
                        }
                    }
                });
                XposedBridge.log(TAG + ": Hooked SearchMix.getAwemeList()");
            } catch (Throwable ignored) {}
        }

        Class<?> searchVideoModel = XposedHelpers.findClassIfExists("X.1Ota", classLoader);
        if (searchVideoModel != null) {
            for (java.lang.reflect.Method m : searchVideoModel.getDeclaredMethods()) {
                if ("handleData".equals(m.getName()) && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0].getName().endsWith("SearchMix")) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            Object searchMix = param.args != null && param.args.length > 0 ? param.args[0] : null;
                            if (searchMix == null) return;
                            filterFieldAwemeList(searchMix, "awemeList");
                            try {
                                Object structs = XposedHelpers.getObjectField(searchMix, "searchItemList");
                                if (structs instanceof List && !((List<?>) structs).isEmpty()) {
                                    List<?> raw = (List<?>) structs;
                                    List<Object> clean = filterSearchList(raw);
                                    if (clean.size() != raw.size()) {
                                        XposedHelpers.setObjectField(searchMix, "searchItemList", clean);
                                    }
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                }
            }
        }

        // 4. User search list (SearchUserList)
        Class<?> searchUserListClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.discover.model.SearchUserList", classLoader);
        if (searchUserListClass != null) {
            try {
                XposedHelpers.findAndHookMethod(searchUserListClass, "getUserList", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object res = param.getResult();
                        if (res instanceof List && !((List<?>) res).isEmpty()) {
                            List<?> raw = (List<?>) res;
                            List<Object> clean = filterSearchList(raw);
                            if (clean.size() != raw.size()) {
                                try { XposedHelpers.setObjectField(param.thisObject, "userList", clean); } catch (Throwable ignored) {}
                                param.setResult(clean);
                            }
                        }
                    }
                });
                XposedHelpers.findAndHookMethod(searchUserListClass, "setUserList", List.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                            List<?> raw = (List<?>) param.args[0];
                            if (!raw.isEmpty()) {
                                param.args[0] = filterSearchList(raw);
                            }
                        }
                    }
                });
                XposedBridge.log(TAG + ": Hooked SearchUserList");
            } catch (Throwable ignored) {}
        }

        // 5. Search RecyclerView BaseAdapter (X.0EeI)
        Class<?> baseAdapterClass = XposedHelpers.findClassIfExists("X.0EeI", classLoader);
        if (baseAdapterClass != null) {
            XC_MethodHook adapterHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    int idx = findFirstListArgIndex(param.args);
                    if (idx < 0) return;
                    List<?> raw = (List<?>) param.args[idx];
                    if (raw.isEmpty()) return;
                    if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(raw, "tiktok_enhancer_search_clean"))) {
                        return;
                    }
                    List<Object> clean = filterSearchList(raw);
                    XposedHelpers.setAdditionalInstanceField(clean, "tiktok_enhancer_search_clean", Boolean.TRUE);
                    if (clean.size() != raw.size()) {
                        param.args[idx] = clean;
                        XposedBridge.log(TAG + ": Search BaseAdapter." + param.method.getName() + " filtered " + raw.size() + " -> " + clean.size());
                    }
                }
            };
            for (String mName : new String[]{"setData", "addData", "setDataAfterLoadMore", "setDataAfterLoadLatest", "justSetData"}) {
                try { XposedBridge.hookAllMethods(baseAdapterClass, mName, adapterHook); } catch (Throwable ignored) {}
            }
            XposedBridge.log(TAG + ": Hooked Search BaseAdapter (X.0EeI)");
        }
    }

    private List<Object> filterSearchList(List<?> sourceList) {
        if (sourceList == null || sourceList.isEmpty()) return new ArrayList<>();
        if (!hasBlockedCountries() && !ModuleConfig.hideAds) {
            return new ArrayList<>(sourceList);
        }
        List<Object> kept = new ArrayList<>(sourceList.size());
        for (Object item : sourceList) {
            if (item == null) continue;
            if (!shouldDiscardSearchElement(item)) {
                kept.add(item);
            }
        }
        return kept;
    }

    private boolean shouldDiscardSearchElement(Object item) {
        String clsName = item.getClass().getName();
        if (clsName.endsWith(".Aweme")) {
            return AwemeEvaluator.evaluate(item, false, false, false) != AwemeEvaluator.DECISION_KEEP;
        }
        if (clsName.endsWith(".SearchUser")) {
            try {
                Object u = XposedHelpers.getObjectField(item, "user");
                if (AwemeEvaluator.isBlockedUser(u)) return true;
                filterFieldAwemeList(item, "awemeCards");
            } catch (Throwable ignored) {}
            return false;
        }
        if (clsName.endsWith(".SearchMixFeed") || clsName.endsWith(".SearchItemStruct")) {
            try {
                Object aweme = XposedHelpers.getObjectField(item, "aweme");
                if (aweme != null && AwemeEvaluator.evaluate(aweme, false, false, false) != AwemeEvaluator.DECISION_KEEP) {
                    return true;
                }
                Object pool = null;
                try { pool = XposedHelpers.getObjectField(item, "awemePoolAwemeList"); } catch (Throwable ignored) {}
                int poolBefore = (pool instanceof List) ? ((List<?>) pool).size() : 0;
                int poolAfter = filterFieldAwemeList(item, "awemePoolAwemeList");

                Object usersObj = null;
                try { usersObj = XposedHelpers.getObjectField(item, "users"); } catch (Throwable ignored) {}
                int usersBefore = (usersObj instanceof List) ? ((List<?>) usersObj).size() : 0;
                int usersAfter = 0;
                if (usersObj instanceof List && !((List<?>) usersObj).isEmpty()) {
                    List<Object> cleanUsers = filterSearchList((List<?>) usersObj);
                    usersAfter = cleanUsers.size();
                    if (usersAfter != usersBefore) {
                        try { XposedHelpers.setObjectField(item, "users", cleanUsers); } catch (Throwable ignored) {}
                    }
                }

                // Filter embedded DynamicPatch / AggregatedVideo Aweme lists if present
                try {
                    Object dp = XposedHelpers.getObjectField(item, "dynamicPatch");
                    if (dp != null) filterFieldAwemeList(dp, "awemeList");
                } catch (Throwable ignored) {}
                try {
                    Object agg = XposedHelpers.getObjectField(item, "aggregatedVideo");
                    if (agg != null) filterFieldAwemeList(agg, "awemeList");
                } catch (Throwable ignored) {}

                if (aweme == null && ((poolBefore > 0 && poolAfter == 0) || (usersBefore > 0 && usersAfter == 0))) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private int filterFieldAwemeList(Object owner, String fieldName) {
        if (owner == null) return 0;
        try {
            Object val = XposedHelpers.getObjectField(owner, fieldName);
            if (val instanceof List) {
                List<?> raw = (List<?>) val;
                if (raw.isEmpty()) return 0;
                List<Object> clean = filterSearchList(raw);
                if (clean.size() != raw.size()) {
                    XposedHelpers.setObjectField(owner, fieldName, clean);
                }
                return clean.size();
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private List<Object> filterList(List<?> sourceList, Object context) {
        if (sourceList == null || sourceList.isEmpty()) {
            return new ArrayList<>();
        }

        boolean isFyp = isRecommendFeed(context);
        boolean isProfile = !isFyp && !isSearchContext(context)
                && (isProfileOrDetailContext(context) || isSingleAuthorProfileFeed(sourceList));
        if (isProfile && !hasBlockedCountries()) {
            @SuppressWarnings("unchecked")
            List<Object> raw = (List<Object>) sourceList;
            return raw;
        }

        boolean isColdStart = isColdStartFeed(context);

        List<Object> kept = new ArrayList<>(sourceList.size());

        for (Object item : sourceList) {
            if (item == null) continue;
            int decision = AwemeEvaluator.evaluate(item, isFyp, isColdStart, isProfile);
            String desc = "";
            try { Object d = XposedHelpers.callMethod(item, "getDesc"); if (d != null) desc = d.toString(); } catch (Throwable ignored) {}
            String author = "";
            try { Object a = XposedHelpers.callMethod(item, "getAuthor"); if (a != null) { Object n = XposedHelpers.callMethod(a, "getNickname"); if (n != null) author = n.toString(); } } catch (Throwable ignored) {}
            XposedBridge.log(TAG + ": evaluate item [" + author + " | " + desc + "] -> decision=" + decision + (isProfile ? " (profile)" : ""));
            if (decision == AwemeEvaluator.DECISION_KEEP) {
                kept.add(item);
            }
        }

        // Buffer starvation protection for Smart Force Region mode ONLY (never when Strict Force Region is active)
        int minHealthy = Math.min(sourceList.size(), 6);
        boolean smart = !ModuleConfig.strictForceRegion && ModuleConfig.forceRegion && isFyp;

        if (smart && kept.size() < minHealthy && !sourceList.isEmpty()) {
            for (Object item : sourceList) {
                if (item != null && !kept.contains(item)) {
                    boolean isAd = AwemeEvaluator.isAdAweme(item);
                    boolean isBlockedCountry = hasBlockedCountries()
                            && AwemeEvaluator.isBlockedCountry(item, ModuleConfig.blockedCountries);
                    boolean isBlockedSong = hasBlockedCountries()
                            && ModuleConfig.blockCountrySongs
                            && AwemeEvaluator.isBlockedSong(item, ModuleConfig.blockedCountries);

                    if (!isAd && !isBlockedCountry && !isBlockedSong) {
                        kept.add(item);
                        if (kept.size() >= minHealthy) break;
                    }
                }
            }
        }

        return kept;
    }

    public static boolean isProfileFeed(Object feedItemList, List<?> list) {
        if (feedItemList != null) {
            try {
                Object uid = XposedHelpers.getObjectField(feedItemList, "dataUserId");
                if (uid instanceof String && !((String) uid).trim().isEmpty()) return true;
            } catch (Throwable ignored) {}
            try {
                Object ft = XposedHelpers.getObjectField(feedItemList, "fetchType");
                if (ft instanceof Number && ((Number) ft).intValue() == 24) return true;
            } catch (Throwable ignored) {}
            if (isProfileOrDetailContext(feedItemList)) return true;
        }
        if (list != null && isSingleAuthorProfileFeed(list)) return true;
        return false;
    }

    public static boolean isRecommendFeed(Object context) {
        if (context == null) return false;
        String eventType = extractEventType(context);
        if (eventType != null) {
            return "homepage_hot".equals(eventType);
        }
        if (isSearchContext(context) || isProfileOrDetailContext(context)) return false;

        String className = context.getClass().getName();
        if (className.contains("FeedItemList")) {
            return !isProfileFeed(context, null);
        }
        if (className.contains("RecommendFeedFragmentPanel") || className.contains("FullFeedFragmentPanel")) {
            return true;
        }
        return false;
    }

    private static String extractEventType(Object context) {
        if (context == null) return null;
        try {
            Object ev = XposedHelpers.callMethod(context, "getEventType");
            if (ev instanceof String && !((String) ev).isEmpty()) return (String) ev;
        } catch (Throwable ignored) {}
        try {
            Object param = XposedHelpers.callMethod(context, "getParam");
            if (param != null) {
                Object ev = XposedHelpers.callMethod(param, "getEventType");
                if (ev instanceof String && !((String) ev).isEmpty()) return (String) ev;
            }
        } catch (Throwable ignored) {}
        try {
            Object param = XposedHelpers.getObjectField(context, "mParam");
            if (param != null) {
                Object ev = XposedHelpers.getObjectField(param, "eventType");
                if (ev instanceof String && !((String) ev).isEmpty()) return (String) ev;
            }
        } catch (Throwable ignored) {}
        try {
            Object ev = XposedHelpers.getObjectField(context, "eventType");
            if (ev instanceof String && !((String) ev).isEmpty()) return (String) ev;
        } catch (Throwable ignored) {}
        return null;
    }

    public static boolean isSearchContext(Object contextObj) {
        if (contextObj == null) return false;
        String ev = extractEventType(contextObj);
        if (ev != null && (ev.contains("search") || "general_search".equals(ev))) {
            return true;
        }
        String className = contextObj.getClass().getName();
        return className.contains("Search");
    }

    public static boolean isProfileOrDetailContext(Object contextObj) {
        if (contextObj == null) return false;
        String ev = extractEventType(contextObj);
        if (ev != null) {
            if ("homepage_hot".equals(ev) || ev.contains("search")) {
                return false;
            }
            if ("others_homepage".equals(ev) || "personal_homepage".equals(ev)) {
                return true;
            }
        }
        String className = contextObj.getClass().getName();
        if (className.contains("Profile")
                || className.contains("User")
                || className.contains("AwemeList")
                || className.contains("Favorite")
                || className.contains("Bookmark")) {
            return true;
        }
        try {
            Object uid = XposedHelpers.callMethod(contextObj, "getDataUserId");
            if (uid instanceof String && !((String) uid).trim().isEmpty()) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object uid = XposedHelpers.getObjectField(contextObj, "dataUserId");
            if (uid instanceof String && !((String) uid).trim().isEmpty()) {
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean isSingleAuthorProfileFeed(List<?> items) {
        if (items == null || items.size() < 2) return false;
        String firstUid = null;
        int checked = 0;
        for (Object aweme : items) {
            if (aweme == null) continue;
            try {
                Object author = XposedHelpers.callMethod(aweme, "getAuthor");
                if (author == null) author = XposedHelpers.getObjectField(aweme, "author");
                if (author == null) continue;
                Object uidObj = XposedHelpers.callMethod(author, "getUid");
                if (uidObj == null) uidObj = XposedHelpers.getObjectField(author, "uid");
                if (uidObj instanceof String) {
                    String uid = (String) uidObj;
                    if (uid.isEmpty()) continue;
                    if (firstUid == null) {
                        firstUid = uid;
                    } else if (!firstUid.equals(uid)) {
                        return false;
                    }
                    checked++;
                    if (checked >= 3) break;
                }
            } catch (Throwable ignored) {}
        }
        return checked >= 2;
    }

    private boolean isColdStartFeed(Object context) {
        if (context == null) return false;
        try {
            if (!isRecommendFeed(context)) return false;

            Object ft = XposedHelpers.getObjectField(context, "fetchType");
            if (ft instanceof Number && ((Number) ft).intValue() == 0) {
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void hookAwemeModel(ClassLoader classLoader) {
        final String awemeClass = "com.ss.android.ugc.aweme.feed.model.Aweme";
        Class<?> awemeClazz = XposedHelpers.findClassIfExists(awemeClass, classLoader);
        if (awemeClazz == null) {
            XposedBridge.log(TAG + ": Aweme class not found in classLoader");
            return;
        }

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "isAd", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(false);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook Aweme.isAd failed: " + t.getMessage());
        }

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "getAwemeRawAd", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook Aweme.getAwemeRawAd failed: " + t.getMessage());
        }

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "getMusicPromoTagInfo", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(null);
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked Aweme.getMusicPromoTagInfo()");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook Aweme.getMusicPromoTagInfo failed: " + t.getMessage());
        }

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "isWithPromotionalMusic", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(false);
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked Aweme.isWithPromotionalMusic()");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook Aweme.isWithPromotionalMusic failed: " + t.getMessage());
        }

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "getWithPromotionalMusic$common_model_release", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(false);
                    }
                }
            });
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(awemeClazz, "getMusicPromoId", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModuleConfig.hideAds) {
                        param.setResult(null);
                    }
                }
            });
            XposedBridge.log(TAG + ": Hooked Aweme.getMusicPromoId()");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook Aweme.getMusicPromoId failed: " + t.getMessage());
        }

        // Hook MusicPromoTagInfo constructors so Promoted Music badges never render even across version renames
        try {
            Class<?> tagClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.music.model.MusicPromoTagInfo", classLoader);
            if (tagClass != null) {
                XposedBridge.hookAllConstructors(tagClass, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object self = param.thisObject;
                        if (self == null) return;
                        try {
                            Object txt = XposedHelpers.getObjectField(self, "text");
                            if (txt instanceof String && !((String) txt).trim().isEmpty()) {
                                XposedHelpers.setAdditionalInstanceField(self, "tiktok_enhancer_is_promo_music", Boolean.TRUE);
                                if (ModuleConfig.hideAds) {
                                    XposedHelpers.setObjectField(self, "text", null);
                                    XposedHelpers.setObjectField(self, "schemaUrl", null);
                                    XposedHelpers.setObjectField(self, "showMusicTitle", Boolean.FALSE);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                });
                XposedBridge.log(TAG + ": Hooked MusicPromoTagInfo constructors");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook MusicPromoTagInfo failed: " + t.getMessage());
        }

        // Hook Music promo tags
        try {
            Class<?> musicClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.music.model.Music", classLoader);
            if (musicClass != null) {
                try {
                    XposedHelpers.findAndHookMethod(musicClass, "getPromotionTag", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            if (ModuleConfig.hideAds) {
                                param.setResult(null);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(musicClass, "getPromoId", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            if (ModuleConfig.hideAds) {
                                param.setResult(null);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}

        // Hook VideoMusicTitleAssem.os / pu(Aweme) to suppress Promoted Music UI badge entirely
        try {
            Class<?> assemClass = XposedHelpers.findClassIfExists("com.ss.android.ugc.aweme.feed.assem.music.VideoMusicTitleAssem", classLoader);
            if (assemClass != null) {
                for (String methodName : new String[]{"os", "pu"}) {
                    try {
                        XposedHelpers.findAndHookMethod(assemClass, methodName, awemeClazz, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                                if (ModuleConfig.hideAds) {
                                    param.setResult(false);
                                }
                            }
                        });
                        XposedBridge.log(TAG + ": Hooked VideoMusicTitleAssem." + methodName + " to suppress Promoted Music badge");
                    } catch (Throwable ignored) {}
                }
            } else {
                XposedBridge.log(TAG + ": VideoMusicTitleAssem not found in initial classLoader");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Hook VideoMusicTitleAssem failed: " + t.getMessage());
        }
    }
}
