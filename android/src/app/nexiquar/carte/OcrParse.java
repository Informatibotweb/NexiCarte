package app.nexiquar.carte;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Estrazione dati carta da testo OCR (solo locale, nessuna rete).
 * Stessa logica della versione web (web/ocr-parse.js): tenere allineate.
 * La mappa contiene i campi, "conf.&lt;campo&gt;" con l'affidabilità 0-100 e,
 * dopo merge(), "_conflicts" con i conflitti fronte/retro da mostrare.
 * I valori vanno SEMPRE mostrati in anteprima e confermati/modificati
 * dall'utente prima di salvare. Il CVV non viene mai estratto né mostrato.
 */
final class OcrParse {
    private OcrParse() {}

    static final String[] EXTRA_KEYS = {"surname", "name", "fiscalCode",
            "issueDate", "validFrom", "birthDate", "birthPlace", "residence",
            "address", "sex", "height", "eyes", "hair", "nationality",
            "issuer", "categories", "restrictions", "region", "asl", "bank",
            "circuit", "iban", "memberSince", "balance", "barcodeOther"};
    static final String[] ALL_KEYS = {"type", "title", "holder", "number",
            "expiry", "barcodeValue", "surname", "name", "fiscalCode",
            "issueDate", "validFrom", "birthDate", "birthPlace", "residence",
            "address", "sex", "height", "eyes", "hair", "nationality",
            "issuer", "categories", "restrictions", "region", "asl", "bank",
            "circuit", "iban", "memberSince", "balance", "barcodeOther"};

    static String label(String key) {
        switch (key) {
            case "type": return "Tipo";
            case "title": return "Titolo";
            case "holder": return "Intestatario";
            case "surname": return "Cognome";
            case "name": return "Nome";
            case "number": return "Numero";
            case "fiscalCode": return "Codice fiscale";
            case "expiry": return "Scadenza";
            case "issueDate": return "Data di rilascio";
            case "validFrom": return "Valida dal";
            case "birthDate": return "Data di nascita";
            case "birthPlace": return "Luogo di nascita";
            case "residence": return "Residenza";
            case "address": return "Indirizzo";
            case "sex": return "Sesso";
            case "height": return "Statura";
            case "eyes": return "Occhi";
            case "hair": return "Capelli";
            case "nationality": return "Cittadinanza";
            case "issuer": return "Rilasciata da";
            case "categories": return "Categorie";
            case "restrictions": return "Prescrizioni / codici";
            case "region": return "Regione";
            case "asl": return "ASL / distretto";
            case "bank": return "Banca / emittente";
            case "circuit": return "Circuito";
            case "iban": return "IBAN";
            case "memberSince": return "Cliente dal";
            case "balance": return "Saldo gift card";
            case "barcodeValue": return "Codice a barre / QR";
            case "barcodeOther": return "Altro codice (altro lato)";
            case "notes": return "Note";
            default: return key;
        }
    }

    static String clean(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    static String titleCaseName(String s) {
        String lower = clean(s).toLowerCase();
        StringBuilder out = new StringBuilder();
        boolean cap = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (cap && Character.isLetter(c)) {
                out.append(Character.toUpperCase(c));
                cap = false;
            } else {
                out.append(c);
                cap = c == ' ' || c == '\'' || c == '’' || c == '-';
            }
        }
        return out.toString();
    }

    /** AI locale basica: confusioni OCR in parole quasi alfabetiche. */
    static String fuzzyText(String t) {
        if (t == null) return "";
        Matcher m = Pattern.compile("[A-Z0-9À-Þ'’\\-]+").matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tok = m.group();
            int letters = 0, digits = 0;
            for (char c : tok.toCharArray()) {
                if (Character.isLetter(c)) letters++;
                if (Character.isDigit(c)) digits++;
            }
            if (letters > 0 && digits <= letters) {
                tok = tok.replace('0', 'O').replace('1', 'I')
                        .replace('5', 'S').replace('8', 'B');
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(tok));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Lettere->cifre solo in contesto numerico (vicino a cifre). */
    static String digitize(String t) {
        if (t == null) return "";
        char[] a = t.toCharArray();
        for (int i = 0; i < a.length; i++) {
            char c = a[i];
            Character d = null;
            switch (c) {
                case 'O': case 'Q': d = '0'; break;
                case 'I': case 'L': d = '1'; break;
                case 'Z': d = '2'; break;
                case 'S': d = '5'; break;
                case 'G': d = '6'; break;
                case 'B': d = '8'; break;
                default: break;
            }
            if (d == null) continue;
            boolean near = (i > 0 && (Character.isDigit(a[i - 1])
                    || a[i - 1] == ' ' || a[i - 1] == '-' || a[i - 1] == '/'))
                    || (i + 1 < a.length && (Character.isDigit(a[i + 1])
                    || a[i + 1] == ' ' || a[i + 1] == '-' || a[i + 1] == '/'));
            // richiede almeno una cifra vera adiacente (o separatore+cifra)
            boolean digitNear = (i > 0 && Character.isDigit(t.charAt(i - 1)))
                    || (i + 1 < a.length && Character.isDigit(t.charAt(i + 1)));
            if (near && digitNear) a[i] = d;
        }
        return new String(a);
    }

    /** Rimuove CVV/CVC e PIN dal testo: mai estratti, mai mostrati. */
    static String scrubSensitive(String text) {
        if (text == null) return "";
        return text
                .replaceAll("(?i)\\b(CVV2?|CVC2?|CID|SECURITY CODE|CODICE DI SICUREZZA)\\b[^\\d\\n]{0,12}\\d{3,4}\\b",
                        "$1 •••")
                .replaceAll("(?i)\\b(PIN)\\b[^\\d\\n]{0,8}\\d{4,6}\\b", "$1 ••••");
    }

    static boolean luhn(String digits) {
        int sum = 0;
        boolean alt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (d < 0 || d > 9) return false;
            if (alt) { d *= 2; if (d > 9) d -= 9; }
            sum += d;
            alt = !alt;
        }
        return digits.length() >= 13 && sum % 10 == 0;
    }

    static boolean ibanValid(String iban) {
        String s = iban == null ? "" : iban.replaceAll("[^A-Z0-9]", "");
        if (!s.matches("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}")) return false;
        String rearranged = s.substring(4) + s.substring(0, 4);
        int rem = 0;
        for (int i = 0; i < rearranged.length(); i++) {
            char ch = rearranged.charAt(i);
            String v = Character.isDigit(ch) ? String.valueOf(ch)
                    : String.valueOf(ch - 55);
            for (int j = 0; j < v.length(); j++) {
                rem = (rem * 10 + (v.charAt(j) - '0')) % 97;
            }
        }
        return rem == 1;
    }

    private static String formatIban(String s) {
        String raw = s.replaceAll("[^A-Z0-9]", "");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            if (i > 0 && i % 4 == 0) out.append(' ');
            out.append(raw.charAt(i));
        }
        return out.toString();
    }

    /** Corregge i classici errori OCR in un codice fiscale (16 caratteri). */
    static String fixCf(String tok) {
        if (!tok.matches("[A-Z0-9]{16}")) return "";
        boolean[] digitPos = new boolean[16];
        for (int i : new int[]{6, 7, 9, 10, 12, 13, 14}) digitPos[i] = true;
        Map<Character, Character> toDigit = new LinkedHashMap<>();
        toDigit.put('O', '0'); toDigit.put('Q', '0'); toDigit.put('I', '1');
        toDigit.put('L', '1'); toDigit.put('Z', '2'); toDigit.put('S', '5');
        toDigit.put('G', '6'); toDigit.put('B', '8');
        Map<Character, Character> toLetter = new LinkedHashMap<>();
        toLetter.put('0', 'O'); toLetter.put('1', 'I');
        toLetter.put('5', 'S'); toLetter.put('8', 'B');
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            char c = tok.charAt(i);
            if (digitPos[i]) {
                if (!Character.isDigit(c) && toDigit.containsKey(c)) c = toDigit.get(c);
            } else if (!Character.isLetter(c) && toLetter.containsKey(c)) {
                c = toLetter.get(c);
            }
            out.append(c);
        }
        String s = out.toString();
        return s.matches("[A-Z]{6}[0-9]{2}[A-EHLMPRST][0-9]{2}[A-Z][0-9]{3}[A-Z]") ? s : "";
    }

    /** Cifra di controllo ufficiale del codice fiscale. */
    static boolean cfChecksumOk(String cf) {
        if (cf == null || !cf.matches("[A-Z0-9]{16}")) return false;
        int[] oddDigit = {1, 0, 5, 7, 9, 13, 15, 17, 19, 21};
        int[] oddLetter = {1, 0, 5, 7, 9, 13, 15, 17, 19, 21, 2, 4, 18, 20, 11,
                3, 6, 8, 12, 14, 16, 10, 22, 25, 24, 23};
        int sum = 0;
        for (int i = 0; i < 15; i++) {
            char c = cf.charAt(i);
            if (i % 2 == 0) {
                sum += Character.isDigit(c) ? oddDigit[c - '0'] : oddLetter[c - 'A'];
            } else {
                sum += Character.isDigit(c) ? c - '0' : c - 'A';
            }
        }
        return (char) ('A' + (sum % 26)) == cf.charAt(15);
    }

    private static String findCf(String upper) {
        String fallback = "";
        for (String t : upper.replaceAll("[^A-Z0-9]", " ").split("\\s+")) {
            String cf = fixCf(t);
            if (!cf.isEmpty() && cfChecksumOk(cf)) return cf;
            if (!cf.isEmpty() && fallback.isEmpty()) fallback = cf;
        }
        if (fallback.isEmpty()) {
            String stream = upper.replaceAll("[^A-Z0-9]", "");
            for (int i = 0; i + 16 <= stream.length(); i++) {
                String cf = fixCf(stream.substring(i, i + 16));
                if (!cf.isEmpty() && cfChecksumOk(cf)) return cf;
                if (!cf.isEmpty() && fallback.isEmpty()
                        && cf.substring(0, 6).matches("[A-Z]{6}")) fallback = cf;
            }
        }
        return fallback;
    }

    private static final class DateHit { int d, mo, y, index; }

    private static List<DateHit> datesIn(String text) {
        List<DateHit> out = new ArrayList<>();
        Matcher m = Pattern.compile("\\b(\\d{2})[/.\\-](\\d{2})[/.\\-](\\d{4})\\b")
                .matcher(text);
        while (m.find()) {
            DateHit h = new DateHit();
            h.d = Integer.parseInt(m.group(1));
            h.mo = Integer.parseInt(m.group(2));
            h.y = Integer.parseInt(m.group(3));
            h.index = m.start();
            if (h.d >= 1 && h.d <= 31 && h.mo >= 1 && h.mo <= 12
                    && h.y >= 1900 && h.y <= 2100) out.add(h);
        }
        return out;
    }

    private static String fmtDate(DateHit x) {
        return String.format("%02d/%02d/%d", x.d, x.mo, x.y);
    }

    private static String ymd(String s, boolean future) {
        int yy = Integer.parseInt(s.substring(0, 2));
        int nowYY = Calendar.getInstance().get(Calendar.YEAR) % 100;
        int year = future ? 2000 + yy : (yy <= nowYY ? 2000 + yy : 1900 + yy);
        return s.substring(4, 6) + "/" + s.substring(2, 4) + "/" + year;
    }

    /** MRZ CIE (TD1) e passaporto (TD3). */
    private static Map<String, String> parseMrz(List<String> lines) {
        List<String> mrz = new ArrayList<>();
        for (String l : lines) {
            String s = l.replaceAll("\\s", "").toUpperCase();
            if (s.contains("<<") && s.matches("[A-Z0-9<]{20,}")) mrz.add(s);
        }
        if (mrz.isEmpty()) return null;
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : mrz) {
            Matcher nm = Pattern.compile("^([A-Z]+)<<([A-Z<]+)$").matcher(line);
            if (nm.matches() && !out.containsKey("holder")) {
                out.put("surname", titleCaseName(nm.group(1).replace('<', ' ')));
                out.put("name", titleCaseName(nm.group(2).replace('<', ' ')));
                out.put("holder", clean(out.get("name") + " " + out.get("surname")));
            }
            if (line.length() >= 28 && line.length() < 42
                    && Pattern.compile("^\\d{6}\\d[MF<]\\d{6}").matcher(line).find()) {
                out.put("birthDate", ymd(line.substring(0, 6), false));
                char sex = line.charAt(7);
                if (sex == 'M' || sex == 'F') out.put("sex", String.valueOf(sex));
                out.put("expiry", ymd(line.substring(8, 14), true));
                String nat = line.substring(15, 18).replace("<", "");
                if (nat.matches("[A-Z]{3}")) {
                    out.put("nationality", nat.equals("ITA") ? "Italiana" : nat);
                }
            }
            if (line.length() >= 42 && Pattern.compile(
                    "^[A-Z0-9<]{9}\\d[A-Z]{3}\\d{6}\\d[MF<]\\d{6}").matcher(line).find()) {
                String doc = line.substring(0, 9).replace("<", "");
                if (!doc.isEmpty()) out.put("number", doc);
                String nat = line.substring(10, 13);
                out.put("nationality", nat.equals("ITA") ? "Italiana" : nat);
                out.put("birthDate", ymd(line.substring(13, 19), false));
                char sex = line.charAt(20);
                if (sex == 'M' || sex == 'F') out.put("sex", String.valueOf(sex));
                out.put("expiry", ymd(line.substring(21, 27), true));
            }
        }
        for (String line : mrz) {
            if (line.length() >= 28 && line.length() < 42
                    && Pattern.compile("^I[A-Z<][A-Z]{3}").matcher(line).find()) {
                String doc = line.substring(5, 14).replace("<", "");
                if (doc.matches("[A-Z0-9]{5,}") && !out.containsKey("number")) {
                    out.put("number", doc);
                }
                break;
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static String group(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static void set(Map<String, String> out, String key, String value,
                            int conf) {
        value = clean(value);
        if (value.isEmpty()) return;
        String cur = out.get(key);
        int curConf = confOf(out, key);
        if (cur == null || cur.isEmpty() || curConf < conf) {
            out.put(key, value);
            out.put("conf." + key, String.valueOf(conf));
        }
    }

    static int confOf(Map<String, String> m, String key) {
        if (m == null) return 0;
        String v = m.get("conf." + key);
        if (v == null || v.isEmpty()) {
            String val = m.get(key);
            return val != null && !val.isEmpty() ? 60 : 0;
        }
        try { return Integer.parseInt(v); } catch (Exception e) { return 0; }
    }

    /** Valore etichettato: sulla stessa riga o sulla successiva. */
    private static String labeled(List<String> upperLines, String labelRe,
                                  String valueRe) {
        Pattern lp = Pattern.compile(labelRe);
        for (int i = 0; i < upperLines.size(); i++) {
            Matcher m = lp.matcher(upperLines.get(i));
            if (!m.find()) continue;
            String v = m.groupCount() >= 1 && m.group(1) != null
                    ? clean(m.group(1)) : "";
            if (v.isEmpty() && i + 1 < upperLines.size()) {
                v = upperLines.get(i + 1);
            }
            if (valueRe != null) {
                Matcher vm = Pattern.compile(valueRe).matcher(v);
                v = vm.find() ? clean(vm.groupCount() >= 1 && vm.group(1) != null
                        ? vm.group(1) : vm.group()) : "";
            }
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    static String buildNotes(Map<String, String> o) {
        List<String> lines = new ArrayList<>();
        for (String k : EXTRA_KEYS) {
            String v = o.get(k);
            if (v == null || v.isEmpty()) continue;
            if ((k.equals("surname") || k.equals("name"))
                    && !clean(o.get("holder")).isEmpty()) continue;
            if (k.equals("fiscalCode") && v.equals(o.get("number"))) continue;
            if (k.equals("bank") && v.equals(o.get("title"))) continue;
            lines.add(label(k) + ": " + v);
        }
        return String.join("\n", lines);
    }


    static String circuitFromBin(String digits) {
        String d = digits == null ? "" : digits.replaceAll("[^0-9]", "");
        if (d.startsWith("4")) return "Visa";
        if (d.matches("^(5[1-5]|2[2-7]).*")) return "Mastercard";
        if (d.matches("^3[47].*")) return "American Express";
        if (d.matches("^(6759|676[1-3]|5018|5020|5038|6304|5893).*")) return "Maestro";
        if (d.startsWith("35")) return "JCB";
        if (d.startsWith("62")) return "UnionPay";
        return "";
    }

    /** Riconoscitore tipo tessera/carta a punteggio (parole, barcode, CF,
     *  MRZ, categorie, circuito/BIN). Ritorna type/conf/reasons/circuit. */
    static Map<String, String> detectType(String rawText, String barcodeValue,
                                          String typeHint) {
        String upper = fuzzyText(scrubSensitive(rawText == null ? "" : rawText).toUpperCase());
        String barcode = barcodeValue == null ? "" : barcodeValue.replaceAll("\\s", "");
        Map<String, Integer> scores = new LinkedHashMap<>();
        Map<String, List<String>> reasons = new LinkedHashMap<>();
        java.util.function.BiConsumer<String, Object[]> add = (type, a) -> {
            scores.put(type, scores.getOrDefault(type, 0) + (Integer) a[0]);
            reasons.computeIfAbsent(type, k -> new ArrayList<>()).add((String) a[1]);
        };
        if (has(upper, "PATENTE|DRIVING LICEN[CS]E|PERMIS DE CONDUIRE")) add.accept("license", new Object[]{62, "scritta «Patente»"});
        if (has(upper, "\\b4[ABC]\\b") && has(upper, "\\b9\\b")) add.accept("license", new Object[]{24, "campi patente 4a/4b/9"});
        if (has(upper, "(?m)^(AM|A1|A2|A|B1|B|C1E|C1|CE|C|D1E|D1|DE|D|BE)\\b.*\\d{2}[\\/.\\-]\\d{2}[\\/.\\-]\\d{4}")) add.accept("license", new Object[]{34, "tabella categorie patente"});
        if (has(upper, "CARTA D.?IDENTIT|IDENTITY CARD|CARTE D.?IDENTIT")) add.accept("identity", new Object[]{62, "scritta «Carta d’identità»"});
        if (has(upper, "\\bCIE\\b") && has(upper, "REPUBBLICA ITALIANA|MINISTERO DELL.?INTERNO")) add.accept("identity", new Object[]{48, "CIE / Repubblica Italiana"});
        if (upper.replaceAll("\\s", "").contains("I<ITA") || upper.replaceAll("\\s", "").contains("IDITA")) add.accept("identity", new Object[]{55, "MRZ carta d’identità"});
        if (upper.contains("COMUNE DI") && has(upper, "STATURA|OCCHI|CAPELLI")) add.accept("identity", new Object[]{30, "Comune + statura/occhi/capelli"});
        if (has(upper, "TESSERA SANITARIA|CARTA REGIONALE DEI SERVIZI|EUROPEAN HEALTH")) add.accept("health", new Object[]{62, "scritta «Tessera sanitaria»"});
        if (upper.contains("CODICE FISCALE")) add.accept("health", new Object[]{30, "etichetta codice fiscale"});
        if (barcode.matches("80\\d{18}")) add.accept("health", new Object[]{58, "barcode tessera sanitaria (20 cifre)"});
        if (has(upper, "\\bASL\\b") && !findCf(upper).isEmpty()) add.accept("health", new Object[]{26, "ASL + codice fiscale"});
        if (has(upper, "GIFT ?CARD|CARTA REGALO|BUONO (?:ACQUISTO|REGALO)|GIFT VOUCHER")) add.accept("gift", new Object[]{62, "scritta «Gift card / Carta regalo»"});
        if (has(upper, "(SALDO|BALANCE|VALORE)[:\\s]*€?\\s*\\d") && !barcode.isEmpty()) add.accept("gift", new Object[]{18, "saldo + barcode"});
        if (has(upper, "\\bDEBIT\\b|CARTA DI DEBITO|BANCOMAT|PAGOBANCOMAT|V ?PAY|MAESTRO")) add.accept("debit", new Object[]{58, "scritta debito/Bancomat/Maestro"});
        if (has(upper, "CREDIT CARD|CARTA DI CREDITO|\\bCREDIT\\b")) add.accept("credit", new Object[]{60, "scritta «Carta di credito»"});
        if (has(upper, "AMERICAN EXPRESS|\\bAMEX\\b")) add.accept("credit", new Object[]{42, "American Express"});
        String payNum = "";
        Matcher pm = Pattern.compile("(?:\\d[ \\-]?){12,18}\\d").matcher(digitize(upper));
        while (pm.find()) {
            String d = pm.group().replaceAll("[^0-9]", "");
            if (d.length() >= 13 && d.length() <= 19 && luhn(d) && !d.matches("80\\d{18}")) { payNum = d; break; }
        }
        String circuitWord = group(upper, "\\b(VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|AMEX|PAGOBANCOMAT|BANCOMAT|CIRRUS|UNIONPAY|JCB)\\b");
        if (!payNum.isEmpty()) {
            add.accept("payment", new Object[]{46, "numero carta valido (Luhn)"});
            String bin = circuitFromBin(payNum);
            if (!bin.isEmpty()) add.accept("payment", new Object[]{10, "circuito dal numero: " + bin});
        }
        if (!circuitWord.isEmpty() && !scores.containsKey("debit") && !scores.containsKey("credit")) {
            add.accept("payment", new Object[]{30, "circuito " + circuitWord});
        }
        if (upper.contains("REPUBBLICA ITALIANA") && !scores.containsKey("identity")
                && !scores.containsKey("license") && !scores.containsKey("health")) {
            add.accept("identity", new Object[]{22, "Repubblica Italiana"});
        }
        if (typeHint != null && scores.containsKey(typeHint)) {
            add.accept(typeHint, new Object[]{6, "tipo già scelto nel modulo"});
        }
        Map<String, String> out = new LinkedHashMap<>();
        String circuit = !circuitWord.isEmpty()
                ? titleCaseName(circuitWord.equals("AMEX") ? "American Express" : circuitWord)
                : circuitFromBin(payNum);
        out.put("circuit", circuit);
        if (scores.isEmpty()) {
            boolean hint = typeHint != null && !typeHint.isEmpty();
            out.put("type", hint ? typeHint : "other");
            out.put("conf", hint ? "50" : "40");
            out.put("reasons", hint ? "tipo già scelto nel modulo" : "nessun segnale certo: controlla tu");
            return out;
        }
        for (String sp : new String[]{"debit", "credit", "gift"}) {
            if (scores.getOrDefault(sp, 0) >= 40) { scores.remove("payment"); break; }
        }
        String best = null;
        for (Map.Entry<String, Integer> e : scores.entrySet()) {
            if (best == null || e.getValue() > scores.get(best)) best = e.getKey();
        }
        int top = scores.get(best), second = 0;
        for (Map.Entry<String, Integer> e : scores.entrySet()) {
            if (!e.getKey().equals(best)) second = Math.max(second, e.getValue());
        }
        int conf = Math.max(45, Math.min(98,
                (int) Math.round(52 + top * 0.55 - Math.max(0, second - 18) * 0.35)));
        if (top >= 58 && top - second >= 25) conf = Math.max(conf, 94);
        out.put("type", best);
        out.put("conf", String.valueOf(conf));
        out.put("reasons", String.join(", ", reasons.getOrDefault(best, new ArrayList<>())));
        return out;
    }

    static Map<String, String> parse(String rawText, String typeHint) {
        return parse(rawText, typeHint, "");
    }

    static Map<String, String> parse(String rawText, String typeHint,
                                     String barcodeHint) {
        String text = scrubSensitive(rawText == null ? "" : rawText).replace("\r", "");
        String upper = text.toUpperCase();
        List<String> lines = new ArrayList<>();
        List<String> upperLines = new ArrayList<>();
        for (String l : text.split("\n")) {
            String c = clean(l);
            if (!c.isEmpty()) { lines.add(c); upperLines.add(fuzzyText(c.toUpperCase())); }
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : ALL_KEYS) out.put(k, "");
        out.put("barcodeFormat", "");
        out.put("notes", "");
        out.put("_conflicts", "");

        // --- tipo tessera/carta: riconoscitore a punteggio ---
        Map<String, String> detected = detectType(text, barcodeHint, typeHint);
        String type = detected.get("type");
        if (type.equals("other") && (typeHint == null || typeHint.isEmpty())) type = "";
        set(out, "type", type, Integer.parseInt(detected.get("conf")));
        out.put("_typeReasons", detected.get("reasons"));
        if (!detected.get("circuit").isEmpty()) {
            set(out, "circuit", detected.get("circuit"), 88);
        }
        boolean payable = type.equals("credit") || type.equals("debit")
                || type.equals("gift") || type.equals("payment");

        // --- codice fiscale / tessera sanitaria ---
        String cf = findCf(upper);
        if (!cf.isEmpty()) set(out, "fiscalCode", cf, cfChecksumOk(cf) ? 98 : 82);
        String tessera = group(upper.replaceAll("[^0-9]", " "), "\\b(80\\d{18})\\b");
        if (!tessera.isEmpty()) set(out, "barcodeValue", tessera, 94);
        if (!cf.isEmpty() && (type.equals("health") || type.isEmpty())) {
            set(out, "number", cf, cfChecksumOk(cf) ? 96 : 80);
            if (type.isEmpty() || type.equals("other")) { type = "health"; set(out, "type", type, 88); out.put("_typeReasons", "codice fiscale valido"); }
        }

        // --- IBAN (validato mod-97) ---
        List<String> ibanCands = new ArrayList<>();
        for (String t : upper.replaceAll("[^A-Z0-9]", " ").split("\\s+")) {
            if (t.matches("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}")) ibanCands.add(t);
        }
        Matcher ibanM = Pattern.compile(
                "\\b[A-Z]{2}\\d{2}(?:[ ]?[A-Z0-9]{4}){3,7}(?:[ ]?[A-Z0-9]{1,3})?\\b")
                .matcher(upper);
        while (ibanM.find()) ibanCands.add(ibanM.group().replaceAll("[^A-Z0-9]", ""));
        for (String cand : ibanCands) {
            if (ibanValid(cand)) { set(out, "iban", formatIban(cand), 98); break; }
        }

        // --- numero carta di pagamento / gift (Luhn preferito) ---
        if (out.get("number").isEmpty() || payable) {
            List<String> candidates = new ArrayList<>();
            Matcher m = Pattern.compile("(?:\\d[ \\-]?){12,18}\\d")
                    .matcher(digitize(upper));
            String ibanDigits = out.get("iban").replaceAll("[^0-9]", "");
            while (m.find()) {
                String digits = m.group().replaceAll("[^0-9]", "");
                if (digits.length() >= 13 && digits.length() <= 19
                        && !digits.equals(tessera)
                        && !(ibanDigits.contains(digits) && !digits.isEmpty())) {
                    candidates.add(digits);
                }
            }
            String good = "";
            for (String c : candidates) if (luhn(c)) { good = c; break; }
            if (good.isEmpty() && !candidates.isEmpty()) good = candidates.get(0);
            if (!good.isEmpty() && (!type.equals("health") || cf.isEmpty())) {
                set(out, "number", good, luhn(good) ? 97 : 72);
            }
            if (!good.isEmpty() && (type.isEmpty() || type.equals("other"))) {
                type = "payment"; set(out, "type", type, 80);
                out.put("_typeReasons", "numero carta valido (Luhn)");
            }
        }

        // --- campi etichettati ---
        String nameVal = "([A-ZÀ-Þ'’\\- ]{2,40})$";
        String surname = labeled(upperLines, "COGNOME[:\\s]*(.*)$", nameVal);
        surname = surname.replaceAll("\\s+NOME\\b.*$", "").trim();
        if (surname.isEmpty()) surname = labeled(upperLines, "SURNAME[:\\s]*(.*)$", nameVal);
        String name = labeled(upperLines, "(?:^|\\s)NOME[:\\s]*(.*)$", nameVal);
        if (name.isEmpty()) {
            name = labeled(upperLines, "(?:FIRST ?NAME|GIVEN ?NAMES?)[:\\s]*(.*)$", nameVal);
        }
        if (surname.contains("COGNOME") || surname.contains("NOME")) surname = "";
        if (name.contains("COGNOME")) name = "";
        if (type.equals("license")) {
            if (surname.isEmpty()) surname = labeled(upperLines, "^\\s*1[.\\s]+(.*)$", nameVal);
            if (name.isEmpty()) name = labeled(upperLines, "^\\s*2[.\\s]+(.*)$", nameVal);
        }
        if (!surname.isEmpty()) set(out, "surname", titleCaseName(surname), 92);
        if (!name.isEmpty()) set(out, "name", titleCaseName(name), 92);
        if (!name.isEmpty() || !surname.isEmpty()) {
            set(out, "holder", titleCaseName(name + " " + surname), 92);
        }

        String birthPlace = labeled(upperLines,
                "(?:LUOGO DI NASCITA|NATO A|NATA A|PLACE OF BIRTH)[:\\s]*(.*)$",
                "([A-ZÀ-Þ'’\\- ()]{2,50})$");
        if (!birthPlace.isEmpty() && !birthPlace.matches(".*\\d{2}/.*")) {
            String prov = group(birthPlace, "\\(([A-Z]{2})\\)");
            String place = titleCaseName(birthPlace.replaceAll("\\([A-Z]{2}\\)", ""));
            set(out, "birthPlace", place + (prov.isEmpty() ? "" : " (" + prov + ")"), 90);
        }
        if (type.equals("license")) {
            String f3 = labeled(upperLines, "^\\s*3[.\\s]+(.*)$", null);
            if (!f3.isEmpty()) {
                String place = clean(f3.replaceAll("\\d{2}[/.\\-]\\d{2}[/.\\-]\\d{4}", ""));
                if (place.matches("[A-ZÀ-Þ'’\\- ]{2,40}")) {
                    set(out, "birthPlace", titleCaseName(place), 90);
                }
            }
        }
        String residence = labeled(upperLines, "(?:RESIDENZA|DOMICILIO)[:\\s]*(.*)$",
                "([A-ZÀ-Þ0-9'’\\- ,.]{3,70})$");
        if (!residence.isEmpty()) set(out, "residence", titleCaseName(residence), 88);
        for (String l : upperLines) {
            if (l.matches("^(VIA|VIALE|PIAZZA|CORSO|LARGO|STRADA|LOCALITÀ|LOCALITA)\\s+[A-ZÀ-Þ0-9'’\\- ,.]{3,60}$")) {
                set(out, "address", titleCaseName(l), 85);
                break;
            }
        }
        String sex = labeled(upperLines, "(?:SESSO|SEX)[:\\s]*([MF])\\b", null);
        if (!sex.isEmpty()) set(out, "sex", sex, 92);
        String height = labeled(upperLines,
                "(?:STATURA|ALTEZZA|HEIGHT)[:\\s]*(\\d[.,]\\d{2}|\\d{3})\\s*(?:M|CM)?", null);
        if (!height.isEmpty()) {
            set(out, "height", height.replace(",", ".")
                    + (height.length() == 3 ? " cm" : " m"), 88);
        }
        String eyes = labeled(upperLines, "(?:OCCHI|EYES)[:\\s]*([A-ZÀ-Þ]{3,15})", null);
        if (!eyes.isEmpty()) set(out, "eyes", titleCaseName(eyes), 85);
        String hair = labeled(upperLines, "(?:CAPELLI|HAIR)[:\\s]*([A-ZÀ-Þ]{3,15})", null);
        if (!hair.isEmpty()) set(out, "hair", titleCaseName(hair), 85);
        String nationality = labeled(upperLines,
                "(?:CITTADINANZA|NAZIONALITÀ|NAZIONALITA|NATIONALITY)[:\\s]*([A-ZÀ-Þ ]{3,30})$", null);
        if (!nationality.isEmpty()) set(out, "nationality", titleCaseName(nationality), 90);
        String issuer = labeled(upperLines,
                "(?:RILASCIATA DA|RILASCIATO DA|EMESSA DA|ISSUED BY)[:\\s]*(.*)$",
                "([A-ZÀ-Þ0-9'’\\- ,.]{3,60})$");
        if (!issuer.isEmpty()) set(out, "issuer", titleCaseName(issuer), 88);
        String comune = labeled(upperLines, "COMUNE DI\\s+([A-ZÀ-Þ'’\\- ]{2,40})$", null);
        if (!comune.isEmpty() && (type.equals("identity") || out.get("issuer").isEmpty())) {
            set(out, "issuer", "Comune di " + titleCaseName(comune), 85);
        }
        String region = labeled(upperLines, "REGIONE\\s+([A-ZÀ-Þ'’\\- ]{3,30})$", null);
        if (!region.isEmpty()) set(out, "region", titleCaseName(region), 88);
        String asl = labeled(upperLines, "\\bASL[:\\s]*([A-ZÀ-Þ0-9'’\\- ]{2,40})$", null);
        if (!asl.isEmpty()) set(out, "asl", "ASL " + titleCaseName(asl), 85);
        if (type.equals("license")) {
            String f4c = labeled(upperLines, "4C[.\\s]+([A-ZÀ-Þ0-9'’\\- ]{3,40})$", null);
            if (!f4c.isEmpty()) set(out, "issuer", titleCaseName(f4c), 90);
            String n5 = labeled(upperLines, "^\\s*5[.\\s]+([A-Z0-9]{8,12})\\b", null);
            if (!n5.isEmpty()) set(out, "number", n5, 94);
            String cat9 = labeled(upperLines, "^\\s*9[.\\s]+([A-Z][A-Z0-9+\\s]{0,20})$", null);
            if (!cat9.isEmpty()) set(out, "categories", clean(cat9), 90);
            String restr = labeled(upperLines,
                    "(?:PRESCRIZIONI|RESTRIZIONI|CODICI|RESTRICTIONS)[:\\s]*([0-9., ]{2,40})$", null);
            if (!restr.isEmpty()) set(out, "restrictions", clean(restr), 85);
        }
        // retro patente: tabella categorie con date (anche senza tipo noto)
        List<String> cats = new ArrayList<>();
        for (String l : upperLines) {
            Matcher cm = Pattern.compile(
                    "^(AM|A1|A2|A|B1|B|C1E|C1|CE|C|D1E|D1|DE|D|BE)\\b.*\\d{2}[/.\\-]\\d{2}[/.\\-]\\d{4}")
                    .matcher(l);
            if (cm.find() && !cats.contains(cm.group(1))) cats.add(cm.group(1));
        }
        if (!cats.isEmpty()) {
            set(out, "categories", String.join(", ", cats), 88);
            if (type.isEmpty() || type.equals("other")) { type = "license"; set(out, "type", type, 82); out.put("_typeReasons", "tabella categorie patente"); }
        }
        if (type.equals("identity")) {
            String doc = group(upper, "\\b([A-Z]{2}\\d{5}[A-Z]{2})\\b");
            if (doc.isEmpty()) doc = group(upper, "\\b([A-Z]{2}\\d{7})\\b");
            if (!doc.isEmpty()) set(out, "number", doc, 94);
        }
        if (type.equals("health") && out.get("number").isEmpty() && !tessera.isEmpty()) {
            set(out, "number", tessera, 90);
        }

        // --- banca / circuito / gift ---
        if (payable) {
            for (String l : upperLines) {
                if ((l.contains("BANCA") || l.contains("BANK")
                        || l.contains("POSTEPAY") || l.contains("CASSA"))
                        && l.length() <= 45) {
                    set(out, "bank", titleCaseName(l), 85);
                    break;
                }
            }
            String circuit = group(upper,
                    "\\b(VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|AMEX|PAGOBANCOMAT|BANCOMAT|CIRRUS|UNIONPAY|JCB)\\b");
            if (!circuit.isEmpty()) {
                set(out, "circuit",
                        titleCaseName(circuit.equals("AMEX") ? "American Express" : circuit), 92);
            }
        }
        if (type.equals("gift")) {
            String balance = group(upper,
                    "(?:SALDO|BALANCE|VALORE)[:\\s]*€?\\s*(\\d{1,4}[.,]\\d{2})\\s*€?");
            if (!balance.isEmpty()) {
                set(out, "balance", "€ " + balance.replace(".", ","), 85);
            }
        }

        // --- intestatario euristico carte pagamento ---
        if (out.get("holder").isEmpty()) {
            Pattern skip = Pattern.compile("VISA|MASTERCARD|MAESTRO|BANCA|BANK|CREDIT|DEBIT"
                    + "|VALID|THRU|EXPIRES|MEMBER|SINCE|GIFT|CARD|CARTA|PATENTE|SANITARIA"
                    + "|IDENTIT|REPUBBLICA|ITALIANA|GUIDA|EUROPEA|UNIONE|REGIONE|COMUNE");
            for (String l : upperLines) {
                if (l.matches("[A-ZÀ-Þ'’\\-]+(?: [A-ZÀ-Þ'’\\-]+){1,3}")
                        && !skip.matcher(l).find()
                        && l.length() >= 5 && l.length() <= 40) {
                    set(out, "holder", titleCaseName(l), 65);
                    break;
                }
            }
        }

        // --- date etichettate ---
        List<DateHit> dates = datesIn(digitize(upper));
        DateHit birth = labelNear(upper, dates, "NASCITA|NATO|NATA|BIRTH|(?:^|\\n)\\s*3[.\\s]");
        if (birth != null) set(out, "birthDate", fmtDate(birth), 92);
        DateHit issue = labelNear(upper, dates, "RILASCIO|EMISSIONE|ISSUE|4A[.\\s]");
        if (issue != null) set(out, "issueDate", fmtDate(issue), 90);
        DateHit expiryDate = labelNear(upper, dates, "SCADENZA|SCADE|VALIDIT|4[B8][.\\s]|EXPIR|VALIDA FINO");
        if (expiryDate != null) set(out, "expiry", fmtDate(expiryDate), 92);
        if (expiryDate == null && !dates.isEmpty() && !payable) {
            int thisYear = Calendar.getInstance().get(Calendar.YEAR);
            DateHit future = null;
            for (DateHit d : dates) {
                if (d.y >= thisYear && (future == null || d.y > future.y)) future = d;
            }
            if (future != null) set(out, "expiry", fmtDate(future), 68);
        }
        Matcher member = Pattern.compile(
                "(?:MEMBER SINCE|CLIENTE DAL|VALID FROM|DAL)\\s*[:\\s]*(\\d{2})[/.\\-](\\d{2,4})\\b")
                .matcher(upper);
        if (member.find() && payable) {
            String y = member.group(2);
            if (y.length() == 2) y = "20" + y;
            set(out, "memberSince", member.group(1) + "/" + y, 85);
        }
        Matcher payExp = Pattern.compile(
                "(?:VALID|THRU|SCAD|EXP)[^\\d]{0,12}(\\d{2})[/.\\-](\\d{2,4})\\b")
                .matcher(digitize(upper));
        String payMo = "", payY = "";
        if (payExp.find()) { payMo = payExp.group(1); payY = payExp.group(2); }
        else {
            Matcher alt = Pattern.compile("\\b(0[1-9]|1[0-2])/(\\d{2})\\b(?![/\\d])")
                    .matcher(digitize(upper));
            if (alt.find()) { payMo = alt.group(1); payY = alt.group(2); }
        }
        if (!payMo.isEmpty() && (payable || out.get("expiry").isEmpty())) {
            if (payY.length() == 2) payY = "20" + payY;
            set(out, "expiry", payMo + "/" + payY, payable ? 92 : 70);
        }

        // --- MRZ: fonte molto affidabile ---
        Map<String, String> mrz = parseMrz(lines);
        if (mrz != null) {
            for (Map.Entry<String, String> e : mrz.entrySet()) {
                set(out, e.getKey(), e.getValue(), 96);
            }
            if (type.isEmpty() || type.equals("other")) { type = "identity"; set(out, "type", type, 94); out.put("_typeReasons", "MRZ documento"); }
        }
        // --- nascita/sesso derivati dal CF se mancanti ---
        if (!cf.isEmpty() && (out.get("birthDate").isEmpty()
                || out.get("sex").isEmpty())) {
            Map<String, Integer> months = new LinkedHashMap<>();
            String monthLetters = "ABCDEHLMPRST";
            int[] monthNums = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
            for (int i = 0; i < monthLetters.length(); i++) {
                months.put(String.valueOf(monthLetters.charAt(i)), monthNums[i]);
            }
            Integer mo = months.get(String.valueOf(cf.charAt(8)));
            int dd = Integer.parseInt(cf.substring(9, 11));
            if (mo != null && dd > 0) {
                String sx = dd > 40 ? "F" : "M";
                if (dd > 40) dd -= 40;
                int yy = Integer.parseInt(cf.substring(6, 8));
                int nowYY = Calendar.getInstance().get(Calendar.YEAR) % 100;
                int year = yy <= nowYY ? 2000 + yy : 1900 + yy;
                if (out.get("birthDate").isEmpty()) {
                    set(out, "birthDate",
                            String.format("%02d/%02d/%d", dd, mo, year), 72);
                }
                if (out.get("sex").isEmpty()) set(out, "sex", sx, 72);
            }
        }

        // --- titolo suggerito ---
        Map<String, String> titles = new LinkedHashMap<>();
        titles.put("identity", "Carta d’identità");
        titles.put("health", "Carta sanitaria");
        titles.put("license", "Patente");
        titles.put("credit", "Carta di credito");
        titles.put("debit", "Carta di debito");
        titles.put("gift", "Gift card");
        titles.put("payment", "Carta di pagamento");
        titles.put("other", "");
        set(out, "title", titles.containsKey(type) ? titles.get(type) : "", 80);
        if (payable && !out.get("bank").isEmpty()) {
            set(out, "title", out.get("bank"), 85);
        }
        out.put("notes", buildNotes(out));
        return out;
    }

    private static boolean has(String text, String regex) {
        return Pattern.compile(regex).matcher(text).find();
    }

    private static DateHit labelNear(String upper, List<DateHit> dates,
                                     String keywords) {
        Pattern kp = Pattern.compile(keywords);
        for (DateHit d : dates) {
            String before = fuzzyText(upper.substring(Math.max(0, d.index - 42), d.index));
            if (kp.matcher(before).find()) return d;
        }
        return null;
    }

    private static String normVal(String v) {
        return clean(v).toUpperCase().replaceAll("[^A-Z0-9]", "");
    }

    /** Consenso multi-pass: letture OCR della stessa foto votano. */
    static Map<String, String> combinePasses(List<Map<String, String>> passes) {
        List<Map<String, String>> ps = new ArrayList<>();
        if (passes != null) for (Map<String, String> p : passes) if (p != null) ps.add(p);
        if (ps.isEmpty()) return null;
        if (ps.size() == 1) return ps.get(0);
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : ALL_KEYS) out.put(k, "");
        out.put("barcodeFormat", ""); out.put("notes", "");
        List<String> conflicts = new ArrayList<>();
        for (String k : ALL_KEYS) {
            Map<String, int[]> votes = new LinkedHashMap<>(); // norm -> score,count,best
            Map<String, String> values = new LinkedHashMap<>();
            for (Map<String, String> p : ps) {
                String v = p.getOrDefault(k, "");
                if (v.isEmpty()) continue;
                String key = normVal(v);
                int c = confOf(p, k); if (c == 0) c = 60;
                int[] a = votes.getOrDefault(key, new int[3]);
                a[0] += c; a[1]++; a[2] = Math.max(a[2], c);
                votes.put(key, a); values.putIfAbsent(key, v);
                if (k.equals("barcodeValue") && out.get("barcodeFormat").isEmpty())
                    out.put("barcodeFormat", p.getOrDefault("barcodeFormat", ""));
            }
            String winKey = null;
            for (Map.Entry<String, int[]> e : votes.entrySet()) {
                if (winKey == null || e.getValue()[0] > votes.get(winKey)[0]
                        || (e.getValue()[0] == votes.get(winKey)[0]
                        && e.getValue()[2] > votes.get(winKey)[2])) winKey = e.getKey();
            }
            if (winKey == null) continue;
            int[] w = votes.get(winKey);
            out.put(k, values.get(winKey));
            out.put("conf." + k, String.valueOf(Math.min(99, w[2] + (w[1] > 1 ? 4 : 0))));
            if (votes.size() > 1 && !k.equals("title")) {
                for (Map.Entry<String, String> e : values.entrySet()) {
                    if (!e.getKey().equals(winKey)) {
                        conflicts.add(label(k) + ": «" + values.get(winKey)
                                + "» / «" + e.getValue()
                                + "» → scelto lettura più affidabile");
                        break;
                    }
                }
            }
        }
        Map<String, String> src = ps.get(0);
        for (Map<String, String> p : ps)
            if (p.getOrDefault("type", "").equals(out.get("type"))) { src = p; break; }
        out.put("_typeReasons", src.getOrDefault("_typeReasons", ""));
        out.put("_conflicts", String.join("\n", conflicts));
        out.put("notes", buildNotes(out));
        return out;
    }

    /**
     * Merge fronte+retro: vince la confidenza più alta; a pari confidenza il
     * retro per barcode/scandenza/numero, il fronte per intestatario/titolo.
     * I conflitti finiscono in "_conflicts" (una riga per campo), mai nascosti.
     */
    static Map<String, String> merge(Map<String, String> front,
                                     Map<String, String> back) {
        if (front == null) return back;
        if (back == null) return front;
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : ALL_KEYS) out.put(k, "");
        out.put("barcodeFormat", "");
        out.put("notes", "");
        List<String> conflicts = new ArrayList<>();
        java.util.Set<String> backPreferred = new java.util.HashSet<>(
                java.util.Arrays.asList("barcodeValue", "expiry", "number",
                        "iban", "fiscalCode", "residence", "address",
                        "categories"));
        for (String k : ALL_KEYS) {
            String fv = front.getOrDefault(k, "");
            String bv = back.getOrDefault(k, "");
            int fc = confOf(front, k), bc = confOf(back, k);
            if (!fv.isEmpty() && !bv.isEmpty() && !normVal(fv).equals(normVal(bv))) {
                String chosen, side;
                int c;
                if (fc != bc) {
                    chosen = fc > bc ? fv : bv;
                    side = fc > bc ? "fronte" : "retro";
                    c = Math.max(fc, bc);
                } else if (backPreferred.contains(k)) {
                    chosen = bv; side = "retro"; c = bc;
                } else {
                    chosen = fv; side = "fronte"; c = fc;
                }
                out.put(k, chosen);
                out.put("conf." + k, String.valueOf(c));
                conflicts.add(label(k) + ": fronte «" + fv + "» / retro «" + bv
                        + "» → scelto " + side);
                if (k.equals("barcodeValue")) {
                    out.put("barcodeOther", side.equals("retro") ? fv : bv);
                    out.put("conf.barcodeOther",
                            String.valueOf(side.equals("retro") ? fc : bc));
                    out.put("barcodeFormat", side.equals("retro")
                            ? back.getOrDefault("barcodeFormat", "")
                            : front.getOrDefault("barcodeFormat", ""));
                }
            } else if (!fv.isEmpty() || !bv.isEmpty()) {
                boolean useFront = !fv.isEmpty() && (bv.isEmpty() || fc >= bc);
                out.put(k, useFront ? fv : bv);
                out.put("conf." + k, String.valueOf(useFront ? fc : bc));
                if (k.equals("barcodeValue")) {
                    out.put("barcodeFormat", useFront
                            ? front.getOrDefault("barcodeFormat", "")
                            : back.getOrDefault("barcodeFormat", ""));
                }
            }
        }
        if (out.get("barcodeFormat").isEmpty()) {
            String bf = front.getOrDefault("barcodeFormat", "");
            out.put("barcodeFormat",
                    bf.isEmpty() ? back.getOrDefault("barcodeFormat", "") : bf);
        }
        List<String> noteLines = new ArrayList<>();
        for (String src : new String[]{buildNotes(out),
                front.getOrDefault("notes", ""), back.getOrDefault("notes", "")}) {
            for (String line : src.split("\n")) {
                if (!line.isEmpty() && !noteLines.contains(line)) {
                    noteLines.add(line);
                }
            }
        }
        out.put("notes", String.join("\n", noteLines));
        out.put("_typeReasons", out.get("type").equals(front.getOrDefault("type", ""))
                ? front.getOrDefault("_typeReasons", "")
                : back.getOrDefault("_typeReasons", ""));
        out.put("_conflicts", String.join("\n", conflicts));
        return out;
    }
}
