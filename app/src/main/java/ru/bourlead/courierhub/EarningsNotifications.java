package ru.bourlead.courierhub;
import android.app.Notification;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.time.LocalDate;
public final class EarningsNotifications extends NotificationListenerService {
    @Override public void onListenerConnected(){
        getSharedPreferences(Collector.PREF,MODE_PRIVATE).edit().putBoolean("notification_connected",true).apply();
    }
    @Override public void onListenerDisconnected(){
        getSharedPreferences(Collector.PREF,MODE_PRIVATE).edit().putBoolean("notification_connected",false).apply();
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn){
        try {
            SharedPreferences p=getSharedPreferences(Collector.PREF,MODE_PRIVATE);
            if(!p.getBoolean("notification_import",false)||sbn==null||!sbn.getPackageName().equals(p.getString("pkg_wb","")))return;
            Notification n=sbn.getNotification();if(n==null||(n.flags&Notification.FLAG_GROUP_SUMMARY)!=0)return;
            Bundle x=n.extras;if(x==null)return;
            CharSequence title=x.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence body=x.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if(body==null)body=x.getCharSequence(Notification.EXTRA_TEXT);
            Parser.Entry e=Parser.wbNotification(title==null?"":title.toString(),body==null?"":body.toString(),LocalDate.now());
            if(e!=null){Store.get(this).saveWb(e);p.edit().putLong("sync_wb",System.currentTimeMillis()).putLong("last_notification_import",System.currentTimeMillis()).apply();}
        }catch(RuntimeException e){android.util.Log.e("CourierHub","Notification import",e);}
    }
}