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

## 1.2.0 — paga online, NFC, modalità blindata
- **Recents**: NexiCarte non compare più nelle app recenti (`excludeFromRecents`/`autoRemoveFromRecents`), si blocca appena esci e al rientro serve password/biometria (niente più prompt biometrico automatico). Android normale non permette di disabilitare il tasto Recents: la **Modalità blindata** (fissaggio schermo di sistema) blocca Home e Recents finché non la disattivi con conferma password/biometria.
- **Paga online in sicurezza** (Android + web): dopo ri-conferma password/biometria mostra numero, scadenza e intestatario per 10 secondi, copia singola con clipboard sensibile che si svuota da sola dopo 20 secondi, guida passo passo, QR dati pagamento solo per te. Il CVV non viene chiesto né salvato: si legge dalla carta vera e si scrive solo nel sito del negozio. Nessun processing carta/PSP: NexiCarte non incassa e non invia nulla.
- **NFC**: Android legge tag/carte (UID, tecnologie, NDEF) e scrive il codice di una carta su tag NDEF scrivibili; web usa Web NFC dove disponibile (Chrome Android). **Tap-to-pay impossibile** senza banca/tokenizzazione/certificazione: per pagare contactless serve il wallet bancario. Leggere una carta non la clona.
- **Logo**: nuova icona liquid-glass (gradiente violetto/ciano, carta+chip+contactless, fondo chiaro, mai nero) esportata dal tool Liquid Composer.

## 1.2.1 — logo Liquid Composer vero
- Icona Android (tutte le densità) e logo sito sostituiti con l'export vero da Liquid Composer (1024×1024, gradiente violetto/ciano, carta+chip+contactless, mai sfondo nero). Nessuna modifica a vault/sicurezza.

## 1.2.2 — uscita diretta dopo sblocco
- Pulsante **«Sblocca ed esci subito»**: appena password o impronta sono corrette, NexiCarte esce direttamente. In modalità blindata disattiva prima il fissaggio schermo (`stopLockTask`) e poi rimuove il task (`finishAndRemoveTask`), senza restare nella lista con i soli pulsanti sbloccati.

## 1.3.0 — sezioni e animazioni
- **Documenti**: Identità, Sanitaria, Patente.
- **Pagamenti**: Credito, Debito, Gift card, Altre; le carte esistenti `payment` restano visibili come Credito/Debito.
- Grafica e animazioni originali ispirate a pattern UI moderni visti su Figma/CodePen: aurora/glass sul web, ingresso scaglionato delle carte, shine, micro-pressione Android e supporto `prefers-reduced-motion`. Nessun codice, asset o design proprietario copiato.
- Sicurezza, vault ed uscita diretta dopo password/impronta invariati.

## 1.4.0 — OCR locale da fotocamera
- **Fotografa la carta, i dati si compilano da soli**: nel modulo carta, «📸 Fotografa la carta e leggi i dati» (Android: fotocamera di sistema, foto in cache privata cancellata dopo la lettura, mai in galleria; web: fotocamera/selettore foto) oppure «Leggi i dati da una foto».
- **OCR solo sul dispositivo**: Tesseract (italiano+inglese, dati lingua inclusi) — Android Tesseract4Android 4.9.0 (librerie native arm64/armv7, `android/libs/`), web Tesseract.js 5.1.1 vendorizzato in `web/vendor/` con core WASM e `vendor/tessdata/`. Nessuna foto e nessun dato vengono inviati a server; sul web la CSP consente solo file dello stesso sito (`connect-src 'self'`).
- **Anteprima e conferma obbligatorie**: tipo, titolo, intestatario, numero, scadenza, codice a barre (letto anche dalla stessa foto) e note vengono mostrati con affidabilità e testo letto; «Usa questi dati» compila il modulo, tutto resta modificabile prima di salvare. Fallback manuale sempre disponibile.
- Riconosce: tessera sanitaria (codice fiscale con correzione errori OCR, numero tessera 20 cifre come barcode), patente (campi 1/2/4b/5/9), carta d'identità (numero documento e MRZ CIE), carte di pagamento/gift (numero con controllo Luhn, scadenza, intestatario). Parser condiviso web/Android (`web/ocr-parse.js` / `OcrParse.java`) con test.
- Precisione onesta: ottima su foto dritte e luminose, può sbagliare lettere/cifre su foto storte, riflessi o caratteri in rilievo (carte di pagamento): controllare sempre l'anteprima. Il CVV non viene mai chiesto, letto o salvato.
- Licenze: Tesseract/Tesseract.js/Tesseract4Android Apache-2.0 (testi in `web/vendor/` e `android/assets/`), dati lingua tessdata_fast Apache-2.0.

## 1.5.0 — fronte e retro guidato, super riconoscimento
- **Flusso guidato**: «Scatta fronte e retro» — prima il fronte, poi l'app chiede di girare la carta e scattare il retro (o scegliere le foto). OCR + codice a barre/QR vengono letti da **entrambi i lati** e uniti con merge intelligente: vince il valore più affidabile, le differenze fronte/retro vengono segnalate in anteprima, mai nascoste.
- **Super riconoscimento campi**: nome, cognome, data/luogo di nascita, sesso, statura, occhi/capelli, residenza/indirizzo, cittadinanza, codice fiscale (con cifra di controllo), numero documento/tessera, data di rilascio e scadenza, ente/comune emittente, categorie e prescrizioni patente (anche dalla tabella sul retro), regione/ASL, banca, circuito, **IBAN validato (mod-97)**, cliente dal, saldo gift card, MRZ CIE/passaporto completo (nascita, sesso, cittadinanza, scadenza). Nascita/sesso derivati dal codice fiscale se mancanti.
- **Anteprima per campo** con affidabilità percentuale di ogni valore e conflitti da controllare; foto fronte e retro salvate nel vault cifrato.
- **CVV mai**: rimosso anche dal testo grezzo mostrato in anteprima; coprilo prima di fotografare il retro. Tutto locale, nessun server.

## 1.6.0 — fix salvataggio + riconoscitore tipo tessera
- **Bug corretto (segnalato da Mattia)**: dopo aver salvato un documento la lista non caricava. Causa: auto-blocco/uscita durante la cifratura azzeravano password e carte mentre il salvataggio scriveva. Ora durante la scrittura il blocco è rimandato, c'è l'indicatore «Salvo e ricarico…», il vault viene **riletto dal disco e decifrato per verifica** e la lista viene ricaricata dal vault verificato (Android e web; sul web ricerca/filtro vengono azzerati così la carta salvata si vede subito).
- **Riconoscitore automatico tipo tessera/carta**: da OCR, barcode e foto riconosce identità CIE, sanitaria (anche dal solo barcode da 20 cifre), patente (anche dalla tabella categorie sul retro), credito, debito (Bancomat/Maestro/Visa Debit non diventano credito), gift card e altro, con **confidenza e motivi** mostrati in anteprima («Tipo riconosciuto: … Perché: …»). Visa/Mastercard senza scritta credito/debito restano «pagamento» generico con circuito dal numero (BIN), senza inventare. Conferma/correzione sempre nel modulo prima di salvare.

## 1.7.0 — grafica vera HyperOS 4 (tema scuro Calcolatrice)
- Dalle foto di Mattia (Calcolatrice HyperOS 4) e dai token miuix degli APK Xiaomi Note 17/Calcolatrice 17.3.9: fondo nero, card `#242424` raggio 24, container `#2C2C2C`, primario scuro `#4788FF`, testo `#F2FFFFFF`, MiSans.
- **Pulsante indietro rotondo** grigio scuro con freccia bianca e titolo centrato (dettaglio, modifica, paga online, NFC; sul web nei dialoghi).
- **Segmented pillola Documenti/Pagamenti** come Calcolatrice/Convertitore: contenitore `#242424`, indicatore `#3D3D3D` che scorre animato.
- Selezionato in blu HyperOS con spunta ✓ (tipo carta, filtri web, colore scelto). Dialoghi scuri raggio 36.
- Vault/sicurezza/OCR invariati e compatibili con 1.0–1.6.

## 1.8.0 — riconoscimento rifatto (AI locale basica) + Google Wallet
- **Audit regressioni**: una sola lettura OCR, foto ridotta a 2000px e ricompressa JPEG sul web, etichette rigide (COGN0ME/N0ME non riconosciuti), tipo specifico (Amex) battuto dal generico "payment", codice fiscale spaziato perso.
- **Preprocessing + multi-pass locale**: scala fino a 2600px, grigi+contrasto con inversione se carta scura, passaggio a soglia forte e rotazioni 90°/270° se la lettura è debole. Le letture **votano campo per campo** (consenso con confidenza e conflitti segnalati): è l'«AI locale basica» a regole/punteggi, tutto sul dispositivo, nessun cloud.
- **Parser più tollerante**: etichette fuzzy, cifre corrette in contesto numerico (424Z→4242), CF anche spaziato (checksum), scadenza patente anche con 4b letto «48», nome/cognome sulla stessa riga, tipo specifico sempre sopra il generico.
- **Test sintetici** (`web/test/test-ocr.mjs`, documenti/pagamenti puliti+rumorosi): prima **51/57** campi corretti, ora **59/59**; parser Java Android allineato (16/16 sui casi rumorosi).
- **Google Wallet**: pulsante «Aggiungi a Google Wallet / apri Wallet» sulle carte di pagamento con guida banca. NexiCarte **non invia nessun dato carta**: solo la banca emittente può fare push provisioning certificato (token NFC) verso Google Wallet. HCE generico non basta per pagare: servono banca, tokenizzazione e certificazione.

## 1.8.1 — pulsante Paga immediato (Wallet NFC)
- Nelle carte di pagamento il pulsante principale è **«📶 Paga (Wallet NFC)»**: un clic apre subito Google Wallet (app `com.google.android.apps.walletnfcrel`), con fallback impostazioni app di pagamento NFC → impostazioni NFC → wallet.google. Sul web su Android usa intent verso l'app Wallet con fallback web.
- Nessun dato carta viene inviato da NexiCarte: il pagamento contactless lo fa il token emesso dalla banca dentro Google Wallet. «Paga online» e guida aggiunta carta restano separati.

## 1.9.0 — spese: rilevamento notifiche, conferma, statistiche
- **Google Wallet non fornisce l'importo via API** a NexiCarte: nessuna API Wallet/banca
  comunica a un'app terza quanto hai pagato al POS. Le vie reali sono due.
- **Rilevamento automatico Android (opt-in esplicito)**: interruttore «Rileva spese dalle
  notifiche» in Spese + accesso notifiche di sistema concesso dall'utente. Un
  `NotificationListenerService` legge in locale titolo/testo delle notifiche di pagamento
  banca/Google Wallet, `ExpenseParse` estrae importo/negozio/categoria/ultime 4 cifre/data
  (esclude OTP, accrediti, rimborsi, tentativi rifiutati; dedupe per impronta) e mette la
  spesa in **coda cifrata AES-256-GCM con chiave Android Keystore** (mai importi in chiaro
  fuori dal vault). Allo sblocco l'utente **conferma/corregge e associa la carta**: solo
  allora la spesa entra nel vault cifrato e la coda viene svuotata. Disattivando
  l'interruttore la coda viene cancellata.
- **Fallback inserimento rapido**: dopo «Paga (Wallet NFC)», al rientro NexiCarte propone
  «Registra importo pagato» (carta già associata); registrazione rapida anche dal dettaglio
  carta e dalla schermata Spese. Sul web (niente accesso notifiche) inserimento manuale.
- **Statistiche HyperOS**: totale mese, media/giorno, totale storico, grafico a barre
  ultimi 6 mesi (card `#242424`, blu `#4788FF`, MiSans), ripartizione per categoria e per
  carta, ultime spese con eliminazione.
- Spese nel vault cifrato (campo `expenses`, compatibile con vault 1.0–1.8 senza campo;
  export/import le include). Nessun server, nessun invio.
