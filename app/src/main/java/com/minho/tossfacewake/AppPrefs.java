package com.minho.tossfacewake;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;

import java.util.ArrayList;

final class AppPrefs {
    private static final String FILE = "toss_panel";
    static final String KEY_SLIDE_MS = "slide_ms";
    static final String KEY_PHOTO_SCALE = "photo_scale";
    static final String KEY_CAMERA_ID = "camera_id";
    static final String KEY_MONITOR = "monitor";
    static final String KEY_MODE = "monitor_mode";
    static final String KEY_PHOTOS = "photos";
    static final String KEY_APPS = "apps";
    static final String KEY_THEME_MODE = "theme_mode";
    static final String KEY_DEMO_ITEMS = "demo_items";
    static final String KEY_DEMO_HISTORY = "demo_history";

    private AppPrefs() { }

    static SharedPreferences get(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static long slideMs(Context context) {
        return get(context).getLong(KEY_SLIDE_MS, 60_000L);
    }

    static String photoScale(Context context) {
        return get(context).getString(KEY_PHOTO_SCALE, "fit");
    }

    static String cameraId(Context context) {
        return get(context).getString(KEY_CAMERA_ID, "AUTO");
    }

    static String themeMode(Context context) {
        return get(context).getString(KEY_THEME_MODE, "system");
    }

    static String monitorMode(Context context) {
        return get(context).getString(KEY_MODE, "motion");
    }

    static boolean alwaysOn(Context context) {
        return "always".equals(monitorMode(context));
    }

    static ArrayList<String> getList(Context context, String key) {
        ArrayList<String> values = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(get(context).getString(key, "[]"));
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty()) values.add(value);
            }
        } catch (Exception ignored) { }
        return values;
    }

    static void putList(Context context, String key, ArrayList<String> values) {
        JSONArray array = new JSONArray();
        for (String value : values) array.put(value);
        get(context).edit().putString(key, array.toString()).apply();
    }

    static ArrayList<Uri> getPhotoUris(Context context) {
        ArrayList<Uri> result = new ArrayList<>();
        for (String value : getList(context, KEY_PHOTOS)) {
            try { result.add(Uri.parse(value)); } catch (Exception ignored) { }
        }
        return result;
    }
}
