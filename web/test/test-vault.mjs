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
check("index: nessun URL esterno / CDN a runtime",
  !/https?:\/\//i.test(html) && !/(src|href)\s*=\s*"\/\//i.test(html));
check("index: CSP connect-src 'none'", html.includes("connect-src 'none'"));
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

console.log(failures ? `\n${failures} controlli FALLITI` : "\nTutti i controlli superati.");
process.exit(failures ? 1 : 0);
