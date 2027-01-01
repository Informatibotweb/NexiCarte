package app.nexiquar.carte;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.provider.MediaStore;
import android.widget.CheckBox;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.googlecode.tesseract.android.TessBaseAPI;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * NexiCarte: portafoglio carte cifrato (vault compatibile con la versione web).
 * Nessun dato lascia il telefono; nessun CVV viene mai chiesto o salvato.
 */
public class MainActivity extends Activity {
    // Token miuix HyperOS 4 tema scuro (APK Calcolatrice 17.3.9 / Impostazioni
    // Note 17 + foto di Mattia): fondo nero, surface_popwindow_dark #242424,
    // container #2C2C2C, primary_dark #4788FF, on_surface_dark #F2FFFFFF,
    // radius_big 36dp. Vedi assets/hyperos/ATTRIBUZIONE-XIAOMI.txt
    private static final int BG = 0xFF000000;
    private static final int SURFACE = 0xFF242424;
    private static final int CONTAINER = 0xFF2C2C2C;
    private static final int ACCENT = 0xFF4788FF;
    private static final int ACCENT2 = 0xFF4788FF;
    private static final int TEXT = 0xF2FFFFFF;
    private static final int MUTED = 0x99FFFFFF;
    private static final long AUTO_LOCK_MS = 30_000;
    private static final long REVEAL_MS = 10_000;
    static final String CVV_TEXT = "Che cos'è il CVV? Sono le 3 cifre sul retro della carta "
            + "di pagamento. Chi ha numero + scadenza + CVV può pagare online con la tua carta: "
            + "per questo NexiCarte non lo chiede e non lo salva mai. Quando ti serve, "
            + "leggilo dalla carta vera.";
    private static final int REQ_PHOTO_FRONT = 11, REQ_PHOTO_BACK = 12, REQ_SCAN = 13,
            REQ_EXPORT = 14, REQ_IMPORT = 15, REQ_OCR_CAMERA = 16, REQ_OCR_PICK = 17,
            REQ_GUIDED_FRONT_CAM = 18, REQ_GUIDED_BACK_CAM = 19,
            REQ_GUIDED_FRONT_PICK = 20, REQ_GUIDED_BACK_PICK = 21;
    private static final String BIO_ALIAS = "nexicarte_bio";
    private static final int[] PALETTE = {0xFF7C3AED, 0xFF0891B2, 0xFFDB2777, 0xFF059669,
            0xFFD97706, 0xFF2563EB, 0xFFDC2626, 0xFF334155};
    // Sezioni separate, valori compatibili con vault esistenti:
    // Documenti = identità/sanitaria/patente; Pagamenti = credito/debito/gift/altre.
    // "payment" resta per le carte create prima della distinzione credito/debito.
    private static final String[] TYPE_LABELS = {
            "Documenti · Identità", "Documenti · Sanitaria", "Documenti · Patente",
            "Pagamenti · Credito", "Pagamenti · Debito", "Pagamenti · Gift card",
            "Pagamenti · Altre", "Pagamenti · Credito/Debito (carta esistente)"};
    private static final String[] TYPE_VALUES = {
            "identity", "health", "license", "credit", "debit", "gift", "other", "payment"};
    private static final String[] DOCUMENT_TYPES = {"identity", "health", "license"};
    private static final String[] PAYMENT_TYPES = {"credit", "debit", "payment", "gift", "other"};
    private static final String[] FORMAT_LABELS = {"Code 128", "EAN-13", "QR", "Code 39"};
    private static final String[] FORMAT_VALUES = {"CODE_128", "EAN_13", "QR_CODE", "CODE_39"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private File vaultFile;
    private JSONArray cards;          // null = bloccato
    private JSONArray expenses;       // spese nel vault cifrato, null = bloccato
    private char[] password;          // solo in memoria, mai salvata in chiaro
    private boolean externalFlow;     // picker/scanner aperti: non bloccare
    private boolean biometricShowing;
    private boolean busy;
    private boolean saving;           // salvataggio in corso: niente blocco
    private boolean pendingLock;      // uscita richiesta durante il salvataggio
    private AlertDialog saveProgress;
    private boolean onListScreen;
    private int selectedSection = 0; // 0 Documenti, 1 Pagamenti (segmented HyperOS)
    private boolean nfcReaderActive;
    private String nfcWriteValue; // se non null: prossimo tag = scrittura NDEF
    private TextView nfcStatus;
    private String lastNfcUid = "", lastNfcText = "";
    private final Runnable clearClipboard = this::clearSensitiveClipboard;
    private Typeface fontNormal, fontMedium, fontSemibold;

    // stato schermata modifica
    private int editingIndex = -1;
    private EditText fTitle, fHolder, fNumber, fExpiry, fNotes, fBarcode;
    private Spinner fType, fFormat;
    private ImageView imgFront, imgBack;
    private String photoFront = "", photoBack = "";
    // flusso guidato fronte -> retro (solo in memoria, azzerato al blocco)
    private java.util.Map<String, String> guidedFrontParsed;
    private String guidedFrontPhoto = "", guidedFrontRaw = "";
    private int guidedFrontConf;
    private int editColor = PALETTE[0];
    private LinearLayout colorRow;

    private final Runnable autoLock = this::lock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        vaultFile = new File(getFilesDir(), "vault.json");
        showLock(!vaultFile.exists());
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Uscita immediata = blocco immediato: Home, recents, altra app, schermo spento.
        // Al rientro serve sempre password o biometria. Eccezioni solo scanner/picker
        // interni (externalFlow) e prompt biometrico in corso.
        if (cards != null && !externalFlow && !biometricShowing) lock();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (cards != null && !externalFlow && !biometricShowing) lock();
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (cards != null && !externalFlow && !biometricShowing) lock();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (cards == null && vaultFile != null) showLock(!vaultFile.exists());
    }

    @Override
    public void onBackPressed() {
        if (cards != null && onListScreen) confirmExit();
        else if (cards != null) showList();
        else super.onBackPressed();
    }

    /** Uscita dalla lista: appena password o impronta sono corrette, NexiCarte
     *  si chiude direttamente. Non basta sbloccare i pulsanti/Home/Recents:
     *  prima si disattiva l'eventuale fissaggio schermo, poi si rimuove il task. */
    private void confirmExit() {
        final EditText pw = field("Password per uscire", true);
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sblocca ed esci subito?")
                .setMessage("Inserisci la password oppure usa l'impronta: appena "
                        + "l'autenticazione riesce, NexiCarte esce direttamente.")
                .setView(pw)
                .setPositiveButton("Sblocca ed esci", (d, w) -> {
                    if (passwordMatches(pw.getText().toString())) {
                        exitNow();
                    } else {
                        toast("Password errata: non esco");
                    }
                })
                .setNegativeButton("Resta", null);
        if (biometricEnabled() && biometricAvailable()) {
            b.setNeutralButton("Impronta", (d, w) -> promptBiometricAny(
                    "Sblocca ed esci", "Impronta o volto: NexiCarte uscirà subito",
                    this::exitNow));
        }
        b.show();
    }

    /** Chiusura immediata dopo autenticazione riuscita.
     *  In modalità blindata finishAndRemoveTask() da solo può lasciare l'app
     *  fissata sullo schermo: stopLockTask() deve avvenire prima. Non mostriamo
     *  la schermata di blocco, altrimenti l'utente resta dentro l'app. */
    private void exitNow() {
        handler.removeCallbacks(autoLock);
        handler.removeCallbacks(clearClipboard);
        stopNfcReader();
        nfcWriteValue = null;
        clearSensitiveClipboard();
        onListScreen = false;
        cards = null;
        expenses = null;
        if (password != null) {
            java.util.Arrays.fill(password, '\0');
            password = null;
        }
        photoFront = photoBack = "";
        guidedFrontParsed = null; guidedFrontPhoto = ""; guidedFrontRaw = "";
        try { stopLockTask(); } catch (Exception ignored) {}
        finishAndRemoveTask();
    }

    private boolean passwordMatches(String candidate) {
        if (password == null || candidate == null) return false;
        return java.security.MessageDigest.isEqual(
                new String(password).getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8));
    }

    /** Ri-autenticazione per azioni sensibili (mostra numero/codice): biometria se
     *  attiva, altrimenti password. */
    private void reauth(String title, Runnable onOk) {
        if (biometricEnabled() && biometricAvailable()) {
            promptBiometricAny(title, "Conferma con impronta o volto", onOk);
            return;
        }
        final EditText pw = field("Password", true);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setMessage("Per sicurezza conferma la password.")
                .setView(pw)
                .setPositiveButton("Conferma", (d, w) -> {
                    if (passwordMatches(pw.getText().toString())) onOk.run();
                    else toast("Password errata");
                })
                .setNegativeButton("Annulla", null)
                .show();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (cards != null && ev.getAction() == MotionEvent.ACTION_DOWN) {
            handler.removeCallbacks(autoLock);
            handler.postDelayed(autoLock, AUTO_LOCK_MS);
        }
        return super.dispatchTouchEvent(ev);
    }

    private void lock() {
        // Bug 1.5.0: l'auto-blocco (30s) o un'uscita durante la cifratura
        // azzeravano password/carte mentre save() scriveva: la lista non
        // caricava più e il vault rischiava di essere cifrato con password
        // azzerata. Durante il salvataggio il blocco è rimandato a fine scrittura.
        if (saving) { pendingLock = true; return; }
        stopNfcReader();
        nfcWriteValue = null;
        clearSensitiveClipboard();
        onListScreen = false;
        handler.removeCallbacks(autoLock);
        cards = null;
        expenses = null;
        if (password != null) { java.util.Arrays.fill(password, '\0'); password = null; }
        photoFront = photoBack = "";
        guidedFrontParsed = null; guidedFrontPhoto = ""; guidedFrontRaw = "";
        showLock(!vaultFile.exists());
    }

    // ---------- helper UI ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private Typeface font(boolean bold) {
        try {
            if (bold) {
                if (fontSemibold == null) fontSemibold = Typeface.createFromAsset(
                        getAssets(), "hyperos/misans-semibold.ttf");
                return fontSemibold;
            }
            if (fontNormal == null) fontNormal = Typeface.createFromAsset(
                    getAssets(), "hyperos/misans-normal.ttf");
            return fontNormal;
        } catch (Exception e) {
            return bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
        }
    }

    /** Icona/illustrazione Xiaomi HyperOS vera da assets (mai foto ritagliate). */
    private ImageView hyperosImage(String name, int sizeDp) {
        ImageView iv = new ImageView(this);
        try (InputStream in = getAssets().open("hyperos/" + name)) {
            iv.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (Exception ignored) {}
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        iv.setLayoutParams(p);
        return iv;
    }

    /** Icona ROM bianca dentro cerchio primario HyperOS. */
    private LinearLayout hyperosBadge(String name, int circleDp, int iconDp) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(ACCENT);
        wrap.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(circleDp), dp(circleDp));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        wrap.setLayoutParams(p);
        wrap.addView(hyperosImage(name, iconDp));
        return wrap;
    }

    private LinearLayout column(int padding) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        l.setBackgroundColor(BG);
        return l;
    }

    private ScrollView scroll(View content) {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(BG);
        s.addView(content);
        return s;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(font(bold));
        return t;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(font(true));
        b.setTextColor(primary ? Color.WHITE : TEXT);
        b.setBackground(rounded(primary ? ACCENT : CONTAINER, 999));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        p.topMargin = dp(10);
        b.setLayoutParams(p);
        addPressAnimation(b);
        return b;
    }

    /** Micro-animazione originale: pressione morbida, nessuna copia da Figma/CodePen. */
    private void addPressAnimation(View v) {
        v.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.975f).scaleY(0.975f).setDuration(90).start();
            } else if (event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            return false;
        });
    }

    private void animateIn(View v, int order) {
        v.setAlpha(0f);
        v.setTranslationY(dp(18));
        v.setScaleX(0.985f);
        v.setScaleY(0.985f);
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(Math.min(order, 10) * 45L)
                .setDuration(420)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private EditText field(String hint, boolean passwordField) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(16);
        e.setTypeface(font(false));
        e.setBackground(rounded(SURFACE, 20));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (passwordField) e.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        e.setLayoutParams(p);
        return e;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, MUTED, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(16);
        t.setLayoutParams(p);
        return t;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    /** Header HyperOS 4 (foto Calcolatrice): pulsante indietro rotondo
     *  grigio scuro #2C2C2C con freccia bianca, titolo centrato. */
    private LinearLayout hyperosHeader(String title, Runnable onBack) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("\u2039", 30, Color.WHITE, false);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Indietro");
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(CONTAINER);
        back.setBackground(circle);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        back.setOnClickListener(v -> onBack.run());
        addPressAnimation(back);
        row.addView(back);
        TextView t = text(title, 19, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        row.addView(spacer);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(14);
        row.setLayoutParams(rp);
        return row;
    }

    /** Segmented pillola HyperOS 4 (foto Calcolatrice/Convertitore):
     *  contenitore #242424, indicatore #3D3D3D che scorre, testo bianco. */
    private View segmented(String[] labels, int selected,
                           java.util.function.IntConsumer onSelect) {
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        wrap.setBackground(rounded(SURFACE, 999));
        wrap.setPadding(dp(4), dp(4), dp(4), dp(4));
        View indicator = new View(this);
        indicator.setBackground(rounded(0xFF3D3D3D, 999));
        android.widget.FrameLayout.LayoutParams ip =
                new android.widget.FrameLayout.LayoutParams(0, dp(40));
        indicator.setLayoutParams(ip);
        wrap.addView(indicator);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = text(labels[i], 15, i == selected ? Color.WHITE : MUTED, true);
            t.setGravity(Gravity.CENTER);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
            t.setOnClickListener(v -> onSelect.accept(idx));
            items[i] = t;
            row.addView(t);
        }
        wrap.addView(row);
        wrap.post(() -> {
            int w = (wrap.getWidth() - dp(8)) / labels.length;
            ip.width = w;
            indicator.setLayoutParams(ip);
            indicator.setTranslationX(selected * w);
        });
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = dp(16);
        wrap.setLayoutParams(wp);
        return wrap;
    }

    /** Card HyperOS scura #242424 raggio 24 (foto: opzioni Calcolatrice). */
    private LinearLayout hyperosCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE, 24));
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(12);
        card.setLayoutParams(cp);
        return card;
    }

    // ---------- schermata blocco / creazione ----------
    private void showLock(boolean createMode) {
        LinearLayout root = column(24);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(hyperosImage("privacy_password_file.webp", 120));
        TextView title = text("NexiCarte", 30, TEXT, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView sub = text(createMode
                ? "Crea il tuo portafoglio cifrato.\nLa password non può essere recuperata: conservala bene."
                : "Inserisci la password per sbloccare le tue carte.\n"
                        + "Ogni uscita dall'app blocca tutto subito.",
                15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(8), 0, dp(16));
        root.addView(sub);

        EditText pw = field(createMode ? "Password (minimo 10 caratteri)" : "Password", true);
        root.addView(pw);
        EditText confirm = null;
        if (createMode) {
            confirm = field("Ripeti la password", true);
            root.addView(confirm);
        }
        final EditText confirmRef = confirm;
        Button go = button(createMode ? "Crea portafoglio" : "Sblocca", true);
        go.setOnClickListener(v -> {
            if (busy) return;
            String p1 = pw.getText().toString();
            if (createMode) {
                if (p1.length() < 10) { toast("Password troppo corta: minimo 10 caratteri"); return; }
                if (!p1.equals(confirmRef.getText().toString())) {
                    toast("Le password non coincidono"); return;
                }
                createVault(p1.toCharArray());
            } else {
                if (p1.isEmpty()) { toast("Inserisci la password"); return; }
                unlock(p1.toCharArray());
            }
        });
        root.addView(go);

        if (!createMode && biometricEnabled() && biometricAvailable()) {
            Button bio = button("Sblocca con impronta / volto", false);
            bio.setOnClickListener(v -> unlockWithBiometric());
            root.addView(bio);
        }
        if (!createMode) {
            Button imp = button("Importa vault cifrato…", false);
            imp.setOnClickListener(v -> startImport());
            root.addView(imp);
        }
        TextView warn = text(CVV_TEXT, 13, 0xFFFF9F0A, false);
        warn.setPadding(0, dp(20), 0, 0);
        root.addView(warn);
        setContentView(scroll(root));
    }

    private void createVault(char[] pw) {
        busy = true;
        io.execute(() -> {
            try {
                String plain = new JSONObject().put("cards", new JSONArray())
                        .put("expenses", new JSONArray()).toString();
                String vault = Vault.encrypt(pw, plain);
                Files.write(vaultFile.toPath(), vault.getBytes(StandardCharsets.UTF_8));
                runOnUiThread(() -> {
                    busy = false;
                    password = pw;
                    cards = new JSONArray();
                    expenses = new JSONArray();
                    armAutoLock();
                    toast("Portafoglio creato");
                    showList();
                });
            } catch (Exception e) {
                runOnUiThread(() -> { busy = false; toast("Creazione fallita"); });
            }
        });
    }

    private void unlock(char[] pw) {
        busy = true;
        io.execute(() -> {
            try {
                String vault = new String(Files.readAllBytes(vaultFile.toPath()),
                        StandardCharsets.UTF_8);
                String plain = Vault.decrypt(pw, vault);
                JSONObject rootObj = new JSONObject(plain);
                JSONArray parsed = rootObj.optJSONArray("cards");
                JSONArray parsedExp = rootObj.optJSONArray("expenses");
                runOnUiThread(() -> {
                    busy = false;
                    password = pw;
                    cards = parsed != null ? parsed : new JSONArray();
                    expenses = parsedExp != null ? parsedExp : new JSONArray();
                    armAutoLock();
                    showList();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    java.util.Arrays.fill(pw, '\0');
                    toast("Password errata o vault danneggiato");
                });
            }
        });
    }

    private void armAutoLock() {
        handler.removeCallbacks(autoLock);
        handler.postDelayed(autoLock, AUTO_LOCK_MS);
    }

    /** Ricifra, salva e RILEGGE il vault per verificare che la carta ci sia
     *  davvero prima di mostrare la lista. Durante la scrittura niente
     *  auto-blocco/uscita: il blocco viene rimandato (pendingLock). */
    private void save(Runnable after) {
        if (cards == null || password == null) { toast("Portafoglio bloccato"); return; }
        if (saving) { toast("Salvataggio già in corso…"); return; }
        saving = true;
        handler.removeCallbacks(autoLock);
        final JSONArray snapshot;
        final JSONArray expSnapshot;
        final char[] pw = password.clone();
        try {
            snapshot = new JSONArray(cards.toString());
            expSnapshot = new JSONArray(expenses == null ? "[]" : expenses.toString());
        } catch (Exception e) {
            saving = false;
            toast("Salvataggio fallito");
            return;
        }
        try {
            saveProgress = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Salvo e ricarico…")
                    .setMessage("Cifro il portafoglio e verifico che la carta "
                            + "sia salvata davvero. Non chiudere l'app.")
                    .setCancelable(false)
                    .show();
        } catch (Exception ignored) { saveProgress = null; }
        io.execute(() -> {
            try {
                String plain = new JSONObject().put("cards", snapshot)
                        .put("expenses", expSnapshot).toString();
                String vault = Vault.encrypt(pw, plain);
                File tmp = new File(getFilesDir(), "vault.json.tmp");
                Files.write(tmp.toPath(), vault.getBytes(StandardCharsets.UTF_8));
                if (!tmp.renameTo(vaultFile)) {
                    Files.write(vaultFile.toPath(), vault.getBytes(StandardCharsets.UTF_8));
                    tmp.delete();
                }
                // Verifica reale: rileggi dal disco e decifra. Se qui fallisce,
                // non fingiamo "salvata": restiamo sul modulo con errore chiaro.
                String reread = new String(Files.readAllBytes(vaultFile.toPath()),
                        StandardCharsets.UTF_8);
                String plain2 = Vault.decrypt(pw, reread);
                JSONObject verifiedObj = new JSONObject(plain2);
                JSONArray verified = verifiedObj.optJSONArray("cards");
                JSONArray verifiedExp = verifiedObj.optJSONArray("expenses");
                if (verified == null || verified.length() != snapshot.length()
                        || verifiedExp == null
                        || verifiedExp.length() != expSnapshot.length()) {
                    throw new Exception("verifica salvataggio fallita");
                }
                runOnUiThread(() -> {
                    saving = false;
                    java.util.Arrays.fill(pw, '\0');
                    if (saveProgress != null) { saveProgress.dismiss(); saveProgress = null; }
                    if (pendingLock) { pendingLock = false; lock(); return; }
                    cards = verified; // lista ricaricata dal vault verificato
                    expenses = verifiedExp;
                    armAutoLock();
                    if (after != null) after.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    saving = false;
                    java.util.Arrays.fill(pw, '\0');
                    if (saveProgress != null) { saveProgress.dismiss(); saveProgress = null; }
                    if (pendingLock) { pendingLock = false; lock(); return; }
                    armAutoLock();
                    toast("Salvataggio fallito: carta NON salvata, riprova");
                });
            }
        });
    }

    // ---------- lista ----------
    private void showList() {
        if (cards == null) { showLock(!vaultFile.exists()); return; }
        onListScreen = true;
        LinearLayout root = column(20);
        TextView homeTitle = text("NexiCarte", 19, TEXT, true);
        homeTitle.setGravity(Gravity.CENTER);
        root.addView(homeTitle);
        root.addView(segmented(new String[]{"Documenti", "Pagamenti"}, selectedSection,
                idx -> { selectedSection = idx; showList(); }));
        root.addView(text(cards.length() == 0
                ? "Nessuna carta ancora. Aggiungi la prima!"
                : cards.length() + (cards.length() == 1 ? " carta" : " carte")
                        + " · blocco immediato a ogni uscita, auto-blocco 30s",
                14, MUTED, false));

        int animationOrder = 0;
        String[][] sections = {
                {"🪪 Documenti", "Identità · Sanitaria · Patente"},
                {"💳 Pagamenti", "Credito · Debito · Gift card · Altre"}};
        String[][] sectionTypes = {DOCUMENT_TYPES, PAYMENT_TYPES};
        for (int section = selectedSection; section <= selectedSection; section++) {
            int sectionCount = 0;
            for (int i = 0; i < cards.length(); i++) {
                JSONObject c = cards.optJSONObject(i);
                if (c != null && typeIn(c.optString("type"), sectionTypes[section])) sectionCount++;
            }
            LinearLayout sectionHeader = new LinearLayout(this);
            sectionHeader.setOrientation(LinearLayout.VERTICAL);
            sectionHeader.setBackground(rounded(SURFACE, 24));
            sectionHeader.setPadding(dp(20), dp(16), dp(20), dp(16));
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hp.topMargin = dp(18);
            sectionHeader.setLayoutParams(hp);
            sectionHeader.addView(text(sections[section][0] + "  ·  " + sectionCount,
                    20, TEXT, true));
            sectionHeader.addView(text(sections[section][1], 13, MUTED, false));
            root.addView(sectionHeader);
            animateIn(sectionHeader, animationOrder++);

            if (sectionCount == 0) {
                TextView empty = text(section == 0
                        ? "Nessun documento ancora: aggiungi identità, sanitaria o patente."
                        : "Nessun pagamento ancora: aggiungi credito, debito, gift card o altre carte.",
                        14, MUTED, false);
                empty.setPadding(dp(4), dp(12), dp(4), 0);
                root.addView(empty);
                animateIn(empty, animationOrder++);
            }

            for (String type : sectionTypes[section]) {
                boolean subheaderShown = false;
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject c = cards.optJSONObject(i);
                    if (c == null || !type.equals(normalizedType(c.optString("type")))) continue;
                    if (!subheaderShown) {
                        TextView sub = label(typeLabel(type));
                        sub.setTextSize(15);
                        sub.setTextColor(TEXT);
                        root.addView(sub);
                        animateIn(sub, animationOrder++);
                        subheaderShown = true;
                    }
                    final int index = i;
                    LinearLayout card = hyperosCard();
                    int color = parseColor(c.optString("color"), PALETTE[0]);
                    TextView kind = text(typeLabel(c.optString("type")), 13, ACCENT, true);
                    card.addView(kind);
                    card.addView(text(c.optString("title", "Carta"), 18, TEXT, true));
                    String holder = c.optString("holder");
                    if (!holder.isEmpty()) card.addView(text(holder, 14, MUTED, false));
                    TextView num = text(maskNumber(c.optString("number")), 17, TEXT, false);
                    num.setPadding(0, dp(10), 0, 0);
                    card.addView(num);
                    String expiry = c.optString("expiry");
                    if (!expiry.isEmpty()) {
                        card.addView(text("Scadenza " + expiry, 13, MUTED, false));
                    }
                    card.setOnClickListener(v -> showDetail(index));
                    addPressAnimation(card);
                    root.addView(card);
                    animateIn(card, animationOrder++);
                }
            }
        }

        int pendingCount = PendingExpenses.load(this).length();
        if (pendingCount > 0) {
            Button pend = button("🧾 " + pendingCount + (pendingCount == 1
                    ? " spesa rilevata da confermare" : " spese rilevate da confermare"), true);
            pend.setOnClickListener(v -> showExpenses());
            root.addView(pend);
        } else {
            long lastPay = prefs().getLong("last_pay_ts", 0);
            if (lastPay > 0 && System.currentTimeMillis() - lastPay < 30 * 60 * 1000L) {
                LinearLayout ask = hyperosCard();
                ask.addView(text("Hai pagato con Wallet?", 17, TEXT, true));
                ask.addView(text("Google Wallet non comunica l'importo a NexiCarte. "
                        + "Se nessuna notifica banca/Wallet è stata rilevata, "
                        + "registralo in 5 secondi.", 14, MUTED, false));
                Button reg = button("Registra importo pagato", true);
                reg.setOnClickListener(v -> showExpenseDialog(null, -1,
                        prefs().getString("last_pay_card", "")));
                ask.addView(reg);
                Button no = button("Non ho pagato / ignora", false);
                no.setOnClickListener(v -> {
                    prefs().edit().remove("last_pay_ts").remove("last_pay_card").apply();
                    showList();
                });
                ask.addView(no);
                root.addView(ask);
            }
        }
        Button spese = button("🧾 Spese e statistiche", false);
        spese.setOnClickListener(v -> showExpenses());
        root.addView(spese);

        Button add = button("＋ Aggiungi carta", true);
        add.setOnClickListener(v -> showEdit(-1));
        root.addView(add);

        root.addView(label("Portafoglio"));
        if (biometricAvailable()) {
            Button bio = button(biometricEnabled()
                    ? "Disattiva sblocco biometrico" : "Attiva sblocco biometrico", false);
            bio.setOnClickListener(v -> {
                if (biometricEnabled()) { disableBiometric(); toast("Biometria disattivata"); showList(); }
                else enableBiometric();
            });
            root.addView(bio);
        }
        Button exp = button("Esporta vault cifrato…", false);
        exp.setOnClickListener(v -> startExport());
        root.addView(exp);
        Button imp = button("Importa vault cifrato…", false);
        imp.setOnClickListener(v -> startImport());
        root.addView(imp);
        Button nfcBtn = button("📶 NFC: leggi tag / carta", false);
        nfcBtn.setOnClickListener(v -> showNfc());
        root.addView(nfcBtn);
        if (isPinned()) {
            Button unpin = button("🔓 Sblocca ed esci subito", true);
            // Password o impronta corrette = uscita diretta, senza restare
            // nella lista con i soli pulsanti sbloccati.
            unpin.setOnClickListener(v -> confirmExit());
            root.addView(unpin);
        } else {
            Button pin = button("🛡 Modalità blindata: blocca Home e Recents", false);
            pin.setOnClickListener(v -> confirmPin());
            root.addView(pin);
        }
        root.addView(text("NexiCarte non compare nelle app recenti (recents) e si blocca "
                + "appena esci. Android normale non permette a un'app di disabilitare il tasto "
                + "Recents: la Modalità blindata (fissaggio schermo di sistema) blocca Home e "
                + "Recents finché non tocchi «Sblocca ed esci subito»: con password o impronta "
                + "corretta NexiCarte esce direttamente. Per pagare contactless "
                + "serve il wallet della banca: NexiCarte non può emettere pagamenti NFC.",
                13, MUTED, false));
        Button lockBtn = button("Blocca ora", false);
        lockBtn.setOnClickListener(v -> lock());
        root.addView(lockBtn);
        if (!isPinned()) {
            Button exitBtn = button("🔓 Sblocca ed esci subito", true);
            exitBtn.setOnClickListener(v -> confirmExit());
            root.addView(exitBtn);
        }
        setContentView(scroll(root));
    }

    // ---------- dettaglio ----------
    private void showDetail(int index) {
        onListScreen = false;
        if (cards == null) { showLock(!vaultFile.exists()); return; }
        JSONObject c = cards.optJSONObject(index);
        if (c == null) { showList(); return; }
        LinearLayout root = column(20);
        root.addView(hyperosHeader(c.optString("title", "Carta"), this::showList));
        TextView typeSel = text(typeLabel(c.optString("type")) + "  \u2713", 15, ACCENT, true);
        root.addView(typeSel);

        addDetailRow(root, "Intestatario", c.optString("holder"));
        // numero mascherato con reveal temporaneo
        root.addView(label("Numero"));
        TextView num = text(maskNumber(c.optString("number")), 20, TEXT, true);
        root.addView(num);
        final boolean[] shown = {false};
        Button reveal = button("Mostra numero (10 secondi, con conferma)", false);
        Runnable hide = () -> {
            shown[0] = false;
            num.setText(maskNumber(c.optString("number")));
            reveal.setText("Mostra numero (10 secondi, con conferma)");
        };
        reveal.setOnClickListener(v -> {
            if (shown[0]) { handler.removeCallbacks(hide); hide.run(); }
            else {
                reauth("Mostra numero", () -> {
                    shown[0] = true;
                    num.setText(groupNumber(c.optString("number")));
                    reveal.setText("Nascondi numero");
                    handler.removeCallbacks(hide);
                    handler.postDelayed(hide, REVEAL_MS);
                });
            }
        });
        if (!c.optString("number").isEmpty()) root.addView(reveal);
        addDetailRow(root, "Scadenza", c.optString("expiry"));
        if (isPayableType(c.optString("type"))) {
            TextView cvv = text(CVV_TEXT, 13, 0xFFFF9F0A, false);
            cvv.setPadding(0, dp(12), 0, 0);
            root.addView(cvv);
        }
        addDetailRow(root, "Note", c.optString("notes"));
        addDetailRow(root, "Codice a barre", c.optString("barcodeValue"));

        Bitmap front = decodeDataUrl(c.optString("frontPhoto"));
        if (front != null) { root.addView(label("Fronte")); root.addView(photoView(front)); }
        Bitmap backBmp = decodeDataUrl(c.optString("backPhoto"));
        if (backBmp != null) { root.addView(label("Retro")); root.addView(photoView(backBmp)); }

        if (!barcodeValueOf(c).isEmpty()) {
            Button show = button("Mostra codice a tutto schermo", true);
            show.setOnClickListener(v -> reauth("Mostra codice",
                    () -> showBarcodeFullscreen(c, index)));
            root.addView(show);
        }
        if (isPayableType(c.optString("type")) && !c.optString("number").isEmpty()) {
            Button paga = button("📶 Paga (Wallet NFC)", true);
            paga.setOnClickListener(v -> openWalletTapToPay(index));
            root.addView(paga);
            Button pay = button("💳 Paga online in sicurezza", false);
            pay.setOnClickListener(v -> reauth("Paga online",
                    () -> showPayOnline(c, index)));
            root.addView(pay);
            Button quick = button("🧾 Registra spesa (importo rapido)", false);
            quick.setOnClickListener(v -> showExpenseDialog(null, -1, c.optString("id")));
            root.addView(quick);
            Button wallet = button("👛 Aggiungi carta a Google Wallet (guida banca)", false);
            wallet.setOnClickListener(v -> showWalletGuide());
            root.addView(wallet);
        }
        if (!barcodeValueOf(c).isEmpty()) {
            Button nfcWrite = button("📶 Scrivi codice su tag NFC", false);
            nfcWrite.setOnClickListener(v -> reauth("Scrivi su tag NFC", () -> {
                nfcWriteValue = barcodeValueOf(c);
                showNfc();
            }));
            root.addView(nfcWrite);
        }
        Button edit = button("Modifica", false);
        edit.setOnClickListener(v -> showEdit(index));
        root.addView(edit);
        Button del = button("Elimina carta", false);
        del.setTextColor(0xFFFA4238);
        del.setOnClickListener(v -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Eliminare questa carta?")
                .setMessage("L'operazione non può essere annullata.")
                .setPositiveButton("Elimina", (d, w) -> {
                    cards.remove(index);
                    save(() -> { toast("Carta eliminata"); showList(); });
                })
                .setNegativeButton("Annulla", null)
                .show());
        root.addView(del);
        setContentView(scroll(root));
    }

    private void addDetailRow(LinearLayout root, String name, String value) {
        if (value == null || value.isEmpty()) return;
        root.addView(label(name));
        root.addView(text(value, 17, TEXT, false));
    }

    private ImageView photoView(Bitmap bmp) {
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(8);
        iv.setLayoutParams(p);
        return iv;
    }


    // ---------- modalità blindata (screen pinning) ----------
    private boolean isPinned() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            return am != null && am.getLockTaskModeState()
                    != ActivityManager.LOCK_TASK_MODE_NONE;
        } catch (Exception e) { return false; }
    }

    private void confirmPin() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Modalità blindata")
                .setMessage("Android fissa NexiCarte sullo schermo: i tasti Home e Recents "
                        + "(app aperte) smettono di far uscire dall'app. Per uscire toccherai "
                        + "«Sblocca ed esci subito»: appena password o impronta sono corrette, "
                        + "NexiCarte uscirà direttamente. Attivala?")
                .setPositiveButton("Attiva", (d, w) -> {
                    try {
                        startLockTask();
                        toast("Modalità blindata attiva: Home e Recents bloccati");
                    } catch (Exception e) {
                        toast("Fissaggio schermo non disponibile su questo telefono");
                    }
                    showList();
                })
                .setNegativeButton("Annulla", null)
                .show();
    }

    // ---------- paga online sicuro ----------
    private void copySensitive(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) return;
        ClipData clip = ClipData.newPlainText("nexicarte", value);
        if (Build.VERSION.SDK_INT >= 33) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        cm.setPrimaryClip(clip);
        handler.removeCallbacks(clearClipboard);
        handler.postDelayed(clearClipboard, 20_000);
        toast(label + " copiato: incollalo nel sito del negozio. "
                + "La clipboard si svuota tra 20 secondi.");
    }

    private void clearSensitiveClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()
                    && "nexicarte".equals(String.valueOf(
                            cm.getPrimaryClipDescription().getLabel()))) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } catch (Exception ignored) {}
    }

    // ---------- spese: rilevamento notifiche, conferma, statistiche ----------
    // Google Wallet NON fornisce l'importo via API a NexiCarte. Fonti reali:
    // 1) notifica banca/Google Wallet letta in locale solo con permesso
    //    esplicito (accesso notifiche + interruttore qui sotto), analizzata
    //    da ExpenseParse e messa in coda cifrata Keystore finché l'utente
    //    non la conferma da sbloccato; 2) inserimento rapido manuale.
    // Le spese confermate stanno nel vault cifrato (campo "expenses").

    private boolean notificationAccessGranted() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    "enabled_notification_listeners");
            return enabled != null && enabled.contains(getPackageName());
        } catch (Exception e) { return false; }
    }

    private String eur(long cents) {
        return String.format(java.util.Locale.ITALIAN, "€ %.2f", cents / 100.0);
    }

    private String cardTitleForId(String id) {
        if (cards != null && id != null && !id.isEmpty()) {
            for (int i = 0; i < cards.length(); i++) {
                JSONObject c = cards.optJSONObject(i);
                if (c != null && id.equals(c.optString("id"))) {
                    String t = c.optString("title", "Carta");
                    String num = c.optString("number").replaceAll("[^0-9]", "");
                    return num.length() >= 4 ? t + " ••" + num.substring(num.length() - 4) : t;
                }
            }
        }
        return "Carta non associata";
    }

    private String guessCardIdForLast4(String last4) {
        if (cards == null || last4 == null || last4.isEmpty()) return "";
        for (int i = 0; i < cards.length(); i++) {
            JSONObject c = cards.optJSONObject(i);
            if (c == null) continue;
            String num = c.optString("number").replaceAll("[^0-9]", "");
            if (num.length() >= 4 && num.endsWith(last4)) return c.optString("id");
        }
        return "";
    }

    private void showExpenses() {
        onListScreen = false;
        if (cards == null) { showLock(!vaultFile.exists()); return; }
        if (expenses == null) expenses = new JSONArray();
        LinearLayout root = column(20);
        root.addView(hyperosHeader("Spese", this::showList));

        // --- rilevamento automatico (opt-in esplicito) ---
        LinearLayout auto = hyperosCard();
        boolean on = PendingExpenses.enabled(this);
        boolean granted = notificationAccessGranted();
        auto.addView(text("Rileva spese dalle notifiche", 17, TEXT, true));
        auto.addView(text("Google Wallet non comunica l'importo a NexiCarte via API. "
                + "Con il tuo permesso esplicito, NexiCarte legge in locale solo le "
                + "notifiche di pagamento di banca/Google Wallet (importo, negozio, "
                + "data), le tiene in coda cifrata sul telefono e te le fa confermare "
                + "qui. Niente viene inviato a server. Senza permesso resta "
                + "l'inserimento rapido manuale.", 14, MUTED, false));
        auto.addView(text("Stato: " + (on && granted ? "attivo ✓"
                : on ? "interruttore attivo, ma manca l'accesso notifiche di sistema"
                : "spento"), 14, on && granted ? ACCENT : MUTED, true));
        Button toggle = button(on ? "Disattiva rilevamento notifiche"
                : "Attiva rilevamento notifiche", !on);
        toggle.setOnClickListener(v -> {
            if (on) {
                PendingExpenses.setEnabled(this, false);
                toast("Rilevamento disattivato, coda svuotata");
                showExpenses();
            } else {
                PendingExpenses.setEnabled(this, true);
                if (!notificationAccessGranted()) {
                    externalFlow = true;
                    try {
                        startActivity(new Intent(
                                "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                        toast("Consenti l'accesso notifiche a NexiCarte, poi torna qui");
                    } catch (Exception e) {
                        externalFlow = false;
                        toast("Apri Impostazioni → Accesso notifiche e consenti NexiCarte");
                    }
                } else {
                    toast("Rilevamento attivo: paga con Wallet e torna qui");
                    showExpenses();
                }
            }
        });
        auto.addView(toggle);
        if (on && !granted) {
            Button open = button("Apri impostazioni accesso notifiche", false);
            open.setOnClickListener(v -> {
                externalFlow = true;
                try {
                    startActivity(new Intent(
                            "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                } catch (Exception e) {
                    externalFlow = false;
                    toast("Impostazioni non apribili da qui");
                }
            });
            auto.addView(open);
        }
        root.addView(auto);

        // --- spese rilevate da confermare ---
        JSONArray pending = PendingExpenses.load(this);
        if (pending.length() > 0) {
            root.addView(label("Da confermare (" + pending.length() + ")"));
            for (int i = 0; i < pending.length(); i++) {
                JSONObject pe = pending.optJSONObject(i);
                if (pe == null) continue;
                final int idx = i;
                LinearLayout card = hyperosCard();
                card.addView(text(eur(pe.optLong("amountCents")) + " · "
                        + (pe.optString("merchant").isEmpty()
                                ? "Negozio non letto" : pe.optString("merchant")),
                        17, TEXT, true));
                card.addView(text(pe.optString("category", "Altro") + " · "
                        + pe.optString("source") + " · "
                        + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",
                                java.util.Locale.ITALIAN)
                                .format(new java.util.Date(pe.optLong("ts")))
                        + (pe.optString("last4").isEmpty() ? ""
                                : " · carta ••" + pe.optString("last4"))
                        + " · affidabilità " + pe.optInt("confidence") + "%",
                        13, MUTED, false));
                Button confirm = button("Conferma e associa carta", true);
                confirm.setOnClickListener(v -> showExpenseDialog(pe, idx,
                        guessCardIdForLast4(pe.optString("last4"))));
                card.addView(confirm);
                Button discard = button("Scarta", false);
                discard.setOnClickListener(v -> {
                    PendingExpenses.removeAt(this, idx);
                    showExpenses();
                });
                card.addView(discard);
                root.addView(card);
            }
        }

        Button quick = button("＋ Registra spesa (importo rapido)", true);
        quick.setOnClickListener(v -> showExpenseDialog(null, -1,
                prefs().getString("last_pay_card", "")));
        root.addView(quick);

        // --- statistiche mese corrente + grafico HyperOS ---
        java.util.Calendar now = java.util.Calendar.getInstance();
        int month = now.get(java.util.Calendar.MONTH);
        int year = now.get(java.util.Calendar.YEAR);
        long monthTotal = 0, allTotal = 0;
        int monthCount = 0;
        java.util.Map<String, Long> byCat = new java.util.LinkedHashMap<>();
        java.util.Map<String, Long> byCard = new java.util.LinkedHashMap<>();
        long[] last6 = new long[6];
        String[] last6Labels = new String[6];
        java.text.SimpleDateFormat mf = new java.text.SimpleDateFormat("MMM",
                java.util.Locale.ITALIAN);
        for (int k = 0; k < 6; k++) {
            java.util.Calendar c = (java.util.Calendar) now.clone();
            c.add(java.util.Calendar.MONTH, k - 5);
            last6Labels[k] = mf.format(c.getTime());
        }
        java.util.List<JSONObject> sorted = new java.util.ArrayList<>();
        for (int i = 0; i < expenses.length(); i++) {
            JSONObject e = expenses.optJSONObject(i);
            if (e == null) continue;
            sorted.add(e);
            long cents = e.optLong("amountCents");
            allTotal += cents;
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(e.optLong("ts"));
            int diff = (year - c.get(java.util.Calendar.YEAR)) * 12
                    + (month - c.get(java.util.Calendar.MONTH));
            if (diff >= 0 && diff < 6) last6[5 - diff] += cents;
            if (diff == 0) {
                monthTotal += cents;
                monthCount++;
                byCat.merge(e.optString("category", "Altro"), cents, Long::sum);
                byCard.merge(cardTitleForId(e.optString("cardId")), cents, Long::sum);
            }
        }
        sorted.sort((a, b) -> Long.compare(b.optLong("ts"), a.optLong("ts")));

        LinearLayout stats = hyperosCard();
        stats.addView(text("Questo mese", 17, TEXT, true));
        stats.addView(text(eur(monthTotal), 30, TEXT, true));
        int dayOfMonth = Math.max(1, now.get(java.util.Calendar.DAY_OF_MONTH));
        stats.addView(text(monthCount + (monthCount == 1 ? " spesa" : " spese")
                + " · media " + eur(monthTotal / dayOfMonth) + "/giorno"
                + " · totale storico " + eur(allTotal), 14, MUTED, false));
        stats.addView(expenseChart(last6, last6Labels));
        if (!byCat.isEmpty()) {
            stats.addView(label("Per categoria (mese)"));
            byCat.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .forEach(en -> stats.addView(text(
                            en.getKey() + "  ·  " + eur(en.getValue()), 15, TEXT, false)));
        }
        if (!byCard.isEmpty()) {
            stats.addView(label("Per carta (mese)"));
            byCard.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .forEach(en -> stats.addView(text(
                            en.getKey() + "  ·  " + eur(en.getValue()), 15, TEXT, false)));
        }
        root.addView(stats);

        // --- ultime spese ---
        root.addView(label("Ultime spese"));
        if (sorted.isEmpty()) {
            root.addView(text("Nessuna spesa registrata. Paga con Wallet e conferma "
                    + "la notifica, oppure registra l'importo a mano.", 14, MUTED, false));
        }
        int shown = 0;
        for (JSONObject e : sorted) {
            if (shown++ >= 30) break;
            LinearLayout card = hyperosCard();
            card.addView(text(eur(e.optLong("amountCents")) + " · "
                    + (e.optString("merchant").isEmpty()
                            ? e.optString("category", "Spesa") : e.optString("merchant")),
                    16, TEXT, true));
            card.addView(text(e.optString("category", "Altro") + " · "
                    + cardTitleForId(e.optString("cardId")) + " · "
                    + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",
                            java.util.Locale.ITALIAN)
                            .format(new java.util.Date(e.optLong("ts")))
                    + " · " + e.optString("source", "Manuale"), 13, MUTED, false));
            Button del = button("Elimina spesa", false);
            del.setTextColor(0xFFFA4238);
            del.setOnClickListener(v -> {
                for (int i = 0; i < expenses.length(); i++) {
                    JSONObject x = expenses.optJSONObject(i);
                    if (x != null && e.optString("id").equals(x.optString("id"))) {
                        expenses.remove(i);
                        break;
                    }
                }
                save(() -> { toast("Spesa eliminata"); showExpenses(); });
            });
            card.addView(del);
            root.addView(card);
        }
        root.addView(text("Spese solo nel vault cifrato locale: nessun server, "
                + "nessun invio. Export/import del vault include anche le spese.",
                13, MUTED, false));
        setContentView(scroll(root));
    }

    /** Grafico a barre ultimi 6 mesi, token HyperOS (card #242424, blu #4788FF). */
    private View expenseChart(long[] values, String[] labels) {
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        long max = 1;
        for (long v : values) max = Math.max(max, v);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        for (int i = 0; i < values.length; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView val = text(values[i] > 0 ? eur(values[i]) : "", 10, MUTED, false);
            val.setGravity(Gravity.CENTER);
            col.addView(val);
            View bar = new View(this);
            int h = values[i] <= 0 ? dp(4)
                    : Math.max(dp(10), (int) (dp(90) * values[i] / (double) max));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(26), h);
            bp.topMargin = dp(4);
            bar.setLayoutParams(bp);
            bar.setBackground(rounded(i == values.length - 1 ? ACCENT : 0xFF3D3D3D, 8));
            col.addView(bar);
            TextView lab = text(labels[i], 11, MUTED, false);
            lab.setGravity(Gravity.CENTER);
            col.addView(lab);
            row.addView(col);
        }
        wrap.addView(row);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = dp(14);
        wrap.setLayoutParams(wp);
        return wrap;
    }

    /** Conferma spesa rilevata (pending != null) o inserimento rapido manuale.
     *  L'utente può correggere importo/negozio/categoria e associare la carta
     *  prima che la spesa entri nel vault cifrato. */
    private void showExpenseDialog(JSONObject pending, int pendingIndex, String presetCardId) {
        if (cards == null) { showLock(!vaultFile.exists()); return; }
        if (expenses == null) expenses = new JSONArray();
        LinearLayout form = column(20);
        EditText amount = field("Importo € (es. 12,34)", false);
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (pending != null) {
            amount.setText(String.format(java.util.Locale.ITALIAN, "%.2f",
                    pending.optLong("amountCents") / 100.0));
        }
        form.addView(amount);
        EditText merchant = field("Negozio / descrizione", false);
        if (pending != null) merchant.setText(pending.optString("merchant"));
        form.addView(merchant);

        form.addView(label("Categoria"));
        Spinner catSpinner = new Spinner(this);
        ArrayAdapter<String> catAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, ExpenseParse.CATEGORIES);
        catSpinner.setAdapter(catAdapter);
        String presetCat = pending != null ? pending.optString("category", "Altro")
                : ExpenseParse.categoryFor(merchant.getText().toString());
        int catIdx = indexOf(ExpenseParse.CATEGORIES, presetCat);
        catSpinner.setSelection(catIdx >= 0 ? catIdx : ExpenseParse.CATEGORIES.length - 1);
        form.addView(catSpinner);

        form.addView(label("Carta associata"));
        java.util.List<String> cardLabels = new java.util.ArrayList<>();
        java.util.List<String> cardIds = new java.util.ArrayList<>();
        cardLabels.add("Nessuna / contanti");
        cardIds.add("");
        for (int i = 0; i < cards.length(); i++) {
            JSONObject c = cards.optJSONObject(i);
            if (c == null || !isPayableType(c.optString("type"))) continue;
            cardLabels.add(cardTitleForId(c.optString("id")));
            cardIds.add(c.optString("id"));
        }
        Spinner cardSpinner = new Spinner(this);
        cardSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, cardLabels));
        int presetIdx = cardIds.indexOf(presetCardId == null ? "" : presetCardId);
        cardSpinner.setSelection(presetIdx >= 0 ? presetIdx : 0);
        form.addView(cardSpinner);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(pending != null ? "Conferma spesa rilevata" : "Registra spesa")
                .setMessage(pending != null
                        ? "Da " + pending.optString("source") + ": controlla importo, "
                                + "negozio e carta. Solo dopo la conferma entra nel "
                                + "vault cifrato."
                        : "Inserimento rapido: importo, negozio e carta. "
                                + "Resta tutto nel vault cifrato locale.")
                .setView(scroll(form))
                .setPositiveButton("Salva spesa", (d, w) -> {
                    long cents = ExpenseParse.amountToCents(amount.getText().toString());
                    if (cents <= 0) { toast("Importo non valido"); return; }
                    try {
                        JSONObject e = new JSONObject();
                        e.put("id", UUID.randomUUID().toString());
                        e.put("amountCents", cents);
                        String merch = merchant.getText().toString().trim();
                        e.put("merchant", merch);
                        e.put("category", ExpenseParse.CATEGORIES[
                                catSpinner.getSelectedItemPosition()]);
                        e.put("cardId", cardIds.get(cardSpinner.getSelectedItemPosition()));
                        e.put("ts", pending != null ? pending.optLong("ts",
                                System.currentTimeMillis()) : System.currentTimeMillis());
                        e.put("source", pending != null
                                ? pending.optString("source", "Notifica") : "Manuale");
                        expenses.put(e);
                        if (pending != null && pendingIndex >= 0) {
                            PendingExpenses.removeAt(this, pendingIndex);
                        }
                        prefs().edit().remove("last_pay_ts").remove("last_pay_card").apply();
                        save(() -> { toast("Spesa salvata ✓"); showExpenses(); });
                    } catch (Exception ex) {
                        toast("Salvataggio spesa fallito");
                    }
                })
                .setNegativeButton("Annulla", null)
                .show();
    }

    private void showPayOnline(JSONObject c, int index) {
        onListScreen = false;
        LinearLayout root = column(20);
        root.addView(hyperosHeader("Paga online", () -> showDetail(index)));
        root.addView(text("1) Apri il sito/app del negozio e vai al pagamento con carta.\n"
                + "2) Copia qui numero, scadenza e intestatario e incollali nei campi.\n"
                + "3) Il CVV (3 cifre sul retro) leggilo dalla carta vera e scrivilo solo "
                + "nel sito del negozio: NexiCarte non lo chiede e non lo salva mai.\n"
                + "4) Controlla importo e nome del negozio, poi conferma. Se la banca chiede "
                + "conferma in app/SMS, falla solo se hai iniziato tu il pagamento.\n"
                + "I dati qui sotto si nascondono tra 10 secondi; appena esci da NexiCarte "
                + "tutto si blocca e la clipboard si svuota.",
                14, MUTED, false));
        String number = c.optString("number").replaceAll("[^0-9]", "");
        root.addView(label("Numero carta"));
        root.addView(text(groupNumber(c.optString("number")), 20, TEXT, true));
        Button cpNum = button("Copia numero", true);
        cpNum.setOnClickListener(v -> copySensitive("Numero", number));
        root.addView(cpNum);
        if (!c.optString("expiry").isEmpty()) {
            root.addView(label("Scadenza"));
            root.addView(text(c.optString("expiry"), 18, TEXT, true));
            Button cpExp = button("Copia scadenza", false);
            cpExp.setOnClickListener(v -> copySensitive("Scadenza", c.optString("expiry")));
            root.addView(cpExp);
        }
        if (!c.optString("holder").isEmpty()) {
            root.addView(label("Intestatario"));
            root.addView(text(c.optString("holder"), 18, TEXT, true));
            Button cpHold = button("Copia intestatario", false);
            cpHold.setOnClickListener(v -> copySensitive("Intestatario", c.optString("holder")));
            root.addView(cpHold);
        }
        Button qr = button("Mostra QR dati pagamento (solo per te)", false);
        qr.setOnClickListener(v -> {
            String payload = "NEXICARTE-PAY\n" + number + "\n" + c.optString("expiry")
                    + "\n" + c.optString("holder");
            try {
                Bitmap bmp = renderBarcode(payload, BarcodeFormat.QR_CODE);
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                root.addView(iv);
                root.addView(text("QR con numero e scadenza: mostralo solo a te stesso, "
                        + "mai a sconosciuti o siti.", 13, 0xFFFF9F0A, false));
                qr.setEnabled(false);
            } catch (Exception e) { toast("QR non generabile"); }
        });
        root.addView(qr);
        setContentView(scroll(root));
        handler.postDelayed(() -> { if (cards != null && !onListScreen) showDetail(index); },
                REVEAL_MS);
    }

    /** Google Wallet: NexiCarte non invia nessun dato carta. Solo la banca
     *  emittente può fare push provisioning (token certificato) verso
     *  Google Wallet; qui apriamo Wallet e spieghiamo i passi in banca. */
    /** Clic Paga = subito Google Wallet tap-to-pay. Catena intent:
     *  1) app Google Wallet (schermata pagamenti NFC)
     *  2) impostazioni app di pagamento predefinita NFC
     *  3) impostazioni NFC  4) wallet.google. Nessun dato carta inviato:
     *  il token di pagamento lo emette solo la banca in Google Wallet. */
    private void openWalletTapToPay(int cardIndex) {
        // Ricorda solo quale carta e quando (niente importi): al rientro,
        // se nessuna notifica ha rilevato la spesa, proponiamo l'inserimento
        // rapido dell'importo. Wallet non fornisce l'importo via API.
        try {
            JSONObject c = cards == null ? null : cards.optJSONObject(cardIndex);
            prefs().edit()
                    .putLong("last_pay_ts", System.currentTimeMillis())
                    .putString("last_pay_card", c == null ? "" : c.optString("id"))
                    .apply();
        } catch (Exception ignored) {}
        externalFlow = true;
        Intent wallet = getPackageManager().getLaunchIntentForPackage(
                "com.google.android.apps.walletnfcrel");
        Intent[] chain = {
            wallet,
            new Intent(Settings.ACTION_NFC_PAYMENT_SETTINGS),
            new Intent(Settings.ACTION_NFC_SETTINGS),
            new Intent(Intent.ACTION_VIEW, Uri.parse("https://wallet.google/"))
        };
        for (Intent i : chain) {
            if (i == null) continue;
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                toast("Google Wallet: avvicina il telefono al POS per pagare");
                return;
            } catch (Exception ignored) {}
        }
        externalFlow = false;
        toast("Google Wallet non disponibile su questo telefono");
    }

    private void showWalletGuide() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Pagare NFC con Google Wallet")
                .setMessage("Per pagare contactless serve che la carta sia in "
                        + "Google Wallet con un token emesso dalla banca: solo "
                        + "la banca emittente può aggiungerla (push "
                        + "provisioning certificato). NexiCarte non invia "
                        + "nessun dato della carta a Google o alla banca.\n\n"
                        + "1) Apri l'app della tua banca.\n"
                        + "2) Cerca la carta e «Aggiungi a Google Wallet».\n"
                        + "3) Conferma in app banca: il token NFC lo crea la banca.\n"
                        + "In alternativa apri Google Wallet e aggiungi la carta "
                        + "a mano da lì (i dati li scrivi tu in Google Wallet).")
                .setPositiveButton("Apri Google Wallet", (d, w) -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage(
                            "com.google.android.apps.walletnfcrel");
                    if (i == null) {
                        i = new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://wallet.google/"));
                    }
                    externalFlow = true;
                    try { startActivity(i); }
                    catch (Exception e) { externalFlow = false; toast("Google Wallet non disponibile"); }
                })
                .setNegativeButton("Chiudi", null)
                .show();
    }

    // ---------- NFC: lettura tag e scrittura codice su tag ----------
    private void stopNfcReader() {
        if (!nfcReaderActive) return;
        nfcReaderActive = false;
        try {
            NfcAdapter a = NfcAdapter.getDefaultAdapter(this);
            if (a != null) a.disableReaderMode(this);
        } catch (Exception ignored) {}
    }

    private void showNfc() {
        onListScreen = false;
        LinearLayout root = column(20);
        root.addView(hyperosHeader("NFC",
                () -> { stopNfcReader(); nfcWriteValue = null; showList(); }));
        boolean writing = nfcWriteValue != null;
        root.addView(text(writing
                ? "Avvicina un tag NFC scrivibile al retro del telefono: ci scrivo il codice "
                        + "della carta come testo NDEF."
                : "Avvicina un tag o una carta NFC al retro del telefono: leggo UID, "
                        + "tecnologie e contenuto NDEF. Nota onesta: leggere una carta "
                        + "bancaria non la clona e non permette di pagare contactless: per "
                        + "pagare NFC serve il wallet della banca (tokenizzazione e "
                        + "certificazione), NexiCarte non può farlo.",
                14, MUTED, false));
        nfcStatus = text("", 15, TEXT, false);
        nfcStatus.setPadding(0, dp(14), 0, 0);
        root.addView(nfcStatus);
        NfcAdapter adapter = null;
        try { adapter = NfcAdapter.getDefaultAdapter(this); } catch (Exception ignored) {}
        if (adapter == null) {
            nfcStatus.setText("Questo telefono non ha NFC (o non è disponibile).");
        } else if (!adapter.isEnabled()) {
            nfcStatus.setText("NFC spento: attivalo nelle impostazioni del telefono.");
            Button open = button("Apri impostazioni NFC", false);
            open.setOnClickListener(v -> {
                externalFlow = true;
                try { startActivity(new Intent(Settings.ACTION_NFC_SETTINGS)); }
                catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                }
            });
            root.addView(open);
        } else {
            nfcStatus.setText("In attesa del tag…");
            startNfcReader(adapter);
        }
        Button saveTag = button("Salva tag letto come carta", false);
        saveTag.setOnClickListener(v -> {
            if (cards == null) return;
            String value = !lastNfcText.isEmpty() ? lastNfcText : lastNfcUid;
            if (value.isEmpty()) { toast("Prima avvicina un tag"); return; }
            try {
                JSONObject c = new JSONObject();
                c.put("id", UUID.randomUUID().toString());
                c.put("created", System.currentTimeMillis());
                c.put("type", "other");
                c.put("title", "Tag NFC");
                c.put("holder", "");
                c.put("number", lastNfcUid);
                c.put("expiry", "");
                c.put("notes", "Letto via NFC. UID: " + lastNfcUid);
                c.put("barcodeValue", value);
                c.put("barcodeFormat", "QR_CODE");
                c.put("frontPhoto", "");
                c.put("backPhoto", "");
                c.put("color", String.format("#%06X", PALETTE[1] & 0xFFFFFF));
                cards.put(c);
                final int idx = cards.length() - 1;
                stopNfcReader();
                save(() -> { toast("Tag salvato come carta"); showDetail(idx); });
            } catch (Exception e) { toast("Salvataggio fallito"); }
        });
        if (!writing) root.addView(saveTag);
        setContentView(scroll(root));
    }

    private void startNfcReader(NfcAdapter adapter) {
        nfcReaderActive = true;
        int flags = NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B
                | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V
                | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK;
        adapter.enableReaderMode(this, tag -> {
            String uid = bytesToHex(tag.getId());
            StringBuilder techs = new StringBuilder();
            for (String t : tag.getTechList()) {
                if (techs.length() > 0) techs.append(", ");
                techs.append(t.substring(t.lastIndexOf('.') + 1));
            }
            String ndefText = readNdefText(tag);
            String writeResult = null;
            if (nfcWriteValue != null) writeResult = writeNdefText(tag, nfcWriteValue);
            final String fUid = uid, fTechs = techs.toString(),
                    fText = ndefText, fWrite = writeResult;
            runOnUiThread(() -> {
                lastNfcUid = fUid;
                lastNfcText = fText;
                if (nfcStatus != null) {
                    nfcStatus.setText("Tag letto!\nUID: " + fUid
                            + "\nTecnologie: " + fTechs
                            + (fText.isEmpty() ? "\nNDEF: nessun testo"
                                    : "\nNDEF: " + fText)
                            + (fWrite != null ? "\nScrittura: " + fWrite : ""));
                }
                if (fWrite != null && fWrite.startsWith("ok")) {
                    nfcWriteValue = null;
                    toast("Codice scritto sul tag NFC");
                }
            });
        }, flags, null);
    }

    private String readNdefText(Tag tag) {
        try {
            Ndef ndef = Ndef.get(tag);
            if (ndef == null) return "";
            ndef.connect();
            NdefMessage msg = ndef.getNdefMessage();
            ndef.close();
            if (msg == null) return "";
            StringBuilder sb = new StringBuilder();
            for (NdefRecord r : msg.getRecords()) {
                String txt = ndefRecordText(r);
                if (!txt.isEmpty()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(txt);
                }
            }
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    private String ndefRecordText(NdefRecord r) {
        try {
            byte[] payload = r.getPayload();
            if (r.getTnf() == NdefRecord.TNF_WELL_KNOWN
                    && java.util.Arrays.equals(r.getType(), NdefRecord.RTD_TEXT)) {
                int langLen = payload[0] & 0x3F;
                return new String(payload, 1 + langLen,
                        payload.length - 1 - langLen, StandardCharsets.UTF_8);
            }
            if (r.getTnf() == NdefRecord.TNF_WELL_KNOWN
                    && java.util.Arrays.equals(r.getType(), NdefRecord.RTD_URI)) {
                return new String(payload, 1, payload.length - 1, StandardCharsets.UTF_8);
            }
            return "";
        } catch (Exception e) { return ""; }
    }

    private String writeNdefText(Tag tag, String value) {
        NdefMessage msg = new NdefMessage(
                new NdefRecord[]{NdefRecord.createTextRecord("it", value)});
        try {
            Ndef ndef = Ndef.get(tag);
            if (ndef != null) {
                ndef.connect();
                if (!ndef.isWritable()) { ndef.close(); return "tag non scrivibile"; }
                if (ndef.getMaxSize() < msg.getByteArrayLength()) {
                    ndef.close(); return "tag troppo piccolo";
                }
                ndef.writeNdefMessage(msg);
                ndef.close();
                return "ok, codice scritto";
            }
            NdefFormatable fmt = NdefFormatable.get(tag);
            if (fmt != null) {
                fmt.connect();
                fmt.format(msg);
                fmt.close();
                return "ok, tag formattato e codice scritto";
            }
            return "tag non compatibile NDEF";
        } catch (Exception e) {
            return "scrittura fallita (" + e.getClass().getSimpleName() + ")";
        }
    }

    private String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02X", b));
        return sb.toString();
    }

    // ---------- codice a tutto schermo ----------
    private String barcodeValueOf(JSONObject c) {
        String v = c.optString("barcodeValue").trim();
        if (!v.isEmpty()) return v;
        return c.optString("number").replaceAll("[^0-9A-Za-z]", "");
    }

    private void showBarcodeFullscreen(JSONObject c, int index) {
        String value = barcodeValueOf(c);
        BarcodeFormat format = parseFormat(c.optString("barcodeFormat"));
        Bitmap bmp = null;
        try {
            bmp = renderBarcode(value, format);
        } catch (Exception e) {
            try { bmp = renderBarcode(value, BarcodeFormat.CODE_128); }
            catch (Exception ignored) {}
        }
        if (bmp == null) { toast("Codice non generabile da questo valore"); return; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        TextView t = text(c.optString("title", "Carta"), 20, Color.BLACK, true);
        t.setGravity(Gravity.CENTER);
        root.addView(t);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(20);
        iv.setLayoutParams(p);
        root.addView(iv);
        TextView v = text(value, 16, Color.BLACK, false);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(16), 0, 0);
        root.addView(v);
        TextView hint = text("Tocca per chiudere", 13, 0xFF666666, false);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint);

        WindowManager.LayoutParams lp = getWindow().getAttributes();
        float oldBrightness = lp.screenBrightness;
        lp.screenBrightness = 1.0f;
        getWindow().setAttributes(lp);
        root.setOnClickListener(view -> {
            WindowManager.LayoutParams l2 = getWindow().getAttributes();
            l2.screenBrightness = oldBrightness;
            getWindow().setAttributes(l2);
            showDetail(index);
        });
        setContentView(root);
    }

    private Bitmap renderBarcode(String value, BarcodeFormat format) throws Exception {
        boolean qr = format == BarcodeFormat.QR_CODE;
        BitMatrix m = new MultiFormatWriter().encode(value, format,
                qr ? 800 : 1000, qr ? 800 : 420);
        Bitmap bmp = Bitmap.createBitmap(m.getWidth(), m.getHeight(), Bitmap.Config.ARGB_8888);
        for (int y = 0; y < m.getHeight(); y++)
            for (int x = 0; x < m.getWidth(); x++)
                bmp.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE);
        return bmp;
    }

    private BarcodeFormat parseFormat(String s) {
        try { return BarcodeFormat.valueOf(s); }
        catch (Exception e) { return BarcodeFormat.CODE_128; }
    }

    // ---------- aggiungi / modifica ----------
    private void showEdit(int index) {
        onListScreen = false;
        editingIndex = index;
        JSONObject c = index >= 0 ? cards.optJSONObject(index) : null;
        photoFront = c != null ? c.optString("frontPhoto") : "";
        photoBack = c != null ? c.optString("backPhoto") : "";
        editColor = c != null ? parseColor(c.optString("color"), PALETTE[0]) : PALETTE[0];

        LinearLayout root = column(20);
        root.addView(hyperosHeader(index >= 0 ? "Modifica carta" : "Nuova carta",
                () -> { if (editingIndex >= 0) showDetail(editingIndex); else showList(); }));
        TextView warn = text(CVV_TEXT, 13, 0xFFFF9F0A, false);
        warn.setPadding(0, dp(6), 0, 0);
        root.addView(warn);

        // OCR locale: fotocamera o foto -> anteprima -> conferma -> modulo.
        // La foto non lascia il telefono (Tesseract ita+eng sul dispositivo).
        TextView ocrInfo = text("📸 Scatta fronte e retro (OCR locale): nome, "
                + "cognome, nascita, residenza, codice fiscale, numero, scadenza, "
                + "rilascio, categorie, IBAN e codici a barre vengono letti sul "
                + "telefono da entrambi i lati, senza inviare niente a server. "
                + "Copri il CVV sul retro: non viene mai letto né salvato. "
                + "Controlla sempre l'anteprima campo per campo.",
                14, MUTED, false);
        ocrInfo.setPadding(0, dp(14), 0, 0);
        root.addView(ocrInfo);
        Button guidedCam = button("📸 Scatta fronte e retro (guidato)", true);
        guidedCam.setOnClickListener(v -> startOcrCameraReq(REQ_GUIDED_FRONT_CAM));
        root.addView(guidedCam);
        Button guidedPick = button("🖼 Fronte e retro da foto (guidato)", false);
        guidedPick.setOnClickListener(v -> startOcrPickReq(REQ_GUIDED_FRONT_PICK));
        root.addView(guidedPick);
        Button ocrCam = button("📸 Fotografa un solo lato", false);
        ocrCam.setOnClickListener(v -> startOcrCamera());
        root.addView(ocrCam);
        Button ocrPick = button("🖼 Leggi i dati da una foto", false);
        ocrPick.setOnClickListener(v -> startOcrPick());
        root.addView(ocrPick);

        root.addView(label("Sezione e tipo"));
        fType = spinner(TYPE_LABELS, indexOf(TYPE_VALUES,
                c != null ? normalizedType(c.optString("type", "other")) : "identity"));
        root.addView(fType);
        root.addView(label("Nome della carta *"));
        fTitle = field("Es. Carta d’identità, sanitaria, patente, Visa…", false);
        if (c != null) fTitle.setText(c.optString("title"));
        root.addView(fTitle);
        root.addView(label("Intestatario"));
        fHolder = field("Nome e cognome", false);
        if (c != null) fHolder.setText(c.optString("holder"));
        root.addView(fHolder);
        root.addView(label("Numero"));
        fNumber = field("Numero della carta", false);
        fNumber.setInputType(InputType.TYPE_CLASS_TEXT);
        if (c != null) fNumber.setText(c.optString("number"));
        root.addView(fNumber);
        root.addView(label("Scadenza"));
        fExpiry = field("MM/AA", false);
        if (c != null) fExpiry.setText(c.optString("expiry"));
        root.addView(fExpiry);
        root.addView(label("Codice a barre / QR"));
        fBarcode = field("Valore del codice (o scansionalo)", false);
        if (c != null) fBarcode.setText(c.optString("barcodeValue"));
        root.addView(fBarcode);
        Button scan = button("📷 Scansiona con la fotocamera", false);
        scan.setOnClickListener(v -> {
            externalFlow = true;
            startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
        });
        root.addView(scan);
        root.addView(label("Formato codice"));
        fFormat = spinner(FORMAT_LABELS, indexOf(FORMAT_VALUES,
                c != null ? c.optString("barcodeFormat", "CODE_128") : "CODE_128"));
        root.addView(fFormat);
        root.addView(label("Note"));
        fNotes = field("Note libere (niente CVV!)", false);
        fNotes.setSingleLine(false);
        if (c != null) fNotes.setText(c.optString("notes"));
        root.addView(fNotes);

        root.addView(label("Colore"));
        colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(colorRow);
        drawColorRow();

        root.addView(label("Foto fronte"));
        imgFront = new ImageView(this);
        imgFront.setAdjustViewBounds(true);
        Bitmap bf = decodeDataUrl(photoFront);
        if (bf != null) imgFront.setImageBitmap(bf);
        root.addView(imgFront);
        Button pf = button(photoFront.isEmpty() ? "Scegli foto fronte…" : "Cambia foto fronte…", false);
        pf.setOnClickListener(v -> pickPhoto(REQ_PHOTO_FRONT));
        root.addView(pf);
        root.addView(label("Foto retro"));
        imgBack = new ImageView(this);
        imgBack.setAdjustViewBounds(true);
        Bitmap bb = decodeDataUrl(photoBack);
        if (bb != null) imgBack.setImageBitmap(bb);
        root.addView(imgBack);
        Button pb = button(photoBack.isEmpty() ? "Scegli foto retro…" : "Cambia foto retro…", false);
        pb.setOnClickListener(v -> pickPhoto(REQ_PHOTO_BACK));
        root.addView(pb);

        Button saveBtn = button("Salva carta", true);
        saveBtn.setOnClickListener(v -> saveCard());
        root.addView(saveBtn);
        Button cancel = button("Annulla", false);
        cancel.setOnClickListener(v -> { if (editingIndex >= 0) showDetail(editingIndex); else showList(); });
        root.addView(cancel);
        setContentView(scroll(root));
    }

    private Spinner spinner(String[] items, int selected) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, items);
        s.setAdapter(a);
        s.setSelection(Math.max(0, selected));
        s.setBackground(rounded(SURFACE, 20));
        s.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        s.setLayoutParams(p);
        return s;
    }

    private void drawColorRow() {
        colorRow.removeAllViews();
        for (int color : PALETTE) {
            View chip = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(color);
            if (color == editColor) g.setStroke(dp(3), ACCENT);
            chip.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40));
            p.rightMargin = dp(10);
            p.topMargin = dp(8);
            chip.setLayoutParams(p);
            chip.setOnClickListener(v -> { editColor = color; drawColorRow(); });
            colorRow.addView(chip);
        }
    }

    private void saveCard() {
        String title = fTitle.getText().toString().trim();
        if (title.isEmpty()) { toast("Dai un nome alla carta"); return; }
        try {
            JSONObject c = editingIndex >= 0 ? cards.getJSONObject(editingIndex) : new JSONObject();
            if (editingIndex < 0) {
                c.put("id", UUID.randomUUID().toString());
                c.put("created", System.currentTimeMillis());
            }
            c.put("type", TYPE_VALUES[fType.getSelectedItemPosition()]);
            c.put("title", title);
            c.put("holder", fHolder.getText().toString().trim());
            c.put("number", fNumber.getText().toString().trim());
            c.put("expiry", fExpiry.getText().toString().trim());
            c.put("notes", fNotes.getText().toString().trim());
            c.put("barcodeValue", fBarcode.getText().toString().trim());
            c.put("barcodeFormat", FORMAT_VALUES[fFormat.getSelectedItemPosition()]);
            c.put("frontPhoto", photoFront);
            c.put("backPhoto", photoBack);
            c.put("color", String.format("#%06X", editColor & 0xFFFFFF));
            if (editingIndex < 0) cards.put(c);
            final int idx = editingIndex >= 0 ? editingIndex : cards.length() - 1;
            save(() -> { editingIndex = -1; toast("Carta salvata ✓"); showList(); });
        } catch (Exception e) {
            toast("Salvataggio fallito");
        }
    }

    // ---------- OCR locale da fotocamera / foto ----------
    private void startOcrCamera() { startOcrCameraReq(REQ_OCR_CAMERA); }

    private void startOcrCameraReq(int request) {
        try {
            File f = PhotoProvider.ocrFile(this);
            if (f.exists()) f.delete();
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.ocrUri());
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            externalFlow = true;
            startActivityForResult(i, request);
        } catch (Exception e) {
            externalFlow = false;
            toast("Fotocamera non disponibile: scegli una foto");
            startOcrPickReq(request == REQ_GUIDED_FRONT_CAM
                    ? REQ_GUIDED_FRONT_PICK
                    : request == REQ_GUIDED_BACK_CAM
                    ? REQ_GUIDED_BACK_PICK : REQ_OCR_PICK);
        }
    }

    private void startOcrPick() { startOcrPickReq(REQ_OCR_PICK); }

    private void startOcrPickReq(int request) {
        externalFlow = true;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, request);
    }

    /** Decodifica con campionamento (max ~2000px) e rotazione EXIF. */
    private Bitmap decodeForOcr(Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2600) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            int max = Math.max(bmp.getWidth(), bmp.getHeight());
            if (max > 2600) {
                float scale = 2600f / max;
                bmp = Bitmap.createScaledBitmap(bmp,
                        Math.round(bmp.getWidth() * scale),
                        Math.round(bmp.getHeight() * scale), true);
            }
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                int orientation = new ExifInterface(in).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                int degrees = orientation == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                        : orientation == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                        : orientation == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
                if (degrees != 0) {
                    Matrix m = new Matrix();
                    m.postRotate(degrees);
                    bmp = Bitmap.createBitmap(bmp, 0, 0,
                            bmp.getWidth(), bmp.getHeight(), m, true);
                }
            } catch (Exception ignored) {}
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    /** Copia i dati lingua dagli assets nella cartella privata (una volta). */
    private File ensureTessdata() throws Exception {
        File dir = new File(getFilesDir(), "tessdata");
        if (!dir.exists()) dir.mkdirs();
        for (String lang : new String[]{"ita", "eng"}) {
            File out = new File(dir, lang + ".traineddata");
            long assetSize;
            try (InputStream in = getAssets().open("tessdata/" + lang + ".traineddata")) {
                assetSize = in.available();
                if (out.exists() && out.length() == assetSize) continue;
                try (OutputStream os = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
            }
        }
        return getFilesDir();
    }

    /** Variante OCR: scala, grigi+contrasto (inversione se scura),
     *  soglia forte o rotazione. Tutto sul telefono. */
    private Bitmap ocrVariant(Bitmap src, int mode, int rotate) {
        Bitmap bmp = src;
        int max = Math.max(bmp.getWidth(), bmp.getHeight());
        float scale = Math.min(2f, 2600f / Math.max(1, max));
        if (scale != 1f) {
            bmp = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, Math.round(bmp.getWidth() * scale)),
                    Math.max(1, Math.round(bmp.getHeight() * scale)), true);
        }
        if (rotate != 0) {
            Matrix m = new Matrix(); m.postRotate(rotate);
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(),
                    bmp.getHeight(), m, true);
        }
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        int min = 255, maxG = 0;
        int[] gray = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int g = (int) (Color.red(c) * 0.299 + Color.green(c) * 0.587
                    + Color.blue(c) * 0.114);
            gray[i] = g; min = Math.min(min, g); maxG = Math.max(maxG, g);
        }
        int range = Math.max(1, maxG - min);
        boolean invert = (min + maxG) / 2 < 110;
        for (int i = 0; i < px.length; i++) {
            int g = (gray[i] - min) * 255 / range;
            if (invert) g = 255 - g;
            if (mode == 1) g = g > 165 ? 255 : 0;
            px[i] = Color.rgb(g, g, g);
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private void runOcr(Bitmap bmp, String photoDataUrl) { runOcrSide(bmp, photoDataUrl, 0); }

    /** side: 0 = singolo lato, 1 = fronte guidato, 2 = retro guidato. */
    private void runOcrSide(Bitmap bmp, String photoDataUrl, int side) {
        if (bmp == null) { toast("Foto non leggibile: riprova o compila a mano"); return; }
        // l'OCR può durare più dell'auto-blocco: l'utente è presente
        handler.removeCallbacks(autoLock);
        handler.postDelayed(autoLock, 180_000);
        AlertDialog progress = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Leggo la carta…")
                .setMessage("OCR locale sul telefono (italiano+inglese), "
                        + "nessun dato viene inviato a server. "
                        + "La prima volta può metterci qualche secondo in più.")
                .setCancelable(false)
                .show();
        final String typeHint = side == 2 && guidedFrontParsed != null
                && !guidedFrontParsed.getOrDefault("type", "").isEmpty()
                ? guidedFrontParsed.get("type")
                : fType != null
                ? TYPE_VALUES[fType.getSelectedItemPosition()] : "";
        io.execute(() -> {
            String rawText = "";
            final java.util.Map<String, String>[] combinedBox = new java.util.Map[1];
            int confidence = 0;
            String barcodeValue = "", barcodeFormat = "";
            try {
                // barcode/QR dalla stessa foto
                try {
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    int[] pixels = new int[w * h];
                    bmp.getPixels(pixels, 0, w, 0, 0, w, h);
                    MultiFormatReader reader = new MultiFormatReader();
                    Map<DecodeHintType, Object> hints =
                            new java.util.EnumMap<>(DecodeHintType.class);
                    hints.put(DecodeHintType.POSSIBLE_FORMATS, java.util.Arrays.asList(
                            BarcodeFormat.CODE_128, BarcodeFormat.EAN_13,
                            BarcodeFormat.QR_CODE, BarcodeFormat.CODE_39));
                    hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
                    reader.setHints(hints);
                    Result r = reader.decodeWithState(new BinaryBitmap(
                            new HybridBinarizer(new RGBLuminanceSource(w, h, pixels))));
                    barcodeValue = r.getText();
                    barcodeFormat = r.getBarcodeFormat().name();
                } catch (Exception ignored) {}
                File dataPath = ensureTessdata();
                TessBaseAPI api = new TessBaseAPI();
                try {
                    if (api.init(dataPath.getAbsolutePath(), "ita+eng",
                            TessBaseAPI.OEM_LSTM_ONLY)) {
                        // multi-pass locale: contrasto, soglia, rotazioni;
                        // le letture votano campo per campo (combinePasses)
                        java.util.List<java.util.Map<String, String>> passes =
                                new java.util.ArrayList<>();
                        int[][] variants = {{0, 0}, {1, 0}, {0, 90}, {0, 270}};
                        int bestScore = -1;
                        for (int vi = 0; vi < variants.length; vi++) {
                            if (vi == 1 && bestScore >= 132) break;
                            if (vi >= 2 && bestScore >= 110) break;
                            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
                            api.setImage(ocrVariant(bmp, variants[vi][0],
                                    variants[vi][1]));
                            String t = api.getUTF8Text();
                            int c = api.meanConfidence();
                            java.util.Map<String, String> p = OcrParse.parse(
                                    t == null ? "" : t, typeHint, barcodeValue);
                            int found = 0;
                            for (String k : OcrParse.ALL_KEYS)
                                if (!p.getOrDefault(k, "").isEmpty()) found++;
                            int score = found * 12 + c;
                            passes.add(p);
                            if (score > bestScore) {
                                bestScore = score;
                                rawText = t == null ? "" : t;
                                confidence = c;
                            }
                        }
                        combinedBox[0] = OcrParse.combinePasses(passes);
                    }
                } finally {
                    api.recycle();
                }
            } catch (Exception ignored) {}
            final String fRaw = rawText == null ? "" : rawText;
            final int fConf = confidence;
            final String fBarcode = barcodeValue, fFormat = barcodeFormat;
            runOnUiThread(() -> {
                progress.dismiss();
                if (cards == null) return; // bloccato nel frattempo
                armAutoLock();
                java.util.Map<String, String> parsed = combinedBox[0] != null
                        ? combinedBox[0]
                        : OcrParse.parse(fRaw, typeHint, fBarcode);
                if (!fBarcode.isEmpty()) {
                    // codice letto dalla foto: affidabilità massima; se l'OCR
                    // ne aveva trovato un altro, resta come altro codice
                    String ocrBarcode = parsed.getOrDefault("barcodeValue", "");
                    if (!ocrBarcode.isEmpty() && !ocrBarcode.equals(fBarcode)) {
                        parsed.put("barcodeOther", ocrBarcode);
                        parsed.put("conf.barcodeOther",
                                String.valueOf(OcrParse.confOf(parsed, "barcodeValue")));
                    }
                    parsed.put("barcodeValue", fBarcode);
                    parsed.put("conf.barcodeValue", "99");
                    parsed.put("barcodeFormat", fFormat);
                    parsed.put("notes", OcrParse.buildNotes(parsed));
                }
                if (side == 1) {
                    guidedFrontParsed = parsed;
                    guidedFrontPhoto = photoDataUrl == null ? "" : photoDataUrl;
                    guidedFrontRaw = fRaw;
                    guidedFrontConf = fConf;
                    promptGuidedBack(parsed);
                } else if (side == 2 && guidedFrontParsed != null) {
                    java.util.Map<String, String> merged =
                            OcrParse.merge(guidedFrontParsed, parsed);
                    String rawBoth = "--- FRONTE ---\n"
                            + OcrParse.scrubSensitive(guidedFrontRaw.trim())
                            + "\n\n--- RETRO ---\n"
                            + OcrParse.scrubSensitive(fRaw.trim());
                    int confBoth = guidedFrontConf > 0 && fConf > 0
                            ? (guidedFrontConf + fConf) / 2
                            : Math.max(guidedFrontConf, fConf);
                    String frontPhoto = guidedFrontPhoto;
                    guidedFrontParsed = null;
                    guidedFrontPhoto = "";
                    guidedFrontRaw = "";
                    showOcrPreview(merged, rawBoth, confBoth,
                            merged.getOrDefault("barcodeFormat", ""),
                            frontPhoto, photoDataUrl);
                } else {
                    showOcrPreview(parsed, fRaw, fConf, fFormat, photoDataUrl, null);
                }
            });
        });
    }

    private void promptGuidedBack(java.util.Map<String, String> frontParsed) {
        int found = 0;
        for (String k : OcrParse.ALL_KEYS) {
            if (!frontParsed.getOrDefault(k, "").isEmpty()) found++;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Fronte letto ✓")
                .setMessage("Ho riconosciuto " + found + " campi dal fronte. "
                        + "Ora gira la carta e scatta il retro: leggo anche "
                        + "codice a barre/QR, residenza, MRZ, IBAN e categorie, "
                        + "poi unisco tutto. Copri il CVV: non viene mai letto.")
                .setPositiveButton("📸 Scatta il retro",
                        (d, w) -> startOcrCameraReq(REQ_GUIDED_BACK_CAM))
                .setNeutralButton("🖼 Foto retro",
                        (d, w) -> startOcrPickReq(REQ_GUIDED_BACK_PICK))
                .setNegativeButton("Salta retro", (d, w) -> {
                    java.util.Map<String, String> fp = guidedFrontParsed;
                    String photo = guidedFrontPhoto, raw = guidedFrontRaw;
                    int conf = guidedFrontConf;
                    guidedFrontParsed = null;
                    guidedFrontPhoto = "";
                    guidedFrontRaw = "";
                    if (fp != null) {
                        showOcrPreview(fp, raw, conf,
                                fp.getOrDefault("barcodeFormat", ""), photo, null);
                    }
                })
                .setCancelable(false)
                .show();
    }

    private void showOcrPreview(java.util.Map<String, String> parsed, String rawText,
                                int confidence, String barcodeFormat,
                                String frontDataUrl, String backDataUrl) {
        StringBuilder sb = new StringBuilder();
        String recognizedType = parsed.getOrDefault("type", "");
        if (!recognizedType.isEmpty()) {
            sb.append("🔎 Tipo riconosciuto: ").append(typeLabel(recognizedType));
            int tc = OcrParse.confOf(parsed, "type");
            if (tc > 0) sb.append(" (").append(tc).append("%)");
            String why = parsed.getOrDefault("_typeReasons", "");
            if (!why.isEmpty()) sb.append("\nPerché: ").append(why);
            sb.append("\nSe è sbagliato, correggilo nel modulo prima di salvare.\n\n");
        }
        boolean any = false;
        for (String k : OcrParse.ALL_KEYS) {
            String v = parsed.get(k);
            if (v == null || v.isEmpty()) continue;
            any = true;
            int c = OcrParse.confOf(parsed, k);
            sb.append(OcrParse.label(k)).append(": ")
                    .append(k.equals("type") ? typeLabel(v) : v);
            if (c > 0) sb.append("  (").append(c).append("%)");
            sb.append("\n");
        }
        String conflicts = parsed.getOrDefault("_conflicts", "");
        if (!conflicts.isEmpty()) {
            sb.append("\n⚠ Differenze fronte/retro (controlla):\n")
                    .append(conflicts).append("\n");
        }
        if (!any) {
            sb.append("Nessun campo riconosciuto.\n"
                    + "Riprova con foto più dritta e luminosa, oppure compila a mano.\n");
        }
        if (confidence > 0) {
            sb.append("\nAffidabilità lettura circa ").append(confidence)
                    .append("%: controlla comunque ogni campo.\n");
        }
        sb.append("\n--- Testo letto (CVV rimosso) ---\n")
                .append(OcrParse.scrubSensitive(rawText.trim()));
        LinearLayout box = column(16);
        TextView tv = text(sb.toString(), 15, TEXT, false);
        box.addView(tv);
        CheckBox usePhoto = new CheckBox(this);
        usePhoto.setText("Salva foto fronte nel vault");
        usePhoto.setChecked(frontDataUrl != null && !frontDataUrl.isEmpty());
        usePhoto.setEnabled(frontDataUrl != null && !frontDataUrl.isEmpty());
        box.addView(usePhoto);
        CheckBox useBackPhoto = new CheckBox(this);
        useBackPhoto.setText("Salva foto retro nel vault (copri il CVV)");
        useBackPhoto.setChecked(backDataUrl != null && !backDataUrl.isEmpty());
        useBackPhoto.setEnabled(backDataUrl != null && !backDataUrl.isEmpty());
        box.addView(useBackPhoto);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Anteprima dati letti")
                .setView(scroll)
                .setPositiveButton("Usa questi dati", (d, w) ->
                        applyOcr(parsed, barcodeFormat,
                                usePhoto.isChecked() ? frontDataUrl : null,
                                useBackPhoto.isChecked() ? backDataUrl : null))
                .setNegativeButton("Scarta", null)
                .show();
    }

    private void applyOcr(java.util.Map<String, String> parsed, String barcodeFormat,
                          String frontDataUrl, String backDataUrl) {
        if (fType == null) return;
        String type = parsed.get("type");
        int ti = indexOf(TYPE_VALUES, type);
        if (ti >= 0) fType.setSelection(ti);
        if (!parsed.get("title").isEmpty() && fTitle.getText().toString().trim().isEmpty()) {
            fTitle.setText(parsed.get("title"));
        }
        if (!parsed.get("holder").isEmpty()) fHolder.setText(parsed.get("holder"));
        if (!parsed.get("number").isEmpty()) fNumber.setText(parsed.get("number"));
        if (!parsed.get("expiry").isEmpty()) fExpiry.setText(parsed.get("expiry"));
        if (!parsed.get("barcodeValue").isEmpty()) {
            fBarcode.setText(parsed.get("barcodeValue"));
            int fi = indexOf(FORMAT_VALUES, barcodeFormat);
            fFormat.setSelection(fi >= 0 ? fi : 0);
        }
        if (!parsed.get("notes").isEmpty()) {
            String cur = fNotes.getText().toString().trim();
            fNotes.setText(cur.isEmpty() ? parsed.get("notes")
                    : cur + "\n" + parsed.get("notes"));
        }
        if (frontDataUrl != null && !frontDataUrl.isEmpty()) {
            photoFront = frontDataUrl;
            Bitmap bmp = decodeDataUrl(photoFront);
            if (bmp != null && imgFront != null) imgFront.setImageBitmap(bmp);
        }
        if (backDataUrl != null && !backDataUrl.isEmpty()) {
            photoBack = backDataUrl;
            Bitmap bmp = decodeDataUrl(photoBack);
            if (bmp != null && imgBack != null) imgBack.setImageBitmap(bmp);
        }
        toast("Modulo compilato da fronte/retro: controlla e correggi prima di salvare");
    }

    // ---------- foto / scansione / export / import ----------
    private void pickPhoto(int request) {
        externalFlow = true;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, request);
    }

    private void startExport() {
        externalFlow = true;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "nexicarte-vault.json");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_EXPORT);
    }

    private void startImport() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Importare un vault?")
                .setMessage("Il portafoglio attuale verrà sostituito da quello importato. "
                        + "Servirà la password di quel vault per sbloccarlo.")
                .setPositiveButton("Scegli file…", (d, w) -> {
                    externalFlow = true;
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.setType("*/*");
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(i, REQ_IMPORT);
                })
                .setNegativeButton("Annulla", null)
                .show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        externalFlow = false;
        if (cards != null) armAutoLock();
        if (request == REQ_OCR_CAMERA || request == REQ_GUIDED_FRONT_CAM
                || request == REQ_GUIDED_BACK_CAM) {
            // la fotocamera di sistema può non restituire data: la foto è nel file
            File f = PhotoProvider.ocrFile(this);
            if (result == RESULT_OK && f.exists() && f.length() > 0) {
                Uri uri = PhotoProvider.ocrUri();
                Bitmap bmp = decodeForOcr(uri);
                String photo = photoToDataUrl(uri);
                f.delete();
                int side = request == REQ_GUIDED_FRONT_CAM ? 1
                        : request == REQ_GUIDED_BACK_CAM ? 2 : 0;
                runOcrSide(bmp, photo, side);
            } else {
                if (f.exists()) f.delete();
                if (request == REQ_GUIDED_BACK_CAM && guidedFrontParsed != null) {
                    // retro annullato: usa almeno il fronte già letto
                    promptGuidedBack(guidedFrontParsed);
                } else {
                    toast("Foto annullata: compila a mano o riprova");
                }
            }
            return;
        }
        if (result != RESULT_OK || data == null) return;
        try {
            if (request == REQ_OCR_PICK || request == REQ_GUIDED_FRONT_PICK
                    || request == REQ_GUIDED_BACK_PICK) {
                Uri uri = data.getData();
                if (uri == null) return;
                int side = request == REQ_GUIDED_FRONT_PICK ? 1
                        : request == REQ_GUIDED_BACK_PICK ? 2 : 0;
                runOcrSide(decodeForOcr(uri), photoToDataUrl(uri), side);
            } else if (request == REQ_SCAN) {
                String value = data.getStringExtra("value");
                String format = data.getStringExtra("format");
                if (value != null && fBarcode != null) {
                    fBarcode.setText(value);
                    java.util.Map<String, String> det =
                            OcrParse.detectType("", value, "");
                    int dti = indexOf(TYPE_VALUES, det.get("type"));
                    if (dti >= 0 && Integer.parseInt(det.get("conf")) >= 70
                            && fType != null) {
                        fType.setSelection(dti);
                        if (fTitle != null
                                && fTitle.getText().toString().trim().isEmpty()
                                && det.get("type").equals("health")) {
                            fTitle.setText("Carta sanitaria");
                        }
                        toast("Tipo riconosciuto: " + typeLabel(det.get("type"))
                                + " (" + det.get("conf") + "%)");
                    }
                    int fi = indexOf(FORMAT_VALUES, format);
                    if (fi >= 0 && fFormat != null) fFormat.setSelection(fi);
                    toast("Codice letto: " + value);
                }
            } else if (request == REQ_PHOTO_FRONT || request == REQ_PHOTO_BACK) {
                Uri uri = data.getData();
                if (uri == null) return;
                String dataUrl = photoToDataUrl(uri);
                if (dataUrl == null) { toast("Foto non leggibile"); return; }
                Bitmap bmp = decodeDataUrl(dataUrl);
                if (request == REQ_PHOTO_FRONT) {
                    photoFront = dataUrl;
                    if (imgFront != null) imgFront.setImageBitmap(bmp);
                } else {
                    photoBack = dataUrl;
                    if (imgBack != null) imgBack.setImageBitmap(bmp);
                }
            } else if (request == REQ_EXPORT) {
                Uri uri = data.getData();
                if (uri == null) return;
                byte[] bytes = Files.readAllBytes(vaultFile.toPath());
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(bytes);
                }
                toast("Vault cifrato esportato");
            } else if (request == REQ_IMPORT) {
                Uri uri = data.getData();
                if (uri == null) return;
                String content;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    content = new String(readAll(in), StandardCharsets.UTF_8);
                }
                if (!Vault.looksLikeVault(content)) {
                    toast("Questo file non è un vault NexiCarte");
                    return;
                }
                Files.write(vaultFile.toPath(), content.getBytes(StandardCharsets.UTF_8));
                disableBiometric();
                toast("Vault importato: sbloccalo con la sua password");
                lock();
            }
        } catch (Exception e) {
            toast("Operazione fallita");
        }
    }

    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 64 * 1024 * 1024) throw new Exception("file troppo grande");
        }
        return out.toByteArray();
    }

    /** Ridimensiona a max 1200px, JPEG qualità 80, data URL. */
    private String photoToDataUrl(Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1200) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            int max = Math.max(bmp.getWidth(), bmp.getHeight());
            if (max > 1200) {
                float scale = 1200f / max;
                bmp = Bitmap.createScaledBitmap(bmp,
                        Math.round(bmp.getWidth() * scale),
                        Math.round(bmp.getHeight() * scale), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out);
            return "data:image/jpeg;base64,"
                    + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap decodeDataUrl(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) return null;
        try {
            int comma = dataUrl.indexOf(',');
            String b64 = comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl;
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 900) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- biometria ----------
    private SharedPreferences prefs() { return getSharedPreferences("nexicarte", MODE_PRIVATE); }
    private boolean biometricEnabled() { return prefs().contains("bio_ct"); }

    private boolean biometricAvailable() {
        if (Build.VERSION.SDK_INT < 28) return false;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                BiometricManager bm = (BiometricManager) getSystemService(BIOMETRIC_SERVICE);
                return bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
            }
            return getPackageManager().hasSystemFeature("android.hardware.fingerprint");
        } catch (Exception e) {
            return false;
        }
    }

    private SecretKey bioKey(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (create) {
            if (ks.containsAlias(BIO_ALIAS)) ks.deleteEntry(BIO_ALIAS);
            KeyGenerator gen = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(BIO_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true)
                    .build());
            return gen.generateKey();
        }
        return (SecretKey) ks.getKey(BIO_ALIAS, null);
    }

    private void enableBiometric() {
        if (password == null) return;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, bioKey(true));
            promptBiometric(cipher, "Attiva sblocco biometrico",
                    "Conferma con impronta o volto per proteggere la password", () -> {
                        try {
                            byte[] ct = cipher.doFinal(new String(password)
                                    .getBytes(StandardCharsets.UTF_8));
                            prefs().edit()
                                    .putString("bio_ct", Base64.encodeToString(ct, Base64.NO_WRAP))
                                    .putString("bio_iv", Base64.encodeToString(
                                            cipher.getIV(), Base64.NO_WRAP))
                                    .apply();
                            toast("Sblocco biometrico attivo");
                            showList();
                        } catch (Exception e) {
                            toast("Attivazione biometria fallita");
                        }
                    });
        } catch (Exception e) {
            toast("Biometria non disponibile su questo telefono");
        }
    }

    private void unlockWithBiometric() {
        if (!biometricEnabled() || !biometricAvailable() || biometricShowing) return;
        try {
            byte[] iv = Base64.decode(prefs().getString("bio_iv", ""), Base64.DEFAULT);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, bioKey(false), new GCMParameterSpec(128, iv));
            promptBiometric(cipher, "Sblocca NexiCarte",
                    "Usa impronta o volto, oppure annulla e scrivi la password", () -> {
                        try {
                            byte[] ct = Base64.decode(
                                    prefs().getString("bio_ct", ""), Base64.DEFAULT);
                            String pw = new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
                            unlock(pw.toCharArray());
                        } catch (Exception e) {
                            toast("Sblocco biometrico fallito: usa la password");
                        }
                    });
        } catch (Exception e) {
            // chiave invalidata (nuova impronta registrata) o biometria assente
            disableBiometric();
            toast("Biometria da riattivare: sblocca con la password");
            showLock(false);
        }
    }

    private void promptBiometric(Cipher cipher, String title, String subtitle, Runnable onOk) {
        if (Build.VERSION.SDK_INT < 28) { toast("Biometria non supportata"); return; }
        biometricShowing = true;
        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Annulla", getMainExecutor(),
                        (dialog, which) -> biometricShowing = false)
                .build();
        prompt.authenticate(new BiometricPrompt.CryptoObject(cipher),
                new CancellationSignal(), getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(
                            BiometricPrompt.AuthenticationResult result) {
                        biometricShowing = false;
                        onOk.run();
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence msg) {
                        biometricShowing = false;
                        if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                && code != 13 /* pulsante negativo */) {
                            toast("Biometria: " + msg);
                        }
                    }
                });
    }

    /** Prompt biometrico di conferma (senza CryptoObject): per reveal/uscita. */
    private void promptBiometricAny(String title, String subtitle, Runnable onOk) {
        if (Build.VERSION.SDK_INT < 28) { toast("Biometria non supportata"); return; }
        biometricShowing = true;
        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Annulla", getMainExecutor(),
                        (dialog, which) -> biometricShowing = false)
                .build();
        prompt.authenticate(new CancellationSignal(), getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(
                            BiometricPrompt.AuthenticationResult result) {
                        biometricShowing = false;
                        onOk.run();
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence msg) {
                        biometricShowing = false;
                        if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                && code != 13) {
                            toast("Biometria: " + msg);
                        }
                    }
                });
    }

    private void disableBiometric() {
        prefs().edit().remove("bio_ct").remove("bio_iv").apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(BIO_ALIAS)) ks.deleteEntry(BIO_ALIAS);
        } catch (Exception ignored) {}
    }

    // ---------- formattazione ----------
    private String maskNumber(String number) {
        String digits = number == null ? "" : number.replaceAll("[^0-9A-Za-z]", "");
        if (digits.length() <= 4) return digits.isEmpty() ? "••••" : "•••• " + digits;
        return "•••• •••• •••• " + digits.substring(digits.length() - 4);
    }

    private String groupNumber(String number) {
        String d = number == null ? "" : number.replaceAll("\\s+", "");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length(); i++) {
            if (i > 0 && i % 4 == 0) sb.append(' ');
            sb.append(d.charAt(i));
        }
        return sb.toString();
    }

    private String normalizedType(String type) {
        for (String known : TYPE_VALUES) if (known.equals(type)) return type;
        return "other";
    }

    private boolean typeIn(String type, String[] types) {
        String normalized = normalizedType(type);
        for (String candidate : types) if (candidate.equals(normalized)) return true;
        return false;
    }

    private boolean isPayableType(String type) {
        return "payment".equals(type) || "credit".equals(type) || "debit".equals(type);
    }

    private String typeLabel(String type) {
        if ("identity".equals(type)) return "🪪 Identità";
        if ("health".equals(type)) return "🏥 Sanitaria";
        if ("license".equals(type)) return "🚗 Patente";
        if ("credit".equals(type)) return "💳 Credito";
        if ("debit".equals(type)) return "🏦 Debito";
        if ("payment".equals(type)) return "💳 Credito/Debito";
        if ("gift".equals(type)) return "🎁 Gift card";
        return "✦ Altre";
    }

    private int indexOf(String[] arr, String value) {
        for (int i = 0; i < arr.length; i++) if (arr[i].equals(value)) return i;
        return -1;
    }

    private int parseColor(String hex, int fallback) {
        try { return Color.parseColor(hex); } catch (Exception e) { return fallback; }
    }

    private int darken(int color) {
        return Color.rgb((int) (Color.red(color) * 0.55f),
                (int) (Color.green(color) * 0.55f),
                (int) (Color.blue(color) * 0.55f));
    }
}
