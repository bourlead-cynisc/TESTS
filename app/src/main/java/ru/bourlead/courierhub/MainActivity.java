package ru.bourlead.courierhub;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class MainActivity extends Activity {
 static boolean visible=false;
 static final int BG=0xff10151e,CARD=0xff1a2330,FG=0xfff1f5f9,MUTED=0xffa4b2c5,GREEN=0xff45e3ac,RED=0xffff686e,PURPLE=0xffc68cff;
 static final Locale RU=new Locale("ru","RU");
 Store db; SharedPreferences prefs; LinearLayout body; LocalDate from=LocalDate.now(),to=from; String tab="Главная";
 final Handler h=new Handler(Looper.getMainLooper()); boolean dirty=false;
 final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->dirty=true;
 final Runnable tick=new Runnable(){public void run(){if(dirty&&visible){dirty=false;render();}h.postDelayed(this,1500);}};
 @Override public void onCreate(Bundle b){super.onCreate(b);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);db=Store.get(this);prefs=getSharedPreferences(Collector.PREF,MODE_PRIVATE);prefs.registerOnSharedPreferenceChangeListener(listener);if(!prefs.getBoolean("initialized",false)){detect();prefs.edit().putBoolean("initialized",true).apply();}restorePeriod();render();h.post(tick);}
 @Override public void onResume(){super.onResume();visible=true;if(db!=null)render();}
 @Override public void onPause(){visible=false;super.onPause();}
 @Override public void onDestroy(){h.removeCallbacksAndMessages(null);prefs.unregisterOnSharedPreferenceChangeListener(listener);super.onDestroy();}
 int dp(float v){return (int)(getResources().getDisplayMetrics().density*v+0.5f);}
 GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
 TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
 LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
 LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
 void gap(LinearLayout l,int n){l.addView(new View(this),new LinearLayout.LayoutParams(1,dp(n)));}
 void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
 LinearLayout card(LinearLayout l){LinearLayout c=col();c.setBackground(shape(CARD,22));c.setPadding(dp(18),dp(17),dp(18),dp(17));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(12);l.addView(c,p);return c;}
 TextView button(String s,int color,Runnable r){TextView t=text(s,14,color,true);t.setGravity(Gravity.CENTER);t.setPadding(dp(14),dp(12),dp(14),dp(12));t.setMinHeight(dp(44));t.setBackground(shape(0xff273444,14));t.setOnClickListener(v->r.run());return t;}
 void action(LinearLayout l,String s,Runnable r){gap(l,8);add(l,button(s,GREEN,r));}
 static String money(long cents){return String.format(RU,"%,.2f ₽",cents/100.0).replace('\u00a0',' ');}
 String day(LocalDate d){return d.format(DateTimeFormatter.ofPattern("d MMM yyyy",RU));}
 long target(LocalDate d){return db.goal(d,prefs.getLong("default_goal",300000));}
 void restorePeriod(){try{from=LocalDate.parse(prefs.getString("view_from",LocalDate.now().toString()));to=LocalDate.parse(prefs.getString("view_to",from.toString()));if(to.isBefore(from)||to.isAfter(LocalDate.now())){from=LocalDate.now();to=from;}}catch(RuntimeException e){from=LocalDate.now();to=from;}}
 void persistPeriod(){prefs.edit().putString("view_from",from.toString()).putString("view_to",to.toString()).apply();}
 void setPeriod(LocalDate a,LocalDate b){from=a;to=b;persistPeriod();render();}
 void resumeCard(LinearLayout l){if(Collector.running!=null&&Collector.running.busy())return;if(!prefs.getBoolean("resume_pending",false)&&!prefs.getBoolean("import_running",false))return;LinearLayout c=card(l);add(c,text("Незавершённый импорт",18,FG,true));add(c,text(prefs.getString("pending_from","")+" — "+prefs.getString("pending_to",""),13,MUTED,false));add(c,text("Уже полученные записи сохранены. Повторный проход не создаст дубликаты.",12,MUTED,false));action(c,"Продолжить импорт",()->{if(Collector.running==null)enable();else Collector.running.resumeImport();});action(c,"Отменить продолжение",()->{if(Collector.running!=null)Collector.running.stop();else prefs.edit().putBoolean("resume_pending",false).putBoolean("import_running",false).apply();render();});}
 void reliability(LinearLayout l){LinearLayout c=card(l);add(c,text("Работа службы",18,FG,true));add(c,text(Collector.running!=null?"Служба подключена":"Служба не подключена — проверьте специальные возможности",13,Collector.running!=null?GREEN:RED,false));String error=prefs.getString("service_error","");if(!error.isEmpty())add(c,text("Последняя ошибка: "+error,12,MUTED,false));action(c,"Специальные возможности",this::enable);action(c,"Настройки батареи приложения",()->{try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));}catch(RuntimeException e){toast("Откройте настройки приложения вручную");}});add(c,text("На Xiaomi/HyperOS разрешите фоновый автозапуск, выберите «Без ограничений» для батареи и закрепите CourierHub в недавних приложениях. Принудительная остановка Android прерывает службу.",12,MUTED,false));}
 void render(){
  LinearLayout shell=col();shell.setBackgroundColor(BG);shell.setPadding(dp(16),dp(12),dp(16),0);
  LinearLayout title=row();title.addView(text("CourierHub",26,FG,true),new LinearLayout.LayoutParams(0,-2,1));title.addView(button("⚙",MUTED,()->{tab="Настройки";render();}));add(shell,title);gap(shell,12);
  ScrollView scroll=new ScrollView(this);body=col();body.setPadding(0,0,0,dp(16));scroll.addView(body);shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
  switch(tab){case "Настройки":settings();break;case "Аналитика":analytics();break;case "История":history();break;default:dashboard();}
  LinearLayout nav=row();for(String n:new String[]{"Главная","Аналитика","История","Настройки"}){TextView t=text(n,12,n.equals(tab)?GREEN:MUTED,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(16),0,dp(16));t.setOnClickListener(v->{tab=n;render();});nav.addView(t,new LinearLayout.LayoutParams(0,-2,1));}add(shell,nav);setContentView(shell);
 }
 void filters(){
  add(body,text(from.equals(to)?day(from):day(from)+" — "+day(to),17,FG,true));gap(body,8);HorizontalScrollView hs=new HorizontalScrollView(this);hs.setHorizontalScrollBarEnabled(false);LinearLayout r=row();LocalDate t=LocalDate.now();
  String[] names={"Сегодня","Вчера","Эта неделя","Этот месяц","Дата","Период"};
  Runnable[] acts={()->setPeriod(t,t),()->setPeriod(t.minusDays(1),t.minusDays(1)),()->setPeriod(t.with(DayOfWeek.MONDAY),t),()->setPeriod(t.withDayOfMonth(1),t),()->pick(from,d->setPeriod(d,d)),()->pick(from,a->pick(to,b->{if(b.isBefore(a))toast("Конец периода раньше начала");else setPeriod(a,b);}))};
  for(int i=0;i<names.length;i++){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.rightMargin=dp(7);r.addView(button(names[i],FG,acts[i]),p);}hs.addView(r);add(body,hs);gap(body,12);
 }
 interface DateCb{void apply(LocalDate d);}
 void pick(LocalDate initial,DateCb c){DatePickerDialog d=new DatePickerDialog(this,(v,y,m,n)->c.apply(LocalDate.of(y,m+1,n)),initial.getYear(),initial.getMonthValue()-1,initial.getDayOfMonth());d.getDatePicker().setMaxDate(System.currentTimeMillis());d.show();}
 void bar(LinearLayout c,double ratio,int color){ProgressBar p=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);p.setMax(1000);p.setProgress((int)Math.max(0,Math.min(1000,ratio*1000)));p.setProgressTintList(ColorStateList.valueOf(color));add(c,p);}
 void dashboard(){
  filters();resumeCard(body);long m=db.total(Store.MAG,from,to),w=db.total(Store.WB,from,to),total=m+w;LinearLayout c=card(body);add(c,text("ЗАРАБОТАНО • "+(from.equals(to)?"ЗА ДЕНЬ":"ЗА ПЕРИОД"),12,MUTED,true));gap(c,6);add(c,text(money(total),39,FG,true));if(!db.confirmed(Store.MAG,from,to)||!db.confirmed(Store.WB,from,to))add(c,text("По сохранённым данным • период может быть неполным",12,MUTED,false));
  if(from.equals(to)){long g=target(from);gap(c,12);LinearLayout r=row();r.addView(text("Цель "+money(g),15,FG,true),new LinearLayout.LayoutParams(0,-2,1));r.addView(button("Изменить",GREEN,()->amount("Цель на "+day(from),g,v->{if(v>0){db.setGoal(from,v);render();}else toast("Цель должна быть больше нуля");})));add(c,r);gap(c,8);bar(c,g>0?(double)total/g:0,GREEN);add(c,text(String.format(RU,"%.1f%% • %s",g>0?100.0*total/g:0,total>=g?"Цель выполнена":"Осталось "+money(g-total)),14,GREEN,true));}
  provider(Store.MAG,m,RED);provider(Store.WB,w,PURPLE);
  c=card(body);add(c,text("Синхронизация",18,FG,true));add(c,text(Collector.running==null?"Служба импорта выключена":prefs.getString("status","Ожидание данных"),14,MUTED,false));add(c,text(prefs.getBoolean("auto",false)?"Авто: интервал 5 минут при доступном экране":"Авто выключено • пассивный импорт при просмотре отчётов",12,MUTED,false));
  action(c,"↻ Обновить сейчас",()->{if(!from.equals(LocalDate.now())||!to.equals(LocalDate.now())){startImport(from,to);return;}if(Collector.running==null)enable();else if(prefs.getString("pkg_magnit","").isEmpty()&&prefs.getString("pkg_wb","").isEmpty()){tab="Настройки";render();}else Collector.running.sync();});
  action(c,"Импорт предыдущих дней",this::importDialog);if(Collector.running!=null&&Collector.running.busy())action(c,"Остановить импорт",()->{Collector.running.stop();render();});
  action(c,"Подключить сервисы",()->{tab="Настройки";render();});add(body,text("Показаны только импортированные начисления. Отсутствие данных не означает нулевой доход.",12,MUTED,false));
 }
 void provider(String s,long v,int color){LinearLayout c=card(body);add(c,text("● "+label(s),16,color,true));gap(c,5);int count=db.count(s,from,to);add(c,text(!db.hasTotal(s,from,to)?"Нет данных":money(v),27,FG,true));long last=prefs.getLong("sync_"+s,0);String time=last==0?"Не синхронизировано":"Импорт: "+Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"));long confirmed=db.exactTime(s,from,to);if(confirmed>0&&!(from.equals(to)&&from.equals(LocalDate.now())))time="Итог из отчёта • "+Instant.ofEpochMilli(confirmed).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"));add(c,text((s.equals(Store.WB)?count+" записей • ":"")+time,12,MUTED,false));if(db.hasTotal(s,from,to)&&!db.confirmed(s,from,to))add(c,text("Сумма по сохранённым записям, полнота не подтверждена",12,MUTED,false));action(c,"Открыть "+label(s),()->open(s));}
 String label(String s){return s.equals(Store.MAG)?"Магнит Курьер":"WB Курьер";}
 void analytics(){filters();long m=db.total(Store.MAG,from,to),w=db.total(Store.WB,from,to),total=m+w;LinearLayout c=card(body);add(c,text("Доход за период",15,MUTED,true));add(c,text(money(total),34,FG,true));gap(c,12);add(c,text("Магнит • "+money(m),16,RED,true));bar(c,total>0?(double)m/total:0,RED);gap(c,12);add(c,text("WB • "+money(w),16,PURPLE,true));bar(c,total>0?(double)w/total:0,PURPLE);List<String[]> list=db.days(from,to);c=card(body);add(c,text("Динамика по дням",18,FG,true));long max=1;for(String[] d:list)max=Math.max(max,Long.parseLong(d[1])+Long.parseLong(d[2]));if(list.isEmpty())add(c,text("Нет данных",14,MUTED,false));else{add(c,text("Среднее за день с данными: "+money(list.stream().mapToLong(d->Long.parseLong(d[1])+Long.parseLong(d[2])).sum()/list.size()),14,GREEN,true));Collections.reverse(list);for(String[] d:list){long v=Long.parseLong(d[1])+Long.parseLong(d[2]);gap(c,8);add(c,text(d[0]+"  "+money(v),13,FG,false));bar(c,(double)v/max,GREEN);}}}
 void history(){filters();resumeCard(body);LinearLayout summary=card(body);add(summary,text("Итог за выбранный период",15,MUTED,true));add(summary,text(money(db.total(Store.MAG,from,to)+db.total(Store.WB,from,to)),30,FG,true));add(summary,text("Магнит "+(db.hasTotal(Store.MAG,from,to)?money(db.total(Store.MAG,from,to)):"нет данных")+" • WB "+(db.hasTotal(Store.WB,from,to)?money(db.total(Store.WB,from,to)):"нет данных"),13,MUTED,false));add(summary,text("Дневная детализация может быть неполной; итог отчёта хранится отдельно.",12,MUTED,false));add(body,text(prefs.getString("status","Ожидание импорта"),13,MUTED,false));if(Collector.running!=null&&Collector.running.busy())action(body,"Остановить импорт",()->{Collector.running.stop();render();});gap(body,8);List<String[]> list=db.days(from,to);if(list.isEmpty())add(card(body),text("Пока нет данных",16,MUTED,false));for(String[] d:list){LinearLayout c=card(body);long m=Long.parseLong(d[1]),w=Long.parseLong(d[2]);add(c,text(day(LocalDate.parse(d[0])),15,MUTED,true));add(c,text(money(m+w),26,FG,true));LocalDate d0=LocalDate.parse(d[0]);add(c,text("Магнит "+(db.hasDay(Store.MAG,d0)?money(m):"нет данных")+" • WB "+(db.hasDay(Store.WB,d0)?money(w):"нет данных"),13,MUTED,false));if(!db.dayComplete(Store.MAG,d0)||!db.dayComplete(Store.WB,d0))add(c,text("Детализация может быть неполной",11,MUTED,false));}action(body,"Импортировать историю за выбранный период",()->startImport(from,to));action(body,"Импорт истории — выбор периода",this::importDialog);action(body,"Открыть отчёты Магнита вручную",()->open(Store.MAG));action(body,"Открыть историю WB вручную",()->open(Store.WB));add(body,text("Если автоматический импорт неполный, откройте в Магните «Выбранный период» или выберите диапазон WB. CourierHub сохранит итог, если дата периода читается однозначно.",12,MUTED,false));action(body,"Внести исторический отчёт Магнита",()->pick(from,d->amount("Отчёт за "+day(d),0,v->{db.save(Store.MAG,new Parser.Entry("daily:"+d,d.toString(),v));render();})));}
 void settings(){reliability(body);LinearLayout c=card(body);add(c,text("Подключение приложений",20,FG,true));add(c,text("Служба читает только выбранные пакеты. Без логинов, root и передачи данных.",14,MUTED,false));action(c,"Настроить службу импорта",this::enable);for(String s:new String[]{Store.MAG,Store.WB}){gap(c,12);add(c,text(label(s),16,s.equals(Store.MAG)?RED:PURPLE,true));add(c,text(prefs.getString("pkg_"+s,"Не выбран"),12,MUTED,false));action(c,"Выбрать приложение",()->choose(s));}
 c=card(body);add(c,text("Автоматизация",19,FG,true));Switch sw=new Switch(this);sw.setText("Автосинхронизация каждые 5 минут");sw.setTextColor(FG);sw.setChecked(prefs.getBoolean("auto",false));sw.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto",on).apply());add(c,sw);add(c,text("Служба читает открытые отчёты даже при закрытом CourierHub. Активный обход требует разблокированного экрана.",13,MUTED,false));
 c=card(body);add(c,text("Фоновый сбор",19,FG,true));Switch home=new Switch(this);home.setText("Автоматический обход с рабочего стола");home.setTextColor(FG);home.setChecked(prefs.getBoolean("auto_home",false));home.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto_home",on).apply());add(c,home);add(c,text("При включённой автосинхронизации и разблокированном рабочем столе приложения будут открываться по очереди. Не полностью скрытый режим.",12,MUTED,false));Switch ns=new Switch(this);ns.setText("Импорт начислений WB из уведомлений");ns.setTextColor(FG);ns.setChecked(prefs.getBoolean("notification_import",false));ns.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("notification_import",on).apply();if(on)startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));});add(c,ns);add(c,text("Экспериментально: только уведомления WB с явной датой, суммой и ID задания. Не читает уведомления других приложений.",12,MUTED,false));action(c,"Доступ к уведомлениям",()->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));long beat=prefs.getLong("service_heartbeat",0);add(c,text("Последний сигнал службы: "+(beat==0?"нет":Instant.ofEpochMilli(beat).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm:ss"))),12,MUTED,false));
 c=card(body);add(c,text("Импорт истории",19,FG,true));add(c,text("Выбирает диапазон в штатных календарях, считывает итог и доступные начисления. Держите экран разблокированным. Неподтверждённые даты пропускаются.",13,MUTED,false));action(c,"Выбрать период импорта",this::importDialog);if(Collector.running!=null&&Collector.running.busy())action(c,"Остановить импорт",()->{Collector.running.stop();render();});Switch refresh=new Switch(this);refresh.setText("Повторная проверка последних 3 дней");refresh.setTextColor(FG);refresh.setChecked(prefs.getBoolean("refresh_history",false));refresh.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("refresh_history",on).apply());add(c,refresh);add(c,text("При включённой автосинхронизации, не чаще раза в час.",12,MUTED,false));
 c=card(body);add(c,text("Дневная цель по умолчанию",19,FG,true));add(c,text(money(prefs.getLong("default_goal",300000)),28,GREEN,true));action(c,"Изменить цель",()->amount("Цель по умолчанию",prefs.getLong("default_goal",300000),v->{if(v>0){prefs.edit().putLong("default_goal",v).apply();render();}}));}

 void importDialog(){
  LocalDate t=LocalDate.now();
  String[] names={"Последние 7 дней","Последние 30 дней","Последние 90 дней","Текущий месяц","Вся доступная история (до 10 лет)","Произвольный период"};
  new AlertDialog.Builder(this).setTitle("Импорт истории").setItems(names,(d,n)->{
   switch(n){
    case 0:startImport(t.minusDays(6),t);break;
    case 1:startImport(t.minusDays(29),t);break;
    case 2:startImport(t.minusDays(89),t);break;
    case 3:startImport(t.withDayOfMonth(1),t);break;
    case 4:startImport(t.minusYears(10),t);break;
    default:pick(from,a->pick(to,b->startImport(a,b)));
   }
  }).setNegativeButton("Отмена",null).show();
 }
 void startImport(LocalDate a,LocalDate b){
  if(b.isBefore(a)||b.isAfter(LocalDate.now())){toast("Некорректный диапазон");return;}
  if(Collector.running==null){toast("Сначала включите службу импорта");enable();return;}
  if(prefs.getString("pkg_magnit","").isEmpty()&&prefs.getString("pkg_wb","").isEmpty()){tab="Настройки";render();toast("Сначала подключите сервисы");return;}
  if(Collector.running.busy()){toast("Импорт уже выполняется");return;}
  new AlertDialog.Builder(this).setTitle("Импортировать историю?")
    .setMessage(day(a)+" — "+day(b)+"\nCourierHub будет открывать выбранные приложения, выбирать диапазон в календарях и прокручивать историю. Не выполняйте заказы в это время. Для остановки вернитесь в CourierHub. Возможны пропуски недоступных дат.")
    .setPositiveButton("Начать",(d,n)->{from=a;to=b;persistPeriod();tab="История";render();h.postDelayed(()->{if(Collector.running!=null)Collector.running.importHistory(a,b);},600);})
    .setNegativeButton("Отмена",null).show();
 }

 void enable(){startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
 void open(String s){String p=prefs.getString("pkg_"+s,"");Intent i=getPackageManager().getLaunchIntentForPackage(p);if(i==null)choose(s);else startActivity(i);}
 List<ResolveInfo> apps(){Intent i=new Intent(Intent.ACTION_MAIN);i.addCategory(Intent.CATEGORY_LAUNCHER);List<ResolveInfo> l=new ArrayList<>(getPackageManager().queryIntentActivities(i,0));l.sort(Comparator.comparing(x->x.loadLabel(getPackageManager()).toString(),String.CASE_INSENSITIVE_ORDER));return l;}
 void detect(){for(ResolveInfo ri:apps()){String p=ri.activityInfo.packageName,l=ri.loadLabel(getPackageManager()).toString().toLowerCase(RU);if(l.contains("магнит")&&l.contains("курьер"))prefs.edit().putString("pkg_magnit",p).apply();if((l.contains("wb")||l.contains("wildberries")||l.contains("вб"))&&l.contains("курьер"))prefs.edit().putString("pkg_wb",p).apply();}}
 void choose(String s){ArrayList<String> names=new ArrayList<>(),pkgs=new ArrayList<>();names.add("Не подключать");pkgs.add("");Set<String> seen=new HashSet<>();for(ResolveInfo r:apps()){String p=r.activityInfo.packageName;if(p.equals(getPackageName())||!seen.add(p))continue;names.add(r.loadLabel(getPackageManager())+"\n"+p);pkgs.add(p);}new AlertDialog.Builder(this).setTitle("Выбери "+label(s)).setItems(names.toArray(new String[0]),(d,n)->{String p=pkgs.get(n),other=prefs.getString("pkg_"+(s.equals(Store.MAG)?Store.WB:Store.MAG),"");if(!p.isEmpty()&&p.equals(other)){toast("Приложение уже подключено");return;}prefs.edit().putString("pkg_"+s,p).apply();render();}).setNegativeButton("Отмена",null).show();}
 interface AmountCb{void apply(long v);}
 void amount(String title,long old,AmountCb cb){EditText e=new EditText(this);e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);e.setText(BigDecimal.valueOf(old,2).toPlainString());e.selectAll();new AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("Сохранить",(d,n)->{try{long v=new BigDecimal(e.getText().toString().replace(',','.')).movePointRight(2).longValueExact();if(v<0)throw new ArithmeticException();cb.apply(v);}catch(Exception ex){toast("Некорректная сумма");}}).setNegativeButton("Отмена",null).show();}
 void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
}