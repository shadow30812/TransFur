package app.transfur;

import android.content.*;
import android.database.sqlite.*;
import org.json.*;
import java.io.IOException;

/** One row per pending file. Completed jobs disappear only after a verified receipt. */
final class Jobs extends SQLiteOpenHelper {
    private static Jobs instance;
    static synchronized Jobs of(Context ctx) {
        if(instance==null) instance=new Jobs(ctx.getApplicationContext());
        return instance;
    }
    private Jobs(Context ctx) { this(ctx,"transfers.db",Transfers.PREF); }
    Jobs(Context ctx,String database,String preferences) {
        super(ctx,database,null,1,db->{ throw new SQLiteException("Queue damaged. Original database retained."); });
        legacy=ctx.getSharedPreferences(preferences,0);
    }
    private final SharedPreferences legacy;
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE jobs(id TEXT PRIMARY KEY NOT NULL, entry TEXT NOT NULL, priority INTEGER DEFAULT 0)");
        try { insert(db,new JSONArray(legacy.getString("queue","[]"))); }
        catch(JSONException e) { throw new SQLiteException("Cannot import saved jobs"); }
    }
    public void onUpgrade(SQLiteDatabase db,int from,int to) { throw new SQLiteException("Unsupported queue version"); }
    private void insert(SQLiteDatabase db,JSONArray jobs) throws JSONException {
        for(int i=0;i<jobs.length();i++) {
            JSONObject job=jobs.getJSONObject(i);
            db.execSQL("INSERT INTO jobs(id,entry) VALUES(?,?)",new Object[]{job.getString("id"),job.toString()});
        }
    }
    boolean append(JSONArray jobs,boolean onlyIfEmpty) throws JSONException {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            if(onlyIfEmpty && !empty()) return false;
            insert(db,jobs);
            db.setTransactionSuccessful();
            return true;
        } finally { db.endTransaction(); }
    }
    boolean empty() {
        try(var c=getReadableDatabase().rawQuery("SELECT 1 FROM jobs LIMIT 1",null)) { return !c.moveToFirst(); }
    }
    JSONArray list(int limit) throws JSONException {
        JSONArray jobs=new JSONArray();
        try(var c=getReadableDatabase().rawQuery("SELECT entry FROM jobs ORDER BY priority DESC,rowid LIMIT "+limit,null)) {
            while(c.moveToNext()) jobs.put(new JSONObject(c.getString(0)));
        }
        return jobs;
    }
    void first(String id) {
        getWritableDatabase().execSQL("UPDATE jobs SET priority=(SELECT COALESCE(MAX(priority),0)+1 FROM jobs) WHERE id=?",new Object[]{id});
    }
    void remove(String id) throws IOException {
        if(getWritableDatabase().delete("jobs","id=?",new String[]{id})!=1) throw new IOException("Queue changed");
    }
    void clear() { getWritableDatabase().delete("jobs",null,null); }
}
