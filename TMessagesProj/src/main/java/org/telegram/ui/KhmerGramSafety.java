package org.telegram.ui;

import android.content.Context;

import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * KhmerGram anti-scam helpers.
 *
 * KhmerGram is an unofficial third-party Telegram client. These helpers only
 * warn the user about risky incoming text/links. They never block, delete or
 * send anything on the user's behalf.
 */
public final class KhmerGramSafety {

    public static final int RISK_NONE = 0;
    public static final int RISK_CODE = 1;
    public static final int RISK_MONEY = 2;
    public static final int RISK_LINK = 3;

    private static final Pattern URL_PATTERN = Pattern.compile(
        "(?i)\\b(?:https?://|www\\.)[^\\s]+|\\b[a-z0-9-]+\\.(?:com|net|org|io|me|xyz|top|click|site|online|vip|cc|ly|gd|gy)\\b[^\\s]*");

    private static final String[] SHORTENER_HOSTS = {
        "bit.ly", "tinyurl.com", "t.co", "rb.gy", "cutt.ly", "is.gd", "shorturl.at",
        "rebrand.ly", "bl.ink", "s.id", "gg.gg", "v.gd", "qr.ae"
    };

    private static volatile ArrayList<KhmerGramBackend.BlocklistEntry> dynamicEntries = new ArrayList<>();

    private KhmerGramSafety() {
    }

    public static void reloadDynamicBlocklist(Context context) {
        if (context != null) {
            dynamicEntries = KhmerGramBackend.getCachedBlocklist(context);
        }
    }

    public static void ensureDynamicBlocklistLoaded(Context context) {
        if (dynamicEntries.isEmpty() && context != null) {
            dynamicEntries = KhmerGramBackend.getCachedBlocklist(context);
        }
    }

    /** Returns a RISK_* value for an incoming message text. */
    public static int riskForText(String text) {
        if (text == null || text.isEmpty()) {
            return RISK_NONE;
        }
        String lower = text.toLowerCase(Locale.ROOT);

        boolean mentionsCode = containsAny(lower,
            "otp", "login code", "verification code", "confirmation code", "security code",
            "code telegram", "telegram code", "លេខកូដ", "កូដចូល", "កូដផ្ទៀងផ្ទាត់");
        boolean asksToShare = containsAny(lower,
            "send", "share", "give", "tell", "forward", "ផ្ញើ", "ប្រាប់", "ឲ្យខ្ញុំ", "អោយខ្ញុំ");
        if (mentionsCode && asksToShare) {
            return RISK_CODE;
        }

        boolean mentionsMoney = containsAny(lower,
            "transfer", "send money", "pay now", "wallet", "khqr", "aba", "wing", "truemoney",
            "usdt", "crypto", "gift card", "ផ្ញើលុយ", "បាញ់លុយ", "វេរលុយ", "ផ្ទេរលុយ", "បង់លុយ");
        boolean urgent = containsAny(lower,
            "urgent", "now", "quickly", "immediately", "ឥឡូវ", "ប្រញាប់", "ភ្លាម");
        if (mentionsMoney && (asksToShare || urgent)) {
            return RISK_MONEY;
        }

        java.util.regex.Matcher matcher = URL_PATTERN.matcher(text);
        while (matcher.find()) {
            if (isSuspiciousUrl(matcher.group())) {
                return RISK_LINK;
            }
        }
        return RISK_NONE;
    }

    /** True for shortened, lookalike or otherwise suspicious links. */
    public static boolean isSuspiciousUrl(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        String host = lower;
        int scheme = host.indexOf("://");
        if (scheme >= 0) {
            host = host.substring(scheme + 3);
        }
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        int at = host.lastIndexOf('@');
        if (at >= 0) {
            host = host.substring(at + 1);
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }

        for (String shortener : SHORTENER_HOSTS) {
            if (host.equals(shortener) || host.endsWith("." + shortener)) {
                return true;
            }
        }
        // Raw IP hosts and punycode lookalikes.
        if (host.matches("\\d{1,3}(\\.\\d{1,3}){3}") || host.contains("xn--")) {
            return true;
        }
        // Lookalikes of well-known brands (but not the real domains).
        String[] brands = {"telegram", "telegrarn", "telegam", "teleram", "facebook", "facebok", "aba-bank", "khqr"};
        String[] realHosts = {"telegram.org", "t.me", "facebook.com", "ababank.com"};
        for (String brand : brands) {
            if (host.contains(brand)) {
                boolean real = false;
                for (String realHost : realHosts) {
                    if (host.equals(realHost) || host.endsWith("." + realHost)) {
                        real = true;
                        break;
                    }
                }
                if (!real) {
                    return true;
                }
            }
        }
        // Excessive subdomains are a common phishing trick.
        int dots = 0;
        for (int i = 0; i < host.length(); i++) {
            if (host.charAt(i) == '.') {
                dots++;
            }
        }
        if (dots >= 4) {
            return true;
        }

        // Dynamic blocklist entries synced from backend.
        ArrayList<KhmerGramBackend.BlocklistEntry> entries = dynamicEntries;
        for (int i = 0; i < entries.size(); i++) {
            KhmerGramBackend.BlocklistEntry entry = entries.get(i);
            if ("domain".equals(entry.kind)) {
                if (host.equals(entry.value) || host.endsWith("." + entry.value)) {
                    return true;
                }
            } else if ("url_pattern".equals(entry.kind)) {
                if (matchesWildcard(lower, entry.value) || matchesWildcard(host, entry.value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesWildcard(String text, String pattern) {
        if (pattern == null || pattern.isEmpty()) return false;
        StringBuilder regex = new StringBuilder("^.*");
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        regex.append(".*$");
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE).matcher(text).matches();
    }

    public static int warningStringRes(int risk) {
        switch (risk) {
            case RISK_CODE:
                return R.string.KhmerGramScamCode;
            case RISK_MONEY:
                return R.string.KhmerGramScamMoney;
            case RISK_LINK:
                return R.string.KhmerGramScamLink;
            default:
                return R.string.KhmerGramScamNone;
        }
    }

    /** Preset quick-reply templates (inserted into the input only on tap). */
    public static final int[] QUICK_REPLY_RES = {
        R.string.KhmerGramReplyGreeting,
        R.string.KhmerGramReplyPrice,
        R.string.KhmerGramReplyTopUp,
        R.string.KhmerGramReplyWait,
        R.string.KhmerGramReplyDone,
        R.string.KhmerGramReplyThanks
    };

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
