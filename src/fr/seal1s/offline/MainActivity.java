package fr.seal1s.offline;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.UUID;

/**
 * Mi Walkie FR — Application hors ligne en français pour Xiaomi Walkie-Talkie 1re gén. (Dolphin DPH01, FW 1.8.8).
 * Protocole officiel MitalkProtos (0x2719 sur service AEE7 / AEC7 / AEC8).
 * Aucune commande OTA, aucune réinitialisation d'usine, aucune commande inventée.
 */
public class MainActivity extends Activity {

    private static final String TAG = "MiWalkieFR";
    private static final String PREFS_NAME = "mi_walkie_fr_prefs";
    private static final String BACKUP_FILENAME = "backup_dolphin.json";

    private static final UUID UUID_SVC_AEE7 = UUID.fromString("0000aee7-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CHR_AEC7 = UUID.fromString("0000aec7-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CHR_AEC8 = UUID.fromString("0000aec8-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CCCD     = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    // Banques Dolphin (MitalkProtos.CHTYPE)
    private static final int TYPE_PRESET     = 0; // A1..A20 (Amateurs usine)
    private static final int TYPE_PUBLIC     = 1; // P1..P20 (Publics usine)
    private static final int TYPE_USERDEFINE = 2; // C1..C20 (Personnalisés)
    private static final int TYPE_RELAY      = 8; // R1..R20 (Relais)

    private static final int TAB_CUSTOM  = 0;
    private static final int TAB_RELAY   = 1;
    private static final int TAB_AMATEUR = 2;
    private static final int TAB_SCAN    = 3;
    private static final int TAB_PUBLIC  = 4;
    private static final int TAB_LOG     = 5;

    // Modes de scan radioamateur
    private static final int SCAN_SRC_AMATEUR_A = 0; // A1..A20 (430-440 MHz)
    private static final int SCAN_SRC_CUSTOM_HAM = 1; // Canaux C dans 144-148 ou 430-440 MHz
    private static final int SCAN_SRC_ALL_HAM = 2; // A + C amateurs

    private static final int STATEMODE_SINGLE    = 0;
    private static final int STATEMODE_DOUBLE    = 1;
    private static final int STATEMODE_SCAN_CH   = 5;
    private static final int STATEMODE_SCAN_FREQ = 6;

    private static final class ChannelItem {
        int type;
        int no;
        int freq;
        int freq2;
        String name;
        int cssType, cssCode, cssInvert;
        int cssType2, cssCode2, cssInvert2;
        String rawHex;

        ChannelItem(int type, int no, int freq, String name) {
            this.type = type;
            this.no = no;
            this.freq = freq;
            this.name = name != null ? name : "";
        }

        String codeLabel() {
            if (type == TYPE_USERDEFINE) return "C" + (no + 1);
            if (type == TYPE_RELAY)      return "R" + (no + 1);
            if (type == TYPE_PUBLIC)     return "P" + (no + 1);
            if (type == TYPE_PRESET)     return "A" + (no + 1);
            return "T" + type + "#" + (no + 1);
        }

        JSONObject toJson() {
            JSONObject j = new JSONObject();
            try {
                if (rawHex != null) j.put("rawHex", rawHex);
                j.put("freq", freq);
                j.put("type", type);
                j.put("no", no);
                j.put("name", name);
                if (freq2 > 0) j.put("freq2", freq2);
                if (cssType > 0) j.put("cssType", cssType);
                if (cssCode > 0) j.put("cssCode", cssCode);
                if (cssInvert > 0) j.put("cssInvert", cssInvert);
                if (cssType2 > 0) j.put("cssType2", cssType2);
                if (cssCode2 > 0) j.put("cssCode2", cssCode2);
                if (cssInvert2 > 0) j.put("cssInvert2", cssInvert2);
            } catch (Exception ignored) {}
            return j;
        }
    }

    private static final class QueuedCmd {
        final byte[] payload;
        final String desc;
        final Runnable onDone;

        QueuedCmd(byte[] payload, String desc, Runnable onDone) {
            this.payload = payload;
            this.desc = desc;
            this.onDone = onDone;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SealProtocol.FrameParser parser = new SealProtocol.FrameParser();
    private final Queue<QueuedCmd> cmdQueue = new ArrayDeque<>();
    private boolean cmdInFlight = false;
    private QueuedCmd currentCmd = null;

    // UI references
    private TextView statusView;
    private TextView deviceInfoView;
    private TextView activeChannelView;
    private Button btnConnect;
    private Button btnBackup;
    private final Button[] tabButtons = new Button[6];
    private LinearLayout contentList;
    private ScrollView listScroll;
    private ScrollView scanScroll;
    private TextView scanLiveFreqView;
    private TextView scanLiveSubView;
    private Button btnScanPause;
    private final Button[] scanSrcButtons = new Button[3];
    private final Button[] scanSpeedButtons = new Button[3];
    private ScrollView logScroll;
    private TextView logView;
    private int activeTab = TAB_CUSTOM;

    // État du scanner radioamateur
    private int scanSourceMode = SCAN_SRC_CUSTOM_HAM;
    private int scanDwellMs = 1500;
    private boolean appScanRunning = false;
    private boolean appScanPaused = false;
    private final List<ChannelItem> scanTargets = new ArrayList<>();
    private int scanCursor = 0;
    private int consecutiveScanErrors = 0;
    private int lastStateMode = 0;
    private LinearLayout scanLiveCard;
    private Button btnScanStart;

    // BLE state
    private BluetoothAdapter btAdapter;
    private BluetoothLeScanner leScanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    private BluetoothGattCharacteristic indChar;
    private static final String[] DOLPHIN_CTCSS = new String[] {
        "67.0", "69.3", "71.9", "74.4", "77.0", "79.7", "82.5", "85.4",
        "88.5", "91.5", "94.8", "97.4", "100.0", "103.5", "107.2", "110.9",
        "114.8", "118.8", "123.0", "127.3", "131.8", "136.5", "141.3", "146.2",
        "151.4", "156.7", "162.2", "167.9", "173.8", "179.9", "186.2", "192.8",
        "203.5", "210.7", "218.1", "225.7", "233.6", "241.8", "250.3"
    };

    private boolean program77OnConnect = false;
    private boolean pending77Fallback = false;
    private boolean skipNext77Chain = false;

    private static String formatCss(int type, int code) {
        if (type == 3 && code >= 0 && code < DOLPHIN_CTCSS.length) {
            return "CTCSS " + DOLPHIN_CTCSS[code] + " Hz";
        }
        if (type == 2) return "DCS#" + code;
        return "Aucun";
    }
    private boolean autoConnectAfterScan = false;
    private boolean connectedAndAllowed = false;

    private String targetMac = "";
    private int savedDeviceId = 0;
    private int dolphinProtoVer = 2;

    // Radio state & channels
    private JSONObject deviceParam = new JSONObject();
    private ChannelItem activeCh1 = null;
    private final List<ChannelItem> allChannels = new ArrayList<>();
    private boolean readingAllBanks = false;
    private final int[] banksOrder = new int[] { TYPE_USERDEFINE, TYPE_RELAY, TYPE_PUBLIC, TYPE_PRESET };
    private int readBankIdx = 0;
    private int readSlotCursor = 0;
    private boolean saveAfterRead = false;

    private final Runnable appScanTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!appScanRunning || appScanPaused || !connectedAndAllowed || scanTargets.isEmpty()) return;
            tuneScanIndex(scanCursor, true);
            scanCursor = (scanCursor + 1) % scanTargets.size();
        }
    };

    private void tuneScanIndex(int idx, boolean scheduleNext) {
        if (scanTargets.isEmpty()) return;
        int safeIdx = ((idx % scanTargets.size()) + scanTargets.size()) % scanTargets.size();
        ChannelItem ch = scanTargets.get(safeIdx);
        String band = (ch.freq < 200_000_000) ? "VHF 2m" : "UHF 70cm";
        updateScanDisplay(formatFreqMhz(ch.freq) + " MHz",
            band + " • " + ch.codeLabel() + " (" + ch.name + ") — " + (safeIdx + 1) + "/" + scanTargets.size());
        enqueueCmd(
            SealProtocol.encodeDolphinSelectChannel(dolphinProtoVer, ch.type, ch.no),
            "Scan -> " + ch.codeLabel() + " (" + formatFreqMhz(ch.freq) + " MHz)",
            () -> {
                activeCh1 = ch;
                handler.post(() -> activeChannelView.setText("Canal actif : " + ch.codeLabel() + " — "
                    + formatFreqMhz(ch.freq) + " MHz (" + ch.name + ")"));
                if (scheduleNext && appScanRunning && !appScanPaused) {
                    handler.removeCallbacks(appScanTickRunnable);
                    handler.postDelayed(appScanTickRunnable, scanDwellMs);
                }
            }
        );
    }

    private final Runnable cmdTimeoutRunnable = () -> {
        if (cmdInFlight) {
            log("Timeout commande : " + (currentCmd != null ? currentCmd.desc : "?"));
            finishCurrentCmd();
        }
    };

    private final Runnable handshakeTimeoutRunnable = () -> {
        if (!connectedAndAllowed && gatt != null) {
            log("Timeout handshake : nouvelle tentative sans deviceId...");
            byte[] p = SealProtocol.encodeDolphinConnect(1, null);
            sendRawDolphin(p, "Connect(sans id)");
        }
    };

    private final ScanCallback scanCallback = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice dev = result.getDevice();
            String addr = dev != null ? dev.getAddress() : "";
            String name = dev != null ? dev.getName() : null;
            if (name == null && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            boolean matchesMac = !targetMac.isEmpty() && targetMac.equalsIgnoreCase(addr);
            boolean hasAee7 = false;
            if (result.getScanRecord() != null && result.getScanRecord().getServiceUuids() != null) {
                for (android.os.ParcelUuid pu : result.getScanRecord().getServiceUuids()) {
                    if (UUID_SVC_AEE7.equals(pu.getUuid())) {
                        hasAee7 = true;
                        break;
                    }
                }
            }
            if (matchesMac || hasAee7) {
                log("Poste détecté : " + name + " (" + addr + ") RSSI=" + result.getRssi() + " dBm");
                targetMac = addr;
                stopScan();
                if (autoConnectAfterScan) {
                    autoConnectAfterScan = false;
                    connectGatt();
                }
            }
        }
    };

    private final Runnable stopScanFallback = () -> {
        stopScan();
        if (autoConnectAfterScan) {
            autoConnectAfterScan = false;
            log("Scan expiré : connexion directe sur " + targetMac);
            connectGatt();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        targetMac = sp.getString("mac", "");
        savedDeviceId = sp.getInt("deviceId", 0);

        buildUi();

        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        btAdapter = bm != null ? bm.getAdapter() : null;

        loadExistingBackupIntoUiIfPresent();
        ensurePermissions();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra("program_77", false)) {
            program77OnConnect = true;
            activeTab = TAB_RELAY;
            refreshTabsAndList();
            handler.postDelayed(() -> {
                autoConnectAfterScan = true;
                startScan();
            }, 400);
        } else if (intent != null && intent.getBooleanExtra("autostart", false)) {
            program77OnConnect = false;
            handler.postDelayed(() -> {
                autoConnectAfterScan = true;
                startScan();
            }, 400);
        }
    }

    private void buildUi() {
        final float d = getResources().getDisplayMetrics().density;
        final int p8 = (int) (8 * d);
        final int p12 = (int) (12 * d);
        final int p16 = (int) (16 * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F5F7FA"));
        root.setPadding(p12, p16 * 2, p12, p12);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets sb = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(p12 + sb.left, p8 + sb.top, p12 + sb.right, p8 + sb.bottom);
            return insets;
        });

        // Header card
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(p12, p12, p12, p12);
        GradientDrawable hdrBg = new GradientDrawable();
        hdrBg.setColor(Color.parseColor("#132A3E"));
        hdrBg.setCornerRadius(12 * d);
        header.setBackground(hdrBg);

        TextView title = new TextView(this);
        title.setText("Mi Walkie FR — Hors ligne");
        title.setTextSize(19f);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);

        statusView = new TextView(this);
        statusView.setText(targetMac.isEmpty() ? "Déconnecté — prêt (scan BLE AEE7)" : "Déconnecté — prêt (" + targetMac + ")");
        statusView.setTextSize(13f);
        statusView.setTextColor(Color.parseColor("#8CE0B8"));
        statusView.setPadding(0, (int) (4 * d), 0, 0);
        header.addView(statusView);

        deviceInfoView = new TextView(this);
        deviceInfoView.setText("Modèle : DPH01 (1re gén.) • Puissance max matérielle : 2 W");
        deviceInfoView.setTextSize(12f);
        deviceInfoView.setTextColor(Color.parseColor("#CBD5E1"));
        deviceInfoView.setPadding(0, (int) (2 * d), 0, 0);
        header.addView(deviceInfoView);

        activeChannelView = new TextView(this);
        activeChannelView.setText("Canal actif : —");
        activeChannelView.setTextSize(13f);
        activeChannelView.setTextColor(Color.parseColor("#FDE68A"));
        activeChannelView.setTypeface(Typeface.DEFAULT_BOLD);
        activeChannelView.setPadding(0, (int) (4 * d), 0, 0);
        header.addView(activeChannelView);

        root.addView(header);

        // Main action buttons row
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setPadding(0, p8, 0, (int) (4 * d));

        btnConnect = makeActionBtn("Connecter", "#0B6E4F", v -> {
            if (connectedAndAllowed || gatt != null) {
                disconnect();
            } else {
                autoConnectAfterScan = true;
                startScan();
            }
        });
        actRow.addView(btnConnect, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f));

        btnBackup = makeActionBtn("Relire / Sauv.", "#1D4ED8", v -> {
            if (!connectedAndAllowed) {
                toast("Connectez d'abord le talkie-walkie.");
                return;
            }
            startFullReadAndBackup(true);
        });
        LinearLayout.LayoutParams lpMid = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f);
        lpMid.leftMargin = (int) (6 * d);
        actRow.addView(btnBackup, lpMid);

        Button btnAddC = makeActionBtn("+ Canal C", "#7C3AED", v -> {
            if (!connectedAndAllowed) {
                toast("Connectez d'abord le talkie-walkie.");
                return;
            }
            showEditCustomDialog(null);
        });
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f);
        lpRight.leftMargin = (int) (6 * d);
        actRow.addView(btnAddC, lpRight);
        root.addView(actRow);

        // Profiles & restore row
        LinearLayout profRow = new LinearLayout(this);
        profRow.setOrientation(LinearLayout.HORIZONTAL);
        profRow.setPadding(0, 0, 0, p8);

        Button btnHam = makeActionBtn("Radioamateur EU", "#0F766E", v -> showEuAmateurProfileDialog());
        profRow.addView(btnHam, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f));

        Button btn77 = makeActionBtn("Canal 7/7", "#DC2626", v -> showProgram77Dialog());
        LinearLayout.LayoutParams lp77 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f);
        lp77.leftMargin = (int) (6 * d);
        profRow.addView(btn77, lp77);

        Button btnPmr = makeActionBtn("PMR446", "#B45309", v -> showPmr446ProfileDialog());
        LinearLayout.LayoutParams lpPmr = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.75f);
        lpPmr.leftMargin = (int) (6 * d);
        profRow.addView(btnPmr, lpPmr);

        Button btnRestore = makeActionBtn("Restaur.", "#475569", v -> showRestoreBackupDialog());
        LinearLayout.LayoutParams lpRes = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.75f);
        lpRes.leftMargin = (int) (6 * d);
        profRow.addView(btnRestore, lpRes);
        root.addView(profRow);

        // Tabs row
        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setPadding(0, 0, 0, (int) (6 * d));
        String[] labels = new String[] { "Perso C", "Relais R", "Amat. A", "Scan", "Pub. P", "Log" };
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button tb = new Button(this);
            tb.setText(labels[i]);
            tb.setAllCaps(false);
            tb.setTextSize(11.5f);
            tb.setPadding(2, (int) (6 * d), 2, (int) (6 * d));
            tb.setMinimumWidth(0);
            tb.setMinWidth(0);
            tb.setOnClickListener(v -> {
                activeTab = idx;
                refreshTabsAndList();
            });
            tabButtons[i] = tb;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tlp.leftMargin = (int) (3 * d);
            tabsRow.addView(tb, tlp);
        }
        root.addView(tabsRow);

        // Content container (list scroll + scan scroll + log scroll)
        listScroll = new ScrollView(this);
        contentList = new LinearLayout(this);
        contentList.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(contentList);
        root.addView(listScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        scanScroll = buildScanPanel(d);
        scanScroll.setVisibility(View.GONE);
        root.addView(scanScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(Color.parseColor("#0F172A"));
        logScroll.setVisibility(View.GONE);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11.5f);
        logView.setTextColor(Color.parseColor("#E2E8F0"));
        logView.setPadding(p8, p8, p8, p8);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        root.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        root.requestApplyInsets();
        refreshTabsAndList();
    }

    private ScrollView buildScanPanel(float d) {
        int p12 = (int) (12 * d);
        int p8 = (int) (8 * d);

        ScrollView sv = new ScrollView(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, (int) (4 * d), 0, p12);

        // Live frequency display card
        scanLiveCard = new LinearLayout(this);
        scanLiveCard.setOrientation(LinearLayout.VERTICAL);
        scanLiveCard.setGravity(Gravity.CENTER_HORIZONTAL);
        scanLiveCard.setPadding(p12, (int) (14 * d), p12, (int) (14 * d));
        GradientDrawable liveBg = new GradientDrawable();
        liveBg.setColor(Color.parseColor("#0F172A"));
        liveBg.setCornerRadius(12 * d);
        scanLiveCard.setBackground(liveBg);

        TextView lbl = new TextView(this);
        lbl.setText("SCANNER RADIOAMATEUR (144–148 / 430–440 MHz)");
        lbl.setTextSize(11.5f);
        lbl.setTextColor(Color.parseColor("#94A3B8"));
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        scanLiveCard.addView(lbl);

        scanLiveFreqView = new TextView(this);
        scanLiveFreqView.setText("— MHz");
        scanLiveFreqView.setTextSize(28f);
        scanLiveFreqView.setTextColor(Color.parseColor("#34D399"));
        scanLiveFreqView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        scanLiveFreqView.setPadding(0, (int) (6 * d), 0, (int) (4 * d));
        scanLiveCard.addView(scanLiveFreqView);

        scanLiveSubView = new TextView(this);
        scanLiveSubView.setText("À l'arrêt — appuyez sur « Démarrer »");
        scanLiveSubView.setTextSize(13f);
        scanLiveSubView.setTextColor(Color.parseColor("#E2E8F0"));
        scanLiveSubView.setGravity(Gravity.CENTER);
        scanLiveCard.addView(scanLiveSubView);

        LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lclp.bottomMargin = (int) (10 * d);
        wrap.addView(scanLiveCard, lclp);

        // Card 1: Scan piloté par l'app (0 écriture Flash)
        LinearLayout appCard = makeScanSectionCard(d, "1. Scan piloté Radioamateur EU (écoute canaux, 0 usure Flash)");

        TextView tvSrc = new TextView(this);
        tvSrc.setText("Banque à scanner :");
        tvSrc.setTextSize(12.5f);
        tvSrc.setTextColor(Color.parseColor("#334155"));
        tvSrc.setPadding(0, (int) (4 * d), 0, (int) (4 * d));
        appCard.addView(tvSrc);

        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] srcLabels = new String[] { "A1–A20 (UHF)", "C Amateurs", "Tous (A+C)" };
        for (int i = 0; i < 3; i++) {
            final int mode = i;
            Button b = makeSmallBtn(srcLabels[i], "#CBD5E1", v -> {
                scanSourceMode = mode;
                refreshScanOptionStyles();
            });
            scanSrcButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = (int) (6 * d);
            srcRow.addView(b, lp);
        }
        appCard.addView(srcRow);

        TextView tvSpd = new TextView(this);
        tvSpd.setText("Temps d'écoute par canal :");
        tvSpd.setTextSize(12.5f);
        tvSpd.setTextColor(Color.parseColor("#334155"));
        tvSpd.setPadding(0, p8, 0, (int) (4 * d));
        appCard.addView(tvSpd);

        LinearLayout spdRow = new LinearLayout(this);
        spdRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] dwells = new int[] { 800, 1500, 3000 };
        String[] spdLabels = new String[] { "Rapide (0,8 s)", "Normal (1,5 s)", "Lent (3 s)" };
        for (int i = 0; i < 3; i++) {
            final int ms = dwells[i];
            Button b = makeSmallBtn(spdLabels[i], "#CBD5E1", v -> {
                scanDwellMs = ms;
                refreshScanOptionStyles();
            });
            scanSpeedButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = (int) (6 * d);
            spdRow.addView(b, lp);
        }
        appCard.addView(spdRow);

        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setPadding(0, (int) (10 * d), 0, 0);

        btnScanStart = makeActionBtn("Démarrer", "#059669", v -> startAppAmateurScan());
        ctrlRow.addView(btnScanStart, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnScanPause = makeActionBtn("Pause", "#D97706", v -> togglePauseAppScan());
        LinearLayout.LayoutParams lpP = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpP.leftMargin = (int) (6 * d);
        ctrlRow.addView(btnScanPause, lpP);

        Button btnStopApp = makeActionBtn("Arrêter", "#DC2626", v -> stopAllScans());
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpS.leftMargin = (int) (6 * d);
        ctrlRow.addView(btnStopApp, lpS);
        appCard.addView(ctrlRow);

        // Pas à pas manuel (Précédent / Suivant)
        LinearLayout stepRow = new LinearLayout(this);
        stepRow.setOrientation(LinearLayout.HORIZONTAL);
        stepRow.setPadding(0, (int) (6 * d), 0, 0);

        Button btnPrev = makeActionBtn("◀ Précédent", "#475569", v -> stepManualScan(-1));
        stepRow.addView(btnPrev, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnNext = makeActionBtn("Suivant ▶", "#475569", v -> stepManualScan(1));
        LinearLayout.LayoutParams lpN = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpN.leftMargin = (int) (6 * d);
        stepRow.addView(btnNext, lpN);
        appCard.addView(stepRow);

        wrap.addView(appCard);

        // Card 2: Préparation banque scan Radioamateur EU + Double veille officielle
        LinearLayout prepCard = makeScanSectionCard(d, "2. Fréquences Radioamateur EU & Double veille");

        TextView prepHint = new TextView(this);
        prepHint.setText("Le scan piloté utilise uniquement la sélection en RAM (0 écriture Flash). Si le talkie est en scan physique interne, quittez-le d'abord sur le poste.");
        prepHint.setTextSize(12f);
        prepHint.setTextColor(Color.parseColor("#475569"));
        prepHint.setPadding(0, (int) (2 * d), 0, p8);
        prepCard.addView(prepHint);

        Button btnLoad20 = makeActionBtn("Programmer 20 fréq. Radioamateur EU (VHF 2m + UHF 70cm)", "#0F766E", v -> showEuAmateur20Dialog());
        prepCard.addView(btnLoad20, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout watchRow = new LinearLayout(this);
        watchRow.setOrientation(LinearLayout.HORIZONTAL);
        watchRow.setPadding(0, (int) (8 * d), 0, 0);

        Button btnSingle = makeActionBtn("Veille simple", "#334155", v -> setWatchMode(STATEMODE_SINGLE, "Veille simple"));
        watchRow.addView(btnSingle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnDouble = makeActionBtn("Double veille", "#1D4ED8", v -> setWatchMode(STATEMODE_DOUBLE, "Double veille"));
        LinearLayout.LayoutParams lpDb = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpDb.leftMargin = (int) (6 * d);
        watchRow.addView(btnDouble, lpDb);
        prepCard.addView(watchRow);

        wrap.addView(prepCard);

        sv.addView(wrap);
        refreshScanOptionStyles();
        return sv;
    }

    private LinearLayout makeScanSectionCard(float d, String headerText) {
        int p12 = (int) (12 * d);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(p12, p12, p12, p12);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke((int) (1 * d), Color.parseColor("#CBD5E1"));
        bg.setCornerRadius(10 * d);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (10 * d);
        card.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(headerText);
        t.setTextSize(14f);
        t.setTextColor(Color.parseColor("#0F172A"));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, (int) (4 * d));
        card.addView(t);
        return card;
    }

    private void refreshScanOptionStyles() {
        for (int i = 0; i < 3; i++) {
            if (scanSrcButtons[i] != null) {
                boolean sel = (i == scanSourceMode);
                ((GradientDrawable) scanSrcButtons[i].getBackground()).setColor(
                    Color.parseColor(sel ? "#1E3A8A" : "#E2E8F0"));
                scanSrcButtons[i].setTextColor(sel ? Color.WHITE : Color.parseColor("#1E293B"));
            }
        }
        int[] dwells = new int[] { 800, 1500, 3000 };
        for (int i = 0; i < 3; i++) {
            if (scanSpeedButtons[i] != null) {
                boolean sel = (dwells[i] == scanDwellMs);
                ((GradientDrawable) scanSpeedButtons[i].getBackground()).setColor(
                    Color.parseColor(sel ? "#0F766E" : "#E2E8F0"));
                scanSpeedButtons[i].setTextColor(sel ? Color.WHITE : Color.parseColor("#1E293B"));
            }
        }
    }

    private void updateScanDisplay(String freqText, String subText) {
        handler.post(() -> {
            if (scanLiveFreqView != null) scanLiveFreqView.setText(freqText);
            if (scanLiveSubView != null) scanLiveSubView.setText(subText);
        });
    }

    private static boolean isAmateurFreq(int hz) {
        return (hz >= 144_000_000 && hz <= 148_000_000) || (hz >= 430_000_000 && hz <= 440_000_000);
    }

    private void buildScanTargets() {
        scanTargets.clear();
        for (ChannelItem c : allChannels) {
            if (scanSourceMode == SCAN_SRC_AMATEUR_A && c.type == TYPE_PRESET) {
                scanTargets.add(c);
            } else if (scanSourceMode == SCAN_SRC_CUSTOM_HAM && c.type == TYPE_USERDEFINE && isAmateurFreq(c.freq)) {
                scanTargets.add(c);
            } else if (scanSourceMode == SCAN_SRC_ALL_HAM) {
                if (c.type == TYPE_PRESET || (c.type == TYPE_USERDEFINE && isAmateurFreq(c.freq))) {
                    scanTargets.add(c);
                }
            }
        }
        Collections.sort(scanTargets, (a, b) -> {
            if (a.type != b.type) return Integer.compare(b.type, a.type); // C amateurs d'abord, puis A1..A20
            return Integer.compare(a.no, b.no);
        });
    }

    private void startAppAmateurScan() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        if (lastStateMode == STATEMODE_SCAN_CH || lastStateMode == STATEMODE_SCAN_FREQ || (activeCh1 != null && activeCh1.type == 7)) {
            toast("Quittez d'abord le mode Scan physique sur le talkie-walkie (bouton retour/PTT), puis relancez.");
        }
        stopAllScans();
        buildScanTargets();

        if (scanTargets.isEmpty()) {
            toast("Aucun canal radioamateur dans cette sélection. Utilisez « Programmer 20 fréq. Radioamateur EU » ou choisissez A1–A20.");
            return;
        }
        appScanRunning = true;
        appScanPaused = false;
        scanCursor = 0;
        consecutiveScanErrors = 0;
        if (btnScanPause != null) btnScanPause.setText("Pause");
        if (btnScanStart != null) btnScanStart.setText("En cours...");
        if (scanLiveCard != null) ((GradientDrawable) scanLiveCard.getBackground()).setColor(Color.parseColor("#064E3B"));
        setStatus("Scan radioamateur actif (" + scanTargets.size() + " canaux)");
        log("DÉMARRAGE SCAN APP RADIOAMATEUR (" + scanTargets.size() + " canaux, mode=" + scanSourceMode + ", pas=" + scanDwellMs + " ms)");
        handler.post(appScanTickRunnable);
    }

    private void stepManualScan(int delta) {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        if (scanTargets.isEmpty()) {
            buildScanTargets();
        }
        if (scanTargets.isEmpty()) {
            toast("Aucun canal radioamateur disponible.");
            return;
        }
        if (appScanRunning && !appScanPaused) {
            togglePauseAppScan();
        }
        scanCursor = ((scanCursor - 1 + delta) % scanTargets.size() + scanTargets.size()) % scanTargets.size();
        tuneScanIndex(scanCursor, false);
        scanCursor = (scanCursor + 1) % scanTargets.size();
    }

    private void setWatchMode(int mode, String label) {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        enqueueCmd(SealProtocol.encodeDolphinStateMode(dolphinProtoVer, mode), label, () -> {
            setStatus(label + " activée");
        });
    }

    private void showEuAmateur20Dialog() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        final Object[][] preset = new Object[][] {
            // 10 fréquences VHF 2 m IARU Région 1 (144-146 MHz)
            { 0,  145500000, "VHF Appel FM"  },
            { 1,  145450000, "VHF S18"       },
            { 2,  145475000, "VHF S19"       },
            { 3,  145525000, "VHF S21"       },
            { 4,  145550000, "VHF S22"       },
            { 5,  145575000, "VHF S23"       },
            { 6,  145600000, "VHF R0 Out"    },
            { 7,  145650000, "VHF R2 Out"    },
            { 8,  145700000, "VHF R4 Out"    },
            { 9,  145750000, "VHF R6 Out"    },
            // 10 fréquences UHF 70 cm IARU Région 1 (430-440 MHz)
            { 10, 433500000, "UHF Appel FM"  },
            { 11, 433450000, "UHF Simplex 1" },
            { 12, 433475000, "UHF Simplex 2" },
            { 13, 433525000, "UHF Simplex 3" },
            { 14, 433550000, "UHF Simplex 4" },
            { 15, 433575000, "UHF Simplex 5" },
            { 16, 430050000, "UHF RU004"     },
            { 17, 430250000, "UHF RU020"     },
            { 18, 433000000, "UHF 433.000"   },
            { 19, 439500000, "UHF Relais Out"}
        };
        new AlertDialog.Builder(this)
            .setTitle("Programmer 20 fréq. Radioamateur EU ?")
            .setMessage("Écrit 20 fréquences FM radioamateurs européennes dans C1–C20 :\n"
                + "• C1–C10 : VHF 2 m (145,450 → 145,750 MHz, appel 145,500)\n"
                + "• C11–C20 : UHF 70 cm (430,050 → 439,500 MHz, appel 433,500)\n\n"
                + "Vous pourrez ensuite les scanner en boucle sans écriture Flash. Écoute libre, émission réservée aux radioamateurs licenciés.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Écrire C1–C20", (d, w) -> applyCustomBatch(preset, "Radioamateur 20 EU"))
            .show();
    }

    private void togglePauseAppScan() {
        if (!appScanRunning) return;
        appScanPaused = !appScanPaused;
        if (appScanPaused) {
            handler.removeCallbacks(appScanTickRunnable);
            if (btnScanPause != null) btnScanPause.setText("Reprendre");
            if (scanLiveCard != null) ((GradientDrawable) scanLiveCard.getBackground()).setColor(Color.parseColor("#78350F"));
            updateScanDisplay(scanLiveFreqView.getText().toString(), "EN PAUSE — écoute fixe sur ce canal");
            setStatus("Scan radioamateur en pause");
            log("SCAN APP MIS EN PAUSE");
        } else {
            if (btnScanPause != null) btnScanPause.setText("Pause");
            if (scanLiveCard != null) ((GradientDrawable) scanLiveCard.getBackground()).setColor(Color.parseColor("#064E3B"));
            setStatus("Scan radioamateur repris");
            log("SCAN APP REPRIS");
            handler.post(appScanTickRunnable);
        }
    }

    private void stopAllScans() {
        appScanRunning = false;
        appScanPaused = false;
        consecutiveScanErrors = 0;
        handler.removeCallbacks(appScanTickRunnable);
        if (btnScanPause != null) btnScanPause.setText("Pause");
        if (btnScanStart != null) btnScanStart.setText("Démarrer");
        if (scanLiveCard != null) ((GradientDrawable) scanLiveCard.getBackground()).setColor(Color.parseColor("#0F172A"));
        updateScanDisplay(activeCh1 != null ? formatFreqMhz(activeCh1.freq) + " MHz" : "— MHz",
            "Scan arrêté" + (activeCh1 != null ? " — sur " + activeCh1.codeLabel() : ""));
        if (connectedAndAllowed) {
            setStatus("Connecté • Scan arrêté");
        }
    }

    private Button makeActionBtn(String text, String hexColor, View.OnClickListener listener) {
        final float d = getResources().getDisplayMetrics().density;
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setTextColor(Color.WHITE);
        b.setPadding((int) (6 * d), (int) (8 * d), (int) (6 * d), (int) (8 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(hexColor));
        bg.setCornerRadius(8 * d);
        b.setBackground(bg);
        b.setOnClickListener(listener);
        return b;
    }

    private void refreshTabsAndList() {
        final float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < tabButtons.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(8 * d);
            if (i == activeTab) {
                bg.setColor(Color.parseColor("#1E3A8A"));
                tabButtons[i].setTextColor(Color.WHITE);
                tabButtons[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                bg.setColor(Color.parseColor("#E2E8F0"));
                tabButtons[i].setTextColor(Color.parseColor("#1E293B"));
                tabButtons[i].setTypeface(Typeface.DEFAULT);
            }
            tabButtons[i].setBackground(bg);
        }

        if (activeTab == TAB_LOG) {
            listScroll.setVisibility(View.GONE);
            scanScroll.setVisibility(View.GONE);
            logScroll.setVisibility(View.VISIBLE);
            return;
        }
        if (activeTab == TAB_SCAN) {
            listScroll.setVisibility(View.GONE);
            logScroll.setVisibility(View.GONE);
            scanScroll.setVisibility(View.VISIBLE);
            refreshScanOptionStyles();
            return;
        }
        listScroll.setVisibility(View.VISIBLE);
        scanScroll.setVisibility(View.GONE);
        logScroll.setVisibility(View.GONE);

        int filterType = TYPE_USERDEFINE;
        if (activeTab == TAB_RELAY) filterType = TYPE_RELAY;
        else if (activeTab == TAB_AMATEUR) filterType = TYPE_PRESET;
        else if (activeTab == TAB_PUBLIC) filterType = TYPE_PUBLIC;

        List<ChannelItem> filtered = new ArrayList<>();
        for (ChannelItem c : allChannels) {
            if (c.type == filterType) filtered.add(c);
        }
        Collections.sort(filtered, Comparator.comparingInt(a -> a.no));

        contentList.removeAllViews();
        if (filtered.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Aucun canal dans cette banque.\nAppuyez sur « Connecter » pour lire le talkie-walkie.");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setPadding((int) (12 * d), (int) (24 * d), (int) (12 * d), (int) (12 * d));
            empty.setGravity(Gravity.CENTER);
            contentList.addView(empty);
            return;
        }

        for (ChannelItem item : filtered) {
            contentList.addView(buildChannelCard(item));
        }
    }

    private View buildChannelCard(ChannelItem item) {
        final float d = getResources().getDisplayMetrics().density;
        boolean isActive = activeCh1 != null && activeCh1.type == item.type && activeCh1.no == item.no;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding((int) (12 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(isActive ? Color.parseColor("#ECFDF5") : Color.WHITE);
        bg.setStroke((int) (1 * d), Color.parseColor(isActive ? "#10B981" : "#CBD5E1"));
        bg.setCornerRadius(10 * d);
        card.setBackground(bg);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = (int) (8 * d);
        card.setLayoutParams(clp);

        // Badge
        TextView badge = new TextView(this);
        badge.setText(item.codeLabel());
        badge.setTextSize(13f);
        badge.setTextColor(Color.WHITE);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding((int) (8 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
        GradientDrawable bdg = new GradientDrawable();
        bdg.setColor(Color.parseColor(isActive ? "#059669" : "#334155"));
        bdg.setCornerRadius(8 * d);
        badge.setBackground(bdg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams((int) (48 * d), LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.rightMargin = (int) (10 * d);
        card.addView(badge, blp);

        // Info
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        TextView tvFreq = new TextView(this);
        String freqText = formatFreqMhz(item.freq) + " MHz";
        if (item.type == TYPE_RELAY && item.freq2 > 0) {
            freqText = "RX " + formatFreqMhz(item.freq) + " / TX " + formatFreqMhz(item.freq2);
        }
        tvFreq.setText(freqText);
        tvFreq.setTextSize(15f);
        tvFreq.setTextColor(Color.parseColor("#0F172A"));
        tvFreq.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(tvFreq);

        TextView tvName = new TextView(this);
        String sub = item.name.isEmpty() ? "(sans nom)" : item.name;
        if (item.type == TYPE_RELAY) {
            sub += " • RX:" + formatCss(item.cssType, item.cssCode) + " / TX:" + formatCss(item.cssType2, item.cssCode2);
        }
        if (isActive) sub += "  •  ACTIF";
        tvName.setText(sub);
        tvName.setTextSize(12.5f);
        tvName.setTextColor(Color.parseColor(isActive ? "#047857" : "#475569"));
        info.addView(tvName);

        card.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Buttons
        Button btnSel = makeSmallBtn("Activer", "#0284C7", v -> {
            if (!connectedAndAllowed) {
                toast("Connectez le talkie-walkie d'abord.");
                return;
            }
            enqueueCmd(SealProtocol.encodeDolphinSelectChannel(dolphinProtoVer, item.type, item.no),
                "Sélection " + item.codeLabel(), () -> {
                    enqueueCmd(SealProtocol.encodeDolphinStateQuery(dolphinProtoVer), "Vérification canal actif", null);
                });
        });
        card.addView(btnSel);

        if (item.type == TYPE_USERDEFINE) {
            Button btnEdit = makeSmallBtn("Édit.", "#6366F1", v -> {
                if (!connectedAndAllowed) {
                    toast("Connectez le talkie-walkie d'abord.");
                    return;
                }
                showEditCustomDialog(item);
            });
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            elp.leftMargin = (int) (6 * d);
            card.addView(btnEdit, elp);
        }

        return card;
    }

    private Button makeSmallBtn(String text, String hexColor, View.OnClickListener l) {
        final float d = getResources().getDisplayMetrics().density;
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTextColor(Color.WHITE);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setPadding((int) (10 * d), (int) (6 * d), (int) (10 * d), (int) (6 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(hexColor));
        bg.setCornerRadius(7 * d);
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private void showEditCustomDialog(ChannelItem existing) {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (20 * d), (int) (12 * d), (int) (20 * d), (int) (4 * d));

        int slotNo = existing != null ? existing.no : findFirstFreeCustomSlot();
        if (slotNo < 0) {
            toast("Les 20 emplacements C1–C20 sont déjà utilisés.");
            return;
        }

        TextView tvSlot = new TextView(this);
        tvSlot.setText("Emplacement : C" + (slotNo + 1) + " (plages DPH01 : 144–148 MHz VHF ou 430–470 MHz UHF, pas 2,5 kHz)");
        tvSlot.setTextSize(12.5f);
        lay.addView(tvSlot);

        EditText etFreq = new EditText(this);
        etFreq.setHint("Fréquence en MHz (ex: 433.5000 ou 145.5000)");
        etFreq.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (existing != null) etFreq.setText(formatFreqMhz(existing.freq));
        lay.addView(etFreq);

        EditText etName = new EditText(this);
        etName.setHint("Nom du canal (max 16 caractères ASCII)");
        if (existing != null) etName.setText(existing.name);
        lay.addView(etName);

        AlertDialog.Builder dlg = new AlertDialog.Builder(this)
            .setTitle(existing != null ? "Modifier " + existing.codeLabel() : "Ajouter canal C" + (slotNo + 1))
            .setView(lay)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Enregistrer", (dialog, which) -> {
                String fStr = etFreq.getText().toString().trim().replace(',', '.');
                String name = etName.getText().toString().trim();
                if (name.isEmpty()) name = "C" + (slotNo + 1);
                if (name.length() > 16) name = name.substring(0, 16);
                int freqHz = parseFreqMhzToHz(fStr);
                if (freqHz < 0) {
                    toast("Fréquence invalide (attendu : 144–148 ou 430–470 MHz, multiple de 2,5 kHz).");
                    return;
                }
                int option = (existing != null) ? 2 : 0; // CH_MODIFY=2, CH_INSERT=0
                enqueueCmd(
                    SealProtocol.encodeDolphinChannelWrite(dolphinProtoVer, option, slotNo, TYPE_USERDEFINE, freqHz, name, 0, 0, 0, 0, 0, 0, 0),
                    (existing != null ? "Modifier " : "Insérer ") + "C" + (slotNo + 1) + " = " + formatFreqMhz(freqHz),
                    () -> refreshSingleBank(TYPE_USERDEFINE)
                );
            });

        if (existing != null) {
            dlg.setNeutralButton("Supprimer", (dialog, which) -> {
                enqueueCmd(
                    SealProtocol.encodeDolphinChannelDelete(dolphinProtoVer, TYPE_USERDEFINE, existing.no),
                    "Supprimer " + existing.codeLabel(),
                    () -> refreshSingleBank(TYPE_USERDEFINE)
                );
            });
        }
        dlg.show();
    }

    private void showProgram77Dialog() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Programmer & activer le Canal 7/7 ?")
            .setMessage("Va programmer le canal R1 (« PMR 7/7 ») :\n"
                + "• Fréquence RX/TX : 446,08125 MHz (repli auto 446,0825 MHz si le poste impose le pas 2,5 kHz)\n"
                + "• Sous-ton RX et TX : CTCSS 7 (85,4 Hz)\n"
                + "• Sélection directe de R1 comme canal actif.\n\n"
                + "Votre ancien R7 reste conservé.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Programmer 7/7", (d, w) -> programAndActivateChannel77(446081250))
            .show();
    }

    private void programAndActivateChannel77(int freqHz) {
        boolean exists = findChannel(TYPE_RELAY, 0) != null;
        int option = exists ? 2 : 0; // CH_MODIFY=2, CH_INSERT=0
        pending77Fallback = (freqHz == 446081250);
        skipNext77Chain = false;
        setStatus("Programmation Canal 7/7 (" + formatFreqMhz(freqHz) + " MHz, CTCSS 85,4 Hz RX/TX)...");
        log("PROG 7/7 : R1 (type=8, no=0) freq=" + freqHz + " RX/TX CTCSS=7 (85.4 Hz) op=" + option);
        enqueueCmd(
            SealProtocol.encodeDolphinChannelWrite(dolphinProtoVer, option, 0, TYPE_RELAY, freqHz, "PMR 7/7", freqHz, 3, 7, 0, 3, 7, 0),
            "Écriture R1 PMR 7/7 (" + freqHz + " Hz)",
            () -> {
                if (skipNext77Chain) {
                    skipNext77Chain = false;
                    return;
                }
                enqueueCmd(SealProtocol.encodeDolphinChannelQueryPair(dolphinProtoVer, TYPE_RELAY, 0, -1), "Relecture R1 (7/7)", () -> {
                    enqueueCmd(SealProtocol.encodeDolphinSelectChannel(dolphinProtoVer, TYPE_RELAY, 0), "Activation R1 (7/7)", () -> {
                        enqueueCmd(SealProtocol.encodeDolphinStateQuery(dolphinProtoVer), "Vérification canal actif 7/7", () -> {
                            activeTab = TAB_RELAY;
                            refreshTabsAndList();
                            setStatus("Canal 7/7 (R1) programmé et ACTIF !");
                            log(">>> CANAL 7/7 (R1) PROGRAMMÉ, RELU ET ACTIF ! <<<");
                        });
                    });
                });
            }
        );
    }

    private void showEuAmateurProfileDialog() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        final Object[][] preset = new Object[][] {
            { 0,  433500000, "UHF Appel FM"  },
            { 1,  433450000, "UHF Simplex 1" },
            { 2,  433475000, "UHF Simplex 2" },
            { 3,  433525000, "UHF Simplex 3" },
            { 4,  433550000, "UHF Simplex 4" },
            { 5,  433575000, "UHF Simplex 5" },
            { 6,  430050000, "UHF 430.050"   },
            { 7,  433000000, "UHF 433.000"   },
            { 8,  145500000, "VHF Appel FM"  },
            { 9,  145450000, "VHF Simplex 1" },
            { 10, 145525000, "VHF Simplex 2" },
            { 11, 145550000, "VHF Simplex 3" }
        };
        StringBuilder msg = new StringBuilder();
        msg.append("Ce profil écrit 12 canaux radioamateurs européens (IARU Région 1, UHF 70 cm + VHF 2 m) dans C1–C12 :\n\n");
        for (Object[] row : preset) {
            msg.append("• C").append(((Integer) row[0]) + 1).append(" : ")
               .append(formatFreqMhz((Integer) row[1])).append(" MHz — ").append(row[2]).append("\n");
        }
        msg.append("\nNote matériel DPH01 : puissance max 2 W (le 3 W est réservé au 1S). Émission réservée aux titulaires de licence radioamateur.");

        new AlertDialog.Builder(this)
            .setTitle("Programmer profil Radioamateur EU ?")
            .setMessage(msg.toString())
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Écrire C1–C12", (d, w) -> applyCustomBatch(preset, "Radioamateur EU"))
            .show();
    }

    private void showPmr446ProfileDialog() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        final Object[][] preset = new Object[16][3];
        for (int i = 0; i < 16; i++) {
            int freqHz = 446006250 + i * 12500;
            preset[i][0] = i;
            preset[i][1] = freqHz;
            preset[i][2] = "PMR446 CH" + (i + 1);
        }
        StringBuilder msg = new StringBuilder();
        msg.append("Ce profil écrit les 16 canaux PMR446 européens (446,00625 → 446,19375 MHz, pas 12,5 kHz) dans C1–C16.\n\n");
        msg.append("Rappel réglementaire UE : le PMR446 sans licence est limité à 0,5 W (passez en mode Basse Puissance sur le talkie pour l'émission PMR).");

        new AlertDialog.Builder(this)
            .setTitle("Programmer profil PMR446 EU ?")
            .setMessage(msg.toString())
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Écrire C1–C16", (d, w) -> applyCustomBatch(preset, "PMR446 EU"))
            .show();
    }

    private void applyCustomBatch(Object[][] rows, String label) {
        setStatus("Écriture profil " + label + " (" + rows.length + " canaux)...");
        for (int i = 0; i < rows.length; i++) {
            final int no = (Integer) rows[i][0];
            final int freqHz = (Integer) rows[i][1];
            final String name = (String) rows[i][2];
            boolean exists = findChannel(TYPE_USERDEFINE, no) != null;
            int option = exists ? 2 : 0; // CH_MODIFY vs CH_INSERT
            final boolean isLast = (i == rows.length - 1);
            enqueueCmd(
                SealProtocol.encodeDolphinChannelWrite(dolphinProtoVer, option, no, TYPE_USERDEFINE, freqHz, name, 0, 0, 0, 0, 0, 0, 0),
                "Profil " + label + " C" + (no + 1) + "=" + formatFreqMhz(freqHz),
                isLast ? () -> {
                    log("Profil " + label + " écrit → relecture de vérification de la banque C...");
                    refreshSingleBank(TYPE_USERDEFINE);
                } : null
            );
        }
    }

    private void showRestoreBackupDialog() {
        if (!connectedAndAllowed) {
            toast("Connectez d'abord le talkie-walkie.");
            return;
        }
        File f = getBackupFile();
        if (f == null || !f.exists()) {
            toast("Aucune sauvegarde " + BACKUP_FILENAME + " trouvée.");
            return;
        }
        try {
            JSONObject root = readJsonFile(f);
            JSONArray arr = root.optJSONArray("channels");
            List<Object[]> customToRestore = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.getJSONObject(i);
                    if (c.optInt("type", -1) == TYPE_USERDEFINE) {
                        customToRestore.add(new Object[] { c.getInt("no"), c.getInt("freq"), c.optString("name", "") });
                    }
                }
            }
            if (customToRestore.isEmpty()) {
                toast("La sauvegarde ne contient aucun canal C.");
                return;
            }
            new AlertDialog.Builder(this)
                .setTitle("Restaurer la sauvegarde ?")
                .setMessage("Restaurer les " + customToRestore.size() + " canaux personnalisés C depuis " + BACKUP_FILENAME
                    + " (" + root.optString("timestamp", "?") + ") ?")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Restaurer", (d, w) -> {
                    Object[][] batch = customToRestore.toArray(new Object[0][]);
                    applyCustomBatch(batch, "Restauration");
                })
                .show();
        } catch (Exception e) {
            toast("Erreur lecture sauvegarde : " + e.getMessage());
        }
    }

    private int findFirstFreeCustomSlot() {
        for (int no = 0; no < 20; no++) {
            if (findChannel(TYPE_USERDEFINE, no) == null) return no;
        }
        return -1;
    }

    private ChannelItem findChannel(int type, int no) {
        for (ChannelItem c : allChannels) {
            if (c.type == type && c.no == no) return c;
        }
        return null;
    }

    private static String formatFreqMhz(int hz) {
        if (hz % 100 != 0) {
            return String.format(Locale.US, "%.5f", hz / 1_000_000.0);
        }
        return String.format(Locale.US, "%.4f", hz / 1_000_000.0);
    }

    private static int parseFreqMhzToHz(String s) {
        try {
            double mhz = Double.parseDouble(s);
            int hz = (int) Math.round(mhz * 1_000_000.0);
            boolean validBand = (hz >= 144_000_000 && hz <= 148_000_000) || (hz >= 430_000_000 && hz <= 470_000_000);
            if (!validBand) return -1;
            if (hz % 1250 != 0) return -1; // accepte pas 1,25 kHz / 2,5 kHz / 5 kHz / 6,25 kHz / 12,5 kHz
            return hz;
        } catch (Exception e) {
            return -1;
        }
    }

    // --- BLE & Dolphin Protocol ---

    private void ensurePermissions() {
        String[] perms = new String[] {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION
        };
        List<String> missing = new ArrayList<>();
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), 101);
        }
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        if (btAdapter == null || !btAdapter.isEnabled()) {
            toast("Activez le Bluetooth.");
            return;
        }
        leScanner = btAdapter.getBluetoothLeScanner();
        if (leScanner == null) {
            connectGatt();
            return;
        }
        setStatus("Scan BLE (service AEE7)...");
        log("Démarrage scan BLE...");
        ScanSettings settings = new ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build();
        leScanner.startScan(null, settings, scanCallback);
        handler.removeCallbacks(stopScanFallback);
        handler.postDelayed(stopScanFallback, 4000);
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        handler.removeCallbacks(stopScanFallback);
        if (leScanner != null) {
            try { leScanner.stopScan(scanCallback); } catch (Exception ignored) {}
        }
    }

    @SuppressLint("MissingPermission")
    private void connectGatt() {
        disconnect();
        if (btAdapter == null || targetMac.isEmpty()) {
            setStatus("Aucun talkie-walkie détecté — rapprochez le poste et réessayez.");
            return;
        }
        BluetoothDevice dev = btAdapter.getRemoteDevice(targetMac);
        connectedAndAllowed = false;
        cmdQueue.clear();
        cmdInFlight = false;
        currentCmd = null;
        parser.reset();
        setStatus("Connexion GATT vers " + targetMac + "...");
        log("Connexion GATT vers " + targetMac);
        gatt = dev.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        updateConnectBtn();
    }

    @SuppressLint("MissingPermission")
    private void disconnect() {
        handler.removeCallbacks(cmdTimeoutRunnable);
        handler.removeCallbacks(handshakeTimeoutRunnable);
        handler.removeCallbacks(appScanTickRunnable);
        appScanRunning = false;
        appScanPaused = false;
        stopScan();
        cmdQueue.clear();
        cmdInFlight = false;
        currentCmd = null;
        readingAllBanks = false;
        connectedAndAllowed = false;
        if (gatt != null) {
            try { gatt.disconnect(); } catch (Exception ignored) {}
            try { gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
        writeChar = null;
        indChar = null;
        setStatus("Déconnecté (" + targetMac + ")");
        updateConnectBtn();
    }

    private void updateConnectBtn() {
        handler.post(() -> {
            if (gatt != null) {
                btnConnect.setText("Déconnecter");
                ((GradientDrawable) btnConnect.getBackground()).setColor(Color.parseColor("#DC2626"));
            } else {
                btnConnect.setText("Connecter");
                ((GradientDrawable) btnConnect.getBackground()).setColor(Color.parseColor("#0B6E4F"));
            }
        });
    }

    private void enqueueCmd(byte[] payload, String desc, Runnable onDone) {
        handler.post(() -> {
            cmdQueue.add(new QueuedCmd(payload, desc, onDone));
            pumpCmdQueue();
        });
    }

    private void pumpCmdQueue() {
        if (cmdInFlight || cmdQueue.isEmpty() || gatt == null || writeChar == null) return;
        currentCmd = cmdQueue.poll();
        cmdInFlight = true;
        sendRawDolphin(currentCmd.payload, currentCmd.desc);
        handler.removeCallbacks(cmdTimeoutRunnable);
        handler.postDelayed(cmdTimeoutRunnable, 2500);
    }

    private void finishCurrentCmd() {
        handler.removeCallbacks(cmdTimeoutRunnable);
        QueuedCmd done = currentCmd;
        currentCmd = null;
        cmdInFlight = false;
        if (done != null && done.onDone != null) {
            done.onDone.run();
        }
        pumpCmdQueue();
    }

    @SuppressLint("MissingPermission")
    private void sendRawDolphin(byte[] payload, String desc) {
        if (gatt == null || writeChar == null) return;
        byte[] frame = SealProtocol.wrapDolphinFrame(1, payload);
        log("TX " + desc + " (" + frame.length + "B): " + SealProtocol.toHex(frame));
        int rc = gatt.writeCharacteristic(writeChar, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        if (rc != 0) log("writeCharacteristic rc=" + rc);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("GATT state=" + newState + " status=" + status);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                g.requestMtu(163);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post(() -> disconnect());
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            log("MTU=" + mtu + " status=" + status);
            handler.postDelayed(() -> {
                if (gatt != null) gatt.discoverServices();
            }, 400);
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) return;
            BluetoothGattService svc = g.getService(UUID_SVC_AEE7);
            if (svc == null) {
                log("Service AEE7 introuvable !");
                return;
            }
            writeChar = svc.getCharacteristic(UUID_CHR_AEC7);
            indChar = svc.getCharacteristic(UUID_CHR_AEC8);
            if (writeChar == null || indChar == null) return;
            g.setCharacteristicNotification(indChar, true);
            BluetoothGattDescriptor cccd = indChar.getDescriptor(UUID_CCCD);
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handler.post(() -> {
                    setStatus("Handshake Dolphin en cours...");
                    Integer devId = savedDeviceId > 0 ? savedDeviceId : null;
                    sendRawDolphin(SealProtocol.encodeDolphinConnect(1, devId), "Connect(id=" + devId + ")");
                    handler.removeCallbacks(handshakeTimeoutRunnable);
                    handler.postDelayed(handshakeTimeoutRunnable, 4000);
                });
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            handleIncoming(value);
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v != null) handleIncoming(v);
        }
    };

    private void handleIncoming(byte[] value) {
        List<SealProtocol.DecodedFrame> frames = parser.feed(value);
        for (SealProtocol.DecodedFrame f : frames) {
            if (f.cmd == SealProtocol.CMD_DOLPHIN_NORMAL) {
                handler.post(() -> dispatchDolphin(f.payload));
            }
        }
    }

    private void dispatchDolphin(byte[] payload) {
        SealProtocol.ProtoReader r = new SealProtocol.ProtoReader(payload);
        while (r.hasMore()) {
            long tag = r.readVarint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (wire == 2 && field == 2) {
                handleConnectResp(r.readBytes());
            } else if (wire == 2 && (field == 6 || field == 7)) {
                handleParamResp(r.readBytes());
                finishCurrentCmd();
            } else if (wire == 2 && (field == 8 || field == 9)) {
                handleStateResp(r.readBytes());
                finishCurrentCmd();
            } else {
                r.skip(wire);
            }
        }
    }

    private void handleConnectResp(byte[] cb) {
        handler.removeCallbacks(handshakeTimeoutRunnable);
        int ver = -1, connCode = -1, devId = -1;
        SealProtocol.ProtoReader cr = new SealProtocol.ProtoReader(cb);
        while (cr.hasMore()) {
            long ct = cr.readVarint();
            int cf = (int) (ct >>> 3);
            int cw = (int) (ct & 7);
            if (cw == 0) {
                int v = (int) cr.readVarint();
                if (cf == 1) ver = v;
                else if (cf == 2) connCode = v;
                else if (cf == 3) devId = v;
            } else {
                cr.skip(cw);
            }
        }
        log("ConnectResp: ver=" + ver + " code=" + connCode + " deviceId=" + devId);
        if (ver > 0) dolphinProtoVer = Math.min(2, ver);
        if (connCode == 4) {
            setStatus("CONFIRMEZ SUR L’ÉCRAN DU TALKIE-WALKIE !");
        } else if (connCode == 2) {
            connectedAndAllowed = true;
            if (devId > 0) {
                savedDeviceId = devId;
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString("mac", targetMac)
                    .putInt("deviceId", devId)
                    .apply();
            }
            setStatus("Connecté (Dolphin DPH01) — lecture en cours...");
            startFullReadAndBackup(false);
        } else {
            setStatus("Handshake refusé (code=" + connCode + ")");
        }
    }

    private void startFullReadAndBackup(boolean saveJson) {
        saveAfterRead = saveJson;
        allChannels.clear();
        readingAllBanks = true;
        readBankIdx = 0;
        readSlotCursor = 0;
        enqueueCmd(SealProtocol.encodeDolphinParamQuery(dolphinProtoVer), "ParamQuery", null);
        enqueueCmd(SealProtocol.encodeDolphinStateQuery(dolphinProtoVer), "StateQuery", () -> queueNextBankPair());
    }

    private void refreshSingleBank(int bankType) {
        allChannels.removeIf(c -> c.type == bankType);
        for (int s = 0; s < 20; s += 2) {
            final boolean isLast = (s == 18);
            enqueueCmd(
                SealProtocol.encodeDolphinChannelQueryPair(dolphinProtoVer, bankType, s, s + 1),
                "CH_QUERY(type=" + bankType + "," + s + "," + (s + 1) + ")",
                isLast ? () -> {
                    refreshTabsAndList();
                    setStatus("Banque mise à jour (" + countType(bankType) + " canaux)");
                } : null
            );
        }
    }

    private void queueNextBankPair() {
        if (!readingAllBanks) return;
        if (readBankIdx >= banksOrder.length) {
            readingAllBanks = false;
            if (saveAfterRead || !backupExists()) {
                saveBackupFile();
            }
            setStatus("Connecté • " + allChannels.size() + " canaux lus (C:" + countType(TYPE_USERDEFINE)
                + " R:" + countType(TYPE_RELAY) + " A:" + countType(TYPE_PRESET) + " P:" + countType(TYPE_PUBLIC) + ")");
            refreshTabsAndList();
            if (program77OnConnect) {
                program77OnConnect = false;
                programAndActivateChannel77(446081250);
            }
            return;
        }
        int bank = banksOrder[readBankIdx];
        int s1 = readSlotCursor;
        int s2 = readSlotCursor + 1;
        readSlotCursor += 2;
        if (readSlotCursor >= 20) {
            readBankIdx++;
            readSlotCursor = 0;
        }
        enqueueCmd(
            SealProtocol.encodeDolphinChannelQueryPair(dolphinProtoVer, bank, s1, s2),
            "CH_QUERY(type=" + bank + "," + s1 + "," + s2 + ")",
            this::queueNextBankPair
        );
    }

    private int countType(int type) {
        int n = 0;
        for (ChannelItem c : allChannels) if (c.type == type) n++;
        return n;
    }

    private void handleParamResp(byte[] pb) {
        try {
            JSONObject parsed = new JSONObject();
            parsed.put("protocol", "dolphin");
            parsed.put("rawHex", SealProtocol.toHex(pb));
            boolean hasFullInfo = false;
            SealProtocol.ProtoReader r = new SealProtocol.ProtoReader(pb);
            while (r.hasMore()) {
                long tag = r.readVarint();
                int f = (int) (tag >>> 3);
                int w = (int) (tag & 7);
                if (w == 0) {
                    long v = r.readVarint();
                    if (f == 1) parsed.put("version", v);
                    else if (f == 2) parsed.put("result", v);
                    else if (f == 4) parsed.put("deviceId", v);
                    else if (f == 5) parsed.put("userId", v);
                    else if (f == 8) { parsed.put("versionBle", fmtVer(v)); hasFullInfo = true; }
                    else if (f == 9) { parsed.put("versionMcu", fmtVer(v)); hasFullInfo = true; }
                    else if (f == 10) { parsed.put("stateMode", v); lastStateMode = (int) v; }
                    else if (f == 14) parsed.put("versionHw", fmtVer(v));
                    else if (f == 15) parsed.put("lowPower", v);
                    else if (f == 17) parsed.put("activateChannel", v);
                    else if (f == 18) parsed.put("language", v);
                } else if (w == 2) {
                    byte[] b = r.readBytes();
                    if (f == 3) { parsed.put("mode", new String(b, StandardCharsets.UTF_8)); hasFullInfo = true; }
                    else if (f == 6) parsed.put("userName", SealProtocol.decodeGb2312(b));
                    else if (f == 11) parsed.put("devNameUTF8", new String(b, StandardCharsets.UTF_8));
                } else {
                    r.skip(w);
                }
            }
            if (hasFullInfo) {
                deviceParam = parsed;
                String modeExtra = (lastStateMode == STATEMODE_SCAN_CH || lastStateMode == STATEMODE_SCAN_FREQ)
                    ? " • SCAN PHYSIQUE ACTIF" : (lastStateMode == STATEMODE_DOUBLE ? " • DOUBLE VEILLE" : "");
                String info = "Modèle : " + deviceParam.optString("mode", "DPH01")
                    + " • FW " + deviceParam.optString("versionMcu", "?")
                    + " • BLE " + deviceParam.optString("versionBle", "?")
                    + " • " + (deviceParam.optInt("lowPower", 0) == 0 ? "Batterie OK" : "Batterie faible")
                    + modeExtra;
                deviceInfoView.setText(info);
                log("PARAM : " + info + " (stateMode=" + lastStateMode + ")");
            } else {
                int res = parsed.optInt("result", -1);
                log("ParamUpdate ack : result=" + res);
                if (res == 3) {
                    toast("Action refusée par le poste (quittez le mode Scan physique sur le talkie si actif).");
                }
            }
        } catch (Exception e) {
            log("Erreur ParamResp: " + e);
        }
    }

    private static String fmtVer(long v) {
        return String.format(Locale.US, "%d.%d.%d", (v >> 24) & 0xFF, (v >> 16) & 0xFF, v & 0xFFFF);
    }

    private void handleStateResp(byte[] sb) {
        int result = -1, option = -1, stateMode = -1;
        byte[] ch1 = null, ch2 = null;
        SealProtocol.ProtoReader r = new SealProtocol.ProtoReader(sb);
        while (r.hasMore()) {
            long tag = r.readVarint();
            int f = (int) (tag >>> 3);
            int w = (int) (tag & 7);
            if (w == 0) {
                int v = (int) r.readVarint();
                if (f == 2) result = v;
                else if (f == 3) option = v;
                else if (f == 6) stateMode = v;
            } else if (w == 2) {
                byte[] b = r.readBytes();
                if (f == 4) ch1 = b;
                else if (f == 5) ch2 = b;
            } else {
                r.skip(w);
            }
        }
        if (stateMode >= 0) lastStateMode = stateMode;
        if (option == 5) { // ST_QUERY
            ChannelItem c1Obj = (ch1 != null && ch1.length > 0) ? parseChannelInfo(ch1) : null;
            ChannelItem c2Obj = (ch2 != null && ch2.length > 0) ? parseChannelInfo(ch2) : null;
            log("ST_QUERY RESP : result=" + result + " stateMode=" + stateMode
                + " ch1=" + (c1Obj != null ? c1Obj.toJson().toString() : "null")
                + " ch2=" + (c2Obj != null ? c2Obj.toJson().toString() : "null"));
            if (c1Obj != null) {
                activeCh1 = c1Obj;
                if (activeCh1.type == 7) {
                    activeChannelView.setText("Canal actif : SCAN PHYSIQUE ACTIF sur le talkie");
                    updateScanDisplay("SCAN POSTE", "Quittez le scan physique sur le talkie pour piloter les canaux depuis l'app.");
                } else if (activeCh1.type == 3) {
                    activeChannelView.setText("Canal actif : RADIO FM (" + formatFreqMhz(activeCh1.freq) + " MHz)");
                    updateScanDisplay("RADIO FM", "Quittez la Radio FM sur le talkie pour lancer le scan.");
                } else {
                    activeChannelView.setText("Canal actif : " + activeCh1.codeLabel() + " — "
                        + formatFreqMhz(activeCh1.freq) + " MHz (" + activeCh1.name + ")");
                }
                refreshTabsAndList();
            }
        } else if (option == 3) { // CH_QUERY
            if (ch1 != null && ch1.length > 0) {
                ChannelItem c1 = parseChannelInfo(ch1);
                upsertChannel(c1);
                if (c1.type == TYPE_RELAY && c1.no == 0) {
                    log("RELECTURE R1 (7/7) : " + c1.toJson().toString());
                }
            }
            if (ch2 != null && ch2.length > 0) upsertChannel(parseChannelInfo(ch2));
        } else {
            String resName = result == 0 ? "OK" : (result == 2 ? "PARAMERROR" : "ERR(" + result + ")");
            log("Réponse op=" + option + " : " + resName);
            if (pending77Fallback && (option == 0 || option == 2)) {
                if (result == 0) {
                    pending77Fallback = false;
                } else {
                    log("446,08125 MHz refusé (" + resName + ") -> repli automatique sur 446,0825 MHz (+1,25 kHz) !");
                    pending77Fallback = false;
                    skipNext77Chain = true;
                    handler.post(() -> programAndActivateChannel77(446082500));
                    return;
                }
            }
            if (result == 0) {
                consecutiveScanErrors = 0;
            } else {
                if (appScanRunning && option == 4) {
                    consecutiveScanErrors++;
                    log("Canal refusé pendant scan (" + resName + "), erreurs consécutives=" + consecutiveScanErrors);
                    if (consecutiveScanErrors >= 3) {
                        stopAllScans();
                        toast("Scan arrêté : 3 refus consécutifs (" + resName + "). Vérifiez que le scan physique du poste est éteint et utilisez « C Amateurs ».");
                    }
                } else {
                    toast("Refus du poste (" + resName + ") sur op=" + option);
                }
            }
        }
    }

    private void upsertChannel(ChannelItem item) {
        allChannels.removeIf(c -> c.type == item.type && c.no == item.no);
        allChannels.add(item);
    }

    private ChannelItem parseChannelInfo(byte[] cb) {
        ChannelItem item = new ChannelItem(-1, -1, 0, "");
        item.rawHex = SealProtocol.toHex(cb);
        SealProtocol.ProtoReader r = new SealProtocol.ProtoReader(cb);
        while (r.hasMore()) {
            long tag = r.readVarint();
            int f = (int) (tag >>> 3);
            int w = (int) (tag & 7);
            if (w == 0) {
                int v = (int) r.readVarint();
                if (f == 1) item.freq = v;
                else if (f == 2) item.type = v;
                else if (f == 3) item.no = v;
                else if (f == 7) item.cssType = v;
                else if (f == 8) item.cssCode = v;
                else if (f == 9) item.cssInvert = v;
                else if (f == 10) item.freq2 = v;
                else if (f == 11) item.cssType2 = v;
                else if (f == 12) item.cssCode2 = v;
                else if (f == 13) item.cssInvert2 = v;
            } else if (w == 2 && f == 4) {
                item.name = SealProtocol.decodeGb2312(r.readBytes());
            } else {
                r.skip(w);
            }
        }
        return item;
    }

    // --- Backup JSON ---

    private File getBackupFile() {
        File dir = getExternalFilesDir(null);
        return dir != null ? new File(dir, BACKUP_FILENAME) : null;
    }

    private boolean backupExists() {
        File f = getBackupFile();
        return f != null && f.exists();
    }

    private void saveBackupFile() {
        try {
            JSONObject root = new JSONObject();
            root.put("mac", targetMac);
            root.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()));
            root.put("deviceParam", deviceParam);
            if (activeCh1 != null) {
                JSONObject st = new JSONObject();
                st.put("ch1", activeCh1.toJson());
                root.put("channelState", st);
            }
            JSONArray arr = new JSONArray();
            for (ChannelItem c : allChannels) arr.put(c.toJson());
            root.put("channels", arr);

            File f = getBackupFile();
            if (f != null) {
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                }
                log("Sauvegarde écrite : " + f.getAbsolutePath());
                toast("Sauvegarde JSON enregistrée (" + allChannels.size() + " canaux)");
            }
        } catch (Exception e) {
            log("Erreur sauvegarde : " + e);
        }
    }

    private void loadExistingBackupIntoUiIfPresent() {
        File f = getBackupFile();
        if (f == null || !f.exists()) return;
        try {
            JSONObject root = readJsonFile(f);
            JSONArray arr = root.optJSONArray("channels");
            if (arr != null) {
                allChannels.clear();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.getJSONObject(i);
                    ChannelItem it = new ChannelItem(c.getInt("type"), c.getInt("no"), c.getInt("freq"), c.optString("name", ""));
                    it.freq2 = c.optInt("freq2", 0);
                    it.cssType = c.optInt("cssType", 0);
                    it.cssCode = c.optInt("cssCode", 0);
                    it.rawHex = c.optString("rawHex", null);
                    allChannels.add(it);
                }
            }
            JSONObject st = root.optJSONObject("channelState");
            if (st != null && st.has("ch1")) {
                JSONObject c1 = st.getJSONObject("ch1");
                activeCh1 = new ChannelItem(c1.getInt("type"), c1.getInt("no"), c1.getInt("freq"), c1.optString("name", ""));
                activeChannelView.setText("Dernier canal sauvegardé : " + activeCh1.codeLabel() + " — " + formatFreqMhz(activeCh1.freq) + " MHz");
            }
            refreshTabsAndList();
            log("Sauvegarde locale chargée (" + allChannels.size() + " canaux, " + root.optString("timestamp", "") + ")");
        } catch (Exception e) {
            log("Note : impossible de charger la sauvegarde locale : " + e.getMessage());
        }
    }

    private static JSONObject readJsonFile(File f) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
        }
        return new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
    }

    private void setStatus(String s) {
        handler.post(() -> statusView.setText(s));
    }

    private void toast(String s) {
        handler.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show());
    }

    private void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        Log.i(TAG, msg);
        handler.post(() -> {
            logView.append(ts + " | " + msg + "\n");
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    @Override
    protected void onDestroy() {
        disconnect();
        super.onDestroy();
    }
}
