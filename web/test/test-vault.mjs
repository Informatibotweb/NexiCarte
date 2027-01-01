// Test NexiCarte web — eseguire con: node test/test-vault.mjs
// 1) Roundtrip del formato vault CONDIVISO con Android usando node:crypto
//    (PBKDF2-SHA256 + AES-256-GCM: stessi parametri di WebCrypto subtle).
// 2) Cross-check WebCrypto (globalThis.crypto.subtle in Node) <-> node:crypto:
//    un vault cifrato con WebCrypto si decifra con node:crypto e viceversa.
// 3) Controlli statici su index.html: nessun campo CVV, nessuna chiamata di
//    rete, nessun CDN/URL esterno, localStorage solo per il vault cifrato.
import { pbkdf2Sync, createCipheriv, createDecipheriv, randomBytes } from "node:crypto";
import { readFileSync, existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const webDir = join(here, "..");
let failures = 0;
function check(name, cond) {
  console.log((cond ? "OK   " : "FAIL ") + name);
  if (!cond) failures++;
}

const ITER = 600000;
const password = "frase-lunga-di-prova-42!";
const cards = [{
  id: "abc123", type: "health", title: "Carta sanitaria", holder: "Mario Rossi",
  number: "RSSMRA80A01H501U", expiry: "12/2030", notes: "prova àèé",
  barcodeValue: "RSSMRA80A01H501U", barcodeFormat: "CODE128",
  frontPhoto: "", backPhoto: "", color: "#7c3aed", created: 1735689600000
}, {
  id: "def456", type: "payment", title: "Bancomat", holder: "Mario Rossi",
  number: "4242424242424242", expiry: "01/2029", notes: "",
  barcodeValue: "5901234123457", barcodeFormat: "EAN13",
  frontPhoto: "data:image/jpeg;base64,/9j/2Q==", backPhoto: "",
  color: "#06b6d4", created: 1735689600001
}];
const plaintext = Buffer.from(JSON.stringify({ cards }), "utf8");

// --- cifra con node:crypto nel formato condiviso ---
function encryptNode(pw, pt) {
  const salt = randomBytes(16), iv = randomBytes(12);
  const key = pbkdf2Sync(pw, salt, ITER, 32, "sha256");
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  const ct = Buffer.concat([cipher.update(pt), cipher.final(), cipher.getAuthTag()]);
  return {
    app: "NexiCarte", v: 1, kdf: "PBKDF2-SHA256", iter: ITER,
    salt: salt.toString("base64"), iv: iv.toString("base64"), ct: ct.toString("base64")
  };
}
function decryptNode(pw, vault) {
  const key = pbkdf2Sync(pw, Buffer.from(vault.salt, "base64"), vault.iter, 32, "sha256");
  const raw = Buffer.from(vault.ct, "base64");
  const decipher = createDecipheriv("aes-256-gcm", key, Buffer.from(vault.iv, "base64"));
  decipher.setAuthTag(raw.subarray(raw.length - 16));
  return Buffer.concat([decipher.update(raw.subarray(0, raw.length - 16)), decipher.final()]);
}

const vault = encryptNode(password, plaintext);
check("formato: app/v/kdf/iter", vault.app === "NexiCarte" && vault.v === 1 &&
  vault.kdf === "PBKDF2-SHA256" && vault.iter === 600000);
check("formato: salt 16B, iv 12B",
  Buffer.from(vault.salt, "base64").length === 16 && Buffer.from(vault.iv, "base64").length === 12);
check("formato: solo le 7 chiavi previste",
  JSON.stringify(Object.keys(vault).sort()) ===
  JSON.stringify(["app", "ct", "iter", "iv", "kdf", "salt", "v"]));
const roundtrip = JSON.parse(decryptNode(password, vault).toString("utf8"));
check("roundtrip node:crypto: carte identiche",
  JSON.stringify(roundtrip.cards) === JSON.stringify(cards));
check("nessun plaintext nel vault serializzato",
  !JSON.stringify(vault).includes("RSSMRA") && !JSON.stringify(vault).includes("424242"));
let wrongPwFailed = false;
try { decryptNode("password-sbagliata-1", vault); } catch { wrongPwFailed = true; }
check("password errata: decifratura rifiutata (tag GCM)", wrongPwFailed);
let tamperFailed = false;
try {
  const tampered = { ...vault, ct: Buffer.from(vault.ct, "base64").map((b, i) => i === 0 ? b ^ 1 : b).toString("base64") };
  decryptNode(password, tampered);
} catch { tamperFailed = true; }
check("ciphertext manomesso: decifratura rifiutata", tamperFailed);

// --- cross-check WebCrypto (stessa API del browser) ---
const subtle = globalThis.crypto.subtle;
async function deriveWeb(pw, salt, iter) {
  const material = await subtle.importKey("raw", new TextEncoder().encode(pw), "PBKDF2", false, ["deriveKey"]);
  return subtle.deriveKey({ name: "PBKDF2", hash: "SHA-256", salt, iterations: iter },
    material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}
const saltW = globalThis.crypto.getRandomValues(new Uint8Array(16));
const ivW = globalThis.crypto.getRandomValues(new Uint8Array(12));
const keyW = await deriveWeb(password, saltW, ITER);
const ctW = new Uint8Array(await subtle.encrypt({ name: "AES-GCM", iv: ivW }, keyW, plaintext));
const vaultFromWeb = {
  app: "NexiCarte", v: 1, kdf: "PBKDF2-SHA256", iter: ITER,
  salt: Buffer.from(saltW).toString("base64"), iv: Buffer.from(ivW).toString("base64"),
  ct: Buffer.from(ctW).toString("base64")
};
check("WebCrypto -> node:crypto (browser -> Android)",
  decryptNode(password, vaultFromWeb).equals(plaintext));
const keyW2 = await deriveWeb(password, Buffer.from(vault.salt, "base64"), vault.iter);
const ptW = await subtle.decrypt({ name: "AES-GCM", iv: Buffer.from(vault.iv, "base64") },
  keyW2, Buffer.from(vault.ct, "base64"));
check("node:crypto -> WebCrypto (Android -> browser)",
  Buffer.from(ptW).equals(plaintext));

// --- controlli statici su index.html ---
const html = readFileSync(join(webDir, "index.html"), "utf8");
check("index: nessun input/campo CVV",
  !/<input[^>]*(cvv|cvc)/i.test(html) && !/(id|name)\s*=\s*"[^"]*(cvv|cvc)/i.test(html));
check("index: avviso 'Non salvare mai il CVV' presente",
  (html.match(/Non salvare mai il CVV/g) || []).length >= 3);
check("index: nessuna chiamata di rete (fetch/XHR/WebSocket/sendBeacon)",
  !/\bfetch\s*\(/.test(html) && !/XMLHttpRequest/.test(html) &&
  !/WebSocket/.test(html) && !/sendBeacon/.test(html));
check("index: nessun URL esterno / CDN a runtime (solo link Wallet cliccato dall'utente, nessun dato)",
  !/https?:\/\/(?!wallet\.google\/)/i.test(html) && !/(src|href)\s*=\s*"\/\//i.test(html));
check("index: CSP connect-src 'self' (solo file OCR dello stesso sito, nessun server dati)",
  html.includes("connect-src 'self'") && !html.includes("connect-src 'none'") &&
  html.includes("worker-src 'self'") && html.includes("'wasm-unsafe-eval'"));
const lsWrites = html.match(/localStorage\.setItem\([^)]*\)/g) || [];
check("index: localStorage scritto solo con la chiave vault",
  lsWrites.length >= 1 && lsWrites.every((s) => s.includes("LS_KEY")));
check("index: chiave localStorage nexicarte.vault.v1", html.includes('"nexicarte.vault.v1"'));
check("index: PBKDF2-SHA256 600000 + AES-GCM 256 + salt16/iv12",
  html.includes("600000") && html.includes('"PBKDF2"') && html.includes('"SHA-256"') &&
  html.includes('"AES-GCM"') && html.includes("length: 256") &&
  html.includes("Uint8Array(16)") && html.includes("Uint8Array(12)"));
check("index: nessun console.log (niente plaintext nei log)", !/console\.log/.test(html));
check("index: auto-lock 45 s + reveal 10 s + blocco immediato uscita",
  html.includes("45 * 1000") && html.includes("10 * 1000") && html.includes("visibilitychange") && html.includes("pagehide"));
check("index: BarcodeDetector + fallback manuale",
  html.includes("BarcodeDetector") && html.includes("a mano"));
check("index: sezioni Documenti/Pagamenti e sottocategorie",
  ["identity", "health", "license", "credit", "debit", "gift", "other", "payment"]
    .every((t) => html.includes('"' + t + '"')) &&
  html.includes("Documenti") && html.includes("Pagamenti") &&
  html.includes("Identità · Sanitaria · Patente") &&
  html.includes("Credito · Debito · Gift card · Altre"));
check("index: animazioni originali + reduced motion",
  html.includes("@keyframes aurora-a") && html.includes("@keyframes card-in") &&
  html.includes("prefers-reduced-motion") && html.includes("nessun codice, asset o design proprietario copiato"));
check("index: Code128 + EAN13 + QR locali",
  html.includes("CODE128") && html.includes("EAN13") && html.includes("qrcode(") &&
  html.includes("vendor/JsBarcode.all.min.js") && html.includes("vendor/qrcode.min.js"));
for (const f of ["vendor/JsBarcode.all.min.js", "vendor/qrcode.min.js",
                 "vendor/LICENSE-JsBarcode.txt", "vendor/LICENSE-qrcode-generator.txt"]) {
  check("vendor presente: " + f, existsSync(join(webDir, f)));
}
check("vendor: licenze MIT",
  readFileSync(join(webDir, "vendor/LICENSE-JsBarcode.txt"), "utf8").includes("MIT License") &&
  readFileSync(join(webDir, "vendor/LICENSE-qrcode-generator.txt"), "utf8").includes("MIT License"));

check("index: OCR locale con anteprima/conferma, nessun invio a server",
  html.includes("ocr-parse.js") && html.includes("vendor/tesseract.min.js") &&
  html.includes("vendor/tessdata") && html.includes("ita+eng") &&
  html.includes("Anteprima dati letti") && html.includes("Usa questi dati") &&
  html.includes("capture=\"environment\"") && html.includes("cacheMethod: \"none\""));
for (const f of ["vendor/tesseract.min.js", "vendor/worker.min.js",
                 "vendor/tesseract-core-lstm.wasm.js",
                 "vendor/tessdata/ita.traineddata.gz",
                 "vendor/tessdata/eng.traineddata.gz",
                 "vendor/LICENSE-tesseract.js.txt",
                 "vendor/LICENSE-tesseract-ocr.txt", "ocr-parse.js"]) {
  check("vendor OCR presente: " + f, existsSync(join(webDir, f)));
}
check("vendor OCR: licenze Apache-2.0",
  readFileSync(join(webDir, "vendor/LICENSE-tesseract.js.txt"), "utf8").includes("Apache License") &&
  readFileSync(join(webDir, "vendor/LICENSE-tesseract-ocr.txt"), "utf8").includes("Apache License"));

// --- parser OCR (stessi casi del mirror Java OcrParse) ---
import { createRequire } from "node:module";
const { parseOcrText } = createRequire(import.meta.url)(join(webDir, "ocr-parse.js"));
const sanitaria = parseOcrText(
  "Cognome ROSSI\nNome MARIO\nCodice Fiscale RSSMRA80A01H501U\n" +
  "Data di nascita 01/01/1980\nScadenza 31/12/2030\nNumero tessera 80380001234567890123", "");
check("OCR sanitaria: tipo/intestatario/CF/scadenze/barcode",
  sanitaria.type === "health" && sanitaria.holder === "Mario Rossi" &&
  sanitaria.number === "RSSMRA80A01H501U" && sanitaria.expiry === "31/12/2030" &&
  sanitaria.barcodeValue === "80380001234567890123");
const carta = parseOcrText(
  "BANCA ESEMPIO\n4242 4242 4242 4242\nVALID THRU 12/28\nMARIO ROSSI", "");
check("OCR pagamento: numero Luhn/scandenza/intestatario",
  carta.number === "4242424242424242" && carta.expiry === "12/2028" &&
  carta.holder === "Mario Rossi");
const patente = parseOcrText(
  "PATENTE DI GUIDA\n1. ROSSI\n2. MARIO\n3. 01/01/1980 ROMA\n" +
  "4a. 01/01/2020 4b. 01/01/2030\n5. U1AB123456C\n9. B", "");
check("OCR patente: numero/scandenza 4b/categorie",
  patente.type === "license" && patente.number === "U1AB123456C" &&
  patente.expiry === "01/01/2030" && patente.notes.includes("Categorie: B"));
const cfErr = parseOcrText(
  "TESSERA SANITARIA\nCOGNOME BIANCHI\nNOME LUCA\nBNCLCU85B15F2O5X\nSCADENZA 15/06/2029", "");
check("OCR codice fiscale: correzione O->0 in posizione numerica",
  cfErr.number === "BNCLCU85B15F205X" && cfErr.holder === "Luca Bianchi");
const mrz = parseOcrText(
  "IDITACA12345AA7<<<<<<<<<<<<<<<\n8001011M3001019ITA<<<<<<<<<<<<\n" +
  "ROSSI<<MARIO<<<<<<<<<<<<<<<<<<", "");
check("OCR MRZ CIE: numero/intestatario/scandenza",
  mrz.number === "CA12345AA" && mrz.holder === "Mario Rossi" &&
  mrz.expiry === "01/01/2030");

// --- 1.5.0: fronte+retro, super riconoscimento, merge, CVV mai ---
const { mergeParsed, scrubSensitive, ibanValid } =
  createRequire(import.meta.url)(join(webDir, "ocr-parse.js"));
const idFront = parseOcrText(
  "REPUBBLICA ITALIANA\nCARTA D IDENTITA\nCognome ROSSI\nNome MARIO\n" +
  "Nato il 01/01/1980\nLuogo di nascita ROMA (RM)\nSesso M\nStatura 1,78\n" +
  "Codice fiscale RSSMRA80A01H501U\nCA12345AA\nScadenza 01/01/2030", "");
check("OCR identità fronte: tipo/numero documento/CF/nascita/statura",
  idFront.type === "identity" && idFront.number === "CA12345AA" &&
  idFront.fiscalCode === "RSSMRA80A01H501U" &&
  idFront.birthDate === "01/01/1980" && idFront.birthPlace === "Roma (RM)" &&
  idFront.height === "1.78 m" && idFront.confidence.fiscalCode >= 95);
const idBack = parseOcrText(
  "Residenza ROMA\nVia Roma 10\nComune di ROMA\nData di rilascio 02/01/2020\n" +
  "IDITACA12345AA7<<<<<<<<<<<<<<<\n8001011M3001019ITA<<<<<<<<<<<<\n" +
  "ROSSI<<MARIO<<<<<<<<<<<<<<<<<<", idFront.type);
const idMerged = mergeParsed(idFront, idBack);
check("merge identità fronte+retro: residenza/indirizzo/rilascio/cittadinanza",
  idMerged.residence === "Roma" && idMerged.address === "Via Roma 10" &&
  idMerged.issueDate === "02/01/2020" && idMerged.nationality === "Italiana" &&
  idMerged.number === "CA12345AA" && idMerged.conflicts.length === 0 &&
  idMerged.notes.includes("Residenza: Roma"));
const payBack = parseOcrText(
  "IBAN IT60 X054 2811 1010 0000 0123 456\nCVV 123\nMARIO ROSSI", "credit");
check("OCR retro pagamento: IBAN validato mod-97, CVV mai estratto",
  payBack.iban === "IT60 X054 2811 1010 0000 0123 456" &&
  ibanValid(payBack.iban) && !JSON.stringify(payBack).includes("CVV 123") &&
  scrubSensitive("CVV: 123 PIN 4567") === "CVV ••• PIN ••••");
const licBack = parseOcrText(
  "AM 01/01/2020 01/01/2030\nB 01/01/2020 01/01/2030\nPrescrizioni 01.01",
  "license");
check("OCR retro patente: categorie tabella + prescrizioni",
  licBack.categories === "AM, B" && licBack.restrictions === "01.01");
const conflict = mergeParsed(
  { ...idFront, expiry: "01/01/2030", confidence: { expiry: 92 } },
  { ...idBack, expiry: "02/02/2031", confidence: { expiry: 96 } });
check("merge: conflitto scadenza segnalato, vince confidenza maggiore",
  conflict.expiry === "02/02/2031" && conflict.conflicts.length >= 1 &&
  conflict.conflicts.some((c) => c.field === "expiry"));
check("index: flusso guidato fronte/retro + merge + confidenza per campo",
  html.includes("ocrGuidedBtn") && html.includes("Scatta fronte e retro") &&
  html.includes("ocrBackBtn") && html.includes("mergeParsed") &&
  html.includes("FIELD_LABELS") && html.includes("scrubSensitive"));

// --- 1.6.0: regressione salvataggio->lista->riapertura + riconoscitore tipo ---
const { detectType } = createRequire(import.meta.url)(join(webDir, "ocr-parse.js"));
check("riconoscitore: CIE da scritta+Comune",
  detectType("REPUBBLICA ITALIANA CARTA D IDENTITA COMUNE DI ROMA STATURA 1,78", "").type === "identity");
check("riconoscitore: sanitaria da barcode 20 cifre",
  detectType("", "80380001234567890123").type === "health" &&
  detectType("", "80380001234567890123").confidence >= 90);
check("riconoscitore: patente da categorie retro",
  detectType("AM 01/01/2020 01/01/2030\nB 01/01/2020 01/01/2030", "").type === "license");
check("riconoscitore: debito Visa non diventa credito",
  detectType("CARTA DI DEBITO VISA 4111 1111 1111 1111", "").type === "debit");
check("riconoscitore: Maestro = debito",
  detectType("MAESTRO 6759 6498 2643 8453", "").type === "debit");
check("riconoscitore: Visa senza scritta = pagamento generico + circuito",
  (() => { const d = detectType("VISA 4111 1111 1111 1111", "");
    return d.type === "payment" && d.circuit === "Visa" && d.reasons.length >= 1; })());
check("riconoscitore: credito esplicito + Amex BIN",
  detectType("CARTA DI CREDITO AMERICAN EXPRESS 3782 822463 10005", "").type === "credit");
check("riconoscitore: gift card",
  detectType("GIFT CARD SALDO € 25,00", "5901234123457").type === "gift");
check("riconoscitore: ignoto = other con bassa confidenza",
  detectType("BIGLIETTO CINEMA SALA 3", "").type === "other" &&
  detectType("BIGLIETTO CINEMA SALA 3", "").confidence <= 50);
check("index: salvataggio verificato, niente blocco durante scrittura, lista ricaricata",
  html.includes("decryptWithKey") && html.includes("pendingLock") &&
  html.includes("vault non rileggibile") && html.includes('filter = "all"') &&
  html.includes("Tipo riconosciuto") && html.includes("detectType"));
// salvataggio -> serializzazione -> riapertura: la carta deve esserci
const savedCards = cards.concat({ id: "nuova1", type: "identity",
  title: "Carta d’identità", holder: "Mario Rossi", number: "CA12345AA",
  expiry: "01/01/2030", notes: "", barcodeValue: "", barcodeFormat: "",
  frontPhoto: "", backPhoto: "", color: "#2563eb", created: 1735689600002 });
const vault2 = encryptNode(password, Buffer.from(JSON.stringify({ cards: savedCards }), "utf8"));
const reopened = JSON.parse(decryptNode(password, vault2).toString("utf8"));
check("regressione: salvataggio->riapertura, documento presente in lista",
  reopened.cards.length === 3 &&
  reopened.cards.some((c) => c.id === "nuova1" && c.type === "identity"));

// --- 1.9.0: spese nel vault cifrato + statistiche web ---
const expenses = [{ id: "sp1", amountCents: 2345, merchant: "Esselunga",
  category: "Alimentari", cardId: "def456", ts: 1735689600000, source: "Google Wallet" }];
const vaultExp = encryptNode(password,
  Buffer.from(JSON.stringify({ cards, expenses }), "utf8"));
const reopenedExp = JSON.parse(decryptNode(password, vaultExp).toString("utf8"));
check("spese: roundtrip nel vault cifrato, nessun plaintext importo/negozio",
  reopenedExp.expenses.length === 1 && reopenedExp.expenses[0].amountCents === 2345 &&
  !JSON.stringify(vaultExp).includes("Esselunga"));
check("index: spese web (form rapido, statistiche, grafico, Wallet senza API importo)",
  html.includes("expensesPanel") && html.includes("expenseForm") &&
  html.includes("renderExpenses") && html.includes("exp-chart") &&
  html.includes("non comunica l'importo") && html.includes("normalizeExpense"));

console.log(failures ? `\n${failures} controlli FALLITI` : "\nTutti i controlli superati.");
process.exit(failures ? 1 : 0);
