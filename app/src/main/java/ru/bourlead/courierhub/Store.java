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
    private Store(Context c){super(c,"courierhub.db",null,1);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE earnings(source TEXT NOT NULL, id TEXT NOT NULL, day TEXT NOT NULL, cents INTEGER NOT NULL, PRIMARY KEY(source,id))");
        db.execSQL("CREATE INDEX day_index ON earnings(day)");
        db.execSQL("CREATE TABLE goals(day TEXT PRIMARY KEY, cents INTEGER NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){}
    void save(String source,Parser.Entry e){
        ContentValues v=new ContentValues();v.put("source",source);v.put("id",e.id);v.put("day",e.day);v.put("cents",e.cents);
        getWritableDatabase().insertWithOnConflict("earnings",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }
    long sum(String source,LocalDate a,LocalDate b){
        String sql="SELECT COALESCE(SUM(cents),0) FROM earnings WHERE day BETWEEN ? AND ?";
        String[] args=source==null?new String[]{a.toString(),b.toString()}:new String[]{a.toString(),b.toString(),source};
        if(source!=null)sql+=" AND source=?";
        try(Cursor c=getReadableDatabase().rawQuery(sql,args)){return c.moveToFirst()?c.getLong(0):0;}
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
        try(Cursor c=getReadableDatabase().rawQuery("SELECT day,SUM(CASE WHEN source='magnit' THEN cents ELSE 0 END),SUM(CASE WHEN source='wb' THEN cents ELSE 0 END) FROM earnings WHERE day BETWEEN ? AND ? GROUP BY day ORDER BY day DESC",new String[]{a.toString(),b.toString()})){
            while(c.moveToNext())out.add(new String[]{c.getString(0),String.valueOf(c.getLong(1)),String.valueOf(c.getLong(2))});
        }return out;
    }
}