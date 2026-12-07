package com.ash.tiktokregion.hooks.feed;

import com.ash.tiktokregion.core.ModuleConfig;
import com.ash.tiktokregion.hooks.media.StoryDownloadHook;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Pure-Java, zero-JNI Aweme feed evaluator.
 * Evaluates videos for ads, blocked countries, blocked country songs, region enforcement, and HD status.
 */
public final class AwemeEvaluator {

    public static final int DECISION_KEEP = 0;
    public static final int DECISION_DISCARD_AD = 1;
    public static final int DECISION_DISCARD_BLOCKED_COUNTRY = 2;
    public static final int DECISION_DISCARD_WRONG_REGION = 3;
    public static final int DECISION_DISCARD_NON_HD = 4;
    public static final int DECISION_DISCARD_BLOCKED_SONG = 5;

    private static volatile BlockedMatcher sCachedMatcher = null;

    private AwemeEvaluator() {}

    public static int evaluate(Object aweme, boolean isFyp, boolean isColdStart) {
        return evaluate(aweme, isFyp, isColdStart, false);
    }

    public static int evaluate(Object aweme, boolean isFyp, boolean isColdStart, boolean isProfile) {
        if (aweme == null) {
            return DECISION_KEEP;
        }

        // 1. Check Ad / Commercial (hard discard on feeds, NEVER drop creator's own profile posts)
        if (!isProfile && ModuleConfig.hideAds && isAdAweme(aweme)) {
            return DECISION_DISCARD_AD;
        }

        // 2. Check Blocked Countries & Blocked Songs (hard blacklist everywhere)
        boolean hasBlockedCountries = ModuleConfig.blockCountries
                && ModuleConfig.blockedCountries != null
                && !ModuleConfig.blockedCountries.isEmpty();

        if (hasBlockedCountries) {
            if (isBlockedCountry(aweme, ModuleConfig.blockedCountries)) {
                return DECISION_DISCARD_BLOCKED_COUNTRY;
            }
            if (ModuleConfig.blockCountrySongs && isBlockedSong(aweme, ModuleConfig.blockedCountries)) {
                return DECISION_DISCARD_BLOCKED_SONG;
            }
        }

        // 3. Preserve Story Awemes so user profile story viewing works; in FYP strict force region mode, still enforce region
        if ((isProfile || !ModuleConfig.strictForceRegion) && StoryDownloadHook.isStoryAweme(aweme)) {
            return DECISION_KEEP;
        }

        // 4. Check Force Region (Strict vs Smart) - ONLY applies to FYP recommendation feed!
        if (isFyp && !isProfile) {
            boolean strict = ModuleConfig.strictForceRegion;
            boolean smart = !isColdStart && !ModuleConfig.strictForceRegion && ModuleConfig.forceRegion;
            if (strict || smart) {
                if (shouldFilterForRegion(aweme, ModuleConfig.countryIso, strict)) {
                    return DECISION_DISCARD_WRONG_REGION;
                }
            }

            // 5. Check Non-HD Filtering - ONLY applies to FYP recommendation feed!
            if (!isColdStart && ModuleConfig.filterNonHd) {
                if (isNonHdVideo(aweme)) {
                    return DECISION_DISCARD_NON_HD;
                }
            }
        }

        return DECISION_KEEP;
    }

    private static final java.util.regex.Pattern AD_HASHTAG_PATTERN = java.util.regex.Pattern.compile("(?i)#(?:(?:[a-z0-9_]+_)?ad\\b|(?:[a-z0-9_]+_)?(?:partner|brand|collab|ambassador|shein|temu|edikted|cider|aliexpress|amazon|target|walmart)ad\\b)");
    private static final java.util.regex.Pattern PROMO_CODE_PATTERN = java.util.regex.Pattern.compile("(?i)(use\\s+(code|“|\"|')|code\\s*:\\s*|discount\\s*code|promo\\s*code|coupon\\s*code|%\\s*off|\\$\\$\\s*off)");

    public static boolean isSponsoredOrAdText(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);

        // Hashtags: #...ad (e.g. #ad, #ediktedad, #sheinad, #temuad, etc.)
        if (AD_HASHTAG_PATTERN.matcher(text).find()) return true;
        if (lower.contains("#sponsored") || lower.contains("#paidpartnership")
                || lower.contains("#brandpartner") || lower.contains("#brandambassador")
                || lower.contains("#freegift") || lower.contains("#gifted")
                || lower.contains("#collab") || lower.contains("#sponsorship")
                || lower.contains("#tiktokshop") || lower.contains("#tiktokmademebuyit")
                || lower.contains("#ad ") || lower.contains("#ad\n") || lower.endsWith("#ad")) {
            return true;
        }

        // Promo/Discount codes
        if (PROMO_CODE_PATTERN.matcher(text).find()) return true;

        return false;
    }

    public static boolean isAdAweme(Object aweme) {
        String reason = getAdReason(aweme);
        if (reason != null) {
            String desc = "";
            try {
                Object d = XposedHelpers.getObjectField(aweme, "desc");
                if (d == null) d = XposedHelpers.callMethod(aweme, "getDesc");
                if (d != null) desc = d.toString();
                if (desc.length() > 40) desc = desc.substring(0, 40);
            } catch (Throwable ignored) {}
            XposedBridge.log("TikTokFeedFilter: isAdAweme=true reason=" + reason + " desc=[" + desc + "]");
            return true;
        }
        return false;
    }

    public static String getAdReason(Object aweme) {
        if (aweme == null) return null;

        try {
            Object isAd = XposedHelpers.callMethod(aweme, "isAd");
            if (isTruthy(isAd)) return "isAd_method";
        } catch (Throwable ignored) {}

        try {
            Object isAdField = XposedHelpers.getObjectField(aweme, "isAd");
            if (isTruthy(isAdField)) return "isAd_field";
        } catch (Throwable ignored) {}

        try {
            Object isAdPriv = XposedHelpers.getObjectField(aweme, "_isAd");
            if (isTruthy(isAdPriv)) return "_isAd_field";
        } catch (Throwable ignored) {}

        try {
            Object rawAd = XposedHelpers.callMethod(aweme, "getAwemeRawAd");
            if (rawAd != null) return "awemeRawAd_method";
        } catch (Throwable ignored) {}

        try {
            Object rawAdField = XposedHelpers.getObjectField(aweme, "awemeRawAd");
            if (rawAdField != null) return "awemeRawAd_field";
        } catch (Throwable ignored) {}

        try {
            Object type = XposedHelpers.callMethod(aweme, "getAwemeType");
            if (type instanceof Number) {
                int t = ((Number) type).intValue();
                if (t == 2 || t == 101 || t == 34 || t == 35) return "awemeType=" + t;
            }
        } catch (Throwable ignored) {}

        try {
            Object isSoftAd = XposedHelpers.callMethod(aweme, "isSoftAd");
            if (isTruthy(isSoftAd)) return "isSoftAd_method";
        } catch (Throwable ignored) {}

        try {
            Object isSoftAdField = XposedHelpers.getObjectField(aweme, "_isSoftAd");
            if (isTruthy(isSoftAdField)) return "_isSoftAd_field";
        } catch (Throwable ignored) {}

        try {
            Object isPaid = XposedHelpers.callMethod(aweme, "isPaidContent");
            if (isTruthy(isPaid)) return "isPaidContent";
        } catch (Throwable ignored) {}

        try {
            Object linkAd = XposedHelpers.getObjectField(aweme, "linkAdData");
            if (linkAd == null) linkAd = XposedHelpers.callMethod(aweme, "getLinkAdData");
            if (linkAd != null) {
                Object btnText = XposedHelpers.getObjectField(linkAd, "buttonText");
                if (btnText instanceof String && !((String) btnText).trim().isEmpty()) return "linkAd_btn=" + btnText;
                Object webUrl = XposedHelpers.getObjectField(linkAd, "webUrl");
                if (webUrl instanceof String && !((String) webUrl).trim().isEmpty()) return "linkAd_url=" + webUrl;
            }
        } catch (Throwable ignored) {}

        try {
            Object promoteModel = XposedHelpers.getObjectField(aweme, "promoteModel");
            if (promoteModel == null) promoteModel = XposedHelpers.callMethod(aweme, "getPromoteModel");
            if (promoteModel != null) {
                Object isPromoAdLabel = XposedHelpers.getObjectField(promoteModel, "isPromoteAdLabel");
                if (isTruthy(isPromoAdLabel)) return "promoteModel_isPromoteAdLabel";
            }
        } catch (Throwable ignored) {}

        try {
            Object commVideo = XposedHelpers.callMethod(aweme, "getCommercialVideoInfo");
            if (commVideo == null) commVideo = XposedHelpers.getObjectField(aweme, "commercialVideoInfo");
            if (commVideo != null) {
                Object ibeInfos = XposedHelpers.getObjectField(commVideo, "ibeInfos");
                if (ibeInfos instanceof List && !((List<?>) ibeInfos).isEmpty()) return "ibeInfos";
                Object ibeMeta = XposedHelpers.getObjectField(commVideo, "ibeMetaInfo");
                if (ibeMeta instanceof String && !((String) ibeMeta).trim().isEmpty()) return "ibeMetaInfo=" + ibeMeta;
            }
        } catch (Throwable ignored) {}

        try {
            Object commSticker = XposedHelpers.callMethod(aweme, "getCommerceStickerInfo");
            if (commSticker == null) commSticker = XposedHelpers.getObjectField(aweme, "commerceStickerInfo");
            if (commSticker != null) {
                Object openUrl = XposedHelpers.getObjectField(commSticker, "openUrl");
                if (openUrl instanceof String && !((String) openUrl).trim().isEmpty()) return "commSticker_openUrl=" + openUrl;
                Object letters = XposedHelpers.getObjectField(commSticker, "letters");
                if (letters instanceof String && !((String) letters).trim().isEmpty()) return "commSticker_letters=" + letters;
            }
        } catch (Throwable ignored) {}

        try {
            Object brandAccounts = XposedHelpers.callMethod(aweme, "getBrandContentAccounts");
            if (brandAccounts == null) brandAccounts = XposedHelpers.getObjectField(aweme, "brandContentAccounts");
            if (brandAccounts instanceof List && !((List<?>) brandAccounts).isEmpty()) return "brandContentAccounts";
        } catch (Throwable ignored) {}

        try {
            Object fakeUser = XposedHelpers.callMethod(aweme, "withFakeUser");
            if (isTruthy(fakeUser)) return "withFakeUser";
        } catch (Throwable ignored) {}

        try {
            Object promoMusic = XposedHelpers.callMethod(aweme, "isWithPromotionalMusic");
            if (isTruthy(promoMusic)) return "isWithPromotionalMusic";
        } catch (Throwable ignored) {}

        if (isPromotedMusic(aweme)) return "isPromotedMusic";

        try {
            Object isLiveAd = XposedHelpers.callMethod(aweme, "isLiveAd");
            if (isTruthy(isLiveAd)) return "isLiveAd";
        } catch (Throwable ignored) {}

        // Sponsored / Promotional Captions & Hashtags (e.g. #ediktedad, discount codes)
        try {
            Object desc = XposedHelpers.callMethod(aweme, "getDesc");
            if (desc == null) desc = XposedHelpers.getObjectField(aweme, "desc");
            if (desc instanceof String && isSponsoredOrAdText((String) desc)) {
                return "desc_sponsored";
            }
        } catch (Throwable ignored) {}

        // Upload misc / metadata indicators
        try {
            Object uploadMisc = XposedHelpers.callMethod(aweme, "getUploadMiscInfoStructStr");
            if (uploadMisc == null) uploadMisc = XposedHelpers.getObjectField(aweme, "uploadMiscInfoStructStr");
            if (uploadMisc instanceof String) {
                String s = ((String) uploadMisc).toLowerCase(Locale.ROOT);
                if (s.contains("\"is_promoted\":true") || s.contains("\"is_ad\":true")
                        || s.contains("\"has_ad\":true")) {
                    return "uploadMisc_ad";
                }
            }
        } catch (Throwable ignored) {}

        return null;
    }

    public static boolean isPromotedMusic(Object aweme) {
        if (aweme == null) return false;

        // 1. Aweme promotional flags & fields (check raw fields first to bypass any getter hooks)
        try {
            Object promoMusicField = XposedHelpers.getObjectField(aweme, "withPromotionalMusic");
            if (isTruthy(promoMusicField)) return true;
        } catch (Throwable ignored) {}
        try {
            Object promoMusic = XposedHelpers.callMethod(aweme, "isWithPromotionalMusic");
            if (isTruthy(promoMusic)) return true;
        } catch (Throwable ignored) {}

        try {
            Object promoIdField = XposedHelpers.getObjectField(aweme, "musicPromoId");
            if (promoIdField instanceof String && !((String) promoIdField).trim().isEmpty()) return true;
        } catch (Throwable ignored) {}
        try {
            Object promoId = XposedHelpers.callMethod(aweme, "getMusicPromoId");
            if (promoId instanceof String && !((String) promoId).trim().isEmpty()) return true;
        } catch (Throwable ignored) {}

        // 2. Aweme musicPromoTagInfo (matches VideoMusicTitleAssem.os / constructor marker)
        try {
            Object tagInfo = XposedHelpers.getObjectField(aweme, "musicPromoTagInfo");
            if (tagInfo == null) tagInfo = XposedHelpers.callMethod(aweme, "getMusicPromoTagInfo");
            if (tagInfo != null) {
                if (Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(tagInfo, "tiktok_enhancer_is_promo_music"))) {
                    return true;
                }
                Object text = XposedHelpers.getObjectField(tagInfo, "text");
                if (text instanceof String && !((String) text).trim().isEmpty()) return true;
            }
        } catch (Throwable ignored) {}

        // 3. Music promotional metadata
        Object music = null;
        try {
            music = XposedHelpers.getObjectField(aweme, "music");
        } catch (Throwable ignored) {}
        if (music == null) {
            try {
                music = XposedHelpers.callMethod(aweme, "getMusic");
            } catch (Throwable ignored) {}
        }
        if (music == null) {
            try {
                music = XposedHelpers.callMethod(aweme, "getAddedSoundMusicInfo");
            } catch (Throwable ignored) {}
        }

        if (music != null) {
            try {
                Object pId = XposedHelpers.getObjectField(music, "promoId");
                if (pId == null) pId = XposedHelpers.callMethod(music, "getPromoId");
                if (pId instanceof String && !((String) pId).trim().isEmpty()) return true;
            } catch (Throwable ignored) {}

            try {
                Object pTag = XposedHelpers.getObjectField(music, "promotionTag");
                if (pTag == null) pTag = XposedHelpers.callMethod(music, "getPromotionTag");
                if (pTag instanceof String && !((String) pTag).trim().isEmpty()) return true;
            } catch (Throwable ignored) {}

            try {
                Object tags = XposedHelpers.getObjectField(music, "musicTags");
                if (tags instanceof List) {
                    for (Object tagObj : (List<?>) tags) {
                        if (tagObj == null) continue;
                        String s = tagObj.toString().toLowerCase(Locale.ROOT);
                        if (s.contains("promoted music") || s.contains("promoted sound") || s.contains("sponsored music")) return true;
                    }
                }
            } catch (Throwable ignored) {}

            try {
                Object musicName = XposedHelpers.callMethod(music, "getMusicName");
                if (musicName instanceof String && isPromoKeyword((String) musicName)) return true;
            } catch (Throwable ignored) {}

            try {
                Object authorName = XposedHelpers.callMethod(music, "getAuthorName");
                if (authorName instanceof String && isPromoKeyword((String) authorName)) return true;
            } catch (Throwable ignored) {}

            try {
                Object extra = XposedHelpers.callMethod(music, "getExtra");
                if (extra instanceof String) {
                    String ex = ((String) extra).toLowerCase(Locale.ROOT);
                    if (ex.contains("\"is_promoted\":true") || ex.contains("\"is_music_promo\":true")
                            || ex.contains("\"promoted_music\":true") || ex.contains("\"music_promo_id\"")) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {}

            try {
                Object logExtra = XposedHelpers.callMethod(music, "getLogExtra");
                if (logExtra instanceof String) {
                    String lx = ((String) logExtra).toLowerCase(Locale.ROOT);
                    if (lx.contains("\"is_promoted\":true") || lx.contains("\"is_music_promo\":true")
                            || lx.contains("\"promoted_music\":true") || lx.contains("\"music_promo_id\"")) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 4. Anchor promotional indicators
        try {
            Object anchors = XposedHelpers.getObjectField(aweme, "anchors");
            if (anchors == null) anchors = XposedHelpers.callMethod(aweme, "getAnchors");
            if (anchors instanceof List) {
                for (Object anchor : (List<?>) anchors) {
                    if (anchor == null) continue;
                    Object kw = XposedHelpers.getObjectField(anchor, "keyword");
                    if (kw instanceof String && isPromoKeyword((String) kw)) return true;
                    Object desc = XposedHelpers.getObjectField(anchor, "description");
                    if (desc instanceof String && isPromoKeyword((String) desc)) return true;
                }
            }
        } catch (Throwable ignored) {}

        return false;
    }

    private static boolean isPromoKeyword(String str) {
        if (str == null || str.isEmpty()) return false;
        String s = str.toLowerCase(Locale.ROOT);
        return s.contains("promoted music") || s.contains("music promotion")
                || s.contains("sponsored music") || s.contains("promo_music")
                || s.contains("promoted sound") || s.contains("sound promotion")
                || s.contains("sponsored sound") || s.contains("promo_sound")
                || s.contains("promoted song") || s.contains("sponsored song");
    }

    private static boolean isTruthy(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof Number) return ((Number) val).intValue() == 1;
        if (val instanceof String) {
            String s = ((String) val).trim().toLowerCase(Locale.ROOT);
            return "true".equals(s) || "1".equals(s);
        }
        return false;
    }

    public static boolean isBlockedCountry(Object aweme, Set<String> blockedCountries) {
        if (blockedCountries == null || blockedCountries.isEmpty()) return false;
        BlockedMatcher matcher = getMatcher(blockedCountries);
        if (matcher == null) return false;

        // 1. Video region (getter & direct field)
        String itemRegion = getAwemeRegion(aweme);
        if (!itemRegion.isEmpty() && matcher.matchesCountryOrIso(itemRegion)) {
            return true;
        }
        try {
            Object rf = XposedHelpers.getObjectField(aweme, "region");
            if (rf instanceof String && matcher.matchesCountryOrIso((String) rf)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 2. Video country code if present on Aweme
        try {
            Object c = XposedHelpers.callMethod(aweme, "getCountryCode");
            if (c instanceof String && matcher.matchesCountryOrIso((String) c)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 3. Geofencing regions (getter & direct field)
        try {
            Object g = XposedHelpers.callMethod(aweme, "getGeofencingRegions");
            if (g instanceof List) {
                for (Object item : (List<?>) g) {
                    if (item instanceof String && matcher.matchesCountryOrIso((String) item)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            Object gf = XposedHelpers.getObjectField(aweme, "geofencingRegions");
            if (gf instanceof List) {
                for (Object item : (List<?>) gf) {
                    if (item instanceof String && matcher.matchesCountryOrIso((String) item)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 4. Aweme extra & logExtra & searchExtra JSON metadata (upload/shoot/user region)
        try {
            Object extra = XposedHelpers.callMethod(aweme, "getExtra");
            if (extra instanceof String && matcher.matchesMetadataJson((String) extra)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object extraField = XposedHelpers.getObjectField(aweme, "extra");
            if (extraField instanceof String && matcher.matchesMetadataJson((String) extraField)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object logExtra = XposedHelpers.callMethod(aweme, "getLogExtra");
            if (logExtra instanceof String && matcher.matchesMetadataJson((String) logExtra)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object logExtraField = XposedHelpers.getObjectField(aweme, "logExtra");
            if (logExtraField instanceof String && matcher.matchesMetadataJson((String) logExtraField)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object searchExtra = XposedHelpers.callMethod(aweme, "getSearchExtra");
            if (searchExtra instanceof String && matcher.matchesMetadataJson((String) searchExtra)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object uploadMisc = XposedHelpers.callMethod(aweme, "getUploadMiscInfoStructStr");
            if (uploadMisc == null) uploadMisc = XposedHelpers.getObjectField(aweme, "uploadMiscInfoStructStr");
            if (uploadMisc instanceof String && matcher.matchesMetadataJson((String) uploadMisc)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 5. Aweme Description / Captions & Hashtags & Flag Emojis
        try {
            Object desc = XposedHelpers.callMethod(aweme, "getDesc");
            if (desc instanceof String && matcher.matchesContentText((String) desc)) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object descField = XposedHelpers.getObjectField(aweme, "desc");
            if (descField instanceof String && matcher.matchesContentText((String) descField)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 6. Author location, country, bio, nickname, and account info
        try {
            Object author = XposedHelpers.callMethod(aweme, "getAuthor");
            if (author == null) {
                author = XposedHelpers.getObjectField(aweme, "author");
            }
            if (author != null && checkUserCountry(author, matcher)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 6b. Origin author (for reposts, duets, stitches, or remixes)
        try {
            Object originAuthor = XposedHelpers.callMethod(aweme, "getOriginAuthor");
            if (originAuthor == null) {
                originAuthor = XposedHelpers.getObjectField(aweme, "originAuthor");
            }
            if (originAuthor != null && checkUserCountry(originAuthor, matcher)) {
                return true;
            }
        } catch (Throwable ignored) {}

        // 7. POI (Point of Interest) address & description (upload/recorded location)
        try {
            Object poi = XposedHelpers.callMethod(aweme, "getPoiDataStruct");
            if (poi == null) {
                poi = XposedHelpers.callMethod(aweme, "getSearchPoiDataStruct");
            }
            if (poi == null) {
                poi = XposedHelpers.callMethod(aweme, "getPoiProductDataStruct");
            }
            if (poi == null) {
                poi = XposedHelpers.callMethod(aweme, "getRawPoiDataStruct");
            }
            if (poi == null) {
                poi = XposedHelpers.getObjectField(aweme, "_poiDataStruct");
            }
            if (poi != null) {
                Object addr = XposedHelpers.getObjectField(poi, "addressInfo");
                if (addr != null) {
                    Object rc = XposedHelpers.getObjectField(addr, "regionCode");
                    if (rc instanceof String && matcher.matchesCountryOrIso((String) rc)) return true;

                    Object cc = XposedHelpers.getObjectField(addr, "cityCode");
                    if (cc instanceof String && matcher.matchesCountryOrIso((String) cc)) return true;

                    Object cn = XposedHelpers.getObjectField(addr, "cityName");
                    if (cn instanceof String && matcher.matchesCountryOrIso((String) cn)) return true;

                    Object ad = XposedHelpers.getObjectField(addr, "address");
                    if (ad instanceof String && matcher.containsCountryName((String) ad)) return true;

                    Object co = XposedHelpers.getObjectField(addr, "country");
                    if (co instanceof String && (matcher.matchesCountryOrIso((String) co) || matcher.containsCountryName((String) co))) return true;

                    Object coc = XposedHelpers.getObjectField(addr, "countryCode");
                    if (coc instanceof String && matcher.matchesCountryOrIso((String) coc)) return true;
                }
                Object desc = XposedHelpers.getObjectField(poi, "locationDesc");
                if (desc instanceof String && matcher.containsCountryName((String) desc)) return true;
            }
        } catch (Throwable ignored) {}

        // 7b. Local service info (region/country where service is offered)
        try {
            Object lsi = XposedHelpers.callMethod(aweme, "getLocalServiceInfo");
            if (lsi != null) {
                Object r = XposedHelpers.callMethod(lsi, "getRegion");
                if (r instanceof String && matcher.matchesCountryOrIso((String) r)) return true;
                Object c = XposedHelpers.callMethod(lsi, "getCountry");
                if (c instanceof String && matcher.matchesCountryOrIso((String) c)) return true;
            }
        } catch (Throwable ignored) {}

        // 8. Aweme language code (for languages uniquely tied to blocked country)
        try {
            Object lang = XposedHelpers.callMethod(aweme, "getDescLanguage");
            if (lang instanceof String && matcher.matchesUniqueLanguage((String) lang)) {
                return true;
            }
            Object pLang = XposedHelpers.callMethod(aweme, "getPhotoTitleLanguageCode");
            if (pLang instanceof String && matcher.matchesUniqueLanguage((String) pLang)) {
                return true;
            }
            Object sLang = XposedHelpers.callMethod(aweme, "getTextStickerMajorityLang");
            if (sLang instanceof String && matcher.matchesUniqueLanguage((String) sLang)) {
                return true;
            }
            try {
                Object dlField = XposedHelpers.getObjectField(aweme, "descLanguage");
                if (dlField instanceof String && matcher.matchesUniqueLanguage((String) dlField)) {
                    return true;
                }
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}

        // 9. Anchor Info / TikTok Shop
        try {
            Object anchor = XposedHelpers.callMethod(aweme, "getAnchorInfo");
            if (anchor != null) {
                Object title = XposedHelpers.callMethod(anchor, "getTitle");
                if (title instanceof String && (matcher.containsCountryName((String) title) || ((String) title).contains("Rp") || ((String) title).contains("IDR"))) return true;
                Object desc = XposedHelpers.callMethod(anchor, "getDescription");
                if (desc instanceof String && (matcher.containsCountryName((String) desc) || ((String) desc).contains("Rp") || ((String) desc).contains("IDR"))) return true;
            }
        } catch (Throwable ignored) {}

        return false;
    }

    public static boolean isBlockedSong(Object aweme, Set<String> blockedCountries) {
        if (blockedCountries == null || blockedCountries.isEmpty()) return false;
        BlockedMatcher matcher = getMatcher(blockedCountries);
        if (matcher == null) return false;

        // Retrieve Music model
        Object music = null;
        try {
            music = XposedHelpers.callMethod(aweme, "getMusic");
        } catch (Throwable ignored) {}
        if (music == null) {
            try {
                music = XposedHelpers.callMethod(aweme, "getAddedSoundMusicInfo");
            } catch (Throwable ignored) {}
        }
        if (music == null) return false;

        // 1. Original sound check
        boolean isOriginal = false;
        try {
            isOriginal = (boolean) XposedHelpers.callMethod(music, "isOriginalSound");
        } catch (Throwable ignored) {}
        if (!isOriginal) {
            try {
                isOriginal = (boolean) XposedHelpers.callMethod(music, "isOriginMusic");
            } catch (Throwable ignored) {}
        }
        if (!isOriginal) {
            try {
                isOriginal = XposedHelpers.getBooleanField(music, "isOriginalSound");
            } catch (Throwable ignored) {}
        }
        if (!isOriginal) {
            try {
                isOriginal = XposedHelpers.getBooleanField(music, "isOriginMusic");
            } catch (Throwable ignored) {}
        }

        if (isOriginal) {
            // For original sound, check if the video author is from a blocked country
            try {
                Object author = XposedHelpers.callMethod(aweme, "getAuthor");
                if (author == null) {
                    author = XposedHelpers.getObjectField(aweme, "author");
                }
                if (author != null && checkUserCountry(author, matcher)) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }

        // 2. Extract song title and author
        String musicName = "";
        try {
            Object n = XposedHelpers.callMethod(music, "getMusicName");
            if (n instanceof String) musicName = (String) n;
        } catch (Throwable ignored) {}
        if (musicName.isEmpty()) {
            try {
                Object n = XposedHelpers.getObjectField(music, "musicName");
                if (n instanceof String) musicName = (String) n;
            } catch (Throwable ignored) {}
        }

        String authorName = "";
        try {
            Object a = XposedHelpers.callMethod(music, "getAuthorName");
            if (a instanceof String) authorName = (String) a;
        } catch (Throwable ignored) {}
        if (authorName.isEmpty()) {
            try {
                Object a = XposedHelpers.getObjectField(music, "authorName");
                if (a instanceof String) authorName = (String) a;
            } catch (Throwable ignored) {}
        }

        // 3. Localized sound phrase check (e.g., "suara asli", "bunyi asal", "âm thanh gốc", etc.)
        if (!musicName.isEmpty() && matcher.matchesLocalizedSound(musicName)) {
            return true;
        }

        // 4. Script detection on title and author (Thai, Cyrillic, Japanese Kana, Korean Hangul, Arabic, Devanagari, Hebrew, Greek)
        if (!musicName.isEmpty() && matcher.matchesScript(musicName)) {
            return true;
        }
        if (!authorName.isEmpty() && matcher.matchesScript(authorName)) {
            return true;
        }

        // 5. Flag emojis in music title or author name
        if (!musicName.isEmpty() && matcher.matchesContentText(musicName)) {
            return true;
        }
        if (!authorName.isEmpty() && matcher.matchesContentText(authorName)) {
            return true;
        }

        // 6. Demonyms, localized genre, and sound keywords
        if (!musicName.isEmpty() && matcher.matchesSongKeywords(musicName)) {
            return true;
        }
        if (!authorName.isEmpty() && matcher.matchesSongKeywords(authorName)) {
            return true;
        }

        // 7. Matched Sound Info & Matched PGC Sound Info
        try {
            Object matched = XposedHelpers.callMethod(music, "getMatchedSongInfo");
            if (matched == null) {
                matched = XposedHelpers.getObjectField(music, "mMatchedSongInfo");
            }
            if (matched != null) {
                Object mt = XposedHelpers.callMethod(matched, "getTitle");
                if (mt instanceof String) {
                    String s = (String) mt;
                    if (matcher.matchesLocalizedSound(s) || matcher.matchesScript(s) || matcher.matchesSongKeywords(s) || matcher.matchesContentText(s)) {
                        return true;
                    }
                }
                Object ma = XposedHelpers.callMethod(matched, "getAuthor");
                if (ma instanceof String) {
                    String s = (String) ma;
                    if (matcher.matchesScript(s) || matcher.matchesSongKeywords(s) || matcher.matchesContentText(s)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Object matchedPgc = XposedHelpers.callMethod(music, "getMatchedPGCSoundInfo");
            if (matchedPgc == null) {
                matchedPgc = XposedHelpers.getObjectField(music, "matchedPGCSoundInfo");
            }
            if (matchedPgc != null) {
                Object mt = XposedHelpers.callMethod(matchedPgc, "getTitle");
                if (mt instanceof String) {
                    String s = (String) mt;
                    if (matcher.matchesLocalizedSound(s) || matcher.matchesScript(s) || matcher.matchesSongKeywords(s) || matcher.matchesContentText(s)) {
                        return true;
                    }
                }
                Object ma = XposedHelpers.callMethod(matchedPgc, "getAuthor");
                if (ma instanceof String) {
                    String s = (String) ma;
                    if (matcher.matchesScript(s) || matcher.matchesSongKeywords(s) || matcher.matchesContentText(s)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 8. Music extra and logExtra JSON region fields
        try {
            Object extra = XposedHelpers.callMethod(music, "getExtra");
            if (extra instanceof String && matcher.matchesMetadataJson((String) extra)) {
                return true;
            }
            Object logExtra = XposedHelpers.callMethod(music, "getLogExtra");
            if (logExtra instanceof String && matcher.matchesMetadataJson((String) logExtra)) {
                return true;
            }
        } catch (Throwable ignored) {}

        return false;
    }

    public static boolean isBlockedUser(Object user) {
        if (user == null || !ModuleConfig.blockCountries
                || ModuleConfig.blockedCountries == null
                || ModuleConfig.blockedCountries.isEmpty()) {
            return false;
        }
        BlockedMatcher matcher = getMatcher(ModuleConfig.blockedCountries);
        return checkUserCountry(user, matcher);
    }

    public static boolean checkUserCountry(Object author, BlockedMatcher matcher) {
        if (author == null || matcher == null) return false;
        try {
            // 1. Region getters
            Object r = XposedHelpers.callMethod(author, "getRegion");
            if (r instanceof String && matcher.matchesCountryOrIso((String) r)) return true;

            Object iso = XposedHelpers.callMethod(author, "getIsoCountryCode");
            if (iso instanceof String && matcher.matchesCountryOrIso((String) iso)) return true;

            Object c = XposedHelpers.callMethod(author, "getCountry");
            if (c instanceof String && matcher.matchesCountryOrIso((String) c)) return true;

            Object ar = XposedHelpers.callMethod(author, "getAccountRegion");
            if (ar instanceof String && matcher.matchesCountryOrIso((String) ar)) return true;

            Object lr = XposedHelpers.callMethod(author, "getLemon8StoreRegion");
            if (lr instanceof String && matcher.matchesCountryOrIso((String) lr)) return true;

            Object sr = XposedHelpers.callMethod(author, "getStoreRegion");
            if (sr instanceof String && matcher.matchesCountryOrIso((String) sr)) return true;

            Object curR = XposedHelpers.callMethod(author, "getCurrentRegion");
            if (curR instanceof String && matcher.matchesCountryOrIso((String) curR)) return true;

            Object manR = XposedHelpers.callMethod(author, "getManualRegion");
            if (manR instanceof String && matcher.matchesCountryOrIso((String) manR)) return true;

            Object ipR = XposedHelpers.callMethod(author, "getIpRegion");
            if (ipR instanceof String && matcher.matchesCountryOrIso((String) ipR)) return true;

            Object ipL = XposedHelpers.callMethod(author, "getIpLabel");
            if (ipL instanceof String && (matcher.matchesCountryOrIso((String) ipL) || matcher.containsCountryName((String) ipL))) return true;

            Object cIso = XposedHelpers.callMethod(author, "getCountryIso");
            if (cIso instanceof String && matcher.matchesCountryOrIso((String) cIso)) return true;

            Object cName = XposedHelpers.callMethod(author, "getCountryName");
            if (cName instanceof String && (matcher.matchesCountryOrIso((String) cName) || matcher.containsCountryName((String) cName))) return true;

            // 2. Direct field checks for region
            try {
                Object rf = XposedHelpers.getObjectField(author, "region");
                if (rf instanceof String && matcher.matchesCountryOrIso((String) rf)) return true;
            } catch (Throwable ignored) {}
            try {
                Object isof = XposedHelpers.getObjectField(author, "isoCountryCode");
                if (isof instanceof String && matcher.matchesCountryOrIso((String) isof)) return true;
            } catch (Throwable ignored) {}
            try {
                Object cf = XposedHelpers.getObjectField(author, "country");
                if (cf instanceof String && matcher.matchesCountryOrIso((String) cf)) return true;
            } catch (Throwable ignored) {}
            try {
                Object arf = XposedHelpers.getObjectField(author, "accountRegion");
                if (arf instanceof String && matcher.matchesCountryOrIso((String) arf)) return true;
            } catch (Throwable ignored) {}
            try {
                Object srf = XposedHelpers.getObjectField(author, "storeRegion");
                if (srf instanceof String && matcher.matchesCountryOrIso((String) srf)) return true;
            } catch (Throwable ignored) {}
            try {
                Object iprf = XposedHelpers.getObjectField(author, "ipRegion");
                if (iprf instanceof String && matcher.matchesCountryOrIso((String) iprf)) return true;
            } catch (Throwable ignored) {}
            try {
                Object iplf = XposedHelpers.getObjectField(author, "ipLabel");
                if (iplf instanceof String && (matcher.matchesCountryOrIso((String) iplf) || matcher.containsCountryName((String) iplf))) return true;
            } catch (Throwable ignored) {}
            try {
                Object cisof = XposedHelpers.getObjectField(author, "countryIso");
                if (cisof instanceof String && matcher.matchesCountryOrIso((String) cisof)) return true;
            } catch (Throwable ignored) {}
            try {
                Object rRes = XposedHelpers.getObjectField(author, "regionOfResidence");
                if (rRes instanceof String && matcher.matchesCountryOrIso((String) rRes)) return true;
            } catch (Throwable ignored) {}
            try {
                Object gpsR = XposedHelpers.getObjectField(author, "gpsResolveRegion");
                if (gpsR instanceof String && matcher.matchesCountryOrIso((String) gpsR)) return true;
            } catch (Throwable ignored) {}

            // 3. Register from
            try {
                Object regFrom = XposedHelpers.getObjectField(author, "registerFrom");
                if (regFrom instanceof String && matcher.matchesCountryOrIso((String) regFrom)) return true;
            } catch (Throwable ignored) {}

            // 4. City, province, district, bio location
            Object city = XposedHelpers.callMethod(author, "getCityName");
            if (city instanceof String && matcher.containsCountryName((String) city)) return true;

            Object prov = XposedHelpers.callMethod(author, "getProvince");
            if (prov instanceof String && matcher.containsCountryName((String) prov)) return true;

            try {
                Object dist = XposedHelpers.getObjectField(author, "district");
                if (dist instanceof String && matcher.containsCountryName((String) dist)) return true;
            } catch (Throwable ignored) {}

            Object bio = XposedHelpers.callMethod(author, "getBioLocation");
            if (bio instanceof String && (matcher.containsCountryName((String) bio) || matcher.matchesCountryOrIso((String) bio))) return true;
            try {
                Object bf = XposedHelpers.getObjectField(author, "bioLocation");
                if (bf instanceof String && (matcher.containsCountryName((String) bf) || matcher.matchesCountryOrIso((String) bf))) return true;
            } catch (Throwable ignored) {}

            // 5. Bio signature & nickname (flag emoji or country names)
            try {
                Object sig = XposedHelpers.callMethod(author, "getSignature");
                if (sig instanceof String && matcher.matchesContentText((String) sig)) return true;
            } catch (Throwable ignored) {}
            try {
                Object nick = XposedHelpers.callMethod(author, "getNickname");
                if (nick instanceof String && matcher.matchesContentText((String) nick)) return true;
            } catch (Throwable ignored) {}

            // 6. Language
            Object lang = XposedHelpers.callMethod(author, "getLanguage");
            if (lang instanceof String && matcher.matchesUniqueLanguage((String) lang)) return true;

            Object sigLang = XposedHelpers.callMethod(author, "getSignatureLanguage");
            if (sigLang instanceof String && matcher.matchesUniqueLanguage((String) sigLang)) return true;

            // 7. Telephone country calling code (e.g. 62 / +62 for Indonesia)
            try {
                Object cc = XposedHelpers.callMethod(author, "getCountryCode");
                if (cc instanceof String && ("62".equals(cc) || "+62".equals(cc) || matcher.matchesCountryOrIso((String) cc))) return true;
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean shouldFilterForRegion(Object aweme, String targetRegion, boolean strict) {
        if (targetRegion == null || targetRegion.trim().isEmpty()) return false;
        String target = targetRegion.trim().toLowerCase(Locale.ROOT);

        String itemRegion = getAwemeRegion(aweme);
        String authorRegion = getAwemeAuthorRegion(aweme);

        if (strict) {
            if (!itemRegion.isEmpty()) {
                return !itemRegion.equals(target);
            }
            return authorRegion.isEmpty() || !authorRegion.equals(target);
        }

        boolean matches = (!itemRegion.isEmpty() && itemRegion.equals(target))
                || (!authorRegion.isEmpty() && authorRegion.equals(target));

        if (matches) return false;
        return !itemRegion.isEmpty() || !authorRegion.isEmpty();
    }

    public static String getAwemeRegion(Object aweme) {
        if (aweme == null) return "";
        try {
            Object r = XposedHelpers.callMethod(aweme, "getRegion");
            if (r instanceof String) {
                String s = ((String) r).trim().toLowerCase(Locale.ROOT);
                if (!s.isEmpty()) return normalizeIso2(s);
            }
        } catch (Throwable ignored) {}
        try {
            Object rf = XposedHelpers.getObjectField(aweme, "region");
            if (rf instanceof String) {
                String s = ((String) rf).trim().toLowerCase(Locale.ROOT);
                if (!s.isEmpty()) return normalizeIso2(s);
            }
        } catch (Throwable ignored) {}
        try {
            Object c = XposedHelpers.callMethod(aweme, "getCountryCode");
            if (c instanceof String) {
                String s = ((String) c).trim().toLowerCase(Locale.ROOT);
                if (!s.isEmpty()) return normalizeIso2(s);
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String normalizeIso2(String raw) {
        if (raw.length() == 2) return raw;
        String mapped = BlockedMatcher.iso2FromName(raw);
        return !mapped.isEmpty() ? mapped : raw;
    }

    public static String getAwemeAuthorRegion(Object aweme) {
        try {
            Object author = XposedHelpers.callMethod(aweme, "getAuthor");
            if (author == null) {
                author = XposedHelpers.getObjectField(aweme, "author");
            }
            if (author != null) {
                for (String getter : new String[]{"getRegion", "getIsoCountryCode", "getAccountRegion", "getStoreRegion", "getCountry"}) {
                    try {
                        Object v = XposedHelpers.callMethod(author, getter);
                        if (v instanceof String) {
                            String s = ((String) v).trim().toLowerCase(Locale.ROOT);
                            if (!s.isEmpty()) return normalizeIso2(s);
                        }
                    } catch (Throwable ignored) {}
                }
                for (String field : new String[]{"region", "isoCountryCode", "accountRegion", "storeRegion", "country"}) {
                    try {
                        Object v = XposedHelpers.getObjectField(author, field);
                        if (v instanceof String) {
                            String s = ((String) v).trim().toLowerCase(Locale.ROOT);
                            if (!s.isEmpty()) return normalizeIso2(s);
                        }
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static boolean isNonHdVideo(Object aweme) {
        try {
            Object video = XposedHelpers.callMethod(aweme, "getVideo");
            if (video == null) return false;

            int width = (int) XposedHelpers.callMethod(video, "getWidth");
            int height = (int) XposedHelpers.callMethod(video, "getHeight");
            int maxBitrate = 0;

            Object brList = XposedHelpers.callMethod(video, "getBitRate");
            if (brList instanceof java.util.List) {
                for (Object b : (java.util.List<?>) brList) {
                    if (b != null) {
                        int r = (int) XposedHelpers.callMethod(b, "getBitRate");
                        if (r > maxBitrate) maxBitrate = r;
                    }
                }
            }

            if (width > 0 && height > 0 && Math.min(width, height) < 540) {
                if (maxBitrate < 750_000) return true;
            }
            if (maxBitrate > 0 && maxBitrate < 350_000) return true;
        } catch (Throwable ignored) {}

        return false;
    }

    private static BlockedMatcher getMatcher(Set<String> blockedCountries) {
        if (blockedCountries == null || blockedCountries.isEmpty()) return null;
        BlockedMatcher m = sCachedMatcher;
        if (m != null && (m.sourceSet == blockedCountries || m.sourceSet.equals(blockedCountries))) {
            return m;
        }
        m = new BlockedMatcher(blockedCountries);
        sCachedMatcher = m;
        return m;
    }

    public static final class BlockedMatcher {
        final Set<String> sourceSet;
        final Set<String> isoCodes = new HashSet<>();
        final Set<String> countryNames = new HashSet<>();
        final Set<String> uniqueLanguages = new HashSet<>();
        final List<String> localizedSounds = new ArrayList<>();
        final List<String> songKeywords = new ArrayList<>();
        final List<String> flagEmojis = new ArrayList<>();
        final List<String> contentHashtags = new ArrayList<>();
        int scriptMask = 0;

        static final int SCRIPT_THAI = 1 << 0;
        static final int SCRIPT_CYRILLIC = 1 << 1;
        static final int SCRIPT_JAPANESE = 1 << 2;
        static final int SCRIPT_KOREAN = 1 << 3;
        static final int SCRIPT_ARABIC = 1 << 4;
        static final int SCRIPT_DEVANAGARI = 1 << 5;
        static final int SCRIPT_HEBREW = 1 << 6;
        static final int SCRIPT_GREEK = 1 << 7;

        private static final Map<String, String> NAME_TO_ISO2 = new HashMap<>();

        static {
            for (String iso : Locale.getISOCountries()) {
                Locale loc = new Locale("", iso);
                String iso2 = iso.toLowerCase(Locale.ROOT);
                NAME_TO_ISO2.put(iso2, iso2);
                try {
                    String iso3 = loc.getISO3Country().toLowerCase(Locale.ROOT);
                    if (!iso3.isEmpty()) NAME_TO_ISO2.put(iso3, iso2);
                } catch (Throwable ignored) {}
                String enName = loc.getDisplayCountry(Locale.ENGLISH).toLowerCase(Locale.ROOT);
                if (!enName.isEmpty()) NAME_TO_ISO2.put(enName, iso2);
                String selfName = loc.getDisplayCountry(loc).toLowerCase(Locale.ROOT);
                if (!selfName.isEmpty()) NAME_TO_ISO2.put(selfName, iso2);
            }
            // Explicit common aliases
            NAME_TO_ISO2.put("indo", "id");
            NAME_TO_ISO2.put("indonesia", "id");
            NAME_TO_ISO2.put("malaysia", "my");
            NAME_TO_ISO2.put("thai", "th");
            NAME_TO_ISO2.put("thailand", "th");
            NAME_TO_ISO2.put("vietnam", "vn");
            NAME_TO_ISO2.put("viet nam", "vn");
            NAME_TO_ISO2.put("philippines", "ph");
            NAME_TO_ISO2.put("pilipinas", "ph");
            NAME_TO_ISO2.put("russia", "ru");
            NAME_TO_ISO2.put("россия", "ru");
            NAME_TO_ISO2.put("ukraine", "ua");
            NAME_TO_ISO2.put("украина", "ua");
            NAME_TO_ISO2.put("україна", "ua");
            NAME_TO_ISO2.put("belarus", "by");
            NAME_TO_ISO2.put("беларусь", "by");
            NAME_TO_ISO2.put("kazakhstan", "kz");
            NAME_TO_ISO2.put("казахстан", "kz");
            NAME_TO_ISO2.put("japan", "jp");
            NAME_TO_ISO2.put("nihon", "jp");
            NAME_TO_ISO2.put("nippon", "jp");
            NAME_TO_ISO2.put("日本", "jp");
            NAME_TO_ISO2.put("korea", "kr");
            NAME_TO_ISO2.put("south korea", "kr");
            NAME_TO_ISO2.put("한국", "kr");
            NAME_TO_ISO2.put("china", "cn");
            NAME_TO_ISO2.put("taiwan", "tw");
            NAME_TO_ISO2.put("hong kong", "hk");
            NAME_TO_ISO2.put("brazil", "br");
            NAME_TO_ISO2.put("brasil", "br");
            NAME_TO_ISO2.put("turkey", "tr");
            NAME_TO_ISO2.put("turkiye", "tr");
            NAME_TO_ISO2.put("türkiye", "tr");
            NAME_TO_ISO2.put("germany", "de");
            NAME_TO_ISO2.put("deutschland", "de");
            NAME_TO_ISO2.put("france", "fr");
            NAME_TO_ISO2.put("italy", "it");
            NAME_TO_ISO2.put("italia", "it");
            NAME_TO_ISO2.put("poland", "pl");
            NAME_TO_ISO2.put("polska", "pl");
            NAME_TO_ISO2.put("united states", "us");
            NAME_TO_ISO2.put("usa", "us");
            NAME_TO_ISO2.put("united kingdom", "gb");
            NAME_TO_ISO2.put("uk", "gb");
            NAME_TO_ISO2.put("great britain", "gb");
        }

        public static String iso2FromName(String name) {
            if (name == null || name.isEmpty()) return "";
            String res = NAME_TO_ISO2.get(name.trim().toLowerCase(Locale.ROOT));
            return res != null ? res : "";
        }

        public static String getFlagEmoji(String iso2) {
            if (iso2 == null || iso2.length() != 2) return "";
            int c1 = Character.toLowerCase(iso2.charAt(0)) - 'a';
            int c2 = Character.toLowerCase(iso2.charAt(1)) - 'a';
            if (c1 < 0 || c1 > 25 || c2 < 0 || c2 > 25) return "";
            return new String(Character.toChars(0x1F1E6 + c1)) + new String(Character.toChars(0x1F1E6 + c2));
        }

        public BlockedMatcher(Set<String> blocked) {
            this.sourceSet = blocked;
            for (String b : blocked) {
                if (b == null) continue;
                String iso = b.trim().toLowerCase(Locale.ROOT);
                if (iso.isEmpty()) continue;
                isoCodes.add(iso);

                // Add ISO3 and country names via Locale
                Locale loc = new Locale("", iso);
                try {
                    String iso3 = loc.getISO3Country().toLowerCase(Locale.ROOT);
                    if (!iso3.isEmpty()) isoCodes.add(iso3);
                } catch (Throwable ignored) {}

                String enName = loc.getDisplayCountry(Locale.ENGLISH).toLowerCase(Locale.ROOT);
                if (!enName.isEmpty()) countryNames.add(enName);
                String selfName = loc.getDisplayCountry(loc).toLowerCase(Locale.ROOT);
                if (!selfName.isEmpty()) countryNames.add(selfName);

                // Flag emoji
                String flag = getFlagEmoji(iso);
                if (!flag.isEmpty()) flagEmojis.add(flag);

                // Common hashtag patterns
                contentHashtags.add("#fyp" + iso);
                contentHashtags.add("#tiktok" + iso);
                contentHashtags.add("#" + iso + "tiktok");

                // Populate country-specific rules: localized sounds, script flags, unique languages, keywords
                populateCountrySpecifics(iso);
            }
        }

        private void populateCountrySpecifics(String iso) {
            switch (iso) {
                case "id":
                    countryNames.add("indonesia");
                    countryNames.add("indo");
                    countryNames.add("jakarta");
                    countryNames.add("surabaya");
                    countryNames.add("bandung");
                    countryNames.add("medan");
                    countryNames.add("bali");
                    countryNames.add("semarang");
                    countryNames.add("makassar");
                    countryNames.add("palembang");
                    countryNames.add("yogyakarta");
                    countryNames.add("jogja");
                    countryNames.add("bekasi");
                    countryNames.add("tangerang");
                    countryNames.add("depok");
                    countryNames.add("bogor");
                    countryNames.add("jawa barat");
                    countryNames.add("jawa timur");
                    countryNames.add("jawa tengah");
                    uniqueLanguages.add("id");
                    uniqueLanguages.add("in");
                    uniqueLanguages.add("ind");
                    localizedSounds.add("suara asli");
                    contentHashtags.add("#indonesia");
                    contentHashtags.add("#tiktokindonesia");
                    contentHashtags.add("#fypindonesia");
                    contentHashtags.add("#warga62");
                    contentHashtags.add("#viralindonesia");
                    contentHashtags.add("#jakartahits");
                    contentHashtags.add("#dagelan");
                    songKeywords.add("dangdut");
                    songKeywords.add("koplo");
                    songKeywords.add("dj tiktok indonesia");
                    songKeywords.add("dj indonesia");
                    songKeywords.add("indo remix");
                    songKeywords.add("lagu batak");
                    songKeywords.add("lagu minang");
                    songKeywords.add("lagu sunda");
                    songKeywords.add("lagu jawa");
                    songKeywords.add("tarling");
                    songKeywords.add("campursari");
                    songKeywords.add("pop sunda");
                    songKeywords.add("pop jawa");
                    songKeywords.add("dj desa");
                    songKeywords.add("dj brewog");
                    songKeywords.add("jedag jedug");
                    break;
                case "my":
                    countryNames.add("malaysia");
                    countryNames.add("kuala lumpur");
                    countryNames.add("selangor");
                    countryNames.add("johor");
                    countryNames.add("penang");
                    countryNames.add("sabah");
                    countryNames.add("sarawak");
                    countryNames.add("melaka");
                    countryNames.add("perak");
                    countryNames.add("kedah");
                    countryNames.add("putrajaya");
                    uniqueLanguages.add("ms");
                    uniqueLanguages.add("zsm");
                    uniqueLanguages.add("may");
                    localizedSounds.add("bunyi asal");
                    contentHashtags.add("#malaysia");
                    contentHashtags.add("#tiktokmalaysia");
                    contentHashtags.add("#fypmalaysia");
                    contentHashtags.add("#malaysiatiktok");
                    contentHashtags.add("#viralmalaysia");
                    songKeywords.add("lagu melayu");
                    songKeywords.add("dikir barat");
                    songKeywords.add("nasyid");
                    songKeywords.add("lagu raya");
                    songKeywords.add("lagu sarawak");
                    songKeywords.add("lagu sabah");
                    break;
                case "th":
                    countryNames.add("thailand");
                    countryNames.add("siam");
                    countryNames.add("bangkok");
                    countryNames.add("chiang mai");
                    countryNames.add("phuket");
                    countryNames.add("pattaya");
                    uniqueLanguages.add("th");
                    uniqueLanguages.add("tha");
                    scriptMask |= SCRIPT_THAI;
                    localizedSounds.add("เสียงต้นฉบับ");
                    contentHashtags.add("#thailand");
                    contentHashtags.add("#tiktokthailand");
                    contentHashtags.add("#fypthailand");
                    contentHashtags.add("#ไทย");
                    songKeywords.add("mor lam");
                    songKeywords.add("luk thung");
                    songKeywords.add("thai pop");
                    songKeywords.add("thai remix");
                    songKeywords.add("t-pop");
                    songKeywords.add("sai yoh");
                    break;
                case "vn":
                    countryNames.add("vietnam");
                    countryNames.add("viet nam");
                    countryNames.add("hanoi");
                    countryNames.add("saigon");
                    countryNames.add("ho chi minh");
                    countryNames.add("da nang");
                    uniqueLanguages.add("vi");
                    uniqueLanguages.add("vie");
                    localizedSounds.add("âm thanh gốc");
                    contentHashtags.add("#vietnam");
                    contentHashtags.add("#tiktokvietnam");
                    contentHashtags.add("#fypvietnam");
                    songKeywords.add("v-pop");
                    songKeywords.add("vpop");
                    songKeywords.add("vinahouse");
                    songKeywords.add("vina house");
                    songKeywords.add("nhac tre");
                    songKeywords.add("nhac song");
                    songKeywords.add("nhac vang");
                    songKeywords.add("bolero vietnam");
                    songKeywords.add("nhac che");
                    break;
                case "ph":
                    countryNames.add("philippines");
                    countryNames.add("pilipinas");
                    countryNames.add("manila");
                    countryNames.add("quezon");
                    countryNames.add("davao");
                    countryNames.add("cebu");
                    uniqueLanguages.add("tl");
                    uniqueLanguages.add("fil");
                    uniqueLanguages.add("tgl");
                    localizedSounds.add("orihinal na tunog");
                    contentHashtags.add("#philippines");
                    contentHashtags.add("#tiktokphilippines");
                    contentHashtags.add("#fypphilippines");
                    contentHashtags.add("#pinoy");
                    songKeywords.add("opm");
                    songKeywords.add("tagalog");
                    songKeywords.add("budots");
                    songKeywords.add("pinoy");
                    songKeywords.add("bisaya");
                    break;
                case "ru":
                    countryNames.add("russia");
                    countryNames.add("россия");
                    countryNames.add("moscow");
                    countryNames.add("москва");
                    countryNames.add("saint petersburg");
                    countryNames.add("питер");
                    countryNames.add("спб");
                    uniqueLanguages.add("ru");
                    uniqueLanguages.add("rus");
                    scriptMask |= SCRIPT_CYRILLIC;
                    localizedSounds.add("оригинальный звук");
                    contentHashtags.add("#россия");
                    contentHashtags.add("#тиктокроссия");
                    contentHashtags.add("#fypроссия");
                    songKeywords.add("русский");
                    songKeywords.add("русская");
                    songKeywords.add("русские");
                    songKeywords.add("шансон");
                    songKeywords.add("русский фонк");
                    songKeywords.add("russian drill");
                    break;
                case "ua":
                    countryNames.add("ukraine");
                    countryNames.add("украина");
                    countryNames.add("україна");
                    countryNames.add("kyiv");
                    countryNames.add("kiev");
                    uniqueLanguages.add("uk");
                    uniqueLanguages.add("ukr");
                    scriptMask |= SCRIPT_CYRILLIC;
                    localizedSounds.add("оригінальний звук");
                    break;
                case "by":
                    countryNames.add("belarus");
                    countryNames.add("беларусь");
                    countryNames.add("minsk");
                    uniqueLanguages.add("be");
                    uniqueLanguages.add("bel");
                    scriptMask |= SCRIPT_CYRILLIC;
                    localizedSounds.add("оригинальный звук");
                    break;
                case "kz":
                    countryNames.add("kazakhstan");
                    countryNames.add("казахстан");
                    countryNames.add("almaty");
                    countryNames.add("astana");
                    uniqueLanguages.add("kk");
                    uniqueLanguages.add("kaz");
                    scriptMask |= SCRIPT_CYRILLIC;
                    localizedSounds.add("оригинальный звук");
                    break;
                case "jp":
                    countryNames.add("japan");
                    countryNames.add("nihon");
                    countryNames.add("nippon");
                    countryNames.add("日本");
                    countryNames.add("tokyo");
                    countryNames.add("osaka");
                    countryNames.add("kyoto");
                    uniqueLanguages.add("ja");
                    uniqueLanguages.add("jpn");
                    scriptMask |= SCRIPT_JAPANESE;
                    localizedSounds.add("オリジナル楽曲");
                    contentHashtags.add("#tiktokjapan");
                    contentHashtags.add("#fypjapan");
                    contentHashtags.add("#日本");
                    songKeywords.add("j-pop");
                    songKeywords.add("jpop");
                    songKeywords.add("anime song");
                    songKeywords.add("vocaloid");
                    break;
                case "kr":
                    countryNames.add("korea");
                    countryNames.add("south korea");
                    countryNames.add("한국");
                    countryNames.add("seoul");
                    countryNames.add("busan");
                    uniqueLanguages.add("ko");
                    uniqueLanguages.add("kor");
                    scriptMask |= SCRIPT_KOREAN;
                    localizedSounds.add("오리지널 사운드");
                    contentHashtags.add("#tiktokkorea");
                    contentHashtags.add("#fypkorea");
                    contentHashtags.add("#한국");
                    songKeywords.add("k-pop");
                    songKeywords.add("kpop");
                    songKeywords.add("trot");
                    break;
                case "cn":
                case "tw":
                case "hk":
                    countryNames.add("china");
                    countryNames.add("taiwan");
                    countryNames.add("hong kong");
                    uniqueLanguages.add("zh");
                    uniqueLanguages.add("zh-hans");
                    uniqueLanguages.add("zh-hant");
                    uniqueLanguages.add("zh-cn");
                    uniqueLanguages.add("zh-tw");
                    uniqueLanguages.add("zh-hk");
                    uniqueLanguages.add("cmn");
                    uniqueLanguages.add("zho");
                    uniqueLanguages.add("yue");
                    contentHashtags.add("#douyin");
                    contentHashtags.add("#china");
                    contentHashtags.add("#taiwan");
                    contentHashtags.add("#hongkong");
                    localizedSounds.add("原声");
                    localizedSounds.add("原聲");
                    songKeywords.add("c-pop");
                    songKeywords.add("cpop");
                    songKeywords.add("mandopop");
                    songKeywords.add("cantopop");
                    songKeywords.add("douyin");
                    break;
                case "in":
                    countryNames.add("india");
                    countryNames.add("bharat");
                    countryNames.add("hindustan");
                    countryNames.add("mumbai");
                    countryNames.add("delhi");
                    countryNames.add("bangalore");
                    uniqueLanguages.add("hi");
                    uniqueLanguages.add("hin");
                    uniqueLanguages.add("ta");
                    uniqueLanguages.add("te");
                    uniqueLanguages.add("bn");
                    uniqueLanguages.add("mr");
                    uniqueLanguages.add("gu");
                    uniqueLanguages.add("pa");
                    scriptMask |= SCRIPT_DEVANAGARI;
                    localizedSounds.add("मूल ध्वनि");
                    songKeywords.add("bollywood");
                    songKeywords.add("hindi song");
                    songKeywords.add("punjabi song");
                    songKeywords.add("bhojpuri");
                    songKeywords.add("desi");
                    break;
                case "sa":
                case "ae":
                case "eg":
                case "iq":
                case "ma":
                case "dz":
                case "qa":
                case "kw":
                case "om":
                case "jo":
                case "lb":
                case "ly":
                case "tn":
                case "ye":
                case "sy":
                case "sd":
                case "bh":
                    scriptMask |= SCRIPT_ARABIC;
                    localizedSounds.add("صوت أصلي");
                    songKeywords.add("mahraganat");
                    songKeywords.add("dabke");
                    songKeywords.add("khaleeji");
                    songKeywords.add("sheilat");
                    songKeywords.add("shilat");
                    songKeywords.add("شيلات");
                    songKeywords.add("مهرجانات");
                    break;
                case "tr":
                    countryNames.add("turkey");
                    countryNames.add("turkiye");
                    countryNames.add("türkiye");
                    countryNames.add("istanbul");
                    countryNames.add("ankara");
                    uniqueLanguages.add("tr");
                    uniqueLanguages.add("tur");
                    localizedSounds.add("orijinal ses");
                    songKeywords.add("turkce pop");
                    songKeywords.add("arabesk");
                    songKeywords.add("halay");
                    break;
                case "br":
                    countryNames.add("brazil");
                    countryNames.add("brasil");
                    countryNames.add("sao paulo");
                    countryNames.add("rio de janeiro");
                    localizedSounds.add("som original");
                    contentHashtags.add("#tiktokbrasil");
                    contentHashtags.add("#brasil");
                    contentHashtags.add("#fypbrasil");
                    songKeywords.add("funk rj");
                    songKeywords.add("funk sp");
                    songKeywords.add("funk brasil");
                    songKeywords.add("sertanejo");
                    songKeywords.add("pagode");
                    songKeywords.add("forro");
                    songKeywords.add("arrocha");
                    songKeywords.add("piseiro");
                    songKeywords.add("brega funk");
                    break;
                case "pt":
                    countryNames.add("portugal");
                    countryNames.add("lisbon");
                    countryNames.add("porto");
                    localizedSounds.add("som original");
                    break;
                case "es":
                case "mx":
                case "co":
                case "ar":
                case "pe":
                case "cl":
                case "ec":
                case "ve":
                case "gt":
                case "do":
                case "cu":
                    localizedSounds.add("sonido original");
                    songKeywords.add("reggaeton");
                    songKeywords.add("cumbia");
                    songKeywords.add("corridos");
                    songKeywords.add("bachata");
                    songKeywords.add("mariachi");
                    songKeywords.add("norteno");
                    songKeywords.add("banda");
                    break;
                case "de":
                case "at":
                case "ch":
                    countryNames.add("berlin");
                    countryNames.add("munich");
                    localizedSounds.add("originalton");
                    break;
                case "fr":
                    countryNames.add("paris");
                    localizedSounds.add("son original");
                    break;
                case "it":
                    countryNames.add("rome");
                    countryNames.add("milan");
                    localizedSounds.add("audio originale");
                    break;
                case "pl":
                    countryNames.add("warsaw");
                    uniqueLanguages.add("pl");
                    uniqueLanguages.add("pol");
                    localizedSounds.add("dźwięk oryginalny");
                    break;
                case "nl":
                    countryNames.add("amsterdam");
                    uniqueLanguages.add("nl");
                    uniqueLanguages.add("nld");
                    localizedSounds.add("origineel geluid");
                    break;
                case "il":
                    countryNames.add("tel aviv");
                    countryNames.add("jerusalem");
                    uniqueLanguages.add("he");
                    uniqueLanguages.add("iw");
                    uniqueLanguages.add("heb");
                    scriptMask |= SCRIPT_HEBREW;
                    break;
                case "gr":
                    countryNames.add("athens");
                    uniqueLanguages.add("el");
                    uniqueLanguages.add("ell");
                    scriptMask |= SCRIPT_GREEK;
                    localizedSounds.add("πρωτότυπος ήχος");
                    break;
                case "se":
                    countryNames.add("stockholm");
                    uniqueLanguages.add("sv");
                    uniqueLanguages.add("swe");
                    localizedSounds.add("originalljud");
                    break;
            }
        }

        public boolean matchesCountryOrIso(String val) {
            if (val == null || val.isEmpty()) return false;
            String clean = val.trim().toLowerCase(Locale.ROOT);
            if (clean.isEmpty()) return false;
            if (isoCodes.contains(clean)) return true;
            if (countryNames.contains(clean)) return true;
            String iso2 = NAME_TO_ISO2.get(clean);
            return iso2 != null && isoCodes.contains(iso2);
        }

        public boolean containsCountryName(String text) {
            if (text == null || text.isEmpty()) return false;
            String clean = text.toLowerCase(Locale.ROOT);
            for (String name : countryNames) {
                if (clean.contains(name)) return true;
            }
            return false;
        }

        public boolean matchesContentText(String text) {
            if (text == null || text.isEmpty()) return false;
            // 1. Flag emojis
            for (String flag : flagEmojis) {
                if (text.contains(flag)) return true;
            }
            // 2. Hashtags & country names
            String lower = text.toLowerCase(Locale.ROOT);
            for (String tag : contentHashtags) {
                if (lower.contains(tag)) return true;
            }
            for (String name : countryNames) {
                if (name.length() >= 4 && lower.contains(name)) return true;
            }
            // 3. Script detection
            if (matchesScript(text)) {
                return true;
            }
            return false;
        }

        public boolean matchesUniqueLanguage(String lang) {
            if (lang == null || lang.isEmpty() || uniqueLanguages.isEmpty()) return false;
            String clean = lang.trim().toLowerCase(Locale.ROOT);
            return uniqueLanguages.contains(clean);
        }

        public boolean matchesLocalizedSound(String musicName) {
            if (musicName == null || musicName.isEmpty()) return false;
            String lower = musicName.toLowerCase(Locale.ROOT);
            for (String sound : localizedSounds) {
                if (lower.contains(sound)) return true;
            }
            return false;
        }

        public boolean matchesSongKeywords(String text) {
            if (text == null || text.isEmpty() || songKeywords.isEmpty()) return false;
            String lower = text.toLowerCase(Locale.ROOT);
            for (String kw : songKeywords) {
                if (lower.contains(kw)) return true;
            }
            return false;
        }

        public boolean matchesScript(String text) {
            if (text == null || text.isEmpty() || scriptMask == 0) return false;
            int len = text.length();
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                if ((scriptMask & SCRIPT_THAI) != 0 && ch >= 0x0E00 && ch <= 0x0E7F) return true;
                if ((scriptMask & SCRIPT_CYRILLIC) != 0 && ((ch >= 0x0400 && ch <= 0x04FF) || (ch >= 0x0500 && ch <= 0x052F))) return true;
                if ((scriptMask & SCRIPT_JAPANESE) != 0 && ((ch >= 0x3040 && ch <= 0x309F) || (ch >= 0x30A0 && ch <= 0x30FF))) return true;
                if ((scriptMask & SCRIPT_KOREAN) != 0 && ((ch >= 0xAC00 && ch <= 0xD7AF) || (ch >= 0x1100 && ch <= 0x11FF) || (ch >= 0x3130 && ch <= 0x318F))) return true;
                if ((scriptMask & SCRIPT_ARABIC) != 0 && ((ch >= 0x0600 && ch <= 0x06FF) || (ch >= 0x0750 && ch <= 0x077F) || (ch >= 0x08A0 && ch <= 0x08FF))) return true;
                if ((scriptMask & SCRIPT_DEVANAGARI) != 0 && ch >= 0x0900 && ch <= 0x097F) return true;
                if ((scriptMask & SCRIPT_HEBREW) != 0 && ch >= 0x0590 && ch <= 0x05FF) return true;
                if ((scriptMask & SCRIPT_GREEK) != 0 && ch >= 0x0370 && ch <= 0x03FF) return true;
            }
            return false;
        }

        public boolean matchesMetadataJson(String json) {
            if (json == null || json.isEmpty()) return false;
            String lower = json.toLowerCase(Locale.ROOT);
            for (String iso : isoCodes) {
                if (matchesJsonKey(lower, "region", iso)
                        || matchesJsonKey(lower, "country", iso)
                        || matchesJsonKey(lower, "country_code", iso)
                        || matchesJsonKey(lower, "video_region", iso)
                        || matchesJsonKey(lower, "upload_region", iso)
                        || matchesJsonKey(lower, "upload_country", iso)
                        || matchesJsonKey(lower, "ip_region", iso)
                        || matchesJsonKey(lower, "shoot_region", iso)
                        || matchesJsonKey(lower, "shoot_country", iso)
                        || matchesJsonKey(lower, "create_region", iso)
                        || matchesJsonKey(lower, "create_country", iso)
                        || matchesJsonKey(lower, "origin_region", iso)
                        || matchesJsonKey(lower, "origin_country", iso)
                        || matchesJsonKey(lower, "post_region", iso)
                        || matchesJsonKey(lower, "publish_region", iso)
                        || matchesJsonKey(lower, "item_region", iso)
                        || matchesJsonKey(lower, "store_region", iso)
                        || matchesJsonKey(lower, "store_country", iso)
                        || matchesJsonKey(lower, "account_region", iso)
                        || matchesJsonKey(lower, "content_region", iso)
                        || matchesJsonKey(lower, "region_code", iso)
                        || matchesJsonKey(lower, "iso_country_code", iso)
                        || matchesJsonKey(lower, "page_poi_region_code", iso)
                        || matchesJsonKey(lower, "region_of_residence", iso)
                        || matchesJsonKey(lower, "gps_resolve_region", iso)
                        || matchesJsonKey(lower, "user_region", iso)
                        || matchesJsonKey(lower, "user_country", iso)
                        || matchesJsonKey(lower, "author_region", iso)
                        || matchesJsonKey(lower, "author_country", iso)
                        || matchesJsonKey(lower, "source_region", iso)
                        || matchesJsonKey(lower, "owner_region", iso)
                        || matchesJsonKey(lower, "music_region", iso)
                        || matchesJsonKey(lower, "artist_region", iso)
                        || matchesJsonKey(lower, "distribute_region", iso)
                        || matchesJsonKey(lower, "song_country", iso)
                        || matchesJsonKey(lower, "language", iso)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean matchesJsonKey(String json, String key, String val) {
            String q1 = "\"" + key + "\":\"" + val + "\"";
            String q2 = "\"" + key + "\": \"" + val + "\"";
            String q3 = "\"" + key + "\":\\\"" + val + "\\\"";
            String q4 = "\\\"" + key + "\\\":\\\"" + val + "\\\"";
            String q5 = "'" + key + "':'" + val + "'";
            String q6 = "'" + key + "': '" + val + "'";
            return json.contains(q1) || json.contains(q2) || json.contains(q3) || json.contains(q4) || json.contains(q5) || json.contains(q6);
        }
    }
}
