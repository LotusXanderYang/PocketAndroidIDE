package org.pocketide.esp32;

import android.hardware.usb.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Minimal native Espressif CDC transport. UART bridges and DFU are intentionally rejected. */
public final class UsbCdcTransport implements SerialTransport {
    private final UsbDeviceConnection connection;
    private final UsbInterface control, data;
    private final UsbEndpoint input, output;
    private volatile boolean closed;

    public static List<UsbInterface> cdcControls(UsbDevice device) {
        List<UsbInterface> result = new ArrayList<>();
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface item = device.getInterface(i);
            if (item.getInterfaceClass() == 2 && item.getInterfaceSubclass() == 2
                    && item.getAlternateSetting() == 0) result.add(item);
        }
        return result;
    }
    public static boolean candidate(UsbDevice device) {
        return device.getVendorId() == 0x303a && cdcControls(device).size() == 1;
    }
    public UsbCdcTransport(UsbManager manager, UsbDevice device) throws IOException {
        this(manager,device,SerialMonitor.DEFAULT_BAUD);
    }
    public UsbCdcTransport(UsbManager manager, UsbDevice device, int baud) throws IOException {
        byte[] coding = SerialMonitor.lineCoding(baud);
        if (!candidate(device)) throw new IOException("请选择 Espressif 原生 CDC 接口；UART 桥接或 DFU 暂不支持");
        control = cdcControls(device).get(0);
        List<UsbInterface> candidates = new ArrayList<>();
        UsbEndpoint read = null, write = null;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface item = device.getInterface(i);
            if (item.getInterfaceClass() == 10 && item.getAlternateSetting() == 0) candidates.add(item);
        }
        if (candidates.size() != 1) throw new IOException("M0 要求唯一的 CDC 数据接口");
        data = candidates.get(0);
        for (int i = 0; i < data.getEndpointCount(); i++) {
            UsbEndpoint endpoint = data.getEndpoint(i);
            if (endpoint.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (endpoint.getDirection() == UsbConstants.USB_DIR_IN) read = endpoint;
                else write = endpoint;
            }
        }
        if (read == null || write == null) throw new IOException("CDC 缺少双向 Bulk 端点");
        input = read; output = write;
        connection = manager.openDevice(device);
        if (connection == null) throw new IOException("USB 未授权或设备已经断开");
        try {
            if (!connection.claimInterface(control, true) || !connection.claimInterface(data, true))
                throw new IOException("无法独占 USB CDC 接口");
            if (connection.controlTransfer(0x21, 0x20, 0, control.getId(), coding, 7, 1000) != 7
                    || connection.controlTransfer(0x21, 0x22, 1, control.getId(), null, 0, 1000) < 0)
                throw new IOException("CDC 控制请求失败");
        } catch (Exception e) { close(); throw e; }
    }
    @Override public int read(byte[] bytes, int timeoutMillis) throws IOException {
        if (closed) throw new IOException("USB 会话已关闭");
        int count = connection.bulkTransfer(input, bytes, bytes.length, timeoutMillis);
        if (closed) throw new IOException("USB 会话已关闭");
        return Math.max(count, 0); // Android reports timeout as -1; task has its own deadline.
    }
    @Override public void write(byte[] bytes, int timeoutMillis) throws IOException {
        int offset = 0;
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        while (offset < bytes.length) {
            if (closed) throw new IOException("USB 会话已关闭");
            int remaining = (int) ((deadline - System.nanoTime()) / 1_000_000L);
            if (remaining <= 0) throw new IOException("USB 写入超时");
            int count = connection.bulkTransfer(output, bytes, offset,
                    Math.min(16384, bytes.length - offset), Math.max(1, remaining));
            if (count <= 0) throw new IOException("USB 写入失败或设备断开");
            offset += count;
        }
    }
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try { connection.releaseInterface(data); connection.releaseInterface(control); }
        finally { connection.close(); }
    }
}
