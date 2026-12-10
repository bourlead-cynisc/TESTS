package ru.bourlead.courierhub;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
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
    private boolean active=false,history=false,wbVerified=false,passiveWbVerified=false;
    private final Map<String,String> passiveKnown=new HashMap<>();
    private long passiveWbTime=0;
    private boolean calendarOpened=false,observedTarget=false;
    private int launchRetries=0;
    private LocalDate lastMagDate=null;
    private LocalDate first,last,wanted;
    private final Map<String,String> known=new HashMap<>();
    private final Set<String> imported=new HashSet<>();
    private String previousPage="";
    private int unchanged=0, pages=0, missed=0;
    private long historyRefresh=0;
    private final ArrayList<String> warnings=new ArrayList<>();
    private String[] targets;
    private int stage=0;
    private long started=0,lastAction=0,lastAuto=0;
    private final Runnable ticker=new Runnable(){public void run(){
        if(active)step();
        else if(prefs.getBoolean("auto",false)&&SystemClock.elapsedRealtime()-lastAuto>=300000&&onDashboard()){
            lastAuto=SystemClock.elapsedRealtime();
            if(prefs.getBoolean("refresh_history",false)&&lastAuto-historyRefresh>=3600000){historyRefresh=lastAuto;importHistory(LocalDate.now().minusDays(2),LocalDate.now());}else sync();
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
            Parser.Entry entry=Parser.magnitReport(lines,today);
            if(entry!=null){db.save(source,entry);ok=true;}
        }else{
            boolean header=Parser.has(lines,"История операций")||(Parser.has(lines,"Баланс")&&containsDatedTransactions(lines));
            boolean rows=false;for(String x:lines)if(Parser.ID.matcher(x).find()){rows=true;break;}
            if(header){passiveWbVerified=true;passiveWbTime=SystemClock.elapsedRealtime();}
            if(!header&&(!rows||SystemClock.elapsedRealtime()-passiveWbTime>120000)){passiveWbVerified=false;passiveKnown.clear();}
            if(!passiveWbVerified)return false;
            List<Parser.Entry> items=Parser.wbPage(lines,today,passiveKnown,true);
            for(Parser.Entry e:items){db.save(source,e);passiveKnown.put(e.id,e.day);}
            if(rows)passiveWbTime=SystemClock.elapsedRealtime();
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
        if(!active&&p.equals(pkg(root)))collect(root,source);
    }
    private boolean launch(String p){
        Intent i=getPackageManager().getLaunchIntentForPackage(p);
        if(i==null)return false;i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{startActivity(i);return true;}catch(RuntimeException e){return false;}
    }
    void sync(){begin(false,LocalDate.now(),LocalDate.now());}
    void importHistory(LocalDate a,LocalDate b){begin(true,a,b);}
    void stop(){if(active){abort("Импорт остановлен пользователем");}}
    boolean busy(){return active;}
    private void begin(boolean historical,LocalDate a,LocalDate b){
        if(active){return;}
        if(!unlocked()){prefs.edit().putString("status","Не удалось начать: разблокируйте экран").apply();return;}
        if(!MainActivity.visible){prefs.edit().putString("status","Не удалось начать: откройте CourierHub").apply();return;}
        if(a.isAfter(b)||b.isAfter(LocalDate.now()))return;
        history=historical;first=a;last=b;imported.clear();known.clear();warnings.clear();missed=0;
        ArrayList<String> l=new ArrayList<>();
        for(String s:new String[]{Store.MAG,Store.WB})if(!prefs.getString("pkg_"+s,"").isEmpty())l.add(s);
        if(l.isEmpty()){prefs.edit().putString("status","Не выбраны курьерские приложения").apply();return;}
        targets=l.toArray(new String[0]);stage=0;active=true;prefs.edit().putBoolean("import_running",true).apply();lastAuto=SystemClock.elapsedRealtime();
        nextLaunch();
    }
    private void nextLaunch(){
        started=SystemClock.elapsedRealtime();lastAction=0;wanted=last;wbVerified=false;calendarOpened=false;observedTarget=false;lastMagDate=null;launchRetries=0;previousPage="";unchanged=0;pages=0;
        if(!launch(prefs.getString("pkg_"+targets[stage],""))){warnings.add(targets[stage]+": не удалось открыть приложение");next();}
        else prefs.edit().putString("status","Синхронизация: "+(targets[stage].equals(Store.MAG)?"Магнит":"WB")).apply();
    }
    private void abort(String reason){active=false;prefs.edit().putString("status",reason).putBoolean("import_running",false).apply();}
    private void next(){
        stage++;
        if(stage>=targets.length){
            abort(history?("Импорт: "+imported.size()+" записей"+(warnings.isEmpty()?" • проход завершён":" • неполный: "+String.join("; ",warnings))):(warnings.isEmpty()?"Синхронизация завершена":"Синхронизация частичная: "+String.join("; ",warnings)));launch(getPackageName());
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
            if(actual.equals(getPackageName())&&observedTarget){abort("Импорт остановлен пользователем");return;}
            if(actual.equals(getPackageName())&&now-started>7000&&launchRetries==0){launchRetries++;launch(p);started=now;return;}
            if(now-started>12000){warnings.add(source+": экран приложения не открылся");next();}
            else if(!actual.isEmpty()&&!actual.equals(getPackageName())&&now-started>4000){abort("Импорт остановлен: открыт другой экран");}
            return;
        }
        observedTarget=true;
        if(history){historyStep(root,source,now);return;}
        if(collect(root,source)){next();return;}
        if(now-started>18000){warnings.add(source+": данные не распознаны");next();return;}
        if(now-lastAction<2200)return;
        lastAction=now;
        if(source.equals(Store.MAG)){
            if(!clickLabel(root,"Отчёты",0))clickLabel(root,"Отчеты",0);
        }else{
            if(!clickLabel(root,"Баланс",0))clickLabel(root,"Профиль",0);
        }
    }

    private void saveHistory(String source,Parser.Entry e){
        LocalDate d=LocalDate.parse(e.day);
        if(d.isBefore(first)||d.isAfter(last))return;
        Store.get(this).save(source,e);
        imported.add(source+":"+e.id);
        prefs.edit().putLong("sync_"+source,System.currentTimeMillis())
            .putString("status","Импорт • "+imported.size()+" записей • "+e.day).apply();
    }
    private void historyStep(AccessibilityNodeInfo root,String source,long now){
        if(now-lastAction<1700)return;
        lastAction=now;
        ArrayList<String> lines=new ArrayList<>();flatten(root,lines,0);
        if(source.equals(Store.MAG)){
            if(!calendarOpened&&!Parser.has(lines,"Отчеты")&&!Parser.has(lines,"Отчёты")){
                if(now-started>25000){warnings.add("Магнит: отчёты не открылись");next();return;}
                if(!clickLabel(root,"Отчёты",0))clickLabel(root,"Отчеты",0);
                return;
            }
            Parser.Entry entry=Parser.magnitReport(lines,LocalDate.now());
            LocalDate current=entry==null?null:LocalDate.parse(entry.day);
            if(entry!=null){saveHistory(source,entry);lastMagDate=current;calendarOpened=false;}
            if(wanted.isBefore(first)){next();return;}
            if(wanted.equals(current)){
                wanted=wanted.minusDays(1);started=now;unchanged=0;
                if(wanted.isBefore(first)){next();return;}
            }
            if(now-started>30000||unchanged>10){
                warnings.add("Магнит: не удалось подтвердить дату "+wanted);next();return;
            }
            // Never infer a saved date from a click alone. The following report must show the expected date.
            boolean clicked=false;
            if(!calendarOpened&&lastMagDate!=null&&lastMagDate.with(DayOfWeek.MONDAY).equals(wanted.with(DayOfWeek.MONDAY)))
                clicked=clickWeekDay(root,wanted);
            if(!clicked)clicked=clickFullDate(root,wanted,0);
            if(!clicked&&calendarOpened)clicked=moveCalendar(root,wanted,lines);
            if(!clicked&&!calendarOpened){
                for(String label:new String[]{"Календарь","Выбрать дату","Выбор даты","Открыть календарь"})if(clickLabel(root,label,0)){clicked=true;calendarOpened=true;break;}
                
            }
            unchanged++;
            return;
        }
        if(!wbVerified){
            if(Parser.has(lines,"История операций")||(Parser.has(lines,"Баланс")&&containsDatedTransactions(lines))){wbVerified=true;}
            else{
                if(now-started>25000){warnings.add("WB: история не открылась");next();return;}
                boolean rows=false;for(String x:lines)if(Parser.ID.matcher(x).find()){rows=true;break;}
                if(rows&&(scrollHistory(root,0,true)||swipeHistory(root,true)))return;
                if(!clickLabel(root,"Баланс",0))clickLabel(root,"Профиль",0);
                return;
            }
        }
        // If a non-history screen appeared, do not scroll or interpret it as transactions.
        boolean hasHistory=Parser.has(lines,"История операций");
        boolean hasEntries=false;
        for(String s:lines)if(Parser.ID.matcher(s).find()){hasEntries=true;break;}
        if(!hasHistory&&!hasEntries){warnings.add("WB: экран истории изменился");next();return;}
        List<Parser.Entry> items=Parser.wbPage(lines,LocalDate.now(),known,wbVerified);
        boolean older=false;
        for(Parser.Entry e:items){
            known.put(e.id,e.day);saveHistory(source,e);
            if(LocalDate.parse(e.day).isBefore(first))older=true;
        }
        if(older){next();return;}
        String signature=String.join("\u001f",lines);
        if(signature.equals(previousPage))unchanged++;else unchanged=0;
        previousPage=signature;
        if(unchanged>=3||pages>=1200||now-started>1800000){
            warnings.add("WB: достигнут предел видимой истории, полнота не подтверждена");next();return;
        }
        if(!swipeHistory(root,false)&&!scrollHistory(root,0,false)){
            warnings.add("WB: дальнейшая прокрутка недоступна");next();return;
        }
        pages++;
    }
    private static boolean tapNode(AccessibilityNodeInfo n){
        for(int i=0;n!=null&&i<3;i++,n=n.getParent())if(n.isClickable()&&n.isEnabled())return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }
    private static boolean clickFullDate(AccessibilityNodeInfo n,LocalDate target,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return false;
        String t=n.getText()==null?"":Parser.clean(n.getText().toString());
        String d=n.getContentDescription()==null?"":Parser.clean(n.getContentDescription().toString());
        // Require an explicit date including month, not a bare number or a payout amount.
        if((target.equals(Parser.reportDate(t,LocalDate.now()))&&!t.equalsIgnoreCase("Сегодня")&&!t.equalsIgnoreCase("Вчера")||
            target.equals(Parser.reportDate(d,LocalDate.now()))&&!d.equalsIgnoreCase("Сегодня")&&!d.equalsIgnoreCase("Вчера"))&&n.isClickable()&&n.isEnabled())
            return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        for(int i=0;i<n.getChildCount();i++)if(clickFullDate(n.getChild(i),target,depth+1))return true;
        return false;
    }
    private boolean clickWeekDay(AccessibilityNodeInfo root,LocalDate date){
        String[] weekdays={"Пн","Вт","Ср","Чт","Пт","Сб","Вс"};
        String wd=weekdays[date.getDayOfWeek().getValue()-1],num=String.valueOf(date.getDayOfMonth());
        if(weekNode(root,wd,num,0))return true;
        ArrayList<Rect> days=new ArrayList<>(),nums=new ArrayList<>();findRects(root,wd,days,0);findRects(root,num,nums,0);
        for(Rect a:days)for(Rect b:nums)if(Math.abs(a.centerX()-b.centerX())<Math.max(a.width(),b.width())&&b.centerY()>a.centerY()&&b.centerY()-a.centerY()<a.height()*4){return tap(b.centerX(),b.centerY());}
        return false;
    }
    private static boolean weekNode(AccessibilityNodeInfo n,String weekday,String number,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return false;
        if(n.isClickable()&&n.isEnabled()){
            List<String> texts=new ArrayList<>();flatten(n,texts,0);
            if(texts.size()<=4){
                String t=String.join(" ",texts).replaceAll("\\s+"," ").trim();
                if(t.equalsIgnoreCase(weekday+" "+number)||t.equalsIgnoreCase(number+" "+weekday))
                    return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
        }
        for(int i=0;i<n.getChildCount();i++)if(weekNode(n.getChild(i),weekday,number,depth+1))return true;
        return false;
    }
    private static boolean moveCalendar(AccessibilityNodeInfo root,LocalDate target,List<String> lines){
        String[] months={"январь","февраль","март","апрель","май","июнь","июль","август","сентябрь","октябрь","ноябрь","декабрь"};
        YearMonth shown=null;
        for(String raw:lines){
            String t=Parser.clean(raw).toLowerCase(Locale.ROOT);
            for(int i=0;i<months.length;i++)if(t.matches(months[i]+"\\s+\\d{4}")){
                try{shown=YearMonth.of(Integer.parseInt(t.substring(t.length()-4)),i+1);}catch(Exception ignored){}
            }
        }
        if(shown==null)return false;
        YearMonth requested=YearMonth.from(target);
        if(shown.equals(requested)){
            // Only calendar widgets with an explicitly dated accessible node are safe to select.
            return clickFullDate(root,target,0);
        }
        String[] labels=shown.isAfter(requested)?new String[]{"Предыдущий месяц","Прошлый месяц"}:new String[]{"Следующий месяц"};
        for(String s:labels)if(clickLabel(root,s,0))return true;
        return false;
    }
    private static boolean scrollHistory(AccessibilityNodeInfo n,int depth,boolean up){
        if(n==null||depth>40||!n.isVisibleToUser())return false;
        // Prefer deepest scroll container holding transaction rows.
        for(int i=0;i<n.getChildCount();i++)if(scrollHistory(n.getChild(i),depth+1,up))return true;
        if(!n.isScrollable())return false;
        List<String> texts=new ArrayList<>();flatten(n,texts,0);
        boolean transaction=false;for(String s:texts)if(Parser.ID.matcher(s).find()){transaction=true;break;}
        if(!transaction)return false;
        for(AccessibilityNodeInfo.AccessibilityAction a:n.getActionList())
            if(a.getId()==(up?AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.getId():AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.getId())&&n.performAction(a.getId()))return true;
        return n.performAction(up?AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD:AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
    }


    private static void findRects(AccessibilityNodeInfo n,String label,List<Rect> out,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return;
        if(n.getText()!=null&&Parser.clean(n.getText().toString()).equalsIgnoreCase(label)){
            Rect r=new Rect();n.getBoundsInScreen(r);if(!r.isEmpty())out.add(r);
        }
        for(int i=0;i<n.getChildCount();i++)findRects(n.getChild(i),label,out,depth+1);
    }
    private boolean tap(float x,float y){Path p=new Path();p.moveTo(x,y);return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,70)).build(),null,null);}
    private boolean swipeHistory(AccessibilityNodeInfo root,boolean up){
        ArrayList<Rect> rows=new ArrayList<>();transactionRects(root,rows,0);
        if(rows.size()<2)return false;
        rows.sort(Comparator.comparingInt(r->r.centerY()));
        Rect a=rows.get(0),b=rows.get(rows.size()-1);
        if(b.centerY()-a.centerY()<80)return false;
        float x=b.centerX(),y1=b.centerY(),y2=a.centerY();
        // Short swipe preserves overlap so undated rows can be anchored.
        float distance=(y1-y2)*0.65f;
        Path p=new Path();p.moveTo(x,up?y2:y1);p.lineTo(x,up?y2+distance:y1-distance);
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,400)).build(),null,null);
    }
    private static boolean containsDatedTransactions(List<String> lines){boolean date=false,id=false;for(String x:lines){if(Parser.reportDate(x,LocalDate.now())!=null)date=true;if(Parser.ID.matcher(x).find())id=true;}return date&&id;}
    private static void transactionRects(AccessibilityNodeInfo n,List<Rect> out,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return;
        if(n.getText()!=null&&Parser.ID.matcher(n.getText().toString()).find()){
            Rect r=new Rect();n.getBoundsInScreen(r);if(!r.isEmpty())out.add(r);
        }
        for(int i=0;i<n.getChildCount();i++)transactionRects(n.getChild(i),out,depth+1);
    }

    @Override public void onInterrupt(){if(prefs!=null)abort("Служба прервана");}
    @Override public void onDestroy(){h.removeCallbacksAndMessages(null);if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(listener);running=null;super.onDestroy();}
}