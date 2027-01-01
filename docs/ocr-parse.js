"use strict";
/* NexiCarte — estrazione dati carta da testo OCR (solo locale, nessuna rete).
   Stessa logica in Android (OcrParse.java): tenere allineate.
   parseOcrText(testo, tipoSuggerito) -> {type,title,holder,number,expiry,
   barcodeValue,notes,found:[campi trovati]}. I valori vanno SEMPRE mostrati
   in anteprima e confermati/modificati dall'utente prima di salvare. */
(function (root) {
  function clean(s) {
    return (s || "").replace(/\s+/g, " ").trim();
  }
  function titleCaseName(s) {
    return clean(s).toLowerCase().replace(/(^|[\s'’-])(\p{L})/gu,
      (m, p, c) => p + c.toUpperCase());
  }
  function luhn(digits) {
    let sum = 0, alt = false;
    for (let i = digits.length - 1; i >= 0; i--) {
      let d = digits.charCodeAt(i) - 48;
      if (d < 0 || d > 9) return false;
      if (alt) { d *= 2; if (d > 9) d -= 9; }
      sum += d; alt = !alt;
    }
    return digits.length >= 13 && sum % 10 === 0;
  }
  /* Corregge i classici errori OCR in un codice fiscale (16 caratteri):
     posizioni numeriche O/Q->0, I/L->1, S->5, B->8; posizioni lettera 0->O, 1->I. */
  function fixCf(tok) {
    if (!/^[A-Z0-9]{16}$/.test(tok)) return "";
    const digitPos = { 6: 1, 7: 1, 9: 1, 10: 1, 12: 1, 13: 1, 14: 1 };
    const toDigit = { O: "0", Q: "0", I: "1", L: "1", Z: "2", S: "5", G: "6", B: "8" };
    const toLetter = { "0": "O", "1": "I", "5": "S", "8": "B" };
    let out = "";
    for (let i = 0; i < 16; i++) {
      let c = tok[i];
      if (digitPos[i]) { if (!/[0-9]/.test(c)) c = toDigit[c] || c; }
      else if (!/[A-Z]/.test(c)) c = toLetter[c] || c;
      out += c;
    }
    return /^[A-Z]{6}[0-9]{2}[A-EHLMPRST][0-9]{2}[A-Z][0-9]{3}[A-Z]$/.test(out) ? out : "";
  }
  function findCf(upper) {
    const tokens = upper.replace(/[^A-Z0-9]/g, " ").split(/\s+/);
    for (const t of tokens) { const cf = fixCf(t); if (cf) return cf; }
    return "";
  }
  function datesIn(text) {
    const out = [];
    const re = /\b(\d{2})[\/.\-](\d{2})[\/.\-](\d{4})\b/g;
    let m;
    while ((m = re.exec(text)) !== null) {
      const d = +m[1], mo = +m[2], y = +m[3];
      if (d >= 1 && d <= 31 && mo >= 1 && mo <= 12 && y >= 1900 && y <= 2100) {
        out.push({ raw: m[0], d, mo, y, index: m.index });
      }
    }
    return out;
  }
  function fmtDate(x) {
    return String(x.d).padStart(2, "0") + "/" + String(x.mo).padStart(2, "0") + "/" + x.y;
  }
  /* MRZ (CIE / passaporto): righe con <<< . TD1: 3 righe da 30. */
  function parseMrz(lines) {
    const mrz = lines.map((l) => l.replace(/\s/g, "").toUpperCase())
      .filter((l) => l.includes("<<") && /^[A-Z0-9<]{20,}$/.test(l));
    if (!mrz.length) return null;
    const out = {};
    for (const line of mrz) {
      const nameMatch = line.match(/^([A-Z]+)<<([A-Z<]+)$/);
      if (nameMatch && !out.holder) {
        const surname = nameMatch[1].replace(/</g, " ");
        const name = nameMatch[2].replace(/</g, " ");
        out.holder = titleCaseName(name + " " + surname);
      }
      if (line.length >= 28 && /^\d{6}\d[MF<]\d{6}/.test(line)) {
        // TD1 riga2: nascita AAMMGG(0-5) controllo(6) sesso(7) scadenza AAMMGG(8-13)
        const exp = line.slice(8, 14);
        out.expiry = exp.slice(4, 6) + "/" + exp.slice(2, 4) + "/20" + exp.slice(0, 2);
      }
    }
    // numero documento: riga1 TD1 "IDITA" + numero 9 caratteri (posizioni 5-13)
    const first = mrz.find((l) => l.length >= 28 && /^I[A-Z<][A-Z]{3}/.test(l));
    if (first) {
      const doc = first.slice(5, 14).replace(/</g, "");
      if (/^[A-Z0-9]{5,}$/.test(doc)) out.number = doc;
    }
    return Object.keys(out).length ? out : null;
  }

  function parseOcrText(rawText, typeHint) {
    const text = (rawText || "").replace(/\r/g, "");
    const upper = text.toUpperCase();
    const lines = text.split("\n").map(clean).filter(Boolean);
    const upperLines = lines.map((l) => l.toUpperCase());
    const out = { type: "", title: "", holder: "", number: "", expiry: "",
      barcodeValue: "", notes: "", found: [] };
    const notes = [];

    /* --- tipo documento --- */
    if (/PATENTE|DRIVING LICEN[CS]E/.test(upper)) out.type = "license";
    else if (/TESSERA SANITARIA|CARTA REGIONALE DEI SERVIZI|CODICE FISCALE/.test(upper)) out.type = "health";
    else if (/CARTA D.?IDENTIT|IDENTITY CARD|REPUBBLICA ITALIANA/.test(upper)) out.type = "identity";
    else if (/GIFT ?CARD|CARTA REGALO|BUONO/.test(upper)) out.type = "gift";
    else if (/\bDEBIT\b|BANCOMAT|CARTA DI DEBITO/.test(upper)) out.type = "debit";
    else if (/VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|CREDIT/.test(upper)) out.type = "credit";
    if (!out.type && typeHint) out.type = typeHint;

    /* --- codice fiscale / tessera sanitaria --- */
    const cf = findCf(upper);
    const tessera = (upper.replace(/[^0-9]/g, " ").match(/\b80\d{18}\b/) || [])[0] || "";
    if (tessera) out.barcodeValue = tessera;
    if (cf && (out.type === "health" || out.type === "identity" || !out.type)) {
      out.number = cf;
      if (!out.type) out.type = "health";
    } else if (cf) {
      notes.push("Codice fiscale: " + cf);
    }

    /* --- numero carta di pagamento / gift (Luhn preferito) --- */
    if (!out.number || out.type === "credit" || out.type === "debit" ||
        out.type === "gift" || out.type === "payment") {
      const candidates = [];
      const re = /(?:\d[ \-]?){12,18}\d/g;
      let m;
      const flat = upper.replace(/[OQ]/g, "0");
      while ((m = re.exec(flat)) !== null) {
        const digits = m[0].replace(/[^0-9]/g, "");
        if (digits.length >= 13 && digits.length <= 19 && digits !== tessera) {
          candidates.push(digits);
        }
      }
      const good = candidates.find(luhn) || candidates[0] || "";
      if (good && (out.type !== "health" || !cf)) out.number = good;
      if (good && !out.type) out.type = "credit";
    }

    /* --- numero patente / identità da etichette numerate --- */
    if (out.type === "license") {
      const m5 = upper.match(/(?:^|\n)\s*5[.\s]+([A-Z0-9]{8,12})\b/);
      if (m5) out.number = m5[1];
      const cat = upper.match(/(?:^|\n)\s*9[.\s]+([A-Z][A-Z0-9+\s]{0,14})\s*(?:\n|$)/);
      if (cat) notes.push("Categorie: " + clean(cat[1]));
    }
    if (out.type === "identity" && !out.number) {
      const doc = upper.match(/\b[A-Z]{2}\d{5}[A-Z]{2}\b/) ||
        upper.match(/\b[A-Z]{2}\d{7}\b/);
      if (doc) out.number = doc[0];
    }
    if (out.type === "health" && !out.number && tessera) out.number = tessera;

    /* --- intestatario --- */
    let surname = "", name = "";
    for (let i = 0; i < upperLines.length; i++) {
      const l = upperLines[i];
      let m;
      if (!surname && (m = l.match(/COGNOME[:\s]+([A-ZÀ-Þ'’\- ]{2,40})$/))) surname = m[1];
      else if (!name && (m = l.match(/(?:^|\s)NOME[:\s]+([A-ZÀ-Þ'’\- ]{2,40})$/)) &&
               !/COGNOME/.test(l)) name = m[1];
      else if (!surname && (m = l.match(/SURNAME[:\s]+([A-Z'’\- ]{2,40})$/))) surname = m[1];
      else if (!name && (m = l.match(/(?:FIRST ?NAME|GIVEN ?NAMES?)[:\s]+([A-Z'’\- ]{2,40})$/))) name = m[1];
      if (out.type === "license") {
        if (!surname && (m = l.match(/^\s*1[.\s]+([A-ZÀ-Þ'’\- ]{2,40})$/))) surname = m[1];
        if (!name && (m = l.match(/^\s*2[.\s]+([A-ZÀ-Þ'’\- ]{2,40})$/))) name = m[1];
      }
    }
    if (name || surname) out.holder = titleCaseName(name + " " + surname);
    if (!out.holder) {
      // carte pagamento: riga tutta maiuscola con 2-4 parole, senza cifre/etichette
      const skip = /VISA|MASTERCARD|MAESTRO|BANCA|BANK|CREDIT|DEBIT|VALID|THRU|EXPIRES|MEMBER|SINCE|GIFT|CARD|CARTA|PATENTE|SANITARIA|IDENTIT|REPUBBLICA|ITALIANA|GUIDA|EUROPEA|UNIONE/;
      for (const l of upperLines) {
        if (/^[A-ZÀ-Þ'’\-]+(?: [A-ZÀ-Þ'’\-]+){1,3}$/.test(l) && !skip.test(l) &&
            l.length >= 5 && l.length <= 40) {
          out.holder = titleCaseName(l);
          break;
        }
      }
    }

    /* --- scadenze e date --- */
    const dates = datesIn(upper);
    const labelNear = (keywords) => {
      for (const d of dates) {
        const before = upper.slice(Math.max(0, d.index - 40), d.index);
        if (keywords.test(before)) return d;
      }
      return null;
    };
    const birth = labelNear(/NASCITA|NATO|BIRTH|3[.\s]/);
    if (birth) notes.push("Data di nascita: " + fmtDate(birth));
    let expiryDate = labelNear(/SCADENZA|SCADE|VALIDIT|4B|EXPIR/);
    if (!expiryDate && dates.length) {
      const future = dates.filter((d) => d.y >= new Date().getFullYear());
      if (future.length) expiryDate = future.reduce((a, b) => (a.y > b.y ? a : b));
    }
    if (expiryDate && out.type !== "credit" && out.type !== "debit" &&
        out.type !== "gift" && out.type !== "payment") {
      out.expiry = fmtDate(expiryDate);
    }
    // scadenza pagamento MM/AA o MM/AAAA
    const payExp = upper.match(/(?:VALID|THRU|SCAD|EXP)[^\d]{0,12}(\d{2})[\/.\-](\d{2,4})\b/) ||
      upper.match(/\b(0[1-9]|1[0-2])[\/](\d{2})\b(?![\/\d])/);
    if (payExp && (out.type === "credit" || out.type === "debit" ||
        out.type === "gift" || out.type === "payment" || !out.expiry)) {
      let y = payExp[2];
      if (y.length === 2) y = "20" + y;
      out.expiry = payExp[1] + "/" + y;
    }

    /* --- MRZ integra/sostituisce --- */
    const mrz = parseMrz(lines);
    if (mrz) {
      if (mrz.holder && !out.holder) out.holder = mrz.holder;
      if (mrz.number && (out.type === "identity" || !out.number)) out.number = mrz.number;
      if (mrz.expiry && !out.expiry) out.expiry = mrz.expiry;
      if (!out.type) out.type = "identity";
    }

    /* --- titolo suggerito --- */
    const titles = { identity: "Carta d’identità", health: "Carta sanitaria",
      license: "Patente", credit: "Carta di credito", debit: "Carta di debito",
      gift: "Gift card", other: "", payment: "Carta di pagamento" };
    out.title = titles[out.type] || "";
    if ((out.type === "credit" || out.type === "debit" || out.type === "gift") &&
        upperLines.length) {
      const bank = upperLines.find((l) => /BANCA|BANK/.test(l) && l.length <= 40);
      if (bank) out.title = titleCaseName(bank);
    }

    out.notes = notes.join("\n");
    for (const k of ["type", "title", "holder", "number", "expiry", "barcodeValue", "notes"]) {
      if (out[k]) out.found.push(k);
    }
    return out;
  }

  const api = { parseOcrText, fixCf, luhn };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  root.NexiOcrParse = api;
})(typeof window !== "undefined" ? window : globalThis);
