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
}