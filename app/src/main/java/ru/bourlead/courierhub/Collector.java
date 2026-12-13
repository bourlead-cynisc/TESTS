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
    private long passiveWbTime=0,lastPassiveRead=0;
    private String lastPassiveScreen="";
    private int failures=0;
    private long handoffAt=0,scanAt=0,heartbeatAt=0;
    private String previousPackage="";
    private boolean returnToHub=true;
    private final Runnable readLater=()->{try{if(!active)pollVisible();}catch(RuntimeException e){recover(e);}};
    private boolean calendarOpened=false,observedTarget=false;
    private int rangePhase=0,rangeAttempts=0,confirmAttempts=0;
    private long confirmAt=0;
    private boolean gesturePending=false;
    private boolean rangeDone=false;
    private Parser.Period activePeriod=null;
    private long rangeStarted=0;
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
        try {
        if(prefs==null)return;
        long now=SystemClock.elapsedRealtime();
        if(now-heartbeatAt>=30000){heartbeatAt=now;prefs.edit().putLong("service_heartbeat",System.currentTimeMillis()).apply();}
        if(active)step();
        else {pollVisible();
        if(prefs.getBoolean("resume_pending",false)&&prefs.getBoolean("auto",false)&&canAutoStart()&&now-lastAuto>=300000){lastAuto=now;resumeImport();}
        else if(!prefs.getBoolean("resume_pending",false)&&prefs.getBoolean("auto",false)&&now-lastAuto>=300000&&canAutoStart()){
            lastAuto=SystemClock.elapsedRealtime();
            if(prefs.getBoolean("refresh_history",false)&&lastAuto-historyRefresh>=3600000){historyRefresh=lastAuto;importHistory(LocalDate.now().minusDays(2),LocalDate.now());}else sync();
        }}
        failures=0;
        }catch(RuntimeException e){recover(e);}
        finally{if(running==Collector.this)h.postDelayed(this,active?900:5000);}
    }};
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(k!=null&&k.startsWith("pkg_"))try{configure();}catch(RuntimeException e){recover(e);}};
    @Override protected void onServiceConnected(){
        running=this;prefs=getSharedPreferences(PREF,MODE_PRIVATE);lastAuto=SystemClock.elapsedRealtime();prefs.edit().putLong("service_heartbeat",System.currentTimeMillis()).apply();
        prefs.unregisterOnSharedPreferenceChangeListener(listener);prefs.registerOnSharedPreferenceChangeListener(listener);
        if(prefs.getBoolean("import_running",false)){prefs.edit().putBoolean("import_running",false).putBoolean("resume_pending",true).putString("status","Служба восстановлена. Сохранённые данные доступны; продолжите импорт.").commit();}
        try{configure();}catch(RuntimeException e){recover(e);}h.removeCallbacks(ticker);h.post(ticker);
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
    private boolean onHome(){
        if(!unlocked())return false;
        Intent home=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        android.content.pm.ResolveInfo ri=getPackageManager().resolveActivity(home,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return ri!=null&&ri.activityInfo!=null&&ri.activityInfo.packageName.equals(pkg(getRootInActiveWindow()));
    }
    private boolean canAutoStart(){return onDashboard()||(prefs.getBoolean("auto_home",false)&&onHome());}
    private void pollVisible(){
        if(!unlocked())return;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        String p=pkg(root);
        String s=p.isEmpty()?null:p.equals(prefs.getString("pkg_magnit",""))?Store.MAG:p.equals(prefs.getString("pkg_wb",""))?Store.WB:null;
        if(s==null)return;
        long now=SystemClock.elapsedRealtime();
        if(now-lastPassiveRead<1000)return;
        lastPassiveRead=now;
        List<String> l=readLines(root);
        String sig=p+"\u001f"+LocalDate.now()+"\u001f"+String.join("\u001f",l);
        if(!sig.equals(lastPassiveScreen)){collectLines(l,s);lastPassiveScreen=sig;}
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
        return collectLines(readLines(root),source);
    }
    private boolean collectLines(List<String> lines,String source){
        LocalDate today=LocalDate.now();Store db=Store.get(this);boolean ok=false;
        Parser.Period period=source.equals(Store.MAG)?Parser.magnitPeriod(lines,today):Parser.wbPeriod(lines,today);
        if(period!=null){db.savePeriod(source,period);if(source.equals(Store.MAG))for(Parser.Entry d:Parser.magnitCompleteDays(lines,period.first,period.last))db.saveDerived(source,d);if(period.first.equals(period.last)&&source.equals(Store.MAG))db.save(source,new Parser.Entry("daily:"+period.first,period.first.toString(),period.cents));ok=true;}
        if(source.equals(Store.MAG)){
            Parser.Entry entry=Parser.magnitReport(lines,today);
            if(entry!=null){db.save(source,entry);ok=true;}
        }else{
            boolean header=Parser.has(lines,"История операций")||(Parser.has(lines,"Баланс")&&containsDatedTransactions(lines));
            boolean rows=false;for(String x:lines)if(Parser.ID.matcher(x).find()){rows=true;break;}
            if(header){passiveWbVerified=true;passiveWbTime=SystemClock.elapsedRealtime();}
            if(!header&&(!rows||SystemClock.elapsedRealtime()-passiveWbTime>120000)){passiveWbVerified=false;passiveKnown.clear();}
            if(!passiveWbVerified){if(ok)prefs.edit().putLong("sync_"+source,System.currentTimeMillis()).apply();return ok;}
            List<Parser.Entry> items=Parser.wbPage(lines,today,passiveKnown,true);
            for(Parser.Entry e:items){db.saveWb(e);if(!e.inferred)passiveKnown.put(e.id,e.day);}
            if(passiveKnown.size()>5000)passiveKnown.clear();
            if(rows)passiveWbTime=SystemClock.elapsedRealtime();
            ok=ok||!items.isEmpty();
        }
        if(ok)prefs.edit().putLong("sync_"+source,System.currentTimeMillis()).apply();
        return ok;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){
        try{
        if(prefs==null||e==null||e.getPackageName()==null||!unlocked()||active)return;
        String p=e.getPackageName().toString();
        String source=p.equals(prefs.getString("pkg_magnit",""))?Store.MAG:p.equals(prefs.getString("pkg_wb",""))?Store.WB:null;
        if(source==null)return;
        h.removeCallbacks(readLater);h.postDelayed(readLater,650);
        }catch(RuntimeException ex){recover(ex);}
    }
    private boolean launch(String p){
        Intent i=getPackageManager().getLaunchIntentForPackage(p);
        if(i==null)return false;i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{startActivity(i);return true;}catch(RuntimeException e){return false;}
    }
    void sync(){begin(false,LocalDate.now(),LocalDate.now());}
    void importHistory(LocalDate a,LocalDate b){begin(true,a,b);}
    void stop(){abort("Импорт остановлен пользователем");}
    void resumeImport(){if(active)return;try{LocalDate a=LocalDate.parse(prefs.getString("pending_from","")),b=LocalDate.parse(prefs.getString("pending_to",""));begin(prefs.getBoolean("pending_history",true),a,b);}catch(RuntimeException ex){recover(ex);}}
    private void recover(RuntimeException ex){android.util.Log.e("CourierHub","Import service error",ex);failures++;gesturePending=false;if(active&&targets!=null&&stage<targets.length){warnings.add(targets[stage]+": "+ex.getClass().getSimpleName());try{next();}catch(RuntimeException nested){pause("Сбой перехода. Можно продолжить импорт.");}}else if(prefs!=null&&failures<=3)prefs.edit().putString("service_error",ex.getClass().getSimpleName()).apply();}
    private void pause(String reason){boolean wasActive=active;active=false;gesturePending=false;if(prefs!=null)prefs.edit().putString("status",reason).putBoolean("import_running",false).putBoolean("resume_pending",wasActive||prefs.getBoolean("resume_pending",false)).commit();}
    boolean busy(){return active;}
    private void begin(boolean historical,LocalDate a,LocalDate b){
        if(active){return;}
        if(!unlocked()){prefs.edit().putString("status","Не удалось начать: разблокируйте экран").apply();return;}
        if(!MainActivity.visible&&!canAutoStart()){prefs.edit().putString("status","Не удалось начать: откройте CourierHub").apply();return;}
        returnToHub=MainActivity.visible;previousPackage=pkg(getRootInActiveWindow());
        if(a.isAfter(b)||b.isAfter(LocalDate.now()))return;
        history=historical;first=a;last=b;imported.clear();known.clear();warnings.clear();missed=0;
        ArrayList<String> l=new ArrayList<>();
        for(String s:new String[]{Store.MAG,Store.WB})if(!prefs.getString("pkg_"+s,"").isEmpty())l.add(s);
        if(l.isEmpty()){prefs.edit().putString("status","Не выбраны курьерские приложения").apply();return;}
        targets=l.toArray(new String[0]);stage=0;active=true;prefs.edit().putBoolean("import_running",true).putBoolean("resume_pending",false).putBoolean("pending_history",historical).putString("pending_from",a.toString()).putString("pending_to",b.toString()).commit();lastAuto=SystemClock.elapsedRealtime();
        nextLaunch();
    }
    private void nextLaunch(){
        started=SystemClock.elapsedRealtime();handoffAt=started;scanAt=0;lastAction=0;wanted=last;wbVerified=false;calendarOpened=false;observedTarget=false;lastMagDate=null;launchRetries=0;rangePhase=0;rangeAttempts=0;confirmAttempts=0;confirmAt=0;gesturePending=false;rangeDone=false;activePeriod=null;rangeStarted=started;previousPage="";unchanged=0;pages=0;
        if(!launch(prefs.getString("pkg_"+targets[stage],""))){warnings.add(targets[stage]+": не удалось открыть приложение");next();}
        else prefs.edit().putString("status","Синхронизация: "+(targets[stage].equals(Store.MAG)?"Магнит":"WB")).apply();
    }
    private void abort(String reason){active=false;gesturePending=false;if(prefs!=null)prefs.edit().putString("status",reason).putBoolean("import_running",false).putBoolean("resume_pending",false).commit();}
    private void next(){
        if(stage<targets.length)previousPackage=prefs.getString("pkg_"+targets[stage],"");
        stage++;
        if(stage>=targets.length){
            abort(history?("Импорт: "+imported.size()+" записей"+(warnings.isEmpty()?" • проход завершён":" • неполный: "+String.join("; ",warnings))):(warnings.isEmpty()?"Синхронизация завершена":"Синхронизация частичная: "+String.join("; ",warnings)));if(returnToHub)launch(getPackageName());else if(previousPackage.equals(pkg(getRootInActiveWindow())))performGlobalAction(GLOBAL_ACTION_HOME);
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
        if(!unlocked()){pause("Пауза: экран заблокирован. Можно продолжить импорт.");return;}
        long now=SystemClock.elapsedRealtime();String source=targets[stage];String p=prefs.getString("pkg_"+source,"");
        AccessibilityNodeInfo root=getRootInActiveWindow();String actual=pkg(root);
        if(!actual.equals(p)){
            // Old provider remains visible for several seconds during Android task handoff.
            if(!observedTarget){
                long elapsed=now-handoffAt;
                if(elapsed<9000)return;
                if(launchRetries<2&&(actual.isEmpty()||actual.equals(previousPackage)||actual.equals(getPackageName())||onHome())){
                    launchRetries++;launch(p);handoffAt=now;return;
                }
                if(elapsed>=15000){warnings.add(source+": не удалось переключить приложение");next();}
                return;
            }
            if(actual.equals(getPackageName())||(!actual.isEmpty()&&!actual.equals(previousPackage))){pause("Импорт приостановлен: открыт другой экран");return;}
            if(now-handoffAt>20000){warnings.add(source+": окно потеряно");next();}
            return;
        }
        observedTarget=true;
        if(history){nativePeriodStep(root,source,now);return;}
        if(collect(root,source)){LocalDate t=LocalDate.now();if(source.equals(Store.WB)?Store.get(this).hasDay(Store.WB,t):Parser.magnitReport(readLines(root),t)!=null&&Parser.magnitReport(readLines(root),t).day.equals(t.toString())){next();return;}}
        if((source.equals(Store.MAG)&&Parser.has(readLines(root),"Выбранный период"))||(source.equals(Store.WB)&&Parser.has(readLines(root),"Баланс"))){history=true;first=LocalDate.now();last=first;nativePeriodStep(root,source,now);return;}
        if(now-started>18000){warnings.add(source+": данные не распознаны");next();return;}
        if(now-lastAction<2200)return;
        lastAction=now;
        if(source.equals(Store.MAG)){
            if(!clickLabel(root,"Отчёты",0))clickLabel(root,"Отчеты",0);
        }else{
            if(!clickLabel(root,"Баланс",0))clickLabel(root,"Профиль",0);
        }
    }


    private static List<String> readLines(AccessibilityNodeInfo root){ArrayList<String> l=new ArrayList<>();flatten(root,l,0);return l;}
    private void saveRange(String source,Parser.Period p){
        Store db=Store.get(this);db.savePeriod(source,p);
        if(source.equals(Store.MAG)&&p.first.equals(p.last))db.save(source,new Parser.Entry("daily:"+p.first,p.first.toString(),p.cents));
        imported.add(source+":period:"+p.first+":"+p.last);
        prefs.edit().putLong("sync_"+source,System.currentTimeMillis()).putString("status","Подтверждён период "+p.first+" — "+p.last).apply();
    }
    private void nativePeriodStep(AccessibilityNodeInfo root,String source,long now){
        if(gesturePending||now-lastAction<1600)return;
        lastAction=now;
        ArrayList<String> lines=new ArrayList<>();flatten(root,lines,0);
        LocalDate today=LocalDate.now();boolean mag=source.equals(Store.MAG);
        boolean magCalendar=mag&&Parser.has(lines,"Выберите период")&&(Parser.has(lines,"Выбрать")||Parser.has(lines,"Закрыть"))&&!Parser.has(lines,"Задать другой период");
        boolean magSheet=mag&&Parser.has(lines,"Выберите период")&&Parser.has(lines,"Задать другой период");
        boolean wbCalendar=!mag&&(Parser.has(lines,"ВЫБЕРИТЕ ДИАПАЗОН ДАТ")||Parser.has(lines,"Выберите диапазон дат"));
        boolean picker=magCalendar||wbCalendar;
        if(rangeDone&&scanAt>0&&now-scanAt>25000){warnings.add((mag?"Магнит":"WB")+": итог сохранён, детализация частичная");next();return;}
        if(rangeDone&&!mag){lastAction=0;historyStep(root,source,now);return;}
        if(rangeDone&&mag){scanMagDays(root,lines,now);return;}
        if(!picker&&!magSheet){
            Parser.Period p=mag?Parser.magnitPeriod(lines,today):Parser.wbPeriod(lines,today);
            if(p!=null&&p.matches(first,last)){
                saveRange(source,p);
                if(mag&&!first.equals(last)){activePeriod=p;rangeDone=true;scanAt=now;started=now;lastAction=0;return;}
                if(!mag){
                    for(Parser.Entry e:Parser.wbPage(lines,today,known,Parser.has(lines,"История операций"))){if(!e.inferred)known.put(e.id,e.day);saveHistory(source,e);}
                    if(!first.equals(last)&&Parser.has(lines,"История операций")){rangeDone=true;scanAt=now;wbVerified=true;started=now;lastAction=0;return;}
                }
                next();return;
            }
            if(mag&&first.equals(last)){
                Parser.Entry e=Parser.magnitReport(lines,today);
                if(e!=null&&e.day.equals(first.toString())){saveHistory(source,e);saveRange(source,new Parser.Period(first,last,e.cents));next();return;}
            }
        }
        if(now-rangeStarted>150000||rangeAttempts>85){
            warnings.add((mag?"Магнит":"WB")+": диапазон не подтверждён; выберите его вручную");next();return;
        }
        rangeAttempts++;
        // Confirmation is terminal for this selection. Never reset to endpoint selection while the picker is closing.
        if(rangePhase==4){
            if(now-confirmAt<8500)return;
            if(picker&&confirmAttempts<2){
                if(confirmPicker(root,mag)){confirmAttempts++;confirmAt=now;return;}
            }
            if(now-confirmAt<18000)return;
            warnings.add((mag?"Магнит":"WB")+": после подтверждения отчёт нужного периода не появился; импорт не заменён сегодняшним днём");next();return;
        }
        if(picker){
            if(rangePhase==0)rangePhase=1;
            if(rangePhase==2&&!mag&&first.equals(last)){for(String x:lines){LocalDate[] r=Parser.range(x,today);if(r!=null&&r[0].equals(first)&&r[1].equals(last)){rangePhase=3;return;}}}
            if(rangePhase==1||rangePhase==2){
                LocalDate target=rangePhase==1?first:last;
                if(calendarDate(root,target,mag,lines)){rangePhase++;return;}
                prefs.edit().putString("status","Календарь "+(mag?"Магнит":"WB")+" • ищем "+target).apply();return;
            }
            if(rangePhase==3){
                if(!mag){
                    boolean verified=false;
                    for(String x:lines){LocalDate[] r=Parser.range(x,today);if(r!=null&&r[0].equals(first)&&r[1].equals(last)){verified=true;break;}}
                    if(!verified){
                        // If picker exposes an unexpected selection, restart endpoints, never assume.
                        rangePhase=1;return;
                    }
                }
                if(confirmPicker(root,mag)){rangePhase=4;confirmAt=now;confirmAttempts=1;prefs.edit().putString("status",(mag?"Магнит":"WB")+": подтверждаем "+first+" — "+last).apply();return;}
            }
            return;
        }
        if(magSheet){
            String preset=null;
            if(first.equals(today)&&last.equals(today))preset="Сегодня";
            else if(first.equals(today.with(DayOfWeek.MONDAY))&&last.equals(today))preset="Текущая неделя";
            else if(first.equals(today.withDayOfMonth(1))&&last.equals(today))preset="Текущий месяц";
            // Current-week/month preset may include future days; only accept the returned exact date range.
            if(rangePhase==0&&first.equals(last)&&preset!=null&&clickOrTap(root,preset)){rangePhase=4;confirmAt=now;confirmAttempts=2;return;}
            if(clickOrTap(root,"Задать другой период")){rangePhase=1;return;}
            return;
        }
        if(mag){
            if(Parser.has(lines,"Отчеты")||Parser.has(lines,"Отчёты")||Parser.has(lines,"Выбранный период")){
                if(!openMagCalendar(root,lines))prefs.edit().putString("status","Магнит: кнопка календаря недоступна").apply();
            }else if(!clickOrTap(root,"Отчёты"))clickOrTap(root,"Отчеты");
        }else{
            if(Parser.has(lines,"Баланс")){
                if(!openWbCalendar(root,lines)&&!scrollHistory(root,0,true)&&!swipeHistory(root,true))
                    prefs.edit().putString("status","WB: фильтр периода недоступен").apply();
            }else if(!clickOrTap(root,"Баланс"))clickOrTap(root,"Профиль");
        }
    }

    private void scanMagDays(AccessibilityNodeInfo root,List<String> lines,long now){
        if(!Parser.has(lines,"Выбранный период")&&pages==0){warnings.add("Магнит: детализация не открылась");next();return;}
        for(Parser.Entry e:Parser.magnitCompleteDays(lines,first,last)){Store.get(this).saveDerived(Store.MAG,e);imported.add(Store.MAG+":"+e.id);}
        String signature=String.join("\u001f",lines);
        if(signature.equals(previousPage))unchanged++;else unchanged=0;
        previousPage=signature;
        if(unchanged>=2||pages>=160||now-started>240000){warnings.add("Магнит: итог подтверждён; дневная детализация может быть неполной");next();return;}
        if(!scrollMag(root,0)){
            // Only scroll within the verified period report, never tap order cards.
            if(!Parser.has(lines,"Выбранный период")){warnings.add("Магнит: детализация может быть неполной");next();return;}
            if(!calendarSwipe(root,false)){warnings.add("Магнит: детализация может быть неполной");next();return;}
        }
        pages++;
    }
    private static boolean scrollMag(AccessibilityNodeInfo n,int depth){
        if(n==null||depth>40||!n.isVisibleToUser())return false;
        for(int i=0;i<n.getChildCount();i++)if(scrollMag(n.getChild(i),depth+1))return true;
        if(!n.isScrollable())return false;
        List<String> l=readLines(n);boolean found=false;
        for(String x:l)if(Parser.SLOT.matcher(x).matches()){found=true;break;}
        return found&&n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
    }


    private boolean confirmPicker(AccessibilityNodeInfo root,boolean mag){
        List<String> l=readLines(root);
        if(mag&&(!Parser.has(l,"Выберите период")||Parser.has(l,"Задать другой период")))return false;
        if(!mag&&!Parser.has(l,"Выберите диапазон дат"))return false;
        List<NodeRect> all=new ArrayList<>();nodes(root,all,0);
        Rect bounds=new Rect();root.getBoundsInScreen(bounds);
        Rect chosen=null,close=null;
        for(NodeRect n:all){
            if(mag?n.text.equalsIgnoreCase("Закрыть"):n.text.equalsIgnoreCase("Отмена"))close=n.rect;
        }
        for(NodeRect n:all){
            boolean label=mag?n.text.equalsIgnoreCase("Выбрать"):n.text.equalsIgnoreCase("OK")||n.text.equalsIgnoreCase("ОК");
            if(!label||n.rect.centerX()<=bounds.centerX())continue;
            if(mag&&n.rect.centerY()<bounds.top+bounds.height()*0.80f)continue;
            if(close!=null&&(n.rect.centerX()<=close.centerX()||Math.abs(n.rect.centerY()-close.centerY())>Math.max(n.rect.height(),close.height())))continue;
            if(chosen==null||n.rect.centerY()>chosen.centerY())chosen=n.rect;
        }
        if(chosen!=null)return tap(chosen.centerX(),chosen.centerY());
        // The known Magnit layout has "Закрыть" on the left of "Выбрать" at the same height.
        // Fall back only if both calendar title and close button are actually visible.
        if(mag&&close!=null&&close.centerY()>bounds.top+bounds.height()*0.80f){
            float x=bounds.left+bounds.width()*0.875f;
            if(x>close.right+8)return tap(x,close.centerY());
        }
        return false;
    }

    private boolean clickOrTap(AccessibilityNodeInfo root,String label){
        if(clickLabel(root,label,0))return true;
        ArrayList<Rect> rs=new ArrayList<>();findRects(root,label,rs,0);
        if(rs.size()==1){Rect r=rs.get(0);return tap(r.centerX(),r.centerY());}return false;
    }
    private boolean openWbCalendar(AccessibilityNodeInfo root,List<String> lines){
        for(String x:lines){
            String z=Parser.clean(x);
            if(z.equalsIgnoreCase("За")&&clickOrTap(root,z))return true;
            if(z.toLowerCase(Locale.ROOT).startsWith("за ")&&!z.toLowerCase(Locale.ROOT).startsWith("за задание")&&z.length()<70)
                if(clickOrTap(root,z))return true;
        }
        for(String x:lines)if(Parser.monthHeader(x,LocalDate.now())!=null&&clickOrTap(root,x))return true;
        return false;
    }
    private boolean openMagCalendar(AccessibilityNodeInfo root,List<String> lines){
        for(String label:new String[]{"Календарь","Выбрать период","Выбрать дату","Выбор даты","Открыть календарь"})if(clickOrTap(root,label))return true;
        // Calendar icon is in the right side of the verified summary card, aligned to the total.
        if(!Parser.has(lines,"Отчеты")&&!Parser.has(lines,"Отчёты")&&!Parser.has(lines,"Выбранный период"))return false;
        for(String raw:lines){
            if(Parser.money(raw)==null)continue;
            ArrayList<Rect> rr=new ArrayList<>();findRects(root,Parser.clean(raw),rr,0);
            Rect screen=new Rect();root.getBoundsInScreen(screen);
            if(rr.size()==1){Rect r=rr.get(0);if(r.centerX()<screen.left+screen.width()*0.72&&r.centerY()<screen.top+screen.height()*0.50)
                return tap(screen.left+screen.width()*0.87f,r.centerY()-r.height()*0.18f);}
            break;
        }
        return false;
    }
    private static final class NodeRect{
        final String text;final Rect rect;
        NodeRect(String text,Rect rect){this.text=text;this.rect=rect;}
    }
    private static void nodes(AccessibilityNodeInfo n,List<NodeRect> list,int depth){
        if(n==null||depth>45||!n.isVisibleToUser())return;
        CharSequence t=n.getText();
        if(t!=null){Rect r=new Rect();n.getBoundsInScreen(r);if(!r.isEmpty())list.add(new NodeRect(Parser.clean(t.toString()),r));}
        for(int i=0;i<n.getChildCount();i++)nodes(n.getChild(i),list,depth+1);
    }
    private boolean calendarDate(AccessibilityNodeInfo root,LocalDate target,boolean mag,List<String> lines){
        if(!mag&&clickFullDate(root,target,0))return true;
        List<NodeRect> all=new ArrayList<>();nodes(root,all,0);all.sort(Comparator.comparingInt(n->n.rect.centerY()));
        List<NodeRect> headers=new ArrayList<>();
        for(NodeRect n:all)if(Parser.monthHeader(n.text,LocalDate.now())!=null)headers.add(n);
        YearMonth desired=YearMonth.from(target);NodeRect matched=null;int below=Integer.MAX_VALUE;
        for(int i=0;i<headers.size();i++){
            NodeRect n=headers.get(i);
            if(desired.equals(Parser.monthHeader(n.text,LocalDate.now()))){matched=n;if(i+1<headers.size())below=headers.get(i+1).rect.top;break;}
        }
        if(matched!=null){
            List<NodeRect> candidates=new ArrayList<>();
            for(NodeRect n:all)if(n.text.equals(String.valueOf(target.getDayOfMonth()))&&n.rect.centerY()>matched.rect.bottom&&n.rect.centerY()<below)candidates.add(n);
            if(candidates.size()==1){Rect r=candidates.get(0).rect;return tap(r.centerX(),r.centerY());}
            if(!mag)return false;
            calendarSwipe(root,true);return false;
        }
        if(headers.isEmpty())return clickFullDate(root,target,0);
        YearMonth shown=Parser.monthHeader(headers.get(0).text,LocalDate.now());
        if(mag){
            YearMonth end=Parser.monthHeader(headers.get(headers.size()-1).text,LocalDate.now());
            calendarSwipe(root,desired.isBefore(shown)||!desired.isAfter(end));return false;
        }
        boolean prev=desired.isBefore(shown);
        for(String label:prev?new String[]{"Предыдущий месяц","Перейти к предыдущему месяцу","Previous month"}:new String[]{"Следующий месяц","Перейти к следующему месяцу","Next month"})if(clickOrTap(root,label))return false;
        // WB native range dialog: arrow controls share the month header's baseline.
        Rect h=headers.get(0).rect,screen=new Rect();root.getBoundsInScreen(screen);
        tap(getResources().getDisplayMetrics().widthPixels*(prev?0.693f:0.816f),h.centerY());return false;
    }
    private boolean calendarSwipe(AccessibilityNodeInfo root,boolean earlier){
        Rect r=new Rect();root.getBoundsInScreen(r);float x=r.centerX(),top=r.top+r.height()*0.32f,bottom=r.top+r.height()*0.75f;
        Path p=new Path();p.moveTo(x,earlier?top:bottom);p.lineTo(x,earlier?bottom:top);
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,500)).build(),null,null);
    }

    private void saveHistory(String source,Parser.Entry e){
        LocalDate d=LocalDate.parse(e.day);
        if(d.isBefore(first)||d.isAfter(last))return;
        if(source.equals(Store.WB))Store.get(this).saveWb(e);else Store.get(this).save(source,e);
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
            warnings.add("WB: достигнут конец или предел истории; детализация может быть неполной");next();return;
        }
        if(!swipeHistory(root,false)&&!scrollHistory(root,0,false)){
            warnings.add("WB: итог подтверждён, детализация может быть неполной");next();return;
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
    private boolean tap(float x,float y){if(gesturePending)return false;Path p=new Path();p.moveTo(x,y);gesturePending=true;boolean sent=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,100)).build(),new GestureResultCallback(){@Override public void onCompleted(GestureDescription g){gesturePending=false;}@Override public void onCancelled(GestureDescription g){gesturePending=false;prefs.edit().putString("status","Нажатие отменено Android; проверьте календарь").apply();}},h);if(!sent)gesturePending=false;return sent;}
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

    @Override public void onInterrupt(){if(active){gesturePending=false; /* transient accessibility interruption: retain current stage */}}
    @Override public boolean onUnbind(Intent intent){if(active)pause("Служба отключена. Импорт сохранён.");h.removeCallbacksAndMessages(null);if(running==this)running=null;return super.onUnbind(intent);}
    @Override public void onTaskRemoved(Intent rootIntent){/* The service is managed by Android, not by the activity task. */super.onTaskRemoved(rootIntent);}
    @Override public void onDestroy(){if(active)pause("Служба остановлена. Импорт можно продолжить.");h.removeCallbacksAndMessages(null);if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(listener);if(running==this)running=null;super.onDestroy();}
}