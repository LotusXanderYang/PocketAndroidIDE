package com.example.pocketpythonide;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Main thread only. A USB permission result may open a confirmation, never start a write. */
final class UsbFlow {
    enum Action { IDENTIFY, COMPARE, MONITOR, CONFIRM_FLASH, REQUEST, STOP }

    static final class Device {
        final String path, serial;
        final int vid, pid;
        final boolean authorized;
        Device(String path, int vid, int pid, boolean authorized, String serial) {
            this.path=path;
            this.vid=vid;
            this.pid=pid;
            this.authorized=authorized;
            String value=authorized && serial!=null ? serial.trim() : "";
            // USB Serial/JTAG and the S3 TinyUSB sketch render the same eFuse MAC differently.
            if(value.matches("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}"))
                value=value.replace(":","").replace("-","").toUpperCase(Locale.ROOT);
            this.serial=value.matches("0+|F{12}")?"":value;
        }
        boolean samePort(Device other) {
            return other!=null && path.equals(other.path) && vid==other.vid && pid==other.pid;
        }
        boolean compatibleAfterReset(Device other) {
            if(other==null || vid!=other.vid)return false;
            return pid==other.pid || (vid==0x303a && pid==0x1001 && other.pid==0x0002 && serial.matches("[0-9A-F]{12}"));
        }
        boolean sameBoard(Device other) {
            return compatibleAfterReset(other) && !serial.isEmpty() && serial.equals(other.serial);
        }
        boolean stillConnected(Device current) {
            return samePort(current) && current.authorized && (serial.isEmpty() || sameBoard(current));
        }
    }

    // A notice cannot resume a USB action. A board reset may itself enumerate twice.
    static final class ResetNotice {
        private String monitoredPath;
        private boolean disconnected;
        void watching(String path){monitoredPath=path;disconnected=false;}
        void detached(String path){
            if(monitoredPath!=null&&monitoredPath.equals(path))disconnected=true;
        }
        boolean pending(){return disconnected;}
        boolean consume(boolean boardPresent){
            if(!disconnected||!boardPresent)return false;
            clear();
            return true;
        }
        void clear(){monitoredPath=null;disconnected=false;}
    }

    private volatile Action pending;
    private Device original;
    private boolean detached, answered, download;
    private long deadline;
    private String token;
    private Device target;
    private String message;

    boolean waiting(){return pending!=null;}
    Device target(){return target;}
    String token(){return token;}
    String message(){return message;}

    void begin(Action action,Device device,long now){
        if(waiting() || action==Action.REQUEST || action==Action.STOP)throw new IllegalStateException();
        target=device;
        original=null;
        download=false;
        detached=false;
        answered=false;
        token=null;
        deadline=now+60_000;
        pending=action;
    }

    void afterFlash(Device board,long now){
        if(board.serial.isEmpty())throw new IllegalArgumentException("Missing USB serial");
        begin(Action.MONITOR,null,now);
        original=board;
        deadline=now+45_000;
    }

    // Wait only for a confirmation target. No connection event authorizes a write.
    void awaitDownload(Device monitored,long now){
        begin(Action.CONFIRM_FLASH,null,now);
        original=monitored;
        download=true;
        deadline=now+90_000;
    }

    boolean answer(String id){
        if(!waiting() || token==null || !token.equals(id) || answered)return false;
        answered=true;
        return true;
    }

    Action cancel(String reason){
        message=reason;
        token=null;
        pending=null;
        return Action.STOP;
    }

    void unplug(String path){
        if(!waiting())return;
        if(target!=null && target.path.equals(path))cancel("设备已断开，已取消本次 USB 操作。");
        else if(original!=null && original.path.equals(path))detached=true;
    }

    // Only eligible native CDC interfaces are passed in. Never pick a fallback during authorization.
    Action poll(List<Device> connected,long now,boolean foreground){
        if(!waiting())return null;
        if(now>=deadline){
            if(target!=null)return cancel("等待 USB 授权超时，请重试。");
            return cancel(download?"等待下载设备超时。固件已保留，可连接开发板后点击“烧录”。":"等待 RESET 超时，可手动启动串口监视。");
        }
        if(download && connected.size()>1)return cancel("发现多块开发板，请先选择 USB 设备，再点击“烧录”。");
        if(original!=null && connected.size()>1)return cancel("发现多块开发板，请手动选择并启动串口监视。");
        if(target==null){
            if(connected.isEmpty()){detached=true;return null;}
            Device candidate=connected.get(0);
            if(original!=null){
                if(!detached && original.samePort(candidate))return null;
                if(download){
                    if(original.vid!=candidate.vid || (original.pid!=candidate.pid &&
                            !(original.vid==0x303a && original.pid==0x0002 && candidate.pid==0x1001)))
                        return cancel("下载设备型号已变化，请手动选择并烧录。");
                }else if(!original.compatibleAfterReset(candidate))
                    return cancel("复位后的 USB 型号已变化，请手动选择设备。");
            }
            target=candidate;
            deadline=now+60_000;
        }
        Device current=null;
        for(Device candidate:connected)if(target.samePort(candidate)){current=candidate;break;}
        if(current==null)return cancel("设备已断开或接口已变化，请重新选择。");
        if(!foreground)return null;
        if(token!=null && !answered)return null;
        if(!current.authorized){
            if(answered)return cancel("USB 授权未通过，操作已取消。");
            token=UUID.randomUUID().toString();
            return Action.REQUEST;
        }
        if(original!=null){
            if(download && !current.sameBoard(original))
                return cancel("无法核对监视时的 USB 序列号，请手动选择设备后点击“烧录”。");
            if(!download && !original.sameBoard(current))
                return cancel("无法核对原开发板的 USB 序列号，请手动启动串口监视。");
        }
        target=current;
        Action ready=pending;
        token=null;
        pending=null;
        return ready;
    }
}
