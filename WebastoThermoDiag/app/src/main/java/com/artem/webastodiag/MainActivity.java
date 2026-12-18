package com.artem.webastodiag;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Typeface;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_BT = 41;
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private BluetoothAdapter bt;
    private volatile BluetoothSocket socket;
    private InputStream in;
    private OutputStream out;
    private Spinner devices;
    private TextView status, temp, raw01, raw02, log;
    private Button connectButton, readButton;
    private final ArrayList<BluetoothDevice> bonded = new ArrayList<>();
    private volatile boolean busy = false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        bt = BluetoothAdapter.getDefaultAdapter();
        buildUi();
        if (bt == null) { setStatus("Bluetooth не поддерживается"); connectButton.setEnabled(false); return; }
        refreshDevices();
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
    }

    private int dp(float v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String s, int size, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(0xFF17212B);
        if (bold) t.setTypeface(null, Typeface.BOLD); t.setPadding(0, dp(5), 0, dp(5)); return t;
    }
    private Button button(String s) { Button b = new Button(this); b.setText(s); return b; }
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(16), dp(12), dp(16), dp(18));
        root.setBackgroundColor(0xFFF3F6FA); scroll.addView(root);
        root.addView(text("WEBASTO THERMO TOP C", 22, true));
        root.addView(text("Диагностика только чтение · K-Line · ELM327", 14, false));
        status = text("Не подключено", 15, true); root.addView(status);
        devices = new Spinner(this); root.addView(devices);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        connectButton = button("Подключить ELM"); row.addView(connectButton, new LinearLayout.LayoutParams(0, -2, 1));
        Button refresh = button("Обновить список"); row.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1)); root.addView(row);
        readButton = button("Считать параметры отопителя"); readButton.setEnabled(false); root.addView(readButton);
        root.addView(text("Температура (датчик по 2A 01 02)", 14, true));
        temp = text("— °C", 38, true); temp.setTextColor(0xFF0D47A1); root.addView(temp);
        raw01 = text("Ответ 2A 01 01: —", 14, false); root.addView(raw01);
        raw02 = text("Ответ 2A 01 02: —", 14, false); root.addView(raw02);
        root.addView(text("Журнал обмена", 16, true));
        log = text("Готово. Выбери сопряжённый ELM327.", 12, false); log.setTypeface(Typeface.MONOSPACE); log.setBackgroundColor(0xFFFFFFFF); log.setPadding(dp(8),dp(8),dp(8),dp(8)); root.addView(log);
        TextView caution = text("Важно: только чтение. Не подключай одновременно другие диагностические программы. K-Line общая с ЭБУ двигателя. Не выполняй диагностику во время движения.", 13, true);
        caution.setTextColor(0xFF8A3B00); root.addView(caution);
        setContentView(scroll);
        refresh.setOnClickListener(v -> refreshDevices());
        connectButton.setOnClickListener(v -> { if (socket != null && socket.isConnected()) disconnect(); else connect(); });
        readButton.setOnClickListener(v -> readHeater());
    }

    private boolean permission() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT); return false;
        }
        return true;
    }
    private void refreshDevices() {
        if (bt == null || !permission()) return;
        bonded.clear(); ArrayList<String> names = new ArrayList<>();
        try {
            Set<BluetoothDevice> set = bt.getBondedDevices();
            for (BluetoothDevice d : set) { bonded.add(d); names.add((d.getName() == null ? "Bluetooth" : d.getName()) + " · " + d.getAddress()); }
        } catch (SecurityException e) { addLog("Нет разрешения Bluetooth"); }
        if (names.isEmpty()) names.add("Нет сопряжённых устройств — сначала сопряги ELM327 в настройках Android");
        devices.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
    }
    private void connect() {
        if (!permission()) return;
        if (bonded.isEmpty() || devices.getSelectedItemPosition() >= bonded.size()) { toast("Сначала сопряги ELM327 в настройках Bluetooth"); return; }
        final BluetoothDevice d = bonded.get(devices.getSelectedItemPosition());
        setBusy(true); setStatus("Подключение к " + d.getName() + "…");
        worker.execute(() -> {
            try {
                BluetoothSocket s = d.createRfcommSocketToServiceRecord(SPP_UUID); s.connect();
                socket = s; in = s.getInputStream(); out = s.getOutputStream();
                main.post(() -> { setStatus("ELM подключён"); connectButton.setText("Отключить"); readButton.setEnabled(true); setBusy(false); addLog("Bluetooth SPP подключён"); });
            } catch (Exception e) { closeSocket(); main.post(() -> { setStatus("Ошибка Bluetooth: " + e.getMessage()); setBusy(false); }); }
        });
    }
    private void disconnect() { closeSocket(); setStatus("Отключено"); connectButton.setText("Подключить ELM"); readButton.setEnabled(false); addLog("Соединение закрыто"); }
    private synchronized void closeSocket() { try { if (socket != null) socket.close(); } catch (Exception ignored) {} socket=null; in=null; out=null; }
    private void setBusy(boolean b) { busy=b; connectButton.setEnabled(!b); readButton.setEnabled(!b && socket != null && socket.isConnected()); }
    private void setStatus(String s) { status.setText(s); }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }
    private void addLog(String s) { main.post(() -> log.append("\n" + s)); }

    private String command(String cmd, long timeoutMs) throws Exception {
        if (out == null || in == null || socket == null || !socket.isConnected()) throw new Exception("ELM не подключён");
        while (in.available() > 0) in.read();
        addLog("> " + cmd);
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII)); out.flush();
        StringBuilder b = new StringBuilder(); long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (in.available() > 0) {
                int c = in.read();
                if (c >= 0) { if (c == '>') break; if (c != '\r' && c != '\n') b.append((char)c); }
            } else Thread.sleep(20);
        }
        String answer = b.toString().trim(); addLog("< " + (answer.isEmpty() ? "(пусто/тайм-аут)" : answer)); return answer;
    }
    private void readHeater() {
        if (busy) return; setBusy(true); setStatus("Инициализация K-Line…");
        worker.execute(() -> {
            try {
                command("ATZ", 3000); Thread.sleep(700);
                command("ATE0", 1200); command("ATL0", 1200); command("ATS0", 1200); command("ATH1", 1200);
                command("ATSP5", 1200);
                command("ATSH 83 51 F1", 1200);
                String init = command("ATFI", 10000);
                if (containsError(init)) throw new Exception("Инициализация K-Line не прошла: " + init);
                String r1 = command("2A0101", 3500);
                String r2 = command("2A0102", 3500);
                final String f1=r1, f2=r2;
                main.post(() -> {
                    raw01.setText("Ответ 2A 01 01: " + f1);
                    raw02.setText("Ответ 2A 01 02: " + f2);
                    Integer t = parseTemperature(f2);
                    temp.setText(t == null ? "— °C" : t + " °C");
                    setStatus(t == null ? "Ответ не распознан — смотри журнал" : "Данные получены от Thermo Top C");
                    setBusy(false);
                });
            } catch (Exception e) { main.post(() -> { setStatus("Ошибка: " + e.getMessage()); setBusy(false); }); }
        });
    }
    private boolean containsError(String s) {
        String u=s.toUpperCase();
        return u.contains("BUS INIT: ERROR") || u.contains("UNABLE TO CONNECT") || u.contains("STOPPED") || u.contains("CAN ERROR") || u.contains("NO DATA");
    }
    private Integer parseTemperature(String response) {
        String hex = response.toUpperCase().replaceAll("[^0-9A-F]", "");
        if (hex.length() < 6 || (hex.length() & 1) != 0 || !hex.startsWith("6A02")) return null;
        final int raw;
        try { raw = Integer.parseInt(hex.substring(4, 6), 16); } catch (Exception ignored) { return null; }
        double[][] points={{45,134},{50,123},{70,83},{75,75}};
        for (int i=0;i<points.length-1;i++) {
            double t1=points[i][0], r1=points[i][1], t2=points[i+1][0], r2=points[i+1][1];
            double low=Math.min(r1,r2), high=Math.max(r1,r2);
            if ((raw >= low && raw <= high) || (i==0 && raw>=high && raw<=high+5) || (i==points.length-2 && raw<=low && raw>=low-5))
                return (int)Math.round(t1 + (raw-r1)*(t2-t1)/(r2-r1));
        }
        return null;
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode==REQ_BT) { if (results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) refreshDevices(); else toast("Нужно разрешение Bluetooth Connect"); }
    }
    @Override protected void onDestroy() { closeSocket(); worker.shutdownNow(); super.onDestroy(); }
}
