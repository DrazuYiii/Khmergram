package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.Utilities;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Client for the KHGram backend API at https://khgram.stillchooseyou.site/api/v1.
 *
 * No user accounts, phone numbers, Telegram user IDs, or message contents are
 * ever transmitted. Crash reporting is strictly opt-in.
 */
public final class KhmerGramBackend {

    public static final String BASE_URL = "https://khgram.stillchooseyou.site/api/v1";

    private static final String PREFS_NAME = "khmergram_backend";
    private static final String KEY_BLOCKLIST_VERSION = "blocklist_version";
    private static final String KEY_BLOCKLIST_ETAG = "blocklist_etag";
    private static final String KEY_BLOCKLIST_ENTRIES = "blocklist_entries";
    private static final String KEY_BLOCKLIST_LAST_FETCH = "blocklist_last_fetch";
    private static final String KEY_DISMISSED_ANNOUNCEMENT = "dismissed_announcement_id";
    private static final String KEY_CRASH_OPT_IN = "crash_opt_in";
    private static final String KEY_LAST_ANNOUNCEMENT_CHECK = "last_announcement_check";
    private static final String KEY_LAST_UPDATE_CHECK = "last_update_check";

    private static final long BLOCKLIST_POLL_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long BANNER_POLL_INTERVAL_MS = 60L * 60L * 1000L; // 1 hour

    private static boolean crashHandlerInstalled = false;

    public interface Callback<T> {
        void onResult(T result);
    }

    public static final class BlocklistEntry {
        public final String kind;
        public final String value;
        public final String reasonKm;
        public final String reasonEn;
        public final String severity;

        public BlocklistEntry(String kind, String value, String reasonKm, String reasonEn, String severity) {
            this.kind = kind;
            this.value = value;
            this.reasonKm = reasonKm;
            this.reasonEn = reasonEn;
            this.severity = severity;
        }
    }

    public static final class Announcement {
        public final int id;
        public final String titleKm;
        public final String bodyKm;
        public final String titleEn;
        public final String bodyEn;
        public final int priority;

        public Announcement(int id, String titleKm, String bodyKm, String titleEn, String bodyEn, int priority) {
            this.id = id;
            this.titleKm = titleKm;
            this.bodyKm = bodyKm;
            this.titleEn = titleEn;
            this.bodyEn = bodyEn;
            this.priority = priority;
        }

        public String displayTitle() {
            boolean kh = isKhmerLocale();
            if (kh && !titleKm.isEmpty()) return titleKm;
            if (!titleEn.isEmpty()) return titleEn;
            return titleKm;
        }

        public String displayBody() {
            if (!bodyKm.isEmpty() && !bodyEn.isEmpty()) {
                return bodyKm + "\n\n" + bodyEn;
            }
            return !bodyKm.isEmpty() ? bodyKm : bodyEn;
        }
    }

    public static final class UpdateInfo {
        public final boolean updateAvailable;
        public final boolean mandatory;
        public final String versionName;
        public final int versionCode;
        public final String downloadUrl;
        public final String sha256;
        public final String notes;

        public UpdateInfo(boolean updateAvailable, boolean mandatory, String versionName, int versionCode,
                          String downloadUrl, String sha256, String notes) {
            this.updateAvailable = updateAvailable;
            this.mandatory = mandatory;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
            this.notes = notes;
        }
    }

    public static final class TransferUploadResult {
        public final String code;
        public final String expiresAt;

        public TransferUploadResult(String code, String expiresAt) {
            this.code = code;
            this.expiresAt = expiresAt;
        }
    }

    private KhmerGramBackend() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static boolean isKhmerLocale() {
        try {
            String lang = LocaleController.getInstance().getCurrentLocale().getLanguage();
            return "km".equalsIgnoreCase(lang);
        } catch (Exception e) {
            return false;
        }
    }

    private static String getAppVersionName(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private static int getAppVersionCode(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    // -------------------------------------------------------------------------
    // Anti-scam blocklist (ETag + 6h poll)
    // -------------------------------------------------------------------------

    public static ArrayList<BlocklistEntry> getCachedBlocklist(Context context) {
        ArrayList<BlocklistEntry> list = new ArrayList<>();
        if (context == null) {
            return list;
        }
        String raw = prefs(context).getString(KEY_BLOCKLIST_ENTRIES, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String kind = o.optString("kind", "");
                String value = o.optString("value", "");
                if (!kind.isEmpty() && !value.isEmpty()) {
                    list.add(new BlocklistEntry(
                        kind,
                        value.toLowerCase(Locale.ROOT),
                        o.optString("reason_km", ""),
                        o.optString("reason_en", ""),
                        o.optString("severity", "warn")
                    ));
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public static void syncBlocklistIfNeeded(Context context) {
        if (context == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        SharedPreferences sp = prefs(appCtx);
        long now = System.currentTimeMillis();
        if (now - sp.getLong(KEY_BLOCKLIST_LAST_FETCH, 0L) < BLOCKLIST_POLL_INTERVAL_MS) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                int since = sp.getInt(KEY_BLOCKLIST_VERSION, 0);
                String etag = sp.getString(KEY_BLOCKLIST_ETAG, "");
                HttpURLConnection conn = openConnection(appCtx, BASE_URL + "/blocklist?since=" + since, "GET");
                if (!etag.isEmpty()) {
                    conn.setRequestProperty("If-None-Match", etag);
                }
                int code = conn.getResponseCode();
                if (code == 304) {
                    sp.edit().putLong(KEY_BLOCKLIST_LAST_FETCH, System.currentTimeMillis()).apply();
                    conn.disconnect();
                    return;
                }
                if (code >= 200 && code < 300) {
                    String body = readStream(conn.getInputStream());
                    String newEtag = conn.getHeaderField("ETag");
                    conn.disconnect();

                    JSONObject root = new JSONObject(body);
                    int newVersion = root.optInt("version", since);
                    JSONArray incoming = root.optJSONArray("entries");
                    JSONArray removed = root.optJSONArray("removed");

                    // Merge into existing cached entries by (kind + "|" + value)
                    HashMap<String, JSONObject> map = new HashMap<>();
                    if (since > 0) {
                        JSONArray existing = new JSONArray(sp.getString(KEY_BLOCKLIST_ENTRIES, "[]"));
                        for (int i = 0; i < existing.length(); i++) {
                            JSONObject o = existing.optJSONObject(i);
                            if (o != null) {
                                map.put(o.optString("kind") + "|" + o.optString("value").toLowerCase(Locale.ROOT), o);
                            }
                        }
                    }
                    if (removed != null) {
                        for (int i = 0; i < removed.length(); i++) {
                            JSONObject o = removed.optJSONObject(i);
                            if (o != null) {
                                map.remove(o.optString("kind") + "|" + o.optString("value").toLowerCase(Locale.ROOT));
                            }
                        }
                    }
                    if (incoming != null) {
                        for (int i = 0; i < incoming.length(); i++) {
                            JSONObject o = incoming.optJSONObject(i);
                            if (o != null) {
                                map.put(o.optString("kind") + "|" + o.optString("value").toLowerCase(Locale.ROOT), o);
                            }
                        }
                    }

                    JSONArray merged = new JSONArray();
                    for (JSONObject o : map.values()) {
                        merged.put(o);
                    }
                    SharedPreferences.Editor ed = sp.edit()
                        .putInt(KEY_BLOCKLIST_VERSION, newVersion)
                        .putString(KEY_BLOCKLIST_ENTRIES, merged.toString())
                        .putLong(KEY_BLOCKLIST_LAST_FETCH, System.currentTimeMillis());
                    if (newEtag != null) {
                        ed.putString(KEY_BLOCKLIST_ETAG, newEtag);
                    }
                    ed.apply();
                    KhmerGramSafety.reloadDynamicBlocklist(appCtx);
                } else {
                    conn.disconnect();
                }
            } catch (Exception ignored) {
            }
        });
    }

    // -------------------------------------------------------------------------
    // Announcements & Update Check
    // -------------------------------------------------------------------------

    public static void fetchAnnouncementsIfNeeded(Context context, Callback<Announcement> callback) {
        if (context == null || callback == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        SharedPreferences sp = prefs(appCtx);
        long now = System.currentTimeMillis();
        if (now - sp.getLong(KEY_LAST_ANNOUNCEMENT_CHECK, 0L) < BANNER_POLL_INTERVAL_MS) {
            return;
        }
        sp.edit().putLong(KEY_LAST_ANNOUNCEMENT_CHECK, now).apply();
        Utilities.globalQueue.postRunnable(() -> {
            Announcement best = null;
            try {
                String ver = URLEncoder.encode(getAppVersionName(appCtx), "UTF-8");
                String lang = isKhmerLocale() ? "km" : "en";
                HttpURLConnection conn = openConnection(appCtx, BASE_URL + "/announcements?version=" + ver + "&lang=" + lang, "GET");
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    JSONObject root = new JSONObject(readStream(conn.getInputStream()));
                    JSONArray arr = root.optJSONArray("announcements");
                    int dismissedId = sp.getInt(KEY_DISMISSED_ANNOUNCEMENT, 0);
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            int id = o.optInt("id", 0);
                            if (id <= dismissedId) continue;
                            int priority = o.optInt("priority", 0);
                            if (best == null || priority > best.priority) {
                                best = new Announcement(
                                    id,
                                    o.optString("title_km", ""),
                                    o.optString("body_km", ""),
                                    o.optString("title_en", ""),
                                    o.optString("body_en", ""),
                                    priority
                                );
                            }
                        }
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final Announcement result = best;
            if (result != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(result));
            }
        });
    }

    public static void dismissAnnouncement(Context context, int id) {
        if (context == null) return;
        SharedPreferences sp = prefs(context);
        int current = sp.getInt(KEY_DISMISSED_ANNOUNCEMENT, 0);
        if (id > current) {
            sp.edit().putInt(KEY_DISMISSED_ANNOUNCEMENT, id).apply();
        }
    }

    public static void checkForUpdate(Context context, boolean force, Callback<UpdateInfo> callback) {
        if (context == null || callback == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        SharedPreferences sp = prefs(appCtx);
        long now = System.currentTimeMillis();
        if (!force && now - sp.getLong(KEY_LAST_UPDATE_CHECK, 0L) < BLOCKLIST_POLL_INTERVAL_MS) {
            return;
        }
        sp.edit().putLong(KEY_LAST_UPDATE_CHECK, now).apply();
        Utilities.globalQueue.postRunnable(() -> {
            UpdateInfo info = null;
            try {
                String ver = URLEncoder.encode(getAppVersionName(appCtx), "UTF-8");
                int verCode = getAppVersionCode(appCtx);
                HttpURLConnection conn = openConnection(appCtx,
                    BASE_URL + "/update?version=" + ver + "&version_code=" + verCode, "GET");
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    JSONObject root = new JSONObject(readStream(conn.getInputStream()));
                    boolean avail = root.optBoolean("update_available", false);
                    boolean mandatory = root.optBoolean("mandatory", false);
                    JSONObject latest = root.optJSONObject("latest");
                    if (avail && latest != null) {
                        String url = latest.optString("download_url", latest.optString("url", ""));
                        if (url.startsWith("https://")) {
                            String notesKm = latest.optString("notes_km", "");
                            String notesEn = latest.optString("notes_en", "");
                            String notes = (!notesKm.isEmpty() && !notesEn.isEmpty())
                                ? (notesKm + "\n\n" + notesEn)
                                : (!notesKm.isEmpty() ? notesKm : notesEn);
                            info = new UpdateInfo(
                                true,
                                mandatory,
                                latest.optString("version_name", ""),
                                latest.optInt("version_code", 0),
                                url,
                                latest.optString("sha256", ""),
                                notes
                            );
                        }
                    } else if (force) {
                        info = new UpdateInfo(false, false, "", 0, "", "", "");
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final UpdateInfo result = info;
            if (result != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(result));
            } else if (force) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(null));
            }
        });
    }

    // -------------------------------------------------------------------------
    // Anonymous Scam Report
    // -------------------------------------------------------------------------

    public static void submitScamReport(Context context, String kind, String value, String category, String note, Callback<Boolean> callback) {
        if (context == null || value == null || value.trim().isEmpty()) {
            if (callback != null) AndroidUtilities.runOnUIThread(() -> callback.onResult(false));
            return;
        }
        final Context appCtx = context.getApplicationContext();
        Utilities.globalQueue.postRunnable(() -> {
            boolean ok = false;
            try {
                JSONObject body = new JSONObject();
                body.put("kind", kind);
                body.put("value", value.trim());
                body.put("category", category);
                if (note != null && !note.trim().isEmpty()) {
                    String trimmedNote = note.trim();
                    if (trimmedNote.length() > 500) {
                        trimmedNote = trimmedNote.substring(0, 500);
                    }
                    body.put("note", trimmedNote);
                }
                HttpURLConnection conn = openConnection(appCtx, BASE_URL + "/report", "POST");
                writeJsonBody(conn, body.toString());
                int code = conn.getResponseCode();
                ok = code >= 200 && code < 300;
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final boolean result = ok;
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(result));
            }
        });
    }

    // -------------------------------------------------------------------------
    // Anonymous Crash Reports (Opt-in Only)
    // -------------------------------------------------------------------------

    public static boolean isCrashOptIn(Context context) {
        return context != null && prefs(context).getBoolean(KEY_CRASH_OPT_IN, false);
    }

    public static void setCrashOptIn(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_CRASH_OPT_IN, enabled).apply();
        if (enabled) {
            installCrashHandlerIfOptedIn(context);
        }
    }

    public static synchronized void installCrashHandlerIfOptedIn(Context context) {
        if (context == null || crashHandlerInstalled || !isCrashOptIn(context)) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        crashHandlerInstalled = true;
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            if (isCrashOptIn(appCtx) && throwable != null) {
                sendCrashReportSync(appCtx, throwable);
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            }
        });
    }

    private static void sendCrashReportSync(Context context, Throwable throwable) {
        Thread t = new Thread(() -> {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append(throwable.getClass().getName());
                if (throwable.getMessage() != null) {
                    sb.append(": ").append(scrubPersonalData(throwable.getMessage()));
                }
                for (StackTraceElement el : throwable.getStackTrace()) {
                    sb.append("\n  at ").append(el.toString());
                    if (sb.length() > 3500) {
                        break;
                    }
                }
                JSONObject body = new JSONObject();
                body.put("app_version", getAppVersionName(context));
                body.put("version_code", getAppVersionCode(context));
                body.put("android_version", Build.VERSION.RELEASE);
                body.put("device_model", Build.MANUFACTURER + " " + Build.MODEL);
                body.put("exception_type", throwable.getClass().getSimpleName());
                body.put("stack_trace", sb.toString());

                HttpURLConnection conn = openConnection(context, BASE_URL + "/crash", "POST");
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                writeJsonBody(conn, body.toString());
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception ignored) {
            }
        });
        t.start();
        try {
            t.join(2500);
        } catch (InterruptedException ignored) {
        }
    }

    private static String scrubPersonalData(String input) {
        if (input == null) return "";
        // Scrub potential phone numbers and long numeric IDs
        String out = input.replaceAll("\\+?\\d{7,15}", "[REDACTED]");
        return out.length() > 300 ? out.substring(0, 300) : out;
    }

    // -------------------------------------------------------------------------
    // Pairing Transfer (Client-side AES-256-GCM encryption)
    // -------------------------------------------------------------------------

    public static void uploadEncryptedQuickReplies(Context context, String plaintextJson, String pin, Callback<TransferUploadResult> callback) {
        if (context == null || callback == null) return;
        final Context appCtx = context.getApplicationContext();
        Utilities.globalQueue.postRunnable(() -> {
            TransferUploadResult result = null;
            try {
                String ciphertext = encryptWithPin(plaintextJson, pin);
                JSONObject body = new JSONObject();
                body.put("ciphertext", ciphertext);
                HttpURLConnection conn = openConnection(appCtx, BASE_URL + "/transfer", "POST");
                writeJsonBody(conn, body.toString());
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    JSONObject resp = new JSONObject(readStream(conn.getInputStream()));
                    String transferCode = resp.optString("code", "");
                    String expiresAt = resp.optString("expires_at", "");
                    if (!transferCode.isEmpty()) {
                        result = new TransferUploadResult(transferCode, expiresAt);
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final TransferUploadResult finalResult = result;
            AndroidUtilities.runOnUIThread(() -> callback.onResult(finalResult));
        });
    }

    public static void downloadEncryptedQuickReplies(Context context, String transferCode, String pin, Callback<String> callback) {
        if (context == null || callback == null) return;
        final Context appCtx = context.getApplicationContext();
        Utilities.globalQueue.postRunnable(() -> {
            String plaintext = null;
            try {
                String safeCode = URLEncoder.encode(transferCode.trim(), "UTF-8");
                HttpURLConnection conn = openConnection(appCtx, BASE_URL + "/transfer/" + safeCode, "GET");
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    JSONObject resp = new JSONObject(readStream(conn.getInputStream()));
                    String ciphertext = resp.optString("ciphertext", "");
                    if (!ciphertext.isEmpty()) {
                        plaintext = decryptWithPin(ciphertext, pin);
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final String finalPlaintext = plaintext;
            AndroidUtilities.runOnUIThread(() -> callback.onResult(finalPlaintext));
        });
    }

    private static String encryptWithPin(String plaintext, String pin) throws Exception {
        SecureRandom rng = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        rng.nextBytes(salt);
        rng.nextBytes(iv);

        SecretKeySpec key = deriveKey(pin, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        byte[] packed = new byte[1 + salt.length + iv.length + encrypted.length];
        packed[0] = 1; // format version
        System.arraycopy(salt, 0, packed, 1, salt.length);
        System.arraycopy(iv, 0, packed, 1 + salt.length, iv.length);
        System.arraycopy(encrypted, 0, packed, 1 + salt.length + iv.length, encrypted.length);
        return Base64.encodeToString(packed, Base64.NO_WRAP);
    }

    private static String decryptWithPin(String base64, String pin) throws Exception {
        byte[] packed = Base64.decode(base64, Base64.DEFAULT);
        if (packed.length < 30 || packed[0] != 1) {
            throw new IllegalArgumentException("Invalid payload");
        }
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        byte[] encrypted = new byte[packed.length - 29];
        System.arraycopy(packed, 1, salt, 0, 16);
        System.arraycopy(packed, 17, iv, 0, 12);
        System.arraycopy(packed, 29, encrypted, 0, encrypted.length);

        SecretKeySpec key = deriveKey(pin, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] decrypted = cipher.doFinal(encrypted);
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    private static SecretKeySpec deriveKey(String pin, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, 10000, 256);
        SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] keyBytes = skf.generateSecret(spec).getEncoded();
        return new SecretKeySpec(keyBytes, "AES");
    }

    // -------------------------------------------------------------------------
    // HTTP helpers
    // -------------------------------------------------------------------------

    private static HttpURLConnection openConnection(Context context, String urlStr, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "KHGram/" + getAppVersionName(context));
        return conn;
    }

    private static void writeJsonBody(HttpURLConnection conn, String json) throws Exception {
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
