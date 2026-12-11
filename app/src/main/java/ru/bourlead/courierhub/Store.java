package ru.bourlead.courierhub;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.time.*;
import java.util.*;

final class Store extends SQLiteOpenHelper {
    static final String MAG="magnit", WB="wb";
    static Store instance;
    static synchronized Store get(Context c){if(instance==null)instance=new Store(c.getApplicationContext());return instance;}
    private Store(Context c){super(c,"courierhub.db",null,3);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE earnings(source TEXT NOT NULL, id TEXT NOT NULL, day TEXT NOT NULL, cents INTEGER NOT NULL, quality INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(source,id))");
        db.execSQL("CREATE INDEX day_index ON earnings(day)");
        db.execSQL("CREATE TABLE goals(day TEXT PRIMARY KEY, cents INTEGER NOT NULL)");
        createPeriods(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){if(oldVersion<2)createPeriods(db);if(oldVersion<3)db.execSQL("ALTER TABLE earnings ADD COLUMN quality INTEGER NOT NULL DEFAULT 1");}
    private void createPeriods(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS periods(source TEXT NOT NULL, first_day TEXT NOT NULL, last_day TEXT NOT NULL, cents INTEGER NOT NULL, updated INTEGER NOT NULL, PRIMARY KEY(source,first_day,last_day))");}
    void savePeriod(String source,Parser.Period p){ContentValues v=new ContentValues();v.put("source",source);v.put("first_day",p.first.toString());v.put("last_day",p.last.toString());v.put("cents",p.cents);v.put("updated",System.currentTimeMillis());getWritableDatabase().insertWithOnConflict("periods",null,v,SQLiteDatabase.CONFLICT_REPLACE);}
    Long exact(String source,LocalDate a,LocalDate b){try(Cursor c=getReadableDatabase().rawQuery("SELECT cents FROM periods WHERE source=? AND first_day=? AND last_day=?",new String[]{source,a.toString(),b.toString()})){return c.moveToFirst()?c.getLong(0):null;}}
    long exactTime(String source,LocalDate a,LocalDate b){try(Cursor c=getReadableDatabase().rawQuery("SELECT updated FROM periods WHERE source=? AND first_day=? AND last_day=?",new String[]{source,a.toString(),b.toString()})){return c.moveToFirst()?c.getLong(0):0;}}
    long total(String source,LocalDate a,LocalDate b){Long v=exact(source,a,b);if(v!=null)return v;return sum(source,a,b);}
    boolean confirmed(String source,LocalDate a,LocalDate b){return exact(source,a,b)!=null;}
    boolean hasDay(String source,LocalDate d){return hasTotal(source,d,d);}
    boolean dayComplete(String source,LocalDate d){return exact(source,d,d)!=null;}
    boolean hasTotal(String source,LocalDate a,LocalDate b){if(exact(source,a,b)!=null||count(source,a,b)>0)return true;try(Cursor c=getReadableDatabase().rawQuery("SELECT 1 FROM periods WHERE source=? AND first_day=last_day AND first_day BETWEEN ? AND ? LIMIT 1",new String[]{source,a.toString(),b.toString()})){return c.moveToFirst();}}
    void save(String source,Parser.Entry e){saveQuality(source,e,3);}
    void saveDerived(String source,Parser.Entry e){saveQuality(source,e,0);}
    void saveWb(Parser.Entry e){saveQuality(WB,e,e.inferred?0:3);}
    private synchronized void saveQuality(String source,Parser.Entry e,int quality){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            boolean exists=false;int oldQuality=-1;String oldDay=null;long oldAmount=0;
            try(Cursor c=db.rawQuery("SELECT day,cents,quality FROM earnings WHERE source=? AND id=?",new String[]{source,e.id})){
                if(c.moveToFirst()){exists=true;oldDay=c.getString(0);oldAmount=c.getLong(1);oldQuality=c.getInt(2);}
            }
            // Incomplete/derived observations can fill gaps but must never overwrite a stored amount or date.
            if(!exists||quality>=3&&(oldQuality<3||source.equals(MAG)||e.day.equals(oldDay))){
                ContentValues v=new ContentValues();v.put("source",source);v.put("id",e.id);v.put("day",e.day);v.put("cents",e.cents);v.put("quality",quality);
                db.insertWithOnConflict("earnings",null,v,SQLiteDatabase.CONFLICT_REPLACE);
                if(source.equals(MAG)&&quality>=3){LocalDate d=LocalDate.parse(e.day);savePeriod(source,new Parser.Period(d,d,e.cents));}
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    long sum(String source,LocalDate a,LocalDate b){
        if(source==null)return sum(MAG,a,b)+sum(WB,a,b);
        // Prefer authoritative one-day totals, otherwise sum saved individual observations.
        String sql="SELECT COALESCE(SUM(amount),0) FROM (SELECT p.cents AS amount FROM periods p WHERE p.source=? AND p.first_day=p.last_day AND p.first_day BETWEEN ? AND ? UNION ALL SELECT e.cents AS amount FROM earnings e WHERE e.source=? AND e.day BETWEEN ? AND ? AND NOT EXISTS(SELECT 1 FROM periods p WHERE p.source=e.source AND p.first_day=e.day AND p.last_day=e.day))";
        try(Cursor c=getReadableDatabase().rawQuery(sql,new String[]{source,a.toString(),b.toString(),source,a.toString(),b.toString()})){return c.moveToFirst()?c.getLong(0):0;}
    }
    int count(String source,LocalDate a,LocalDate b){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM earnings WHERE day BETWEEN ? AND ? AND source=?",new String[]{a.toString(),b.toString(),source})){return c.moveToFirst()?c.getInt(0):0;}
    }
    long goal(LocalDate day,long fallback){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT cents FROM goals WHERE day=?",new String[]{day.toString()})){return c.moveToFirst()?c.getLong(0):fallback;}
    }
    void setGoal(LocalDate day,long cents){
        ContentValues v=new ContentValues();v.put("day",day.toString());v.put("cents",cents);getWritableDatabase().insertWithOnConflict("goals",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }
    List<String[]> days(LocalDate a,LocalDate b){
        List<String[]> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT day FROM earnings WHERE day BETWEEN ? AND ? UNION SELECT first_day AS day FROM periods WHERE first_day=last_day AND first_day BETWEEN ? AND ? ORDER BY day DESC",new String[]{a.toString(),b.toString(),a.toString(),b.toString()})){
            while(c.moveToNext()){LocalDate d=LocalDate.parse(c.getString(0));out.add(new String[]{d.toString(),String.valueOf(total(MAG,d,d)),String.valueOf(total(WB,d,d))});}
        }return out;
    }
}