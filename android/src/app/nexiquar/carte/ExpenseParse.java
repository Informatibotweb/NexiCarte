package app.nexiquar.carte;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parser locale (nessun cloud) delle notifiche di pagamento banca/Wallet.
 *  Google Wallet non fornisce l'importo via API a NexiCarte: l'unica via
 *  reale è leggere, solo con permesso esplicito dell'utente, il testo della
 *  notifica che banca/Wallet mostrano già sul telefono. Classe pura, testabile. */
public final class ExpenseParse {
    public static final String[] CATEGORIES = {
            "Alimentari", "Ristoranti", "Trasporti", "Casa", "Salute",
            "Shopping", "Svago", "Bollette", "Altro"};

    public static final class Result {
        public long amountCents;
        public String merchant = "";
        public String category = "Altro";
        public String last4 = "";
        public String source = "";
        public int confidence;
    }

    private static final Pattern AMOUNT_EUR = Pattern.compile(
            "(?:€|EUR|euro)\\s*([0-9]{1,3}(?:[.,\\s][0-9]{3})*(?:[.,][0-9]{2})|[0-9]+(?:[.,][0-9]{2})?)"
                    + "|([0-9]{1,3}(?:[.,\\s][0-9]{3})*(?:[.,][0-9]{2})|[0-9]+[.,][0-9]{2})\\s*(?:€|EUR|euro)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST4 = Pattern.compile(
            "(?:\\*{2,}|•{2,}|\\.\\.{2,}|finale|termina(?:nte)?(?:\\s+con)?|carta)\\s*[*•.\\s]*(\\d{4})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final String[] PAY_WORDS = {
            "pagato", "pagamento", "acquisto", "spesa", "addebito", "addebitato",
            "contactless", "pos", "transazione", "prelievo", "hai speso", "speso",
            "payment", "purchase", "paid", "charged"};
    private static final String[] EXCLUDE = {
            "otp", "codice di verifica", "codice segreto", "non condividere",
            "accredito", "ricevuto", "bonifico in entrata", "stipendio",
            "saldo disponibile", "saldo contabile", "promemoria", "scadenza rata",
            "tentativo", "rifiutato", "declinato", "annullato", "rimborso"};

    private ExpenseParse() {}

    static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ITALIAN);
        return n.replace('\u00a0', ' ').trim();
    }

    /** Centesimi da importo italiano "1.234,56" / "12,34" / "12.34". -1 se invalido. */
    public static long amountToCents(String raw) {
        if (raw == null) return -1;
        String s = raw.replaceAll("[^0-9.,]", "").trim();
        if (s.isEmpty()) return -1;
        try {
            if (s.contains(",") && s.contains(".")) {
                // ultimo separatore = decimali
                if (s.lastIndexOf(',') > s.lastIndexOf('.')) {
                    s = s.replace(".", "").replace(',', '.');
                } else {
                    s = s.replace(",", "");
                }
            } else if (s.contains(",")) {
                String[] p = s.split(",");
                if (p.length == 2 && p[1].length() == 2) s = p[0].replace(".", "") + "." + p[1];
                else s = s.replace(",", "");
            } else if (s.contains(".")) {
                String[] p = s.split("\\.");
                if (!(p.length == 2 && p[1].length() == 2)) s = s.replace(".", "");
            }
            double v = Double.parseDouble(s);
            if (v <= 0 || v > 100000) return -1;
            return Math.round(v * 100.0);
        } catch (Exception e) {
            return -1;
        }
    }

    public static String categoryFor(String merchantAndText) {
        String t = norm(merchantAndText);
        if (containsAny(t, "esselunga", "conad", "coop", "lidl", "eurospin", "carrefour",
                "pam", "despar", "supermercato", "alimentari", "md ", "aldi", "penny")) return "Alimentari";
        if (containsAny(t, "ristorante", "pizzeria", "bar ", "caffe", "mcdonald", "burger",
                "sushi", "trattoria", "osteria", "gelateria", "kfc", "dominos")) return "Ristoranti";
        if (containsAny(t, "trenitalia", "italo", "atm", "bus", "metro", "benzina", "eni ",
                "q8", "tamoil", "autostrada", "telepass", "parcheggio", "taxi", "uber")) return "Trasporti";
        if (containsAny(t, "farmacia", "medico", "dentista", "ospedale", "clinica", "salute")) return "Salute";
        if (containsAny(t, "enel", "a2a", "hera", "iren", "vodafone", "tim ", "windtre",
                "iliad", "fastweb", "bolletta", "luce", "gas", "acqua")) return "Bollette";
        if (containsAny(t, "ikea", "leroy", "brico", "casa", "arredo", "ferramenta")) return "Casa";
        if (containsAny(t, "cinema", "teatro", "netflix", "spotify", "steam", "playstation",
                "xbox", "concerto", "museo")) return "Svago";
        if (containsAny(t, "amazon", "ebay", "zalando", "mediaworld", "unieuro", "zara",
                "h&m", "decathlon", "negozio", "store", "shop")) return "Shopping";
        return "Altro";
    }

    private static boolean containsAny(String t, String... needles) {
        for (String n : needles) if (t.contains(n)) return true;
        return false;
    }

    private static String cleanMerchant(String s) {
        if (s == null) return "";
        String m = s.replaceAll("\\s+", " ").trim();
        m = m.replaceAll("(?i)\\s+(con|tramite|via)\\s+(carta|visa|mastercard|maestro|bancomat)\\b.*$", "")
                .replaceAll("\\s*[*•]{2,}.*$", "").trim();
        m = m.replaceAll("(?i)\\b(pos|contactless|pagamento|acquisto|transazione)\\b", " ")
                .replaceAll("\\s+", " ").trim();
        m = m.replaceAll("^[\\-–—:·|]+|[\\-–—:·|.,]+$", "").trim();
        if (m.length() > 60) m = m.substring(0, 60).trim();
        String low = norm(m);
        if (low.isEmpty() || low.matches(".*(visa|mastercard|maestro|bancomat|carta|wallet).*")
                && m.length() < 22) return "";
        return m;
    }

    /** null se la notifica non sembra un pagamento riuscito. */
    public static Result parse(String pkg, String title, String text) {
        if (pkg != null && pkg.equals("app.nexiquar.carte")) return null;
        String all = ((title == null ? "" : title) + "\n" + (text == null ? "" : text)).trim();
        if (all.isEmpty()) return null;
        String low = norm(all);
        for (String bad : EXCLUDE) if (low.contains(bad)) return null;

        Matcher am = AMOUNT_EUR.matcher(all);
        long cents = -1;
        int amountEnd = -1;
        while (am.find()) {
            String g = am.group(1) != null ? am.group(1) : am.group(2);
            long c = amountToCents(g);
            if (c > 0) { cents = c; amountEnd = am.end(); break; }
        }
        if (cents <= 0) return null;

        boolean wallet = pkg != null && (pkg.contains("walletnfcrel")
                || pkg.contains("google.android.apps.wallet"));
        boolean payWord = false;
        for (String w : PAY_WORDS) if (low.contains(w)) { payWord = true; break; }
        if (!wallet && !payWord) return null;

        Result r = new Result();
        r.amountCents = cents;
        r.source = wallet ? "Google Wallet" : "Notifica banca";
        r.confidence = wallet ? 80 : 70;
        if (payWord) r.confidence += 10;

        Matcher l4 = LAST4.matcher(all);
        if (l4.find()) { r.last4 = l4.group(1); r.confidence += 5; }

        // Negozio: pattern espliciti banca, poi titolo Wallet, poi testo dopo importo.
        String merchant = "";
        String[] pats = {
                "(?i)(?:presso|esercente|negozio|merchant)[:\\s]+([^\\n€]{2,60})",
                "(?i)(?:pagamento|acquisto|spesa|addebito)(?:\\s+pos|\\s+contactless)?\\s+(?:di\\s+)?(?:€|EUR)?\\s*[0-9.,]+\\s*(?:€|EUR)?\\s+(?:presso|da|a|per)\\s+([^\\n]{2,60})",
                "(?i)(?:da|a)\\s+([A-ZÀ-Þ][^\\n€]{2,50}?)(?:\\s+con\\s+(?:carta|visa|mastercard|maestro|bancomat)|\\s*[-–—·|]|$)"};
        for (String p : pats) {
            Matcher m = Pattern.compile(p).matcher(all);
            if (m.find()) {
                merchant = cleanMerchant(m.group(1));
                if (!merchant.isEmpty()) break;
            }
        }
        if (merchant.isEmpty() && title != null) {
            String t = cleanMerchant(title);
            String tl = norm(t);
            if (!t.isEmpty() && !containsAny(tl, "pagamento", "acquisto", "wallet",
                    "banca", "notifica", "transazione", "addebito")) merchant = t;
        }
        if (merchant.isEmpty() && amountEnd >= 0 && amountEnd < all.length()) {
            String tail = all.substring(amountEnd).replaceAll("(?i)^\\s*(con|tramite|via)\\s+.*$", "")
                    .replaceAll("(?i)^\\s*(presso|da|a)\\s+", "");
            merchant = cleanMerchant(tail.split("\\n")[0]);
        }
        r.merchant = merchant;
        if (!merchant.isEmpty()) r.confidence += 5;
        r.category = categoryFor(merchant + " " + all);
        if (r.confidence > 99) r.confidence = 99;
        return r;
    }
}
