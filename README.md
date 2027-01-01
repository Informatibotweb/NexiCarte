# NexiCarte · Nexiquar

Portafoglio locale cifrato per carte sanitarie e carte di pagamento.

- **Vault solo locale**: AES-256-GCM, chiave derivata dalla password con PBKDF2-SHA256 (600.000 iterazioni). Nessun server, nessun account, nessun dato in chiaro.
- **Android**: FLAG_SECURE, auto-lock, sblocco biometrico opzionale (Android Keystore), scansione e generazione codici a barre/QR, foto fronte/retro dentro il vault cifrato.
- **Web**: WebCrypto, stesso formato vault: export/import cifrato compatibile tra app e sito.
- **Mai il CVV**: NexiCarte non lo chiede e non lo memorizza.
- Non sostituisce il wallet bancario/NFC. La sicurezza dipende da password forte e dispositivo. Se perdi la password, i dati non sono recuperabili.

Codice senza segreti. Librerie: ZXing (Apache-2.0) su Android; librerie web vendorizzate con licenze in `web/vendor/`.

## 1.1.0 — sicurezza + grafica HyperOS
- **Blocco immediato a ogni uscita**: Android blocca appena esci (Home/recents/altra app/schermo spento), al rientro serve password o biometria; tasto Indietro dalla lista chiede conferma con password/biometria prima di uscire. Auto-blocco 30s, mostra numero/codice solo con ri-conferma password/biometria per 10s.
- **Web**: cambio scheda/app o chiusura = blocco immediato, auto-blocco 45s, mostra numero/codice solo con ri-conferma password per 10s.
- **CVV spiegato in app**: sono le 3 cifre sul retro; con numero e scadenza permettono pagamenti online, quindi non si salva mai.
- **Grafica Xiaomi HyperOS**: MiSans, icone/illustrazioni ROM vere (Impostazioni Note 17), token miuix (superficie #F5F5F7, card bianche raggio 24, primario #3482FF). Attribuzione in `hyperos/ATTRIBUZIONE-XIAOMI.txt`. Non affiliata a Xiaomi.
