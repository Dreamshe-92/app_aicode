package com.gyp.desktop.pet;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Lightweight local memory store: recent dialogue + long-term facts in native SQLite. */
final class MemoryDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "guanyin_ai_memory.db";

    MemoryDb(Context ctx) { super(ctx, DB_NAME, null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS messages (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, content TEXT NOT NULL, ts INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS memories (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT, content TEXT NOT NULL, ts INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }

    synchronized void addMessage(String role, String content) {
        if (content == null || content.trim().isEmpty()) return;
        ContentValues cv = new ContentValues();
        cv.put("role", role);
        cv.put("content", content.trim());
        cv.put("ts", System.currentTimeMillis());
        getWritableDatabase().insert("messages", null, cv);
    }

    /** Recent N messages in chronological order as OpenAI message JSON objects. */
    synchronized JSONArray recentMessagesJson(int limit) {
        JSONArray out = new JSONArray();
        SQLiteDatabase db = getReadableDatabase();
        List<JSONObject> tmp = new ArrayList<>();
        try (Cursor c = db.query("messages", new String[]{"role", "content"}, null, null, null, null, "_id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                try {
                    o.put("role", c.getString(0));
                    o.put("content", c.getString(1));
                } catch (Exception ignored) {}
                tmp.add(o);
            }
        }
        for (int i = tmp.size() - 1; i >= 0; i--) out.put(tmp.get(i));
        return out;
    }

    /** Chat UI history in chronological order. */
    synchronized List<String[]> listRecentRows(int limit) {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("messages", new String[]{"_id", "role", "content", "ts"},
                null, null, null, null, "_id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) out.add(new String[]{c.getString(0), c.getString(1), c.getString(2), c.getString(3)});
        }
        java.util.Collections.reverse(out);
        return out;
    }

    synchronized void deleteMessage(long id) {
        getWritableDatabase().delete("messages", "_id=?", new String[]{String.valueOf(id)});
    }

    synchronized void addMemory(String fact) {
        if (fact == null) return;
        String clean = fact.trim().replace("\n", " ");
        if (clean.isEmpty() || clean.length() < 2) return;
        if (clean.length() > 140) clean = clean.substring(0, 140);
        ContentValues cv = new ContentValues();
        cv.put("content", clean);
        cv.put("ts", System.currentTimeMillis());
        getWritableDatabase().insert("memories", null, cv);
    }

    /** Pick recent memories plus keyword-matching ones relevant to the current prompt. */
    synchronized List<String> pickRelevantMemories(String userQuery, int maxCount) {
        List<String> scored = new ArrayList<>();
        List<String> pool = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("memories", new String[]{"content"}, null, null, null, null, "_id DESC", "60")) {
            while (c.moveToNext()) pool.add(c.getString(0));
        }
        String q = userQuery == null ? "" : userQuery;
        for (String m : pool) {
            int score = 0;
            if (q.length() >= 2) {
                for (int i = 0; i + 2 <= q.length(); i++) {
                    String gram = q.substring(i, i + 2).trim();
                    if (gram.length() == 2 && m.contains(gram)) score += 2;
                }
            }
            if (m.contains(q) && !q.isEmpty()) score += 5;
            if (score > 0) scored.add(m);
        }
        // Always include a few most recent facts as baseline memory.
        for (int i = 0; i < Math.min(8, pool.size()); i++) {
            String m = pool.get(i);
            if (!scored.contains(m)) scored.add(m);
        }
        return scored.size() > maxCount ? new ArrayList<>(scored.subList(0, maxCount)) : scored;
    }

    synchronized List<String[]> listMemories(int limit) {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("memories", new String[]{"_id", "content", "ts"},
                null, null, null, null, "_id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) out.add(new String[]{c.getString(0), c.getString(1), c.getString(2)});
        }
        return out;
    }

    synchronized void deleteMemory(long id) {
        getWritableDatabase().delete("memories", "_id=?", new String[]{String.valueOf(id)});
    }

    synchronized int countMemories() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM memories", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    synchronized void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("messages", null, null);
        db.delete("memories", null, null);
    }
}
