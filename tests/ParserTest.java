package ru.bourlead.courierhub;
import java.time.*;
import java.util.*;
public class ParserTest {
 public static void main(String[] args) {
  LocalDate t=LocalDate.of(2026,12,10);
  Parser.Entry m=Parser.magnitReport(Arrays.asList("Отчеты","Пн","7","Сегодня","370,74 ₽","Вознаграждение","+240,00 ₽"),t);
  require(m!=null&&m.cents==37074&&m.day.equals("2026-12-10"));
  m=Parser.magnitReport(Arrays.asList("Отчеты","Ср","9","Вчера","130,74 ₽"),t);
  require(m!=null&&m.cents==13074&&m.day.equals("2026-12-09"));
  m=Parser.magnitReport(Arrays.asList("Отчёты","7 декабря","1 200,50 ₽"),t);
  require(m!=null&&m.cents==120050&&m.day.equals("2026-12-07"));
  require(Parser.magnitReport(Arrays.asList("Отчеты","9","130,74 ₽"),t)==null);
  List<Parser.Entry> wb=Parser.wbPage(Arrays.asList("Баланс","1 201,51 ₽","2 212,33 ₽","История операций","Сегодня","Начисление","+88,70 ₽","Задание № 1147599396","17:32","08.12","Начисление","+87,30 ₽","Задание № 1147186438"),t,new HashMap<>(),false);
  require(wb.size()==2&&wb.get(0).cents==8870&&wb.get(1).day.equals("2026-12-08"));
  Map<String,String> seen=new HashMap<>();seen.put("1147186438","2026-12-08");
  wb=Parser.wbPage(Arrays.asList("Начисление","+87,30 ₽","Задание № 1147186438","Начисление","+83,94 ₽","Задание № 1147176295","07.12","Начисление","+10,00 ₽","Задание № 123456"),t,seen,true);
  require(wb.size()==3&&wb.get(1).day.equals("2026-12-08")&&wb.get(2).day.equals("2026-12-07"));
  require(Parser.wbPage(Arrays.asList("Начисление","+9,00 ₽","Задание № 123456"),t,new HashMap<>(),true).isEmpty());
  require(Parser.reportDate("Вчера, 9 декабря",t).equals(t.minusDays(1)));
  require(Parser.reportDate("За 8 декабря",t).equals(t.minusDays(2)));
  m=Parser.magnitReport(Arrays.asList("Отчеты","Вчера","Итого","130,74 ₽"),t);
  require(m!=null&&m.day.equals("2026-12-09")&&m.cents==13074);
  System.out.println("Parser tests passed");
 }
 static void require(boolean b){if(!b)throw new AssertionError();}
}