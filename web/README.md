# NexiCarte — sito web statico

Pagina singola (`index.html`) + librerie locali in `vendor/`. Nessun CDN e
nessun dato inviato a server (CSP `connect-src 'self'`: solo i file OCR
vendorizzati di questo stesso sito): tutto avviene sul dispositivo. Va servita da HTTPS o `localhost` perché WebCrypto richiede
un contesto sicuro.

## Formato vault (condiviso con Android — non cambiare)

```json
{"app":"NexiCarte","v":1,"kdf":"PBKDF2-SHA256","iter":600000,
 "salt":"<base64 16 byte>","iv":"<base64 12 byte>","ct":"<base64>"}
```

`ct` = AES-256-GCM con chiave PBKDF2-SHA256(password, salt, 600000, 256 bit),
IV casuale a ogni salvataggio, plaintext JSON UTF-8 `{"cards":[...]}`.
In `localStorage` (chiave `nexicarte.vault.v1`) va solo questo JSON cifrato.
Export/import: stesso oggetto in un file `.nexicarte.json`.

Carta: `{id, type:"health"|"payment"|"other", title, holder, number, expiry,
notes, barcodeValue, barcodeFormat:"CODE128"|"EAN13"|"QR"|"", frontPhoto,
backPhoto, color, created}` — foto data-URL JPEG ridimensionate a max 1200 px.
Nessun campo CVV, mai.

## Librerie vendor (MIT, licenze in `vendor/`)

- `JsBarcode.all.min.js` — JsBarcode 3.12.1 (Code 128, EAN-13), Johan Lindell
- `qrcode.min.js` — qrcode-generator 1.4.4 (QR), Kazuhiko Arase

## Test

```sh
node test/test-vault.mjs
```

Verifica roundtrip PBKDF2+AES-GCM con `node:crypto`, compatibilità incrociata
WebCrypto ↔ node:crypto (browser ↔ Android), rifiuto di password errata e
ciphertext manomesso, e controlli statici su `index.html` (nessun campo CVV,
nessuna rete/CDN, localStorage solo per il vault).

## Limiti noti

- Scansione fotocamera solo dove il browser espone `BarcodeDetector`
  (Chrome/Edge Android e desktop); altrove inserimento manuale con avviso.
- Non sostituisce wallet bancario/NFC; sicurezza legata a password e dispositivo.
- Foto grandi possono esaurire la quota localStorage (~5 MB): in quel caso il
  salvataggio fallisce con avviso e nessuna modifica viene applicata.
- Non testato in un browser reale in questo ambiente (nessun Chromium
  disponibile): verificati sintassi JS, riferimenti DOM, crypto e formato.
