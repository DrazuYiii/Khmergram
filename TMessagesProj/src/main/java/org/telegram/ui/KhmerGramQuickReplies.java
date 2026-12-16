package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.LocaleController;

import java.util.ArrayList;
import java.util.List;

/**
 * Local storage and JSON export/import for KHGram quick-reply templates.
 *
 * Stored strictly on-device in SharedPreferences unless the user explicitly
 * exports JSON or initiates a pairing transfer.
 */
public final class KhmerGramQuickReplies {

    private static final String PREFS_NAME = "khmergram_quick_replies";
    private static final String KEY_TEMPLATES = "templates_json";

    public static final class Template {
        public String title;
        public String text;

        public Template(String title, String text) {
            this.title = title == null ? "" : title.trim();
            this.text = text == null ? "" : text.trim();
        }

        public String displayLabel() {
            if (!title.isEmpty()) {
                return title;
            }
            String oneLine = text.replace('\n', ' ').trim();
            if (oneLine.length() > 60) {
                return oneLine.substring(0, 57) + "...";
            }
            return oneLine;
        }
    }

    private KhmerGramQuickReplies() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static ArrayList<Template> getDefaultTemplates() {
        ArrayList<Template> defaults = new ArrayList<>();
        for (int resId : KhmerGramSafety.QUICK_REPLY_RES) {
            String value = LocaleController.getString(resId);
            if (value != null && !value.trim().isEmpty()) {
                defaults.add(new Template("", value));
            }
        }
        return defaults;
    }

    public static synchronized ArrayList<Template> getTemplates(Context context) {
        if (context == null) {
            return getDefaultTemplates();
        }
        SharedPreferences sp = prefs(context);
        if (!sp.contains(KEY_TEMPLATES)) {
            ArrayList<Template> defaults = getDefaultTemplates();
            saveTemplates(context, defaults);
            return defaults;
        }
        String raw = sp.getString(KEY_TEMPLATES, "[]");
        ArrayList<Template> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Template t = parseTemplateItem(arr.opt(i));
                if (t != null) {
                    list.add(t);
                }
            }
        } catch (JSONException ignored) {
            return getDefaultTemplates();
        }
        return list;
    }

    public static synchronized void saveTemplates(Context context, List<Template> templates) {
        if (context == null) {
            return;
        }
        JSONArray arr = new JSONArray();
        if (templates != null) {
            for (Template t : templates) {
                if (t == null || t.text.trim().isEmpty()) {
                    continue;
                }
                JSONObject obj = new JSONObject();
                try {
                    obj.put("title", t.title);
                    obj.put("text", t.text);
                    arr.put(obj);
                } catch (JSONException ignored) {
                }
            }
        }
        prefs(context).edit().putString(KEY_TEMPLATES, arr.toString()).apply();
    }

    public static synchronized void addTemplate(Context context, String title, String text) {
        ArrayList<Template> list = getTemplates(context);
        list.add(new Template(title, text));
        saveTemplates(context, list);
    }

    public static synchronized void updateTemplate(Context context, int index, String title, String text) {
        ArrayList<Template> list = getTemplates(context);
        if (index >= 0 && index < list.size()) {
            list.set(index, new Template(title, text));
            saveTemplates(context, list);
        }
    }

    public static synchronized void deleteTemplate(Context context, int index) {
        ArrayList<Template> list = getTemplates(context);
        if (index >= 0 && index < list.size()) {
            list.remove(index);
            saveTemplates(context, list);
        }
    }

    public static synchronized void moveTemplate(Context context, int fromIndex, int toIndex) {
        ArrayList<Template> list = getTemplates(context);
        if (fromIndex < 0 || fromIndex >= list.size() || toIndex < 0 || toIndex >= list.size() || fromIndex == toIndex) {
            return;
        }
        Template item = list.remove(fromIndex);
        list.add(toIndex, item);
        saveTemplates(context, list);
    }

    public static synchronized void resetDefaults(Context context) {
        saveTemplates(context, getDefaultTemplates());
    }

    public static String exportJson(Context context) {
        ArrayList<Template> list = getTemplates(context);
        JSONObject root = new JSONObject();
        JSONArray arr = new JSONArray();
        try {
            root.put("app", "KHGram");
            root.put("version", 1);
            for (Template t : list) {
                JSONObject obj = new JSONObject();
                obj.put("title", t.title);
                obj.put("text", t.text);
                arr.put(obj);
            }
            root.put("quick_replies", arr);
            return root.toString(2);
        } catch (JSONException e) {
            return "{\"app\":\"KHGram\",\"version\":1,\"quick_replies\":[]}";
        }
    }

    /**
     * Imports quick replies from JSON (either {"quick_replies":[...]} or [...]).
     * Returns the number of imported templates, or throws JSONException on invalid input.
     */
    public static synchronized int importJson(Context context, String json, boolean replace) throws JSONException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("Empty JSON");
        }
        String trimmed = json.trim();
        JSONArray arr;
        if (trimmed.startsWith("[")) {
            arr = new JSONArray(trimmed);
        } else {
            JSONObject obj = new JSONObject(trimmed);
            if (obj.has("quick_replies")) {
                arr = obj.getJSONArray("quick_replies");
            } else if (obj.has("templates")) {
                arr = obj.getJSONArray("templates");
            } else {
                throw new JSONException("Missing quick_replies array");
            }
        }
        ArrayList<Template> imported = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            Template t = parseTemplateItem(arr.opt(i));
            if (t != null) {
                imported.add(t);
            }
        }
        if (imported.isEmpty()) {
            throw new JSONException("No valid templates found");
        }
        if (replace) {
            saveTemplates(context, imported);
        } else {
            ArrayList<Template> merged = getTemplates(context);
            merged.addAll(imported);
            saveTemplates(context, merged);
        }
        return imported.size();
    }

    private static Template parseTemplateItem(Object rawItem) {
        if (rawItem instanceof String) {
            String text = ((String) rawItem).trim();
            return text.isEmpty() ? null : new Template("", text);
        }
        if (rawItem instanceof JSONObject) {
            JSONObject obj = (JSONObject) rawItem;
            String title = obj.optString("title", "");
            String text = obj.optString("text", "");
            if (text.trim().isEmpty()) {
                return null;
            }
            return new Template(title, text);
        }
        return null;
    }
}
