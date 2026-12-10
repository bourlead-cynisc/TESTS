package ru.bourlead.courierhub;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.*;
import android.os.*;
import android.view.accessibility.*;
import java.time.*;
import java.util.*;

public final class Collector extends AccessibilityService {
    static Collector running;
    static final String PREF="hub";
    private SharedPreferences prefs;
    private final Handler h=new Handler(Looper.getMainLooper());
    private boolean active=false;
    private String[] targets;
    private int stage=0;
    private long started=0,lastAction=0,lastAuto=0;
    private final Runnable ticker=new Runnable(){public void run(){
        if(active)step();
        else if(prefs.getBoolean("auto",false)&&SystemClock.elapsedRealtime()-lastAuto>=300000&&onDashboard()){
            lastAuto=SystemClock.elapsedRealtime();sync();
        }
        h.postDelayed(this,active?900:5000);
    }};
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(k.startsWith("pkg_"))configure();};
    @Override protected void onServiceConnected(){
        running=this;prefs=getSharedPreferences(PREF,MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(listener);
        configure();h.removeCallbacks(ticker);h.post(ticker);
    }
    private void configure(){
        AccessibilityServiceInfo info=getServiceInfo();
        if(info==null)return;
        Set<String> pkgs=new LinkedHashSet<>();pkgs.add(getPackageName());
        for(String s:new String[]{Store.MAG,Store.WB}){String p=prefs.getString("pkg_"+s,"");if(!p.isEmpty())pkgs.add(p);}
        info.packageNames=pkgs.toArray(new String[0]);setServiceInfo(info);
    }
    private boolean unlocked(){
        PowerManager pm=getSystemService(PowerManager.class);KeyguardManager km=getSystemService(KeyguardManager.class);
        return pm!=null&&pm.isInteractive()&&km!=null&&!km.isKeyguardLocked();
    }
    private String pkg(AccessibilityNodeInfo root){return root==null||root.getPackageName()==null?"":root.getPackageName().toString();}
    private boolean onDashboard(){
        if(!unlocked()||!MainActivity.visible)return false;
        AccessibilityNodeInfo r=getRootInActiveWindow();return getPackageName().equals(pkg(r));
    }
    static void flatten(AccessibilityNodeInfo n,List<String> lines,int depth){
        if(n==null||depth>45||lines.size()>1400)return;
        if(!n.isVisibleToUser())return;
        CharSequence t=n.getText();
        if(t!=null&&!Parser.clean(t.toString()).isEmpty())lines.add(t.toString());
        else if(n.getChildCount()==0&&n.getContentDescription()!=null)lines.add(n.getContentDescription().toString());
        for(int i=0;i<n.getChildCount();i++)flatten(n.getChild(i),lines,depth+1);
    }
    private boolean collect(AccessibilityNodeInfo root,String source){
        List<String> lines=new ArrayList<>();flatten(root,lines,0);
        LocalDate today=LocalDate.now();Store db=Store.get(this);boolean ok=false;
        if(source.equals(Store.MAG)){
            Parser.Entry entry=Parser.magnit(lines,today);
            if(entry!=null){db.save(source,entry);ok=true;}
        }else{
            List<Parser.Entry> items=Parser.wb(lines,today);
            for(Parser.Entry e:items)db.save(source,e);
            ok=!items.isEmpty();
        }
        if(ok)prefs.edit().putLong("sync_"+source,System.currentTimeMillis()).apply();
        return ok;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){
        if(prefs==null||e==null||e.getPackageName()==null||!unlocked())return;
        String p=e.getPackageName().toString();
        String source=p.equals(prefs.getString("pkg_magnit",""))?Store.MAG:p.equals(prefs.getString("pkg_wb",""))?Store.WB:null;
        if(source==null)return;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(p.equals(pkg(root)))collect(root,source);
    }
    private boolean launch(String p){
        Intent i=getPackageManager().getLaunchIntentForPackage(p);
        if(i==null)return false;i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{startActivity(i);return true;}catch(RuntimeException e){return false;}
    }
    void sync(){
        if(active||!onDashboard())return;
        ArrayList<String> l=new ArrayList<>();
        for(String s:new String[]{Store.MAG,Store.WB})if(!prefs.getString("pkg_"+s,"").isEmpty())l.add(s);
        if(l.isEmpty())return;
        targets=l.toArray(new String[0]);stage=0;active=true;lastAuto=SystemClock.elapsedRealtime();
        nextLaunch();
    }
    private void nextLaunch(){
        started=SystemClock.elapsedRealtime();lastAction=0;
        if(!launch(prefs.getString("pkg_"+targets[stage],""))){abort("Не удалось открыть приложение");}
        else prefs.edit().putString("status","Синхронизация: "+(targets[stage].equals(Store.MAG)?"Магнит":"WB")).apply();
    }
    private void abort(String reason){active=false;prefs.edit().putString("status",reason).apply();}
    private void next(){
        stage++;
        if(stage>=targets.length){
            abort("Синхронизация завершена");launch(getPackageName());
        }else nextLaunch();
    }
    private static boolean clickLabel(AccessibilityNodeInfo n,String label,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return false;
        CharSequence t=n.getText(),d=n.getContentDescription();
        if((t!=null&&Parser.clean(t.toString()).equalsIgnoreCase(label))||(d!=null&&Parser.clean(d.toString()).equalsIgnoreCase(label))){
            AccessibilityNodeInfo a=n;
            for(int j=0;j<4&&a!=null;j++,a=a.getParent())if(a.isClickable()&&a.isEnabled())return a.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for(int i=0;i<n.getChildCount();i++)if(clickLabel(n.getChild(i),label,depth+1))return true;
        return false;
    }
    private void step(){
        if(!unlocked()){abort("Пауза: экран заблокирован");return;}
        long now=SystemClock.elapsedRealtime();String source=targets[stage];String p=prefs.getString("pkg_"+source,"");
        AccessibilityNodeInfo root=getRootInActiveWindow();String actual=pkg(root);
        if(!actual.equals(p)){
            if(now-started>5000)abort("Синхронизация остановлена: другой экран");
            return;
        }
        if(collect(root,source)){next();return;}
        if(now-started>18000){abort("Откройте отчёты вручную: данные не распознаны");return;}
        if(now-lastAction<2200)return;
        lastAction=now;
        if(source.equals(Store.MAG)){
            if(!clickLabel(root,"Отчёты",0))clickLabel(root,"Отчеты",0);
        }else{
            if(!clickLabel(root,"Баланс",0))clickLabel(root,"Профиль",0);
        }
    }
    @Override public void onInterrupt(){if(prefs!=null)abort("Служба прервана");}
    @Override public void onDestroy(){h.removeCallbacksAndMessages(null);if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(listener);running=null;super.onDestroy();}
}