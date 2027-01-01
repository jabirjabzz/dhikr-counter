package com.jabir.dhikr;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Calendar;
import java.util.Locale;

/** Everything is written to the database the moment it is counted, so nothing is lost if the phone stops. */
final class Store extends SQLiteOpenHelper {
    private static Store one;
    private final File dir;

    static synchronized Store get(Context c) {
        if (one == null) one = new Store(c.getApplicationContext());
        return one;
    }

    private Store(Context c) {
        super(c, "dhikr.db", null, 1);
        dir = c.getFilesDir();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE dhikr(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, target INTEGER NOT NULL,"
                + " round INTEGER NOT NULL DEFAULT 0, sens INTEGER NOT NULL DEFAULT 0, used INTEGER NOT NULL DEFAULT 0,"
                + " deleted INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE counts(dhikr INTEGER NOT NULL, day TEXT NOT NULL, hour INTEGER NOT NULL,"
                + " voice INTEGER NOT NULL DEFAULT 0, tap INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(dhikr, day, hour))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int a, int b) { }

    /** Adds one, or takes one back. Returns the count of the current round. */
    synchronized int count(long id, boolean voice, int delta) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (delta > 0) {
                Calendar c = Calendar.getInstance();
                String day = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
                Object[] key = {id, day, c.get(Calendar.HOUR_OF_DAY)};
                db.execSQL("INSERT OR IGNORE INTO counts(dhikr, day, hour) VALUES(?,?,?)", key);
                String col = voice ? "voice" : "tap";
                db.execSQL("UPDATE counts SET " + col + "=" + col + "+1 WHERE dhikr=? AND day=? AND hour=?", key);
                db.execSQL("UPDATE dhikr SET round=round+1, used=? WHERE id=?", new Object[]{System.currentTimeMillis(), id});
            } else if (round(id) > 0) {
                Cursor q = db.rawQuery("SELECT rowid, voice FROM counts WHERE dhikr=? AND voice+tap>0 ORDER BY day DESC, hour DESC LIMIT 1", new String[]{"" + id});
                if (q.moveToFirst()) {
                    String col = q.getInt(1) > 0 ? "voice" : "tap";
                    db.execSQL("UPDATE counts SET " + col + "=" + col + "-1 WHERE rowid=?", new Object[]{q.getLong(0)});
                }
                q.close();
                db.execSQL("UPDATE dhikr SET round=round-1 WHERE id=?", new Object[]{id});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return round(id);
    }

    /** Removes everything counted today for one dhikr and sets its round to 0. */
    synchronized void clearToday(long id) {
        Calendar c = Calendar.getInstance();
        String day = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        getWritableDatabase().delete("counts", "dhikr=? AND day=?", new String[]{"" + id, day});
        set(id, "round", 0);
    }

    synchronized int round(long id) { return number("SELECT round FROM dhikr WHERE id=?", id); }
    synchronized int target(long id) { return number("SELECT target FROM dhikr WHERE id=?", id); }
    synchronized int sens(long id) { return number("SELECT sens FROM dhikr WHERE id=?", id); }

    private int number(String sql, long id) {
        Cursor q = getReadableDatabase().rawQuery(sql, new String[]{"" + id});
        int n = q.moveToFirst() ? q.getInt(0) : 0;
        q.close();
        return n;
    }

    synchronized String name(long id) {
        Cursor q = getReadableDatabase().rawQuery("SELECT name FROM dhikr WHERE id=?", new String[]{"" + id});
        String n = q.moveToFirst() ? q.getString(0) : "";
        q.close();
        return n;
    }

    synchronized long save(long id, String name, int target, int sens) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        v.put("target", target);
        v.put("sens", sens);
        if (id > 0) { getWritableDatabase().update("dhikr", v, "id=?", new String[]{"" + id}); return id; }
        v.put("used", System.currentTimeMillis());
        return getWritableDatabase().insert("dhikr", null, v);
    }

    synchronized void set(long id, String column, long value) {
        ContentValues v = new ContentValues();
        v.put(column, value);
        getWritableDatabase().update("dhikr", v, "id=?", new String[]{"" + id});
    }

    synchronized JSONArray list() throws JSONException {
        JSONArray out = new JSONArray();
        Cursor q = getReadableDatabase().rawQuery("SELECT id, name, target, round, sens, deleted FROM dhikr ORDER BY used DESC", null);
        while (q.moveToNext()) {
            JSONObject o = new JSONObject();
            o.put("id", q.getLong(0)).put("name", q.getString(1)).put("target", q.getInt(2)).put("round", q.getInt(3))
                    .put("sens", q.getInt(4)).put("deleted", q.getInt(5) != 0).put("taught", voiceFile(q.getLong(0)).exists());
            out.put(o);
        }
        q.close();
        return out;
    }

    /** Rows of [dhikr, day, hour, voice, tap]. */
    synchronized JSONArray stats() {
        JSONArray out = new JSONArray();
        Cursor q = getReadableDatabase().rawQuery("SELECT dhikr, day, hour, voice, tap FROM counts WHERE voice+tap>0 ORDER BY day, hour", null);
        while (q.moveToNext())
            out.put(new JSONArray().put(q.getLong(0)).put(q.getString(1)).put(q.getInt(2)).put(q.getInt(3)).put(q.getInt(4)));
        q.close();
        return out;
    }

    private File voiceFile(long id) { return new File(dir, "voice3-" + id + ".bin"); }

    void saveVoice(long id, Voice v) throws IOException {
        File tmp = new File(dir, "voice3-" + id + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { v.write(o); }
        if (!tmp.renameTo(voiceFile(id))) throw new IOException("could not save");
    }

    Voice loadVoice(long id) throws IOException {
        try (FileInputStream i = new FileInputStream(voiceFile(id))) { return Voice.read(i); }
    }
}
