# FPO Invoice + GST E-Invoice Bridge

GST billing for farmer producer organisations (FPOs) in India that sell produce to institutional buyers. You record your produce lots and buyers. The tool raises a **tax invoice** or a **bill of supply** at the rate your own rate table gives for the lot's HSN code, pack and date of supply. It makes the **e-invoice file** for the Invoice Registration Portal (IRP), and it **checks the IRP's signed reply** before the IRN and QR code go on the invoice.

One Java jar, nothing outside the JDK, no network access, one JSON file on your own machine.

Part of [Open MSME](https://sreenivas-sadhu-prabhakara.github.io/openmsme/), free open-source tools for micro and small businesses in India and the Philippines. Explainer: <https://sreenivas-sadhu-prabhakara.github.io/fpo-invoice-gst-e-invoice-bridge/>

## This tool does not create an IRN

Only the IRP issues an Invoice Reference Number, and only the IRP signs the e-invoice QR code. This tool holds no GSP credentials, has no signing key and makes **no outbound connection**. You upload the file it makes, through your GSP, your accounting software or the IRP's own offline tool, and paste the IRP's reply back. The tool then checks every field the IRP certified in the signed QR (seller and buyer GSTIN, number, type, date, total, line count, main HSN, IRN) against the document. It refuses a reply that does not match. If you put the IRP's public key under Settings, it also verifies the RS256 signature. Without the key, every document records that the signature was not checked.

## What it does

- **Produce lots**: produce, HSN, unit, quantity, pack size, and the answer to one question: *pre-packaged and labelled* (a labelled retail pack of up to 25 kg or 25 litre) or not. What is left of a lot is worked out from the register every time. A document cannot sell more than is left.
- **Buyers**: the GSTIN check character is verified and gives the state. A second buyer with the same GSTIN is refused. A buyer without a GSTIN is unregistered, and no IRN applies.
- **Rate table**: you own it. Each row is an HSN prefix, the pack test it covers, a rate, dates, and the notification and serial number it comes from. A lot is matched to the longest HSN prefix, its pack answer and the date of supply. Optional starter rows (cereals, wheat flour, pulses, honey) load **unconfirmed** from one official compilation.
- **Documents**: all-nil lines give a bill of supply. Taxable lines give a tax invoice. A document with both is refused, so you issue two. CGST and SGST apply when the place of supply is your own state, IGST otherwise. Credit notes are raised against an issued document at the rate that document was issued at.
- **IRN applicability**, with the rule it comes from, on every document: *needed*, *not needed* or *cannot tell yet*.
- **IRP file**: e-invoice JSON for each document that goes to the IRP.
- **Printable document**: the IRN, the acknowledgement and the QR code, drawn by the tool's own encoder. The QR is tested module for module against a reference encoder, and in a real browser it decoded back to the exact signed text. A document that needs an IRN and has none prints as **NOT VALID FOR ISSUE**.
- **Register**: append-only. No edit and no delete. Numbers run per series per financial year and are never reused. An IRN cancellation can be recorded only inside the IRP's window. A document that needed an IRN and was never reported can be voided, and its number stays used.

## How it could mislead you, and what it does about each

| Risk | What the tool does | Tests |
|---|---|---|
| A lot with no rate in the table is billed as exempt | A miss is an error that names the HSN, pack and date ("not in this tool's rate table"). It never falls back to nil. An unconfirmed row keeps every document that uses it a **draft** that cannot be issued. | `RateTableTest.aMissIsAMissNeverNil`, `BookTest.aLotWithNoRateRow…`, `…anUnconfirmedRateKeeps…` |
| The wrong exemption test (brand instead of pack) | It asks about the pre-packaged-and-labelled test, not the brand. It refuses "yes" for a pack over 25 kg or 25 litre. It warns beside the result when a labelled pack of 25 kg or less is answered "no". | `BookTest.aPackOver25Kg…`, `…aSmallLabelledPack…` |
| "No IRN needed" when one is | No turnover entered gives **cannot tell yet**, never "not needed". Every verdict carries its rule. A document needing an IRN prints as not valid until one is recorded. Exactly Rs 5 crore does not exceed Rs 5 crore. | `BookTest.applicabilityAlwaysCarriesItsRule…`, `…anIrnDocumentPrintsAsNotValid…` |
| An IRN attached to the wrong invoice, or a reply that was altered | It cross-checks every certified QR field against the document. With the key on file it verifies the signature. A mismatch is refused and the field is named. | `SignedTest` |
| Arithmetic | Money is integer paise and quantities are integer thousandths. Rounding is half up, once per line and separately for each tax head. The IRP file's sums are checked against the document. | `MoneyTest`, `IrpTest`, `BookTest.intraStateSplits…` |
| History rewritten by a later edit | Each issued line keeps its rate, citation, HSN, buyer and supplier as they were. Editing a rate row names the issued documents that used the old rate. A sold lot's HSN and pack cannot change. Balances come from the register in any order. | `BookTest.anIssuedDocumentKeepsItsRate…`, `…aSoldLotKeeps…`, `…creditNotesUseTheOriginalRate…` |

## Who it's for

GST-registered FPOs (farmer producer companies and co-operatives) and their accountants who sell produce to mills, processors, institutional kitchens and traders, and who have crossed the e-invoice turnover threshold or are about to.

## The named rules it implements

| Rule | What the tool does with it | Figure (editable under Settings where marked) | Source, date read |
|---|---|---|---|
| Rule 48(4) CGST Rules; Notification 10/2023-Central Tax | IRN needed for B2B supplies when the highest aggregate turnover of any year from 2017-18 **exceeds** the threshold | Rs 5 crore, from 1 Aug 2023 (editable) | [Dhruva Advisors, 57th GST Council note](https://www.dhruvaadvisors.com/wp-content/uploads/2026/11/57th-GST-Council-Meeting.pdf), via the catalog's law check of 22 Dec 2026 |
| GSTN advisory on the reporting time limit (5 Nov 2024) | Refuses to issue or export a document outside the 30-day window when AATO is Rs 10 crore or more. The document date counts as day 1, as in the advisory's example: dated 1 April, not reported after 30 April. Warns when AATO is not entered. | 30 days, Rs 10 crore (editable) | [Maharashtra GST copy of the GSTN advisory](https://www.mahagst.gov.in/public/uploads/gstnadvisory/1760531580_293%20Advisory%20Time%20Limit%20for%20Reporting%20e%20Invoice%20on%20the%20IRP%20Portal%20%20Lowering%20of%20Threshold%20to%20AATO%2010%20Crores%20and%20Above.pdf), via the law check of 22 Dec 2026 |
| GST e-invoice FAQ version 1.3 (GSTN, 11 Nov 2020): Q11, Q61, Q62, Q70, Q79, Q80 | No e-invoice for nil-rated or wholly exempt supplies (bill of supply). The QR comes as text, must be printed on the invoice itself and holds the listed fields. Cancellation within 24 hours. A cancelled number is never reused. | 24 hours (editable) | [West Bengal Commercial Taxes copy of the FAQ](https://comtax.wb.gov.in/GST/e-invoicing/GST%20e-invoice%20System%20-%20FAQs%20-%20Version%201.3%20Dt.%2011-11-2020.pdf), read 28 Dec 2026 |
| Notification 9/2025-Central Tax (Rate) and 10/2025-Central Tax (Rate), from 22 Sep 2025 | Rate table. 10/2025 replaced 2/2017 as the exemption list. No 12% or 28% by default. A 12% or 28% row in force from 22 Sep 2025 needs its notification and is flagged. | Starter rows: cereals, wheat flour, pulses and honey at nil when not pre-packaged and labelled, 5% when they are, each with its serial number | [West Bengal Commercial Taxes consolidated GST rate chart of goods](https://comtax.wb.gov.in/GST/GST_PPU/CONSOLIDATED%20GST%20RATE%20CHART%20OF%20GOODS_20260416.pdf), as amended to 31 Mar 2026, read 28 Dec 2026; the slab change and the 10/2025 list via the law check of 22 Dec 2026 |
| "Pre-packaged and labelled" in Notification 10/2025 | The pack question and its 25 kg / 25 litre check | 25 kg or 25 litre | [TaxGuru on the exemption list](https://taxguru.in/goods-and-service-tax/gst-exemption-list-updated-key-goods-tax-free-wef-22nd-sep-2.html), via the law check of 22 Dec 2026 |
| Notification 78/2020-Central Tax (15 Oct 2020), under the first proviso to Rule 46 | A 4-digit HSN is refused when last year's aggregate turnover (the AATO field) exceeds Rs 5 crore, and warned about when AATO is not entered | Rs 5 crore: 6 digits | [GST Council copy of the notification](https://www.gstcouncil.gov.in/sites/default/files/2024-05/notfctn-78-central-tax-english-2020.pdf), found 28 Dec 2026 |
| Rule 46 (tax invoice), Rule 49 (bill of supply) CGST Rules | Number of up to 16 characters, unique per series and financial year. The printed particulars are listed below under scope. | 16 characters | Rule text not re-opened for this build |
| E-invoice schema (FORM GST INV-01) | JSON field names for a domestic B2B supply of goods. Version 1.1, and 1.2 from the date under Settings. | 1.2 from 1 Jan 2027 (editable) | Field layout ported from the Open MSME freight e-invoice tool. Schema 1.2 from 1 Jan 2027 via the law check (Notification 04/2026-CT). |
| Section 10(1) IGST Act (place of supply of goods) | Place of supply defaults to the buyer's state and can be changed to the state where the goods are delivered. CGST + SGST when it is your state, IGST otherwise. | none | Act text not opened for this build |
| Section 34(2) CGST Act | Warns on a credit note against a tax invoice when it is dated after 30 November following the end of the financial year of the original supply: its GST can no longer reduce your tax. The earlier annual-return date is named in the warning but not tracked. | 30 November | [CBIC text of section 34](https://taxinformation.cbic.gov.in/content/html/tax_repository/gst/acts/2017_CGST_act/active/chapter7/section34_v1.00.html), read 29 Dec 2026 |

**Not settled:** no GST or e-invoice relief specific to FPOs was found (one search, 28 Dec 2026). The tool applies the general rules.

## Install and run

Java 21 or later and Maven.

```sh
mvn -q package
java -jar target/fpo-invoice-gst-e-invoice-bridge.jar
# open http://127.0.0.1:8080/

java -jar target/fpo-invoice-gst-e-invoice-bridge.jar -addr 127.0.0.1:8140 -data ~/fpo-invoices.json
mvn -q test
```

Start under **Settings** (your GSTIN, address, highest turnover and AATO), then **Rate table**, **Buyers**, **Produce lots** and **Invoices**.

Data is one JSON file at the `-data` path, shown in the interface. It is written atomically with owner-only permissions (`rw-------`), so the people who can read it are you, anyone with your user account, and the machine's administrators. It holds your buyers' GSTINs and addresses. An empty, cut-off or foreign file is refused with a message and never opened as an empty register. The server binds to loopback.

## Scope and accuracy (what it does not do)

- **It does not call the IRP or a GSP**, and it cannot make an IRN or a signed QR.
- **Domestic sales of goods under forward charge only.** It does not handle exports, SEZ supplies, reverse charge, cess, discounts or other charges, rounding off (`RndOffAmt` is 0), debit notes, e-way bills, B2C dynamic QR, ship-to addresses that differ from the buyer, or self-invoices for reverse-charge purchases. From 1 January 2027 a business in the e-invoice net must also get IRNs for those self-invoices; this tool makes sales documents only.
- **No combined invoice-cum-bill of supply.** Rule 46A allows one. This tool issues a tax invoice and a separate bill of supply instead, because how the IRP treats exempt lines on a tax invoice was not checked for this build.
- **Rates are yours.** The tool checks a row's shape, not its truth. The starter rows come from a state compilation that says it is "for reference only" and stops at 31 March 2026. Changes since then, including those of 1 November 2026, are not in it. Confirm each row against the notification.
- **Rate by document date.** Where supply, invoice and payment fall on both sides of a rate change, section 14 of the CGST Act can point to another rate. Ask your adviser.
- **The IRP file layout** uses the schema field names as ported from a sibling tool. It was not validated against a live IRP or the published JSON schema file. The IRP validates on upload and refuses what it does not accept. Credit-note lines carry the quantity taken back (possibly 0) and a unit price worked out from the credited value, and it was not checked whether the IRP's quantity × price check accepts every such line.
- **The signed QR payload shape** (a JWT whose `data` member holds the certified fields) follows the IRP documentation as the sibling tool read it. It was tested only on replies made up for testing, never on a real IRP reply.
- **Cancellation reason codes** 1 to 4 (duplicate, data entry mistake, order cancelled, other) were carried over from the sibling tool, not re-checked.
- **The printed page** is this tool's own layout, not a prescribed form. It shows supplier and recipient names, addresses and GSTINs, number, date, place of supply with state, HSN, description, quantity and unit, value, rate, tax by head, reverse charge "No", the IRN block and a signature line. Check it against Rule 46 or Rule 49 for your case.
- **Judgement calls made in this build:** within a series and year, a later number may not carry an earlier date. The three number prefixes must differ. A document that needs no IRN cannot be voided: correct it with a credit note. A rate row cannot be confirmed without a notification.
- **Dates and times** are India Standard Time.

## Layout

`src/main/java/openmsme/fpoinv/domain` holds all the rules as pure logic: `Book` (register, documents, lots, applicability), `RateTable`, `Money`, `Gstin`, `Irp` (the only file that knows the IRP layout), `Signed` (reply parsing, QR decoding, cross-check, signature), `Qr` (encoder) and `Printer`. `app/` holds the HTTP server, the JSON file store and the codec. `src/main/resources/web` holds the interface, and `docs/` the explainer page. The tests are under `src/test`. `golden.txt` there was generated by the segno encoder for the sibling tool (`gen.py` beside it) and copied unchanged.

MIT licensed.
