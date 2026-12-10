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
        final String id, day; final long cents;
        Entry(String id, String day, long cents){this.id=id;this.day=day;this.cents=cents;}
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
            if(d!=null&&!d.isEmpty())out.add(new Entry(e.id,d,e.cents));
        }
        return out;
    }
}
