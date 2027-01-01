"use strict";
/* NexiCarte — estrazione dati carta da testo OCR (solo locale, nessuna rete).
   Stessa logica in Android (OcrParse.java): tenere allineate.
   parseOcrText(testo, tipoSuggerito) -> campi + confidence per campo.
   mergeParsed(fronte, retro) -> merge intelligente con conflitti segnalati.
   I valori vanno SEMPRE mostrati in anteprima e confermati/modificati
   dall'utente prima di salvare. Il CVV non viene mai estratto né mostrato:
   scrubSensitive() lo rimuove anche dal testo grezzo in anteprima. */
(function (root) {
  const FIELD_LABELS = {
    type: "Tipo", title: "Titolo", holder: "Intestatario", surname: "Cognome",
    name: "Nome", number: "Numero", fiscalCode: "Codice fiscale",
    expiry: "Scadenza", issueDate: "Data di rilascio", validFrom: "Valida dal",
    birthDate: "Data di nascita", birthPlace: "Luogo di nascita",
    residence: "Residenza", address: "Indirizzo", sex: "Sesso",
    height: "Statura", eyes: "Occhi", hair: "Capelli",
    nationality: "Cittadinanza", issuer: "Rilasciata da", categories: "Categorie",
    restrictions: "Prescrizioni / codici", region: "Regione", asl: "ASL / distretto",
    bank: "Banca / emittente", circuit: "Circuito", iban: "IBAN",
    memberSince: "Cliente dal", balance: "Saldo gift card",
    barcodeValue: "Codice a barre / QR", barcodeOther: "Altro codice (altro lato)",
    notes: "Note"
  };
  const EXTRA_KEYS = ["surname", "name", "fiscalCode", "issueDate", "validFrom",
    "birthDate", "birthPlace", "residence", "address", "sex", "height", "eyes",
    "hair", "nationality", "issuer", "categories", "restrictions", "region",
    "asl", "bank", "circuit", "iban", "memberSince", "balance", "barcodeOther"];
  const ALL_KEYS = ["type", "title", "holder", "number", "expiry", "barcodeValue"]
    .concat(EXTRA_KEYS);

  function clean(s) { return (s || "").replace(/\s+/g, " ").trim(); }
  function titleCaseName(s) {
    return clean(s).toLowerCase().replace(/(^|[\s'’-])(\p{L})/gu,
      (m, p, c) => p + c.toUpperCase());
  }
  /* AI locale basica (regole): normalizza confusioni OCR frequenti.
     fuzzyText: 0->O,1->I,5->S,8->B solo in parole quasi alfabetiche
     (etichette/nomi). digitize: lettere->cifre solo vicino a cifre. */
  function fuzzyText(t) {
    return (t || "").replace(/[A-Z0-9À-Þ'’\-]+/g, (tok) => {
      const letters = (tok.match(/[A-ZÀ-Þ]/g) || []).length;
      const digits = (tok.match(/[0-9]/g) || []).length;
      if (!letters || digits > letters) return tok;
      return tok.replace(/0/g, "O").replace(/1/g, "I")
        .replace(/5/g, "S").replace(/8/g, "B");
    });
  }
  function digitize(t) {
    const map = { O:"0", Q:"0", I:"1", L:"1", Z:"2", S:"5", G:"6", B:"8" };
    return (t || "").replace(/[OQILZSGB](?=[0-9 \-\/])|(?<=[0-9 \-\/])[OQILZSGB]/g,
      (c) => map[c] || c);
  }
  /* Rimuove CVV/CVC e PIN dal testo: mai estratti, mai mostrati, mai salvati. */
  function scrubSensitive(text) {
    return (text || "")
      .replace(/\b(CVV2?|CVC2?|CID|SECURITY CODE|CODICE DI SICUREZZA)\b[^\d\n]{0,12}\d{3,4}\b/gi,
        "$1 •••")
      .replace(/\b(PIN)\b[^\d\n]{0,8}\d{4,6}\b/gi, "$1 ••••");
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
  function ibanValid(iban) {
    const s = (iban || "").replace(/[^A-Z0-9]/g, "");
    if (!/^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$/.test(s)) return false;
    const rearranged = s.slice(4) + s.slice(0, 4);
    let rem = 0;
    for (const ch of rearranged) {
      const v = ch >= "0" && ch <= "9" ? ch : String(ch.charCodeAt(0) - 55);
      for (const d of v) rem = (rem * 10 + (d.charCodeAt(0) - 48)) % 97;
    }
    return rem === 1;
  }
  function formatIban(s) {
    return s.replace(/[^A-Z0-9]/g, "").replace(/(.{4})/g, "$1 ").trim();
  }
  /* Corregge i classici errori OCR in un codice fiscale (16 caratteri). */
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
  /* Cifra di controllo ufficiale del codice fiscale. */
  function cfChecksumOk(cf) {
    if (!/^[A-Z0-9]{16}$/.test(cf || "")) return false;
    const odd = { 0:1,1:0,2:5,3:7,4:9,5:13,6:15,7:17,8:19,9:21,
      A:1,B:0,C:5,D:7,E:9,F:13,G:15,H:17,I:19,J:21,K:2,L:4,M:18,N:20,O:11,
      P:3,Q:6,R:8,S:12,T:14,U:16,V:10,W:22,X:25,Y:24,Z:23 };
    let sum = 0;
    for (let i = 0; i < 15; i++) {
      const c = cf[i];
      sum += i % 2 === 0 ? odd[c] : (c >= "0" && c <= "9"
        ? c.charCodeAt(0) - 48 : c.charCodeAt(0) - 65);
    }
    return String.fromCharCode(65 + (sum % 26)) === cf[15];
  }
  function findCf(upper) {
    const tokens = upper.replace(/[^A-Z0-9]/g, " ").split(/\s+/);
    let fallback = "";
    for (const t of tokens) {
      const cf = fixCf(t);
      if (cf && cfChecksumOk(cf)) return cf;
      if (cf && !fallback) fallback = cf;
    }
    if (!fallback) {
      const stream = upper.replace(/[^A-Z0-9]/g, "");
      for (let i = 0; i + 16 <= stream.length; i++) {
        const cf = fixCf(stream.slice(i, i + 16));
        if (cf && cfChecksumOk(cf)) return cf;
        if (cf && !fallback && /^[A-Z]{6}/.test(cf)) fallback = cf;
      }
    }
    return fallback;
  }
  /* Dal CF: anno/mese/giorno di nascita e sesso (giorno > 40 = donna). */
  function cfBirth(cf) {
    if (!cf || cf.length !== 16) return null;
    const months = { A:1,B:2,C:3,D:4,E:5,H:6,L:7,M:8,P:9,R:10,S:11,T:12 };
    const yy = +cf.slice(6, 8), mo = months[cf[8]];
    let dd = +cf.slice(9, 11);
    if (!mo || !dd) return null;
    const sex = dd > 40 ? "F" : "M";
    if (dd > 40) dd -= 40;
    const nowYY = new Date().getFullYear() % 100;
    const year = yy <= nowYY ? 2000 + yy : 1900 + yy;
    return { birthDate: String(dd).padStart(2, "0") + "/" +
      String(mo).padStart(2, "0") + "/" + year, sex };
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
  /* MRZ CIE (TD1, 3 righe) e passaporto (TD3, 2 righe). */
  function parseMrz(lines) {
    const mrz = lines.map((l) => l.replace(/\s/g, "").toUpperCase())
      .filter((l) => l.includes("<<") && /^[A-Z0-9<]{20,}$/.test(l));
    if (!mrz.length) return null;
    const out = {};
    const ymd = (s, future) => {
      const yy = +s.slice(0, 2);
      const year = future ? 2000 + yy
        : (yy <= new Date().getFullYear() % 100 ? 2000 + yy : 1900 + yy);
      return s.slice(4, 6) + "/" + s.slice(2, 4) + "/" + year;
    };
    for (const line of mrz) {
      const nameMatch = line.match(/^([A-Z]+)<<([A-Z<]+)$/);
      if (nameMatch && !out.holder) {
        out.surname = titleCaseName(nameMatch[1].replace(/</g, " "));
        out.name = titleCaseName(nameMatch[2].replace(/</g, " "));
        out.holder = clean(out.name + " " + out.surname);
      }
      // TD1 riga2: nascita(0-5) controllo(6) sesso(7) scadenza(8-13) naz.(15-17)
      if (line.length >= 28 && /^\d{6}\d[MF<]\d{6}/.test(line)) {
        out.birthDate = ymd(line.slice(0, 6), false);
        if (line[7] === "M" || line[7] === "F") out.sex = line[7];
        out.expiry = ymd(line.slice(8, 14), true);
        const nat = line.slice(15, 18).replace(/</g, "");
        if (/^[A-Z]{3}$/.test(nat)) out.nationality = nat === "ITA" ? "Italiana" : nat;
      }
      // TD3 riga2: documento(0-8) controllo(9) naz.(10-12) nascita(13-18)
      // controllo(19) sesso(20) scadenza(21-26)
      if (line.length >= 42 && /^[A-Z0-9<]{9}\d[A-Z]{3}\d{6}\d[MF<]\d{6}/.test(line)) {
        const doc = line.slice(0, 9).replace(/</g, "");
        if (doc) out.number = doc;
        out.nationality = line.slice(10, 13) === "ITA" ? "Italiana" : line.slice(10, 13);
        out.birthDate = ymd(line.slice(13, 19), false);
        if (line[20] === "M" || line[20] === "F") out.sex = line[20];
        out.expiry = ymd(line.slice(21, 27), true);
      }
    }
    const first = mrz.find((l) => l.length >= 28 && l.length < 42 &&
      /^I[A-Z<][A-Z]{3}/.test(l));
    if (first && !out.number) {
      const doc = first.slice(5, 14).replace(/</g, "");
      if (/^[A-Z0-9]{5,}$/.test(doc)) out.number = doc;
    }
    return Object.keys(out).length ? out : null;
  }


  /* Riconoscitore tipo tessera/carta: punteggio da parole, barcode, CF,
     MRZ, categorie patente, circuito/BIN. Restituisce tipo, confidenza,
     motivi leggibili e alternative: l'utente conferma sempre in anteprima. */
  function circuitFromBin(digits) {
    const d = (digits || "").replace(/[^0-9]/g, "");
    if (/^4/.test(d)) return "Visa";
    if (/^(5[1-5]|2[2-7])/.test(d)) return "Mastercard";
    if (/^3[47]/.test(d)) return "American Express";
    if (/^(6759|676[1-3]|5018|5020|5038|6304|5893|6759)/.test(d)) return "Maestro";
    if (/^35/.test(d)) return "JCB";
    if (/^62/.test(d)) return "UnionPay";
    return "";
  }
  function detectType(rawText, barcodeValue, typeHint) {
    const upper = fuzzyText(scrubSensitive(rawText || "").toUpperCase());
    const barcode = String(barcodeValue || "").replace(/\s/g, "");
    const scores = {}, reasons = {};
    const add = (type, pts, why) => {
      scores[type] = (scores[type] || 0) + pts;
      (reasons[type] = reasons[type] || []).push(why);
    };
    if (/PATENTE|DRIVING LICEN[CS]E|PERMIS DE CONDUIRE/.test(upper)) add("license", 62, "scritta «Patente»");
    if (/\b4[ABC]\b/.test(upper) && /\b9\b/.test(upper)) add("license", 24, "campi patente 4a/4b/9");
    if (/^(AM|A1|A2|A|B1|B|C1E|C1|CE|C|D1E|D1|DE|D|BE)\b.*\d{2}[\/.\-]\d{2}[\/.\-]\d{4}/m.test(upper)) add("license", 34, "tabella categorie patente");
    if (/CARTA D.?IDENTIT|IDENTITY CARD|CARTE D.?IDENTIT/.test(upper)) add("identity", 62, "scritta «Carta d’identità»");
    if (/\bCIE\b/.test(upper) && /REPUBBLICA ITALIANA|MINISTERO DELL.?INTERNO/.test(upper)) add("identity", 48, "CIE / Repubblica Italiana");
    if (/I<ITA|IDITA/.test(upper.replace(/\s/g, ""))) add("identity", 55, "MRZ carta d’identità");
    if (/COMUNE DI/.test(upper) && /STATURA|OCCHI|CAPELLI/.test(upper)) add("identity", 30, "Comune + statura/occhi/capelli");
    if (/TESSERA SANITARIA|CARTA REGIONALE DEI SERVIZI|EUROPEAN HEALTH/.test(upper)) add("health", 62, "scritta «Tessera sanitaria»");
    if (/CODICE FISCALE/.test(upper)) add("health", 30, "etichetta codice fiscale");
    if (/^80\d{18}$/.test(barcode)) add("health", 58, "barcode tessera sanitaria (20 cifre)");
    if (/\bASL\b/.test(upper) && findCf(upper)) add("health", 26, "ASL + codice fiscale");
    if (/GIFT ?CARD|CARTA REGALO|BUONO (?:ACQUISTO|REGALO)|GIFT VOUCHER/.test(upper)) add("gift", 62, "scritta «Gift card / Carta regalo»");
    if (/(SALDO|BALANCE|VALORE)[:\s]*€?\s*\d/.test(upper) && barcode) add("gift", 18, "saldo + barcode");
    if (/\bDEBIT\b|CARTA DI DEBITO|BANCOMAT|PAGOBANCOMAT|V ?PAY|MAESTRO/.test(upper)) add("debit", 58, "scritta debito/Bancomat/Maestro");
    if (/CREDIT CARD|CARTA DI CREDITO|\bCREDIT\b/.test(upper)) add("credit", 60, "scritta «Carta di credito»");
    if (/AMERICAN EXPRESS|\bAMEX\b/.test(upper)) add("credit", 42, "American Express");
    const payNum = (upper.replace(/[OQ]/g, "0").match(/(?:\d[ \-]?){12,18}\d/g) || [])
      .map((x) => x.replace(/[^0-9]/g, ""))
      .find((d) => d.length >= 13 && d.length <= 19 && luhn(d) && !/^80\d{18}$/.test(d));
    const circuitWord = (upper.match(/\b(VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|AMEX|PAGOBANCOMAT|BANCOMAT|CIRRUS|UNIONPAY|JCB)\b/) || [])[1] || "";
    if (payNum) {
      add("payment", 46, "numero carta valido (Luhn)");
      const binCircuit = circuitFromBin(payNum);
      if (binCircuit) add("payment", 10, "circuito dal numero: " + binCircuit);
    }
    if (circuitWord && !scores.debit && !scores.credit) add("payment", 30, "circuito " + circuitWord);
    if (/REPUBBLICA ITALIANA/.test(upper) && !scores.identity && !scores.license && !scores.health) add("identity", 22, "Repubblica Italiana");
    if (typeHint && scores[typeHint]) add(typeHint, 6, "tipo già scelto nel modulo");
    const ranked = Object.keys(scores).sort((a, b) => scores[b] - scores[a]);
    if (!ranked.length) {
      return { type: typeHint || "other", confidence: typeHint ? 50 : 40,
        reasons: typeHint ? ["tipo già scelto nel modulo"] : ["nessun segnale certo: controlla tu"],
        alternatives: [], circuit: circuitWord || (payNum ? circuitFromBin(payNum) : "") };
    }
    // un tipo specifico credibile batte sempre il generico "payment"
    const specific = ranked.find((t) => ["debit","credit","gift"].includes(t) && scores[t] >= 40);
    if (specific) delete scores.payment;
    let best = Object.keys(scores).sort((a, b) => scores[b] - scores[a])[0];
    const ranked2 = Object.keys(scores).sort((a, b) => scores[b] - scores[a]);
    // Visa/Mastercard senza scritta credito/debito: non inventare, è "payment"
    const top = scores[best], second = ranked2[1] ? scores[ranked2[1]] : 0;
    let confidence = Math.max(45, Math.min(98, Math.round(52 + top * 0.55 - Math.max(0, second - 18) * 0.35)));
    if (top >= 58 && top - second >= 25) confidence = Math.max(confidence, 94);
    return { type: best, confidence,
      reasons: reasons[best] || [],
      alternatives: ranked2.slice(1, 3).map((t) => ({ type: t, score: scores[t] })),
      circuit: circuitWord ? titleCaseName(circuitWord === "AMEX" ? "American Express" : circuitWord)
        : (payNum ? circuitFromBin(payNum) : "") };
  }

  function parseOcrText(rawText, typeHint, barcodeHint) {
    const text = scrubSensitive(rawText || "").replace(/\r/g, "");
    const upper = text.toUpperCase();
    const lines = text.split("\n").map(clean).filter(Boolean);
    const upperLines = lines.map((l) => fuzzyText(l.toUpperCase()));
    const out = { type: "", title: "", holder: "", number: "", expiry: "",
      barcodeValue: "", barcodeFormat: "", notes: "", found: [],
      confidence: {}, conflicts: [] };
    for (const k of EXTRA_KEYS) out[k] = "";
    const conf = out.confidence;
    function set(key, value, c) {
      value = clean(value);
      if (!value) return;
      if (!out[key] || (conf[key] || 0) < c) { out[key] = value; conf[key] = c; }
    }

    /* --- tipo tessera/carta: riconoscitore a punteggio --- */
    const detected = detectType(text, barcodeHint || "", typeHint || "");
    let type = detected.type === "other" && !typeHint ? "" : detected.type;
    set("type", type, detected.confidence);
    out.typeReasons = detected.reasons;
    out.typeAlternatives = detected.alternatives;
    if (detected.circuit) set("circuit", detected.circuit, 88);
    const payable = ["credit", "debit", "gift", "payment"].includes(type);

    /* --- codice fiscale / tessera sanitaria --- */
    const cf = findCf(upper);
    if (cf) set("fiscalCode", cf, cfChecksumOk(cf) ? 98 : 82);
    const tessera = (upper.replace(/[^0-9]/g, " ").match(/\b80\d{18}\b/) || [])[0] || "";
    if (tessera) set("barcodeValue", tessera, 94);
    if (cf && (type === "health" || !type)) {
      set("number", cf, cfChecksumOk(cf) ? 96 : 80);
      if (!type || type === "other") { type = "health"; set("type", type, 88); out.typeReasons = ["codice fiscale valido"]; }
    }

    /* --- IBAN (validato mod-97) --- */
    const ibanCandidates = upper.replace(/[^A-Z0-9]/g, " ").split(/\s+/)
      .filter((t) => /^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$/.test(t));
    const ibanJoined = (upper.match(/\b[A-Z]{2}\d{2}(?:[ ]?[A-Z0-9]{4}){3,7}(?:[ ]?[A-Z0-9]{1,3})?\b/g) || [])
      .map((s) => s.replace(/[^A-Z0-9]/g, ""));
    for (const cand of ibanCandidates.concat(ibanJoined)) {
      if (ibanValid(cand)) { set("iban", formatIban(cand), 98); break; }
    }

    /* --- numero carta di pagamento / gift (Luhn preferito) --- */
    if (!out.number || payable) {
      const candidates = [];
      const re = /(?:\d[ \-]?){12,18}\d/g;
      let m;
      const flat = digitize(upper);
      while ((m = re.exec(flat)) !== null) {
        const digits = m[0].replace(/[^0-9]/g, "");
        if (digits.length >= 13 && digits.length <= 19 && digits !== tessera &&
            !(out.iban && out.iban.replace(/[^0-9]/g, "").includes(digits))) {
          candidates.push(digits);
        }
      }
      const good = candidates.find(luhn) || candidates[0] || "";
      if (good && (type !== "health" || !cf)) {
        set("number", good, luhn(good) ? 97 : 72);
      }
      if (good && (!type || type === "other")) { type = "payment"; set("type", type, 80); out.typeReasons = ["numero carta valido (Luhn)"]; }
    }

    /* --- campi etichettati generici (valore sulla riga o sulla successiva) --- */
    function labeled(labelRe, valueRe) {
      for (let i = 0; i < upperLines.length; i++) {
        const m = upperLines[i].match(labelRe);
        if (!m) continue;
        let v = clean(m[1] || "");
        if (!v && i + 1 < upperLines.length) v = upperLines[i + 1];
        if (valueRe) {
          const vm = v.match(valueRe);
          v = vm ? clean(vm[1] || vm[0]) : "";
        }
        if (v) return v;
      }
      return "";
    }
    const nameVal = /([A-ZÀ-Þ'’\- ]{2,40})$/;
    let surname = labeled(/COGNOME[:\s]*(.*)$/, nameVal) ||
      labeled(/SURNAME[:\s]*(.*)$/, nameVal);
    let name = labeled(/(?:^|\s)NOME[:\s]*(.*)$/, nameVal) ||
      labeled(/(?:FIRST ?NAME|GIVEN ?NAMES?)[:\s]*(.*)$/, nameVal);
    if (surname) surname = surname.replace(/\s+NOME\b.*$/, "").trim();
    if (surname && /COGNOME|NOME/.test(surname)) surname = "";
    if (name && /COGNOME/.test(name)) name = "";
    if (type === "license") {
      if (!surname) surname = labeled(/^\s*1[.\s]+(.*)$/, nameVal);
      if (!name) name = labeled(/^\s*2[.\s]+(.*)$/, nameVal);
    }
    if (surname) set("surname", titleCaseName(surname), 92);
    if (name) set("name", titleCaseName(name), 92);
    if (name || surname) {
      set("holder", titleCaseName(name + " " + surname), 92);
    }

    const birthPlace = labeled(/(?:LUOGO DI NASCITA|NATO A|NATA A|PLACE OF BIRTH)[:\s]*(.*)$/,
      /([A-ZÀ-Þ'’\- ()]{2,50})$/);
    if (birthPlace && !/\d{2}\//.test(birthPlace)) {
      set("birthPlace", titleCaseName(birthPlace.replace(/\([A-Z]{2}\)/, "").trim()) +
        (/\(([A-Z]{2})\)/.test(birthPlace) ? " (" + birthPlace.match(/\(([A-Z]{2})\)/)[1] + ")" : ""), 90);
    }
    if (type === "license") {
      // campo 3: "01/01/1980 ROMA" oppure "ROMA 01/01/1980"
      const f3 = labeled(/^\s*3[.\s]+(.*)$/);
      if (f3) {
        const place = clean(f3.replace(/\d{2}[\/.\-]\d{2}[\/.\-]\d{4}/, ""));
        if (/^[A-ZÀ-Þ'’\- ]{2,40}$/.test(place)) set("birthPlace", titleCaseName(place), 90);
      }
    }
    const residence = labeled(/(?:RESIDENZA|DOMICILIO)[:\s]*(.*)$/,
      /([A-ZÀ-Þ0-9'’\- ,.]{3,70})$/);
    if (residence) set("residence", titleCaseName(residence), 88);
    const addressLine = upperLines.find((l) =>
      /^(VIA|VIALE|PIAZZA|CORSO|LARGO|STRADA|LOCALITÀ|LOCALITA)\s+[A-ZÀ-Þ0-9'’\- ,.]{3,60}$/.test(l));
    if (addressLine) set("address", titleCaseName(addressLine), 85);
    const sex = labeled(/(?:SESSO|SEX)[:\s]*([MF])\b/);
    if (sex) set("sex", sex, 92);
    const height = labeled(/(?:STATURA|ALTEZZA|HEIGHT)[:\s]*(\d[.,]\d{2}|\d{3})\s*(?:M|CM)?/);
    if (height) set("height", height.replace(",", ".") + (height.length === 3 ? " cm" : " m"), 88);
    const eyes = labeled(/(?:OCCHI|EYES)[:\s]*([A-ZÀ-Þ]{3,15})/);
    if (eyes) set("eyes", titleCaseName(eyes), 85);
    const hair = labeled(/(?:CAPELLI|HAIR)[:\s]*([A-ZÀ-Þ]{3,15})/);
    if (hair) set("hair", titleCaseName(hair), 85);
    const nationality = labeled(/(?:CITTADINANZA|NAZIONALITÀ|NAZIONALITA|NATIONALITY)[:\s]*([A-ZÀ-Þ ]{3,30})$/);
    if (nationality) set("nationality", titleCaseName(nationality), 90);
    const issuer = labeled(/(?:RILASCIATA DA|RILASCIATO DA|EMESSA DA|ISSUED BY)[:\s]*(.*)$/,
      /([A-ZÀ-Þ0-9'’\- ,.]{3,60})$/);
    if (issuer) set("issuer", titleCaseName(issuer), 88);
    const comune = labeled(/COMUNE DI\s+([A-ZÀ-Þ'’\- ]{2,40})$/);
    if (comune && (type === "identity" || !out.issuer)) {
      set("issuer", "Comune di " + titleCaseName(comune), 85);
    }
    const region = labeled(/REGIONE\s+([A-ZÀ-Þ'’\- ]{3,30})$/);
    if (region) set("region", titleCaseName(region), 88);
    const asl = labeled(/\bASL[:\s]*([A-ZÀ-Þ0-9'’\- ]{2,40})$/);
    if (asl) set("asl", "ASL " + titleCaseName(asl), 85);
    if (type === "license") {
      const f4c = labeled(/4C[.\s]+([A-ZÀ-Þ0-9'’\- ]{3,40})$/);
      if (f4c) set("issuer", titleCaseName(f4c), 90);
      const n5 = labeled(/^\s*5[.\s]+([A-Z0-9]{8,12})\b/);
      if (n5) set("number", n5, 94);
      const cat9 = labeled(/^\s*9[.\s]+([A-Z][A-Z0-9+\s]{0,20})$/);
      if (cat9) set("categories", clean(cat9), 90);
      const restr0 = labeled(/(?:PRESCRIZIONI|RESTRIZIONI|CODICI|RESTRICTIONS)[:\s]*([0-9., ]{2,40})$/);
      if (restr0) set("restrictions", clean(restr0), 85);
      const restr = labeled(/(?:PRESCRIZIONI|RESTRIZIONI|CODICI|RESTRICTIONS)[:\s]*([0-9., ]{2,40})$/);
      if (restr) set("restrictions", clean(restr), 85);
    }
    // retro patente: tabella categorie con date (anche senza tipo noto)
    {
      const cats = [];
      for (const l of upperLines) {
        const cm = l.match(/^(AM|A1|A2|A|B1|B|C1E|C1|CE|C|D1E|D1|DE|D|BE)\b.*\d{2}[\/.\-]\d{2}[\/.\-]\d{4}/);
        if (cm && !cats.includes(cm[1])) cats.push(cm[1]);
      }
      if (cats.length) {
        set("categories", cats.join(", "), 88);
        if (!type || type === "other") { type = "license"; set("type", type, 82); out.typeReasons = ["tabella categorie patente"]; }
      }
    }
    if (type === "identity") {
      const doc = upper.match(/\b[A-Z]{2}\d{5}[A-Z]{2}\b/) ||
        upper.match(/\b[A-Z]{2}\d{7}\b/);
      if (doc) set("number", doc[0], 94);
    }
    if (type === "health" && !out.number && tessera) set("number", tessera, 90);

    /* --- banca / circuito / gift --- */
    const bankLine = upperLines.find((l) => /BANCA|BANK|POSTEPAY|CASSA/.test(l) && l.length <= 45);
    if (bankLine && payable) set("bank", titleCaseName(bankLine), 85);
    const circuit = (upper.match(/\b(VISA|MASTERCARD|MAESTRO|AMERICAN EXPRESS|AMEX|PAGOBANCOMAT|BANCOMAT|CIRRUS|UNIONPAY|JCB)\b/) || [])[1];
    if (circuit && payable) {
      set("circuit", titleCaseName(circuit === "AMEX" ? "American Express" : circuit), 92);
    }
    const balance = upper.match(/(?:SALDO|BALANCE|VALORE)[:\s]*€?\s*(\d{1,4}[.,]\d{2})\s*€?/);
    if (balance && type === "gift") set("balance", "€ " + balance[1].replace(".", ","), 85);

    /* --- intestatario euristico carte pagamento --- */
    if (!out.holder) {
      const skip = /VISA|MASTERCARD|MAESTRO|BANCA|BANK|CREDIT|DEBIT|VALID|THRU|EXPIRES|MEMBER|SINCE|GIFT|CARD|CARTA|PATENTE|SANITARIA|IDENTIT|REPUBBLICA|ITALIANA|GUIDA|EUROPEA|UNIONE|REGIONE|COMUNE/;
      for (const l of upperLines) {
        if (/^[A-ZÀ-Þ'’\-]+(?: [A-ZÀ-Þ'’\-]+){1,3}$/.test(l) && !skip.test(l) &&
            l.length >= 5 && l.length <= 40) {
          set("holder", titleCaseName(l), 65);
          break;
        }
      }
    }

    /* --- date etichettate --- */
    const dates = datesIn(digitize(upper));
    const labelNear = (keywords, window) => {
      for (const d of dates) {
        const before = fuzzyText(upper.slice(Math.max(0, d.index - (window || 42)), d.index));
        if (keywords.test(before)) return d;
      }
      return null;
    };
    const birth = labelNear(/NASCITA|NATO|NATA|BIRTH|(?:^|\n)\s*3[.\s]/);
    if (birth) set("birthDate", fmtDate(birth), 92);
    const issue = labelNear(/RILASCIO|EMISSIONE|ISSUE|4A[.\s]/);
    if (issue) set("issueDate", fmtDate(issue), 90);
    let expiryDate = labelNear(/SCADENZA|SCADE|VALIDIT|4[B8][.\s]|EXPIR|VALIDA FINO/);
    if (expiryDate) set("expiry", fmtDate(expiryDate), 92);
    if (!expiryDate && dates.length && !payable) {
      const future = dates.filter((d) => d.y >= new Date().getFullYear());
      if (future.length) {
        expiryDate = future.reduce((a, b) => (a.y > b.y ? a : b));
        set("expiry", fmtDate(expiryDate), 68);
      }
    }
    const member = upper.match(/(?:MEMBER SINCE|CLIENTE DAL|VALID FROM|DAL)\s*[:\s]*(\d{2})[\/.\-](\d{2,4})\b/);
    if (member && payable) {
      let y = member[2]; if (y.length === 2) y = "20" + y;
      set("memberSince", member[1] + "/" + y, 85);
    }
    const payExp = digitize(upper).match(/(?:VALID|THRU|SCAD|EXP)[^\d]{0,12}(\d{2})[\/.\-](\d{2,4})\b/) ||
      digitize(upper).match(/\b(0[1-9]|1[0-2])[\/](\d{2})\b(?![\/\d])/);
    if (payExp && (payable || !out.expiry)) {
      let y = payExp[2];
      if (y.length === 2) y = "20" + y;
      set("expiry", payExp[1] + "/" + y, payable ? 92 : 70);
    }

    /* --- MRZ: fonte molto affidabile --- */
    const mrz = parseMrz(lines);
    if (mrz) {
      for (const k of Object.keys(mrz)) set(k, mrz[k], 96);
      if (!type || type === "other") { type = "identity"; set("type", type, 94); out.typeReasons = ["MRZ documento"]; }
    }
    /* --- nascita/sesso derivati dal CF se mancanti --- */
    if (cf && (!out.birthDate || !out.sex)) {
      const derived = cfBirth(cf);
      if (derived) {
        if (!out.birthDate) set("birthDate", derived.birthDate, 72);
        if (!out.sex) set("sex", derived.sex, 72);
      }
    }

    /* --- titolo suggerito --- */
    const titles = { identity: "Carta d’identità", health: "Carta sanitaria",
      license: "Patente", credit: "Carta di credito", debit: "Carta di debito",
      gift: "Gift card", other: "", payment: "Carta di pagamento" };
    set("title", titles[type] || "", 80);
    if (payable && out.bank) set("title", out.bank, 85);

    out.notes = buildNotes(out);
    out.found = ALL_KEYS.filter((k) => out[k]);
    return out;
  }

  function buildNotes(o) {
    const lines = [];
    for (const k of EXTRA_KEYS) {
      if (!o[k]) continue;
      if ((k === "surname" || k === "name") && o.holder) continue;
      if (k === "fiscalCode" && o.number === o.fiscalCode) continue;
      if (k === "bank" && o.title === o.bank) continue;
      lines.push(FIELD_LABELS[k] + ": " + o[k]);
    }
    return lines.join("\n");
  }

  function normVal(v) {
    return clean(v).toUpperCase().replace(/[^A-Z0-9]/g, "");
  }
  /* Merge fronte+retro: vince la confidenza più alta; a pari confidenza il
     retro per barcode/scandenza/numero (spesso più chiari), il fronte per
     intestatario/titolo/tipo. I conflitti vengono segnalati, mai nascosti. */
  function mergeParsed(front, back) {
    if (!front) return back;
    if (!back) return front;
    const out = { barcodeFormat: "", notes: "", found: [], confidence: {},
      conflicts: [] };
    for (const k of ALL_KEYS) out[k] = "";
    const backPreferred = { barcodeValue: 1, expiry: 1, number: 1, iban: 1,
      fiscalCode: 1, residence: 1, address: 1, categories: 1 };
    for (const k of ALL_KEYS) {
      const fv = front[k] || "", bv = back[k] || "";
      const fc = (front.confidence || {})[k] || (fv ? 60 : 0);
      const bc = (back.confidence || {})[k] || (bv ? 60 : 0);
      if (fv && bv && normVal(fv) !== normVal(bv)) {
        let chosen, side, c;
        if (fc !== bc) {
          chosen = fc > bc ? fv : bv; side = fc > bc ? "fronte" : "retro";
          c = Math.max(fc, bc);
        } else if (backPreferred[k]) {
          chosen = bv; side = "retro"; c = bc;
        } else {
          chosen = fv; side = "fronte"; c = fc;
        }
        out[k] = chosen; out.confidence[k] = c;
        out.conflicts.push({ field: k, label: FIELD_LABELS[k] || k,
          front: fv, back: bv, chosen: chosen, side: side });
        if (k === "barcodeValue") {
          out.barcodeOther = side === "retro" ? fv : bv;
          out.confidence.barcodeOther = side === "retro" ? fc : bc;
          out.barcodeFormat = side === "retro"
            ? (back.barcodeFormat || "") : (front.barcodeFormat || "");
        }
      } else if (fv || bv) {
        const useFront = fv && (!bv || fc >= bc);
        out[k] = useFront ? fv : bv;
        out.confidence[k] = useFront ? fc : bc;
        if (k === "barcodeValue") {
          out.barcodeFormat = useFront
            ? (front.barcodeFormat || "") : (back.barcodeFormat || "");
        }
      }
    }
    if (!out.barcodeFormat) {
      out.barcodeFormat = front.barcodeFormat || back.barcodeFormat || "";
    }
    // note extra da entrambi i lati, senza duplicati
    const noteLines = [];
    for (const src of [buildNotes(out), front.notes || "", back.notes || ""]) {
      for (const line of src.split("\n")) {
        if (line && !noteLines.includes(line)) noteLines.push(line);
      }
    }
    out.notes = noteLines.join("\n");
    out.typeReasons = (out.type === front.type ? front.typeReasons : back.typeReasons) || [];
    out.typeAlternatives = (out.type === front.type ? front.typeAlternatives : back.typeAlternatives) || [];
    out.found = ALL_KEYS.filter((k) => out[k]);
    return out;
  }

  /* Consenso multi-pass (AI locale basica): più letture OCR della stessa
     foto votano campo per campo; accordo = confidenza più alta, disaccordo
     = vince il punteggio totale e il conflitto resta segnalato. */
  function combinePasses(list) {
    const passes = (list || []).filter(Boolean);
    if (!passes.length) return null;
    if (passes.length === 1) return passes[0];
    const out = { barcodeFormat: "", notes: "", found: [], confidence: {},
      conflicts: [] };
    for (const k of ALL_KEYS) out[k] = "";
    for (const k of ALL_KEYS) {
      const votes = {};
      passes.forEach((p, idx) => {
        const v = p[k] || "";
        if (!v) return;
        const key = normVal(v);
        const c = (p.confidence || {})[k] || 60;
        if (!votes[key]) votes[key] = { value: v, score: 0, count: 0, best: 0 };
        votes[key].score += c; votes[key].count++;
        votes[key].best = Math.max(votes[key].best, c);
        if (k === "barcodeValue" && p.barcodeFormat && !out.barcodeFormat)
          out.barcodeFormat = p.barcodeFormat;
      });
      const ranked = Object.values(votes).sort((a, b) =>
        b.score - a.score || b.best - a.best);
      if (!ranked.length) continue;
      const win = ranked[0];
      out[k] = win.value;
      out.confidence[k] = Math.min(99, win.best + (win.count > 1 ? 4 : 0));
      if (ranked.length > 1 && k !== "title") {
        out.conflicts.push({ field: k, label: FIELD_LABELS[k] || k,
          front: win.value, back: ranked[1].value, chosen: win.value,
          side: "lettura più affidabile" });
      }
    }
    const src = passes.find((p) => p.type === out.type) || passes[0];
    out.typeReasons = src.typeReasons || [];
    out.typeAlternatives = src.typeAlternatives || [];
    out.notes = buildNotes(out);
    out.found = ALL_KEYS.filter((k) => out[k]);
    return out;
  }

  const api = { parseOcrText, mergeParsed, combinePasses, detectType, circuitFromBin, scrubSensitive, fixCf, luhn,
    ibanValid, cfChecksumOk, FIELD_LABELS, ALL_KEYS, EXTRA_KEYS };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  root.NexiOcrParse = api;
})(typeof window !== "undefined" ? window : globalThis);
