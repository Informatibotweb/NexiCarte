/* Test sintetici riconoscimento (testi OCR puliti + rumorosi, nessun dato reale).
   Esegui: node web/test/test-ocr.mjs  -> conteggio campi corretti / attesi. */
import { createRequire } from "module";
const require = createRequire(import.meta.url);
const P = require("../ocr-parse.js");

const CASES = [
 { name:"sanitaria pulita", text:`TESSERA SANITARIA\nCARTA REGIONALE DEI SERVIZI\nCOGNOME\nROSSI\nNOME\nMARIO\nCODICE FISCALE\nRSSMRA80A01H501U\nDATA DI NASCITA\n01/01/1980\nSCADENZA\n31/12/2030\n80380001234567890123`,
   expect:{type:"health",surname:"Rossi",name:"Mario",fiscalCode:"RSSMRA80A01H501U",expiry:"31/12/2030",barcodeValue:"80380001234567890123"} },
 { name:"sanitaria rumorosa", text:`TESSERA SAN1TARIA\nCOGN0ME R0SSI\nN0ME MARIO\nCODICE FISCALE RSSMRA8OA01H501U\nSCADENZA 31-12-2030\n8038 0001 2345 6789 0123`,
   expect:{type:"health",surname:"Rossi",name:"Mario",fiscalCode:"RSSMRA80A01H501U",expiry:"31/12/2030"} },
 { name:"patente pulita", text:`PATENTE DI GUIDA\n1. ROSSI\n2. MARIO\n3. 01/01/1980 ROMA\n4a. 10/05/2020 4b. 10/05/2030 4c. MIT-UCO\n5. U123456789\n9. B`,
   expect:{type:"license",surname:"Rossi",name:"Mario",birthDate:"01/01/1980",expiry:"10/05/2030",number:"U123456789",categories:"B"} },
 { name:"patente rumorosa", text:`PATENTE DI GUIDA\n1 ROSSI\n2 MARIO\n3 01.01.1980 ROMA\n4a 10/05/2020 48 10/05/2030\n5 U123456789\n9 B`,
   expect:{type:"license",surname:"Rossi",name:"Mario",expiry:"10/05/2030",number:"U123456789"} },
 { name:"identita pulita", text:`REPUBBLICA ITALIANA\nCARTA D'IDENTITA\nCOGNOME ROSSI\nNOME MARIO\nNATO IL 01/01/1980\nA ROMA\nSTATURA 1,75\nSCADENZA 01/01/2031\nCA12345AB`,
   expect:{type:"identity",surname:"Rossi",name:"Mario",expiry:"01/01/2031",number:"CA12345AB"} },
 { name:"identita rumorosa", text:`REPUBBLICA ITALIANA\nCARTA DIDENTITA\nCOGNOME ROSSI NOME MARIO\nNATO IL 01/01/1980 A ROMA\nSCADENZA 01/01/2031\nCA12345AB`,
   expect:{type:"identity",surname:"Rossi",name:"Mario",expiry:"01/01/2031",number:"CA12345AB"} },
 { name:"credito pulita", text:`BANCA ESEMPIO\nCREDIT CARD\n4242 4242 4242 4242\nVALID THRU 12/28\nMARIO ROSSI\nVISA`,
   expect:{type:"credit",number:"4242424242424242",expiry:"12/2028",holder:"Mario Rossi"} },
 { name:"credito rumorosa", text:`CARTA DI CREDITO\n4242 4242 4242 424Z\nVALID THRU 12/28\nMARIO ROSSI\nVISA`,
   expect:{type:"credit",number:"4242424242424242",expiry:"12/2028",holder:"Mario Rossi"} },
 { name:"debito", text:`BANCOMAT\nMAESTRO\n6759 6498 2643 8453\nSCADENZA 06/27\nMARIO ROSSI`,
   expect:{type:"debit",expiry:"06/2027",holder:"Mario Rossi"} },
 { name:"gift", text:`GIFT CARD\nSALDO € 25,00\n1234567890123`,
   expect:{type:"gift",balance:"€ 25,00"} },
 { name:"amex", text:`AMERICAN EXPRESS\n3782 822463 10005\nVALID THRU 11/27\nMARIO ROSSI`,
   expect:{type:"credit",number:"378282246310005",expiry:"11/2027"} },
 { name:"mrz cie", text:`I<ITACA12345AB<<<<<<<<<<<<<<<\n8001015M3101019ITA<<<<<<<<<<<\nROSSI<<MARIO<<<<<<<<<<<<<<<<<`,
   expect:{type:"identity",surname:"Rossi",name:"Mario",birthDate:"01/01/1980",expiry:"01/01/2031"} },
 { name:"iban", text:`BANCA ESEMPIO\nIBAN IT60 X054 2811 1010 0000 0123 456\nMARIO ROSSI`,
   expect:{iban:"IT60 X054 2811 1010 0000 0123 456"} },
 { name:"cf spaziato", text:`TESSERA SANITARIA\nRSSMRA 80A01 H501U\nROSSI MARIO`,
   expect:{type:"health",fiscalCode:"RSSMRA80A01H501U"} },
];
let ok=0, tot=0; const fails=[];
for (const c of CASES) {
  const r = P.parseOcrText(c.text, "", "");
  for (const [k,v] of Object.entries(c.expect)) {
    tot++;
    if (String(r[k]||"") === v) ok++;
    else fails.push(`${c.name}: ${k} atteso «${v}» ottenuto «${r[k]||""}»`);
  }
}
// consenso multi-pass: due letture diverse devono correggersi a vicenda
if (P.combinePasses) {
  const a = P.parseOcrText(CASES[3].text,"",""), b = P.parseOcrText(CASES[2].text,"","");
  const m = P.combinePasses([a,b]);
  tot+=2;
  if (m.expiry==="10/05/2030") ok++; else fails.push("combine expiry "+m.expiry);
  if (m.number==="U123456789") ok++; else fails.push("combine number "+m.number);
}
console.log(`Campi corretti: ${ok}/${tot}`);
for (const f of fails) console.log("  ✗ "+f);
process.exit(fails.length ? 1 : 0);
