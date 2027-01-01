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
 * I valori vanno SEMPRE mostrati in anteprima e confermati/modificati
 * dall'utente prima di salvare.
 */
final class OcrParse {
    private OcrParse() {}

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

    private static String findCf(String upper) {
        for (String t : upper.replaceAll("[^A-Z0-9]", " ").split("\\s+")) {
            String cf = fixCf(t);
            if (!cf.isEmpty()) return cf;
        }
        return "";
    }

    private static final class DateHit {
        int d, mo, y, index;
    }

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

    /** MRZ (CIE / passaporto): righe con &lt;&lt;&lt;. TD1: 3 righe da 30. */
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
                out.put("holder", titleCaseName(
                        nm.group(2).replace('<', ' ') + " " + nm.group(1).replace('<', ' ')));
            }
            if (line.length() >= 28
                    && Pattern.compile("^\\d{6}\\d[MF<]\\d{6}").matcher(line).find()) {
                // TD1 riga2: nascita AAMMGG(0-5) controllo(6) sesso(7) scadenza(8-13)
                String exp = line.substring(8, 14);
                out.put("expiry", exp.substring(4, 6) + "/" + exp.substring(2, 4)
                        + "/20" + exp.substring(0, 2));
            }
        }
        for (String line : mrz) {
            if (line.length() >= 28
                    && Pattern.compile("^I[A-Z<][A-Z]{3}").matcher(line).find()) {
                String doc = line.substring(5, 14).replace("<", "");
                if (doc.matches("[A-Z0-9]{5,}")) out.put("number", doc);
                break;
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static String group(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : "";
    }

    static Map<String, String> parse(String rawText, String typeHint) {
        String text = rawText == null ? "" : rawText.replace("\r", "");
        String upper = text.toUpperCase();
        List<String> lines = new ArrayList<>();
        List<String> upperLines = new ArrayList<>();
        for (String l : text.split("\n")) {
            String c = clean(l);
            if (!c.isEmpty()) { lines.add(c); upperLines.add(c.toUpperCase()); }
        }
        Map<String, String> out = new LinkedHashMap<>();
        out.put("type", ""); out.put("title", ""); out.put("holder", "");
        out.put("number", ""); out.put("expiry", "");
        out.put("barcodeValue", ""); out.put("notes", "");
        List<String> notes = new ArrayList<>();

        // --- tipo documento ---
        String type = "";
        if (Pattern.compile("PATENTE|DRIVING LICEN[CS]E").matcher(upper).find()) type = "license";
        else if (Pattern.compile("TESSERA SANITARIA|CARTA REGIONALE DEI SERVIZI|CODICE FISCALE")
                .matcher(upper).find()) type = "health";
        else if (Pattern.compile("CARTA D.?IDENTIT|IDENTITY CARD|REPUBBLICA ITALIANA")
                .matcher(upper).find()) type = "identity";
        else if (Pattern.compile("GIFT ?CARD|CARTA REGALO|BUONO").matcher(upper).find()) type = "gift";
        else if (Pattern.compile("\\bDEBIT\\b|BANCOMAT|CARTA DI DEBITO").matcher(upper).find()) type = "debit";
        else if (Pattern.compile("VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|CREDIT")
                .matcher(upper).find()) type = "credit";
        if (type.isEmpty() && typeHint != null) type = typeHint;
        out.put("type", type);

        // --- codice fiscale / tessera sanitaria ---
        String cf = findCf(upper);
        String tessera = group(upper.replaceAll("[^0-9]", " "), "\\b(80\\d{18})\\b");
        if (!tessera.isEmpty()) out.put("barcodeValue", tessera);
        if (!cf.isEmpty() && (type.equals("health") || type.equals("identity")
                || type.isEmpty())) {
            out.put("number", cf);
            if (type.isEmpty()) { type = "health"; out.put("type", type); }
        } else if (!cf.isEmpty()) {
            notes.add("Codice fiscale: " + cf);
        }

        // --- numero carta di pagamento / gift (Luhn preferito) ---
        if (out.get("number").isEmpty() || type.equals("credit") || type.equals("debit")
                || type.equals("gift") || type.equals("payment")) {
            List<String> candidates = new ArrayList<>();
            Matcher m = Pattern.compile("(?:\\d[ \\-]?){12,18}\\d")
                    .matcher(upper.replaceAll("[OQ]", "0"));
            while (m.find()) {
                String digits = m.group().replaceAll("[^0-9]", "");
                if (digits.length() >= 13 && digits.length() <= 19
                        && !digits.equals(tessera)) candidates.add(digits);
            }
            String good = "";
            for (String c : candidates) if (luhn(c)) { good = c; break; }
            if (good.isEmpty() && !candidates.isEmpty()) good = candidates.get(0);
            if (!good.isEmpty() && (!type.equals("health") || cf.isEmpty())) {
                out.put("number", good);
            }
            if (!good.isEmpty() && type.isEmpty()) { type = "credit"; out.put("type", type); }
        }

        // --- numero patente / identità da etichette numerate ---
        if (type.equals("license")) {
            String n5 = group(upper, "(?:^|\\n)\\s*5[.\\s]+([A-Z0-9]{8,12})\\b");
            if (!n5.isEmpty()) out.put("number", n5);
            String cat = group(upper, "(?:^|\\n)\\s*9[.\\s]+([A-Z][A-Z0-9+\\s]{0,14})\\s*(?:\\n|$)");
            if (!cat.isEmpty()) notes.add("Categorie: " + clean(cat));
        }
        if (type.equals("identity") && out.get("number").isEmpty()) {
            String doc = group(upper, "\\b([A-Z]{2}\\d{5}[A-Z]{2})\\b");
            if (doc.isEmpty()) doc = group(upper, "\\b([A-Z]{2}\\d{7})\\b");
            if (!doc.isEmpty()) out.put("number", doc);
        }
        if (type.equals("health") && out.get("number").isEmpty() && !tessera.isEmpty()) {
            out.put("number", tessera);
        }

        // --- intestatario ---
        String surname = "", name = "";
        for (String l : upperLines) {
            String m;
            if (surname.isEmpty() && !(m = group(l,
                    "COGNOME[:\\s]+([A-ZÀ-Þ'’\\- ]{2,40})$")).isEmpty()) surname = m;
            else if (name.isEmpty() && !l.contains("COGNOME") && !(m = group(l,
                    "(?:^|\\s)NOME[:\\s]+([A-ZÀ-Þ'’\\- ]{2,40})$")).isEmpty()) name = m;
            else if (surname.isEmpty() && !(m = group(l,
                    "SURNAME[:\\s]+([A-Z'’\\- ]{2,40})$")).isEmpty()) surname = m;
            else if (name.isEmpty() && !(m = group(l,
                    "(?:FIRST ?NAME|GIVEN ?NAMES?)[:\\s]+([A-Z'’\\- ]{2,40})$")).isEmpty()) name = m;
            if (type.equals("license")) {
                if (surname.isEmpty() && !(m = group(l,
                        "^\\s*1[.\\s]+([A-ZÀ-Þ'’\\- ]{2,40})$")).isEmpty()) surname = m;
                if (name.isEmpty() && !(m = group(l,
                        "^\\s*2[.\\s]+([A-ZÀ-Þ'’\\- ]{2,40})$")).isEmpty()) name = m;
            }
        }
        if (!name.isEmpty() || !surname.isEmpty()) {
            out.put("holder", titleCaseName(name + " " + surname));
        }
        if (out.get("holder").isEmpty()) {
            Pattern skip = Pattern.compile("VISA|MASTERCARD|MAESTRO|BANCA|BANK|CREDIT|DEBIT"
                    + "|VALID|THRU|EXPIRES|MEMBER|SINCE|GIFT|CARD|CARTA|PATENTE|SANITARIA"
                    + "|IDENTIT|REPUBBLICA|ITALIANA|GUIDA|EUROPEA|UNIONE");
            for (String l : upperLines) {
                if (l.matches("[A-ZÀ-Þ'’\\-]+(?: [A-ZÀ-Þ'’\\-]+){1,3}")
                        && !skip.matcher(l).find()
                        && l.length() >= 5 && l.length() <= 40) {
                    out.put("holder", titleCaseName(l));
                    break;
                }
            }
        }

        // --- scadenze e date ---
        List<DateHit> dates = datesIn(upper);
        DateHit birth = null, expiryDate = null;
        for (DateHit d : dates) {
            String before = upper.substring(Math.max(0, d.index - 40), d.index);
            if (birth == null && Pattern.compile("NASCITA|NATO|BIRTH|3[.\\s]")
                    .matcher(before).find()) birth = d;
            if (expiryDate == null && Pattern.compile("SCADENZA|SCADE|VALIDIT|4B|EXPIR")
                    .matcher(before).find()) expiryDate = d;
        }
        if (birth != null) notes.add("Data di nascita: " + fmtDate(birth));
        if (expiryDate == null && !dates.isEmpty()) {
            int thisYear = Calendar.getInstance().get(Calendar.YEAR);
            for (DateHit d : dates) {
                if (d.y >= thisYear && (expiryDate == null || d.y > expiryDate.y)) {
                    expiryDate = d;
                }
            }
        }
        boolean payable = type.equals("credit") || type.equals("debit")
                || type.equals("gift") || type.equals("payment");
        if (expiryDate != null && !payable) out.put("expiry", fmtDate(expiryDate));
        Matcher payExp = Pattern.compile(
                "(?:VALID|THRU|SCAD|EXP)[^\\d]{0,12}(\\d{2})[/.\\-](\\d{2,4})\\b")
                .matcher(upper);
        String payMo = "", payY = "";
        if (payExp.find()) { payMo = payExp.group(1); payY = payExp.group(2); }
        else {
            Matcher alt = Pattern.compile("\\b(0[1-9]|1[0-2])/(\\d{2})\\b(?![/\\d])")
                    .matcher(upper);
            if (alt.find()) { payMo = alt.group(1); payY = alt.group(2); }
        }
        if (!payMo.isEmpty() && (payable || out.get("expiry").isEmpty())) {
            if (payY.length() == 2) payY = "20" + payY;
            out.put("expiry", payMo + "/" + payY);
        }

        // --- MRZ integra/sostituisce ---
        Map<String, String> mrz = parseMrz(lines);
        if (mrz != null) {
            if (mrz.containsKey("holder") && out.get("holder").isEmpty()) {
                out.put("holder", mrz.get("holder"));
            }
            if (mrz.containsKey("number")
                    && (type.equals("identity") || out.get("number").isEmpty())) {
                out.put("number", mrz.get("number"));
            }
            if (mrz.containsKey("expiry") && out.get("expiry").isEmpty()) {
                out.put("expiry", mrz.get("expiry"));
            }
            if (type.isEmpty()) { type = "identity"; out.put("type", type); }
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
        out.put("title", titles.containsKey(type) ? titles.get(type) : "");
        if (type.equals("credit") || type.equals("debit") || type.equals("gift")) {
            for (String l : upperLines) {
                if ((l.contains("BANCA") || l.contains("BANK")) && l.length() <= 40) {
                    out.put("title", titleCaseName(l));
                    break;
                }
            }
        }

        StringBuilder nb = new StringBuilder();
        for (String n : notes) {
            if (nb.length() > 0) nb.append("\n");
            nb.append(n);
        }
        out.put("notes", nb.toString());
        return out;
    }
}
