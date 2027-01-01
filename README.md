# NexiCarte · Nexiquar

Portafoglio locale cifrato per carte sanitarie e carte di pagamento.

- **Vault solo locale**: AES-256-GCM, chiave derivata dalla password con PBKDF2-SHA256 (600.000 iterazioni). Nessun server, nessun account, nessun dato in chiaro.
- **Android**: FLAG_SECURE, auto-lock, sblocco biometrico opzionale (Android Keystore), scansione e generazione codici a barre/QR, foto fronte/retro dentro il vault cifrato.
- **Web**: WebCrypto, stesso formato vault: export/import cifrato compatibile tra app e sito.
- **Mai il CVV**: NexiCarte non lo chiede e non lo memorizza.
- Non sostituisce il wallet bancario/NFC. La sicurezza dipende da password forte e dispositivo. Se perdi la password, i dati non sono recuperabili.

Codice senza segreti. Librerie: ZXing (Apache-2.0) su Android; librerie web vendorizzate con licenze in `web/vendor/`.
