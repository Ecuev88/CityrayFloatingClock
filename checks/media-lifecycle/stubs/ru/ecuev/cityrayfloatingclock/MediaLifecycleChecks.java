package ru.ecuev.cityrayfloatingclock;
import android.content.Context;
import android.media.session.*;
import android.os.*;
import android.app.Notification;
import android.service.notification.*;
import com.geely.lib.oneosapi.OneOSApiManager;
import java.util.*;
public final class MediaLifecycleChecks {
    static int n; static ClockMediaEngine.Card last;
    static void check(boolean ok,String title){if(!ok)throw new AssertionError(title);System.out.println("PASS: "+title);n++;}
    static ClockMediaEngine open(Context c){return new ClockMediaEngine(c,card->last=card);}
    public static void main(String[] args){
        Context c=new Context();
        ClockMediaListener.syncComponent(c,false);
        check(Context.pm.state==0&&HandlerThread.live==0,"off by default: no media thread");
        MediaController online=new MediaController(1,"ru.yandex.music",PlaybackState.STATE_PLAYING,"Track","Artist");
        MediaController paused=new MediaController(2,"other.player",PlaybackState.STATE_PAUSED,"Other","Other artist");
        Context.sessions.list=List.of(paused,online);
        ClockMediaEngine e=open(c); ClockMediaListener svc=new ClockMediaListener(); svc.onListenerConnected(); Handler.advance(0);
        check(last.title.equals("Track")&&last.playing,"active Android session preferred over paused session");
        check(Context.sessions.listener!=null&&MediaController.callbacks==2,"session manager and both controller subscriptions");
        check(OneOSApiManager.sourceSubscriptions==1&&OneOSApiManager.musicSubscriptions==1&&OneOSApiManager.radioSubscriptions==1,"OEM source, music, radio subscriptions");
        OneOSApiManager.source=OneOSApiManager.Source.AUDIO_SOURCE_RADIO;
        OneOSApiManager.INSTANCE.center.listener.onChanged();Handler.advance(0);
        check(last.label.equals("FM")&&last.title.contains("101")&&last.playing,"FM data takes precedence over Android session");
        OneOSApiManager.source=OneOSApiManager.Source.AUDIO_SOURCE_USB;
        OneOSApiManager.INSTANCE.center.listener.onChanged();Handler.advance(0);
        check(last.label.equals("USB")&&last.title.equals("OEM track"),"USB title from original NativeMediaLink");
        OneOSApiManager.source=OneOSApiManager.Source.AUDIO_SOURCE_BT;
        OneOSApiManager.INSTANCE.center.listener.onChanged();Handler.advance(0);
        check(last.label.equals("Bluetooth")&&last.title.equals("OEM track"),"Bluetooth fallback via original ECarX source mapping");
        OneOSApiManager.source=OneOSApiManager.Source.AUDIO_SOURCE_ONLINE;
        MediaController blank=new MediaController(3,"test.player",PlaybackState.STATE_PLAYING,"","");
        Notification note=new Notification();note.extras.put(Notification.EXTRA_MEDIA_SESSION,blank.getSessionToken());note.extras.put(Notification.EXTRA_TITLE,"Notification title");
        NotificationListenerService.active=new StatusBarNotification[]{new StatusBarNotification(note,"test.player",1,"key")};
        svc.onNotificationPosted(NotificationListenerService.active[0]); Context.sessions.update(List.of(blank));Handler.advance(0);
        check(last.title.equals("Notification title"),"matching notification fallback");
        int oldReads=Context.sessions.reads;int oldNative=OneOSApiManager.sourceReads;int oldNotes=NotificationListenerService.reads;MediaController.Callback late=blank.cb;var oldListener=OneOSApiManager.INSTANCE.center.listener;
        e.close();ClockMediaListener.syncComponent(c,false);late.onMetadataChanged(new android.media.MediaMetadata("Late",""));oldListener.onChanged();svc.onNotificationPosted(NotificationListenerService.active[0]);Handler.advance(30000);
        check(Context.sessions.listener==null&&MediaController.callbacks==0,"all Android session callbacks removed");
        check(OneOSApiManager.sourceSubscriptions==0&&OneOSApiManager.musicSubscriptions==0&&OneOSApiManager.radioSubscriptions==0,"all original OEM subscriptions removed");
        check(HandlerThread.live==0&&Context.pm.state==2&&NotificationListenerService.unbinds>0,"worker stopped and listener disabled");
        check(oldReads==Context.sessions.reads&&oldNative==OneOSApiManager.sourceReads&&oldNotes==NotificationListenerService.reads,"no late reads, including fallback poll, after disable");
        ClockMediaEngine one=open(c);Handler.advance(0);one.close();ClockMediaEngine two=open(c);two.close();ClockMediaEngine three=open(c);Handler.advance(400);
        check(HandlerThread.live==1&&OneOSApiManager.sourceSubscriptions==1&&OneOSApiManager.musicSubscriptions==1&&OneOSApiManager.radioSubscriptions==1,"rapid off/on/off/on leaves one active engine");
        three.close();Handler.advance(30000);
        check(HandlerThread.live==0&&MediaController.callbacks==0&&OneOSApiManager.sourceSubscriptions==0,"final cleanup after rapid toggling");
        System.out.println("PASS: "+n+" simulated lifecycle/selection checks");
    }
}
