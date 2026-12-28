package com.example.pocketpythonide;

import java.util.List;
import static com.example.pocketpythonide.UsbFlow.Action.*;

public final class UsbFlowTest {
    private static int checks;
    private static void check(boolean ok,String what){
        if(!ok)throw new AssertionError(what);
        checks++;
    }
    private static UsbFlow.Device board(String path,String serial){
        return new UsbFlow.Device(path,0x303a,0x1001,serial!=null,serial);
    }
    private static final UsbFlow.Device locked=board("old",null), original=board("old","s3"),
            reboot=board("new","s3"), second=board("other","different");
    private static UsbFlow afterFlash(){
        UsbFlow flow=new UsbFlow();
        flow.afterFlash(original,100);
        return flow;
    }
    public static void main(String[] args){
        UsbFlow flow=new UsbFlow();
        UsbFlow.ResetNotice notice=new UsbFlow.ResetNotice();
        check(!notice.consume(true),"no reminder on initial connection");
        for(int i=0;i<3;i++){
            notice.watching(original.path);
            notice.detached(second.path);
            check(!notice.pending(),"unrelated device ignored");
            notice.detached(original.path);
            check(notice.pending()&&!notice.consume(false),"no notice until replug");
            check(notice.consume(true)&&!notice.pending(),"one notice per monitored disconnect");
            notice.detached(original.path);
            check(!notice.consume(true),"RESET itself must not trigger another reminder");
            check(!flow.waiting()&&flow.poll(List.of(locked),100,true)==null,"no permission or reopen on return");
        }
        notice.watching(original.path);notice.detached(original.path);notice.clear();
        check(!notice.consume(true),"cancel stale notice before another USB action");
        for(UsbFlow.Action action:List.of(MONITOR,IDENTIFY,COMPARE,CONFIRM_FLASH)){
            flow.begin(action,original,0);
            check(flow.poll(List.of(second,original),1,true)==action,"already authorized");
            check(!flow.waiting()&&flow.target()==original,"keep selected device");
            flow.begin(action,locked,2);
            check(flow.poll(List.of(locked),3,true)==REQUEST,"request once");
            String id=flow.token();
            check(!flow.answer(null)&&!flow.answer("stale"),"stale callback");
            check(flow.poll(List.of(original),4,true)==null,"permission alone cannot resume queued action");
            check(flow.answer(id)&&!flow.answer(id),"unique callback");
            check(flow.poll(List.of(original),5,false)==null,"defer until resumed");
            check(flow.poll(List.of(original),6,true)==action,"continue only original action");
            check(!flow.waiting()&&!flow.answer(id)&&flow.poll(List.of(original),7,true)==null,"never replay");
            flow.begin(action,locked,8);
            check(flow.poll(List.of(locked),9,true)==REQUEST&&!flow.answer(id),"new request rejects previous result");
            check(flow.answer(flow.token())&&flow.poll(List.of(locked),10,true)==STOP,"denied");
            flow.begin(action,locked,11);
            flow.poll(List.of(locked),12,true);
            id=flow.token();
            flow.unplug(second.path);
            check(flow.waiting(),"ignore unrelated detach");
            flow.unplug(locked.path);
            check(!flow.waiting()&&!flow.answer(id),"detach cancels");
            flow.begin(action,locked,13);
            check(flow.poll(List.of(reboot),14,true)==STOP,"changed address during request");
            flow.begin(action,locked,15);
            check(flow.poll(List.of(locked),60015,false)==STOP,"permission timeout");
            flow.begin(action,locked,16);
            flow.poll(List.of(locked),17,true);
            id=flow.token();
            flow.cancel("stop");
            check(!flow.answer(id)&&flow.poll(List.of(original),18,true)==null,"explicit stop");
        }
        flow=afterFlash();
        check(flow.poll(List.of(original),110,true)==null,"no monitor before RESET");
        check(flow.poll(List.of(),120,true)==null,"wait through disconnect");
        check(flow.poll(List.of(original),130,true)==MONITOR,"address reused after disconnect");
        flow=afterFlash();
        flow.unplug(original.path);
        check(flow.poll(List.of(original),140,true)==MONITOR,"detach broadcast");
        flow=afterFlash();
        check(flow.poll(List.of(reboot),150,true)==MONITOR,"rapid reset with new path");
        flow=afterFlash();
        check(flow.poll(List.of(board("new",null)),160,true)==REQUEST,"re-authorize after reset");
        check(flow.answer(flow.token())&&flow.poll(List.of(reboot),170,true)==MONITOR,"serial matched after grant");
        check(flow.poll(List.of(reboot),175,true)==null,"one shot");
        flow=afterFlash();
        flow.poll(List.of(board("new",null)),180,true);
        flow.answer(flow.token());
        check(flow.poll(List.of(board("new","another")),190,true)==STOP,"different serial after grant");
        check(afterFlash().poll(List.of(board("new","")),200,true)==STOP,"unreadable serial");
        check(afterFlash().poll(List.of(original,second),201,true)==STOP,"ambiguous boards");
        check(afterFlash().poll(List.of(new UsbFlow.Device("new",0x303a,0x2000,false,null)),202,true)==STOP,"different PID");
        check(afterFlash().poll(List.of(new UsbFlow.Device("new",1,0x1001,false,null)),203,true)==STOP,"different VID");
        UsbFlow.Device rom=board("rom","aa:bb:cc:01:23:45");
        UsbFlow.Device sketch=new UsbFlow.Device("sketch",0x303a,0x0002,true,"AABBCC012345");
        flow=new UsbFlow();
        flow.afterFlash(rom,0);
        check(flow.poll(List.of(new UsbFlow.Device("sketch",0x303a,0x0002,false,null)),210,true)==REQUEST,"TinyUSB needs permission");
        check(flow.answer(flow.token())&&flow.poll(List.of(sketch),220,true)==MONITOR,"same eFuse MAC in both USB modes");
        check(!rom.samePort(sketch),"mode transition rejected during normal authorization");
        flow.afterFlash(rom,0);
        check(flow.poll(List.of(new UsbFlow.Device("sketch",0x303a,0x0002,true,"AABBCC012346")),230,true)==STOP,"different MAC");
        check(!original.compatibleAfterReset(sketch),"PID transition requires a MAC");
        check(board("a","00:00:00:00:00:00").serial.isEmpty()&&board("a","0").serial.isEmpty(),"placeholder serial");
        check(!board("a","abc").sameBoard(board("b","ABC")),"preserve case for non-MAC identifiers");
        check(afterFlash().poll(List.of(original),45100,true)==STOP,"reset timeout");
        flow=afterFlash();
        flow.poll(List.of(board("new",null)),44999,true);
        check(flow.poll(List.of(reboot),45100,false)==null,"authorization gets its own timeout");
        check(flow.poll(List.of(reboot),104999,true)==STOP,"late grant ignored");
        flow.awaitDownload(null,100);
        check(flow.poll(List.of(),200,true)==null&&flow.waiting(),"build without cable");
        check(flow.poll(List.of(locked),90099,true)==REQUEST,"connection before deadline");
        check(flow.answer(flow.token())&&flow.poll(List.of(original),90101,true)==CONFIRM_FLASH,"late connection gets separate grant window");
        check(!flow.waiting()&&flow.poll(List.of(original),90102,true)==null,"confirmation is one-shot");
        flow.awaitDownload(null,0);
        check(flow.poll(List.of(),90000,true)==STOP&&flow.message().contains("固件已保留"),"download timeout");
        flow.awaitDownload(null,0);
        check(flow.poll(List.of(original,second),1,true)==STOP,"ambiguous after build");
        flow.awaitDownload(null,0);
        check(flow.poll(List.of(original),1,false)==null&&flow.poll(List.of(original),2,true)==CONFIRM_FLASH,"foreground only");
        flow.awaitDownload(null,0);
        flow.cancel("stop");
        check(flow.poll(List.of(original),5,true)==null,"no late confirmation after stop");
        flow.awaitDownload(sketch,0);
        check(flow.poll(List.of(sketch),1,true)==null,"monitor still connected, wait for BOOT");
        check(flow.poll(List.of(new UsbFlow.Device("rom",0x303a,0x1001,false,null)),2,true)==REQUEST,"ROM permission after TinyUSB");
        check(flow.answer(flow.token())&&flow.poll(List.of(rom),3,true)==CONFIRM_FLASH,"same board, reverse USB mode");
        flow.awaitDownload(sketch,0);
        check(flow.poll(List.of(board("rom","AA:BB:CC:01:23:46")),1,true)==STOP,"swapped board rejected");
        flow.awaitDownload(sketch,0);
        check(flow.poll(List.of(new UsbFlow.Device("rom",0x303a,0x4444,false,null)),1,true)==STOP,"unexpected PID");
        flow.awaitDownload(original,0);
        flow.unplug(original.path);
        check(flow.poll(List.of(original),5,true)==CONFIRM_FLASH,"reused address after unplug");
        flow.awaitDownload(original,0);
        check(flow.poll(List.of(board("new",null)),5,true)==REQUEST,"re-authorize download");
        String grant=flow.token();
        flow.unplug("new");
        check(!flow.answer(grant)&&!flow.waiting(),"grant invalid after unplug");
        flow.begin(MONITOR,original,100);
        check(flow.poll(List.of(original,second),101,true)==MONITOR,"ordinary selection restored");
        flow.afterFlash(rom,0);
        check(flow.poll(List.of(sketch),1,true)==MONITOR,"flash reset remains independent");
        System.out.println("M7 USB workflow: "+checks+" checks passed");
    }
}
