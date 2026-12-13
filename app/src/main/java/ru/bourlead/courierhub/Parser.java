package ru.bourlead.courierhub;

import java.time.*;
import java.util.*;
import java.util.regex.*;
import java.math.BigDecimal;

final class Parser {
    static final Pattern MONEY = Pattern.compile("([+−-]?)\\s*(\\d(?:[\\d\\s\\u00a0\\u202f]*\\d)?(?:[,.]\\d{2})?)\\s*(?:₽|руб\\.?)(?!\\p{L})", Pattern.CASE_INSENSITIVE);
    static final Pattern ID = Pattern.compile("(?:задани[ея]\\s*[№#]?\\s*)(\\d{5,})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern DATE = Pattern.compile("^(\\d{1,2})\\.(\\d{1,2})(?:\\.(\\d{4}))?$");
    static final class Entry {
        final String id, day; final long cents; final boolean inferred;
        Entry(String id, String day, long cents){this(id,day,cents,false);}
        Entry(String id,String day,long cents,boolean inferred){this.id=id;this.day=day;this.cents=cents;this.inferred=inferred;}
    }
    static String clean(String s){return s==null?"":s.replace('\u00a0',' ').replace('\u202f',' ').trim();}
    static Long money(String s){
        Matcher m=MONEY.matcher(clean(s));
        if(!m.find())return null;
        try{
            long v=new BigDecimal(m.group(2).replaceAll("\\s","").replace(',','.')).movePointRight(2).longValueExact();
            return m.group(1).equals("-")||m.group(1).equals("−")?-v:v;
        }catch(ArithmeticException|NumberFormatException e){return null;}
    }
    static boolean has(List<String> l,String token){
        for(String x:l)if(clean(x).equalsIgnoreCase(token))return true;
        return false;
    }
    static Entry magnit(List<String> lines, LocalDate today){
        if(!has(lines,"Отчеты")&&!has(lines,"Отчёты"))return null;
        for(int i=0;i<lines.size();i++){
            String x=clean(lines.get(i));
            if(x.equalsIgnoreCase("Сегодня")){
                for(int j=i+1;j<Math.min(lines.size(),i+3);j++){
                    Long value=money(lines.get(j));if(value!=null)return new Entry("daily:"+today,today.toString(),value);
                }
            }else if(x.toLowerCase(Locale.ROOT).startsWith("сегодня ")||x.toLowerCase(Locale.ROOT).startsWith("сегодня\n")){
                Long value=money(x);if(value!=null)return new Entry("daily:"+today,today.toString(),value);
            }
        }
        return null;
    }
    static LocalDate date(String s, LocalDate today){
        s=clean(s);
        if(s.equalsIgnoreCase("Сегодня"))return today;
        if(s.equalsIgnoreCase("Вчера"))return today.minusDays(1);
        Matcher m=DATE.matcher(s);if(!m.matches())return null;
        try{
            LocalDate d=LocalDate.of(m.group(3)==null?today.getYear():Integer.parseInt(m.group(3)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(1)));
            if(m.group(3)==null&&d.isAfter(today))d=d.minusYears(1);
            return d.isAfter(today)?null:d;
        }catch(DateTimeException e){return null;}
    }
    static List<Entry> wb(List<String> lines, LocalDate today){
        List<Entry> out=new ArrayList<>();
        if(!has(lines,"История операций"))return out;
        LocalDate day=null; boolean history=false; boolean accrual=false; String id=null;Long value=null;
        for(String raw:lines){
            String x=clean(raw);
            if(x.equalsIgnoreCase("История операций")){history=true;continue;}
            if(!history)continue;
            LocalDate newDay=date(x,today);
            if(newDay!=null){
                if(accrual&&day!=null&&id!=null&&value!=null&&value>=0)out.add(new Entry(id,day.toString(),value));
                day=newDay;accrual=false;id=null;value=null;continue;
            }
            String low=x.toLowerCase(Locale.ROOT);
            if(low.equals("начисление")||low.startsWith("начисление ")){
                if(accrual&&day!=null&&id!=null&&value!=null&&value>=0)out.add(new Entry(id,day.toString(),value));
                accrual=true;id=null;value=null;
            }else if(low.startsWith("вывод")||low.startsWith("списание")||low.startsWith("возврат")||low.startsWith("выплата")){
                if(accrual&&day!=null&&id!=null&&value!=null&&value>=0)out.add(new Entry(id,day.toString(),value));
                accrual=false;id=null;value=null;
            }
            if(!accrual||day==null)continue;
            Matcher match=ID.matcher(x);
            if(match.find())id=match.group(1);
            Long v=money(x);
            if(v!=null)value=v;
        }
        if(accrual&&day!=null&&id!=null&&value!=null&&value>=0)out.add(new Entry(id,day.toString(),value));
        return out;
    }

    static final Pattern RUS_DATE=Pattern.compile("^(?:[а-яё]+,?\\s+)?(\\d{1,2})\\s+([а-яё]+)(?:\\s+(\\d{4})(?:\\s*г\\.?)?)?$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    static final String[] MONTHS={"января","февраля","марта","апреля","мая","июня","июля","августа","сентября","октября","ноября","декабря"};
    static LocalDate reportDate(String s,LocalDate today){
        s=clean(s).replaceAll("[,.;]+$","").trim();
        LocalDate n=date(s,today);if(n!=null)return n;
        String lower=s.toLowerCase(Locale.ROOT);
        if(lower.startsWith("сегодня,")||lower.startsWith("вчера,")){LocalDate explicit=reportDate(s.substring(s.indexOf(',')+1).trim(),today);LocalDate rel=lower.startsWith("сегодня,")?today:today.minusDays(1);return explicit!=null&&explicit.equals(rel)?explicit:null;}
        if(lower.startsWith("за "))return reportDate(s.substring(3),today);
        Matcher m=RUS_DATE.matcher(clean(s).toLowerCase(Locale.ROOT));if(!m.matches())return null;
        int month=Arrays.asList(MONTHS).indexOf(m.group(2))+1;if(month==0)return null;
        try{
            LocalDate d=LocalDate.of(m.group(3)==null?today.getYear():Integer.parseInt(m.group(3)),month,Integer.parseInt(m.group(1)));
            if(m.group(3)==null&&d.isAfter(today))d=d.minusYears(1);
            return d.isAfter(today)?null:d;
        }catch(DateTimeException e){return null;}
    }
    static Entry magnitReport(List<String> lines,LocalDate today){
        if(!has(lines,"Отчеты")&&!has(lines,"Отчёты"))return null;
        // Only accept the first total, and only if a date is explicitly displayed immediately before it.
        for(int i=0;i<lines.size();i++){
            String x=clean(lines.get(i));Long v=money(x);
            if(v==null)continue;
            Matcher mm=MONEY.matcher(x);mm.find();
            String prefix=clean(x.substring(0,mm.start()));
            LocalDate d=reportDate(prefix,today);
            if(d==null&&prefix.isEmpty()&&i>0)d=reportDate(lines.get(i-1),today);
            if(d==null&&prefix.isEmpty()&&i>1){String middle=clean(lines.get(i-1));if(middle.equalsIgnoreCase("Итого")||middle.equalsIgnoreCase("Заработано")||middle.equalsIgnoreCase("Всего"))d=reportDate(lines.get(i-2),today);}
            return d==null?null:new Entry("daily:"+d,d.toString(),v);
        }
        return null;
    }
    static List<Entry> wbPage(List<String> lines, LocalDate today,Map<String,String> known,boolean historyVerified){
        List<Entry> out=new ArrayList<>();
        if(!historyVerified&&!has(lines,"История операций"))return out;
        boolean history=!has(lines,"История операций");
        LocalDate day=null; boolean accrual=false; String id=null;Long value=null;
        List<Entry> pending=new ArrayList<>();
        for(String raw:lines){
            String x=clean(raw);
            if(x.equalsIgnoreCase("История операций")){history=true;continue;}
            if(!history)continue;
            LocalDate nd=reportDate(x,today);
            String low=x.toLowerCase(Locale.ROOT);
            boolean start=low.equals("начисление")||low.startsWith("начисление ");
            boolean end=low.startsWith("вывод")||low.startsWith("списание")||low.startsWith("возврат")||low.startsWith("выплата");
            if(nd!=null||start||end){
                if(accrual&&id!=null&&value!=null&&value>=0)pending.add(new Entry(id,day==null?"":day.toString(),value));
                accrual=start;id=null;value=null;
                if(nd!=null)day=nd;
                if(!start)continue;
            }
            if(!accrual)continue;
            Matcher im=ID.matcher(x);if(im.find())id=im.group(1);
            Long v=money(x);if(v!=null)value=v;
        }
        if(accrual&&id!=null&&value!=null&&value>=0)pending.add(new Entry(id,day==null?"":day.toString(),value));
        // A visible overlapping transaction can identify the undated leading group.
        String anchor=null;boolean conflict=false;
        for(Entry e:pending){if(!e.day.isEmpty())break;String d=known.get(e.id);if(d!=null){if(anchor!=null&&!anchor.equals(d))conflict=true;anchor=d;}}
        for(Entry e:pending){
            String d=e.day.isEmpty()?(conflict?known.get(e.id):anchor):e.day;
            if(d!=null&&!d.isEmpty())out.add(new Entry(e.id,d,e.cents,e.day.isEmpty()));
        }
        return out;
    }

    static final class Period {
        final LocalDate first,last;final long cents;
        Period(LocalDate first,LocalDate last,long cents){this.first=first;this.last=last;this.cents=cents;}
        boolean matches(LocalDate a,LocalDate b){return first.equals(a)&&last.equals(b);}
    }
    static final String[] SHORT={"янв","фев","мар","апр","май","июн","июл","авг","сен","окт","ноя","дек"};
    static final String[] NOM={"январь","февраль","март","апрель","май","июнь","июль","август","сентябрь","октябрь","ноябрь","декабрь"};
    static YearMonth monthHeader(String s,LocalDate today){
        String x=clean(s).toLowerCase(Locale.ROOT).replaceAll("\\s+г\\.?$","").trim();
        for(int i=0;i<12;i++){
            if(x.equals(NOM[i]))return YearMonth.of(today.getYear(),i+1);
            if(x.matches(NOM[i]+"\\s+\\d{4}"))return YearMonth.of(Integer.parseInt(x.substring(x.length()-4)),i+1);
        }return null;
    }
    static LocalDate shortDate(String s,LocalDate reference){
        s=clean(s).toLowerCase(Locale.ROOT).replaceAll("\\s+г\\.?$","").trim();
        LocalDate d=reportDate(s,reference);if(d!=null)return d;
        Matcher m=Pattern.compile("^(\\d{1,2})\\s+([а-яё]+)\\.?(?:\\s+(\\d{4}))?$").matcher(s);
        if(!m.matches())return null;
        int month=-1;
        for(int i=0;i<12;i++)if(m.group(2).equals(SHORT[i])||m.group(2).equals(NOM[i])||m.group(2).equals(MONTHS[i])||m.group(2).equals("сент")&&i==8)month=i+1;
        if(month<1)return null;
        try{
            LocalDate result=LocalDate.of(m.group(3)==null?reference.getYear():Integer.parseInt(m.group(3)),month,Integer.parseInt(m.group(1)));
            if(m.group(3)==null&&result.isAfter(reference))result=result.minusYears(1);
            return result.isAfter(reference)?null:result;
        }catch(Exception e){return null;}
    }
    static LocalDate[] range(String raw,LocalDate today){
        String s=clean(raw).toLowerCase(Locale.ROOT).replaceFirst("^за\\s+","").trim();
        String[] parts=s.split("\\s*[-–—]\\s*",-1);
        if(parts.length==2){
            LocalDate b=shortDate(parts[1],today);if(b==null)return null;
            String left=parts[0];
            if(left.matches("\\d{1,2}"))left+=" "+MONTHS[b.getMonthValue()-1]+" "+b.getYear();
            LocalDate a=shortDate(left,b);
            if(a!=null&&!a.isAfter(b))return new LocalDate[]{a,b};
        }else if(parts.length==1){
            LocalDate d=shortDate(s,today);if(d!=null)return new LocalDate[]{d,d};
        }
        return null;
    }
    static Period magnitPeriod(List<String> l,LocalDate today){
        if(!has(l,"Выбранный период"))return null;
        for(int i=0;i<l.size();i++){
            String x=clean(l.get(i));Matcher m=MONEY.matcher(x);
            if(!m.find())continue;
            Long v=money(x);if(v==null)return null;
            String prefix=clean(x.substring(0,m.start()));
            LocalDate[] r=range(prefix,today);
            if(r==null&&prefix.isEmpty()&&i>0)r=range(l.get(i-1),today);
            return r==null?null:new Period(r[0],r[1],v);
        }
        return null;
    }
    static Period wbPeriod(List<String> l,LocalDate today){
        if(!has(l,"Баланс")||has(l,"ВЫБЕРИТЕ ДИАПАЗОН ДАТ"))return null;
        LocalDate[] r=null;
        for(int i=0;i<l.size();i++){
            String x=clean(l.get(i));String low=x.toLowerCase(Locale.ROOT);
            if(low.equals("за")&&i+1<l.size()){x+=" "+clean(l.get(i+1));low=x.toLowerCase(Locale.ROOT);}
            if(low.startsWith("за ")||low.matches("\\d.*[-–—].*")){
                r=range(x,today);
                if(r==null&&low.startsWith("за ")){
                    YearMonth m=monthHeader(low.substring(3),today);
                    if(m!=null&&m.equals(YearMonth.from(today)))r=new LocalDate[]{m.atDay(1),today};
                }
            }
            if(low.startsWith("начислений")&&r!=null){
                Long v=money(x);
                if(v==null&&i+1<l.size())v=money(l.get(i+1));
                if(v!=null)return new Period(r[0],r[1],v);
            }
            if(low.equals("история операций"))break;
        }
        return null;
    }

    static final Pattern SLOT=Pattern.compile("^\\d{1,2}:\\d{2}\\s*[-–—]\\s*\\d{1,2}:\\d{2}$");
    static final Pattern DAY_HEADER=Pattern.compile("^\\d{1,2}\\s+[а-яё]+(?:\\s+\\d{4})?$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    static List<Entry> magnitCompleteDays(List<String> l,LocalDate a,LocalDate b){
        List<Entry> out=new ArrayList<>();
        LocalDate day=null;long total=0;boolean valid=true,card=false;int count=0;
        for(String raw:l){
            String x=clean(raw);String low=x.toLowerCase(Locale.ROOT);
            LocalDate d=DAY_HEADER.matcher(x).matches()?reportDate(x,b):null;
            if(d!=null&&!d.isBefore(a)&&!d.isAfter(b)){
                if(day!=null&&!day.equals(d)&&valid&&!card&&count>0)out.add(new Entry("daily:"+day,day.toString(),total));
                day=d;total=0;valid=true;card=false;count=0;continue;
            }
            if(day==null)continue;
            boolean start=SLOT.matcher(x).matches()||low.equals("вознаграждение")||low.equals("нарушение правил")||low.equals("компенсация")||low.equals("корректировка");
            if(start){if(card)valid=false;card=true;continue;}
            if(low.contains("детализация")||low.matches("^\\d{1,2}:\\d{2}$"))valid=false;
            Long v=money(x);
            if(v!=null){if(!card)valid=false;else{total+=v;count++;card=false;}}
        }
        // Last visible day may extend below the screen; never save it as a complete day.
        return out;
    }

    // Notifications are untrusted observations: only explicitly dated, uniquely identified
    // accruals are accepted. Offers, payouts, balances and ambiguous amounts are ignored.
    static Entry wbNotification(String title,String message,LocalDate today){
        String head=clean(title).toLowerCase(Locale.ROOT);
        if(!head.equals("начисление")&&!head.equals("начисление за задание"))return null;
        String s=clean(message);
        Matcher id=ID.matcher(s);if(!id.find())return null;String key=id.group(1);if(id.find())return null;
        Matcher amount=MONEY.matcher(s);if(!amount.find())return null;
        Long v=money(amount.group());if(v==null||v<=0||amount.find())return null;
        LocalDate day=null;
        for(String line:s.split("[\\n;]")){
            String x=clean(line);
            if(x.toLowerCase(Locale.ROOT).startsWith("дата:"))x=clean(x.substring(5));else continue;
            LocalDate d=reportDate(x,today);if(d==null||day!=null&&!day.equals(d))return null;day=d;
        }
        return day==null?null:new Entry(key,day.toString(),v,true);
    }
}
