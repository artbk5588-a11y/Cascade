package com.artem.webastodiag;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BluetoothAdapter adapter;
    private BluetoothSocket socket;
    private InputStream in;
    private OutputStream out;
    private Spinner devices;
    private TextView status, temp, response01, response02, log;
    private Button connectButton, readButton;
    private boolean busy = false;

    private static final int[] TEMP_C = {-40,-35,-30,-25,-20,-15,-10,-5,0,5,10,15,20,25,30,35,40,45,50,55,60,65,70,75,80,85,90,95,100,105,110,115,120,125,130,135};
    private static final int[] RAW = {241,240,238,236,234,230,227,222,217,211,204,196,187,177,167,156,145,134,123,112,102,92,83,75,67,60,53,47,42,38,34,30,27,24,21,19};

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        adapter = BluetoothAdapter.getDefaultAdapter();
        buildUi();
        refreshDevices();
        addLog("Готово. Выбери сопряжённый ELM327 Snowman.");
    }

    private TextView text(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(0xff17212b);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setPadding(18,18,18,24);
        root.setBackgroundColor(0xfff2f5fb);
        scroll.addView(root);
        root.addView(text("Диагностика Webasto Thermo Top C",22,true));
        status = text("Не подключено",15,false); root.addView(status);
        devices = new Spinner(this); root.addView(devices);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        connectButton = new Button(this); connectButton.setText("ПОДКЛЮЧИТЬ");
        Button refresh = new Button(this); refresh.setText("ОБНОВИТЬ");
        row.addView(connectButton,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(refresh,new LinearLayout.LayoutParams(0,-2,1)); root.addView(row);
        readButton = new Button(this); readButton.setText("СЧИТАТЬ ПАРАМЕТРЫ ОТОПИТЕЛЯ"); readButton.setEnabled(false); root.addView(readButton);
        root.addView(text("Температура (датчик по 2A 01 02)",17,true));
        temp = text("— °C",42,true); temp.setTextColor(0xff1857a6); root.addView(temp);
        response01 = text("Ответ 2A 01 01: —",15,false); root.addView(response01);
        response02 = text("Ответ 2A 01 02: —",15,false); root.addView(response02);
        root.addView(text("Журнал обмена",19,true));
        log = text("",13,false); log.setTypeface(Typeface.MONOSPACE); log.setBackgroundColor(0xffffffff); log.setPadding(12,12,12,12); root.addView(log);
        TextView caution = text("Важно: только чтение. Не подключай одновременно другие диагностические программы. K-Line общая с ЭБУ двигателя. Не выполняй диагностику во время движения.",14,true);
        caution.setTextColor(0xff965018); root.addView(caution);
        setContentView(scroll);

        refresh.setOnClickListener(v -> refreshDevices());
        connectButton.setOnClickListener(v -> { if (socket != null && socket.isConnected()) disconnect(); else connect(); });
        readButton.setOnClickListener(v -> readHeater());
    }

    @SuppressLint("MissingPermission")
    private void refreshDevices() {
        if (adapter == null) { addLog("Bluetooth отсутствует"); return; }
        try {
            List<BluetoothDevice> list = new ArrayList<>(adapter.getBondedDevices());
            List<String> names = new ArrayList<>();
            for (BluetoothDevice d : list) names.add((d.getName()==null?"OBD":d.getName())+" · "+d.getAddress());
            if (names.isEmpty()) names.add("Нет сопряжённых устройств");
            devices.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
            addLog("Список сопряжённых устройств обновлён: "+list.size());
        } catch (Exception e) { addLog("Bluetooth: "+e.getMessage()); }
    }

    @SuppressLint("MissingPermission")
    private void connect() {
        if (busy) return;
        if (adapter == null) { addLog("Bluetooth недоступен"); return; }
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 71); return;
        }
        final int pos = devices.getSelectedItemPosition();
        List<BluetoothDevice> list = new ArrayList<>(adapter.getBondedDevices());
        if (pos < 0 || pos >= list.size()) { addLog("Сначала сопряги ELM327 в настройках Bluetooth"); return; }
        BluetoothDevice d = list.get(pos);
        runBusy("Подключение…", () -> {
            try {
                BluetoothSocket s = d.createRfcommSocketToServiceRecord(SPP);
                s.connect(); socket=s; in=s.getInputStream(); out=s.getOutputStream();
                ui(() -> { connectButton.setText("ОТКЛЮЧИТЬ"); readButton.setEnabled(true); status.setText("Bluetooth SPP подключён: "+d.getName()); });
                logCmd("SPP", "подключено");
            } catch (Exception e) { closeSocket(); ui(() -> addLog("Не удалось подключиться: "+e.getMessage())); }
        });
    }

    private void disconnect() {
        closeSocket(); connectButton.setText("ПОДКЛЮЧИТЬ"); readButton.setEnabled(false); status.setText("Отключено"); addLog("Отключено");
    }
    private void closeSocket() {
        try { if (socket!=null) socket.close(); } catch(Exception ignored) {}
        socket=null; in=null; out=null;
    }

    private void readHeater() {
        if (busy || socket==null || !socket.isConnected()) return;
        runBusy("Чтение…", () -> {
            try {
                String[][] setup = {{"ATZ","reset"},{"ATE0","echo off"},{"ATL0","linefeeds off"},{"ATS0","spaces off"},{"ATH1","headers on"},{"ATSP5","KWP fast init"},{"ATSH 83 51 F1","header"},{"ATFI","инициализация K-Line"}};
                for (String[] c: setup) { String r=command(c[0], c[0].equals("ATZ")?3500:7000); logCmd(c[0],r); if (c[0].equals("ATFI") && r.toUpperCase(Locale.ROOT).contains("ERROR")) throw new Exception("BUS INIT ERROR: "+r); }
                String a=command("2A0101",5000); logCmd("2A0101",a);
                String b=command("2A0102",5000); logCmd("2A0102",b);
                String frame01=findFrame(a,"6A01"), frame02=findFrame(b,"6A02");
                Double t=decodeTemperature(frame02);
                ui(() -> {
                    response01.setText("Ответ 2A 01 01: "+(frame01==null?"нет корректного кадра":frame01));
                    response02.setText("Ответ 2A 01 02: "+(frame02==null?"нет корректного кадра":frame02));
                    if (t!=null) { temp.setText(String.format(Locale.US,"%.0f °C",t)); status.setText("Ответы получены и проверены"); }
                    else { temp.setText("— °C"); status.setText("Ответ не распознан — смотри журнал"); }
                });
            } catch(Exception e) { ui(() -> { status.setText("Ошибка чтения"); addLog("ОШИБКА: "+e.getMessage()); }); }
        });
    }

    private String command(String cmd, int timeoutMs) throws Exception {
        if (out==null || in==null) throw new Exception("нет SPP соединения");
        out.write((cmd+"\r").getBytes(StandardCharsets.US_ASCII)); out.flush();
        long end=System.currentTimeMillis()+timeoutMs; StringBuilder sb=new StringBuilder();
        while(System.currentTimeMillis()<end) {
            while(in.available()>0) {
                int ch=in.read(); if(ch<0) break;
                if(ch=='>') return sb.toString().trim();
                if(ch!='\r' && ch!='\n') sb.append((char)ch);
            }
            Thread.sleep(20);
        }
        if(sb.length()>0) return sb.toString().trim();
        throw new Exception("тайм-аут на "+cmd);
    }

    private String cleanHex(String s) {
        return s==null?"":s.toUpperCase(Locale.ROOT).replaceAll("[^0-9A-F]","");
    }
    private String findFrame(String response, String service) {
        String h=cleanHex(response);
        int i=h.indexOf(service);
        if(i<4 || h.length()<i+6) return null;
        String frame=h.substring(i-4);
        if(frame.length()<12 || frame.length()%2!=0) return null;
        return frame;
    }
    private Double decodeTemperature(String frame) {
        if(frame==null) return null;
        String h=cleanHex(frame); int i=h.indexOf("6A02");
        if(i<0 || h.length()<i+6) return null;
        try {
            int raw=Integer.parseInt(h.substring(i+4,i+6),16);
            for(int n=0;n<RAW.length-1;n++) {
                int a=RAW[n], b=RAW[n+1];
                if(raw<=a && raw>=b) {
                    double f=(double)(a-raw)/(a-b);
                    return TEMP_C[n]+f*(TEMP_C[n+1]-TEMP_C[n]);
                }
            }
            return null;
        } catch(Exception e) { return null; }
    }

    private void runBusy(String label, Runnable task) {
        busy=true; connectButton.setEnabled(false); readButton.setEnabled(false); status.setText(label);
        worker.execute(() -> { try { task.run(); } finally { ui(() -> { busy=false; connectButton.setEnabled(true); readButton.setEnabled(socket!=null && socket.isConnected()); }); } });
    }
    private void ui(Runnable r) { runOnUiThread(r); }
    private void logCmd(String c,String r) { ui(() -> addLog("> "+c+"\n< "+(r==null?"":r))); }
    private void addLog(String s) { if(log!=null) log.append(s+"\n"); }
    @Override protected void onDestroy() { closeSocket(); worker.shutdownNow(); super.onDestroy(); }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==71 && grantResults.length>0 && grantResults[0]==PackageManager.PERMISSION_GRANTED) connect();
        else if(requestCode==71) addLog("Нет разрешения Bluetooth Connect");
    }
}
