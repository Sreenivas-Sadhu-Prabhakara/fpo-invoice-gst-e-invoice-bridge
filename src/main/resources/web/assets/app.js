/* FPO Invoice + GST E-Invoice Bridge: the local interface.
 *
 * Every rule lives in the Java domain behind /api; this file only collects input and draws the answers.
 * All user text goes in with textContent, never as markup. */
(function () {
  "use strict";

  var S = null;        // /api/state
  var openDoc = 0;     // id of the document shown in the panel
  var timer = 0;

  function byId(id) { return document.getElementById(id); }
  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (tag === "input") n.type = "text";
    if (cls) n.className = cls;
    if (text !== undefined && text !== null) n.textContent = String(text);
    return n;
  }
  function clear(n) { while (n.firstChild) n.removeChild(n.firstChild); }
  function option(value, label) { var o = el("option", "", label); o.value = value; return o; }
  function button(text, cls, onClick) { var b = el("button", cls || "btn ghost", text); b.type = "button"; b.addEventListener("click", onClick); return b; }
  function chip(text, colour) { return el("span", "chip " + colour, text); }

  function flash(msg, level) {
    var box = byId("flash");
    box.textContent = msg || "";
    if (level) box.setAttribute("data-level", level); else box.removeAttribute("data-level");
    box.hidden = !msg;
    if (msg) box.scrollIntoView({ block: "nearest" });
  }
  function fail(e) { flash(e.message, "bad"); }

  function api(method, path, body) {
    var opts = { method: method, headers: {} };
    if (body !== undefined) { opts.headers["Content-Type"] = "application/json"; opts.body = JSON.stringify(body); }
    return fetch(path, opts).then(function (r) {
      return r.json().then(function (j) {
        if (!r.ok) throw new Error(j && j.error ? j.error : "the tool answered " + r.status);
        return j;
      });
    });
  }

  /* A table that becomes labelled cards on a phone: each cell carries its column name. */
  function table(head, rows) {
    var wrap = el("div", "tablewrap stack");
    wrap.tabIndex = 0;
    var t = el("table", "board");
    var tr = el("tr");
    head.forEach(function (h) { tr.appendChild(el("th", "", h)); });
    var thead = el("thead"); thead.appendChild(tr); t.appendChild(thead);
    var tb = el("tbody");
    rows.forEach(function (r) {
      var row = el("tr");
      r.forEach(function (c, i) {
        var td = el("td");
        td.setAttribute("data-label", head[i] || "");
        if (c instanceof Node) td.appendChild(c); else td.textContent = c == null ? "" : String(c);
        row.appendChild(td);
      });
      tb.appendChild(row);
    });
    t.appendChild(tb);
    wrap.appendChild(t);
    return wrap;
  }

  var STATUS = {
    IRN: ["IRN recorded", "green"], IRN_NEEDED: ["IRN needed", "red"], IRN_UNKNOWN: ["IRN: check", "amber"],
    NO_IRN_NEEDED: ["no IRN needed", "grey"], CANCELLED: ["IRN cancelled", "grey"], VOID: ["void", "grey"]
  };
  function statusChip(s) { var x = STATUS[s] || [s, "grey"]; return chip(x[0], x[1]); }

  /* ---------- tabs ---------- */

  var tabs = Array.prototype.slice.call(document.querySelectorAll("[data-tab]"));
  function show(name) {
    tabs.forEach(function (b) {
      var on = b.getAttribute("data-tab") === name;
      b.setAttribute("aria-pressed", on ? "true" : "false");
      byId("panel-" + b.getAttribute("data-tab")).hidden = !on;
    });
    flash("");
  }
  tabs.forEach(function (b) { b.addEventListener("click", function () { show(b.getAttribute("data-tab")); }); });

  /* ---------- state ---------- */

  function load() {
    return api("GET", "/api/state").then(function (s) {
      var oldToday = S ? S.today : null;
      S = s;
      byId("data-file").textContent = s.dataFile;
      byId("data-file-full").textContent = s.dataFile;
      // "today" is taken when the form is filled, not when the page was first opened
      if (!byId("s-date").value || byId("s-date").value === oldToday) byId("s-date").value = s.today;
      if (!byId("l-date").value) byId("l-date").value = s.today;
      setup();
      fillSelects();
      drawRegister();
      drawLots();
      drawBuyers();
      drawRates();
      fillSettings();
      preview();
      if (openDoc) showDoc(openDoc);
    });
  }

  function setup() {
    var box = byId("setup"), msgs = [];
    if (!S.settings.complete) msgs.push("Start under Settings: your GSTIN, name and address go on every document.");
    else if (S.settings.highestTurnover === "") msgs.push("Enter your highest turnover under Settings. Until then the tool cannot say whether an invoice needs an IRN.");
    if (!S.rates.length) msgs.push("Your rate table is empty: no lot can be invoiced until it has a row for the lot's HSN.");
    box.textContent = msgs.join(" ");
    box.hidden = !msgs.length;
    box.setAttribute("data-level", "bad");
  }

  function fillSelects() {
    var buyer = byId("s-buyer"), was = buyer.value;
    clear(buyer);
    buyer.appendChild(option("", S.buyers.length ? "Choose a buyer" : "Add a buyer first"));
    S.buyers.forEach(function (b) { buyer.appendChild(option(b.id, b.legalName + (b.gstin ? " · " + b.gstin : " · unregistered"))); });
    buyer.value = was;
    [byId("s-pos"), byId("b-state")].forEach(function (sel, i) {
      var v = sel.value;
      clear(sel);
      sel.appendChild(option("", i === 0 ? "The buyer's state" : "Choose (unregistered buyer)"));
      S.states.forEach(function (st) { sel.appendChild(option(String(st.code), st.name + " (" + (st.code < 10 ? "0" : "") + st.code + ")")); });
      sel.value = v;
    });
    var unit = byId("l-unit");
    if (!unit.options.length) S.units.forEach(function (u) { unit.appendChild(option(u, u)); });
    Array.prototype.forEach.call(document.querySelectorAll("#s-lines select"), fillLotSelect);
    if (!byId("s-lines").children.length) addLine();
  }

  function fillLotSelect(sel) {
    var v = sel.value;
    clear(sel);
    sel.appendChild(option("", S.lots.length ? "Choose a lot" : "Add a lot first"));
    S.lots.forEach(function (l) { sel.appendChild(option(l.id, l.id + " · " + l.name + " · " + l.balance + " " + l.unit + " left")); });
    sel.value = v;
  }

  /* ---------- new sale ---------- */

  var lineNo = 0;
  function addLine() {
    var n = ++lineNo;
    var row = el("div", "line row3");
    var f1 = el("div", "field"), f2 = el("div", "field"), f3 = el("div", "field lineend");
    var l1 = el("label", "", "Lot"); l1.htmlFor = "sl-lot-" + n;
    var sel = el("select"); sel.id = "sl-lot-" + n; fillLotSelect(sel);
    var l2 = el("label", "", "Quantity"); l2.htmlFor = "sl-qty-" + n;
    var qty = el("input"); qty.id = "sl-qty-" + n; qty.inputMode = "decimal";
    var l3 = el("label", "", "Price per unit (Rs, before tax)"); l3.htmlFor = "sl-price-" + n;
    var price = el("input"); price.id = "sl-price-" + n; price.inputMode = "decimal";
    var unitHint = el("span", "hint");
    f1.appendChild(l1); f1.appendChild(sel);
    f2.appendChild(l2); f2.appendChild(qty); f2.appendChild(unitHint);
    var inner = el("div", "pricebox"); inner.appendChild(price);
    inner.appendChild(button("Remove", "btn ghost small", function () { row.remove(); preview(); }));
    f3.appendChild(l3); f3.appendChild(inner);
    // a price typed for one lot must not carry over to another
    sel.addEventListener("change", function () {
      price.value = "";
      var lot = S.lots.filter(function (x) { return x.id === sel.value; })[0];
      unitHint.textContent = lot ? lot.unit + " · HSN " + lot.hsn : "";
      preview();
    });
    [qty, price].forEach(function (i) { i.addEventListener("input", preview); });
    row.appendChild(f1); row.appendChild(f2); row.appendChild(f3);
    byId("s-lines").appendChild(row);
  }
  byId("s-add").addEventListener("click", function () { addLine(); });

  function saleBody() {
    var lines = [];
    Array.prototype.forEach.call(byId("s-lines").children, function (row) {
      var i = row.querySelectorAll("select, input");
      if (!i[0].value && !i[1].value && !i[2].value) return;
      lines.push({ lotId: i[0].value, qty: i[1].value, price: i[2].value });
    });
    return { buyerId: byId("s-buyer").value, date: byId("s-date").value, pos: byId("s-pos").value, lines: lines, note: byId("s-note").value };
  }
  ["s-buyer", "s-date", "s-pos"].forEach(function (id) { byId(id).addEventListener("change", preview); });

  function preview() {
    clearTimeout(timer);
    timer = setTimeout(function () {
      var b = saleBody(), box = byId("s-preview");
      if (!b.lines.length) { clear(box); return; }
      api("POST", "/api/preview", b).then(function (c) { drawComputed(box, c); }).catch(function (e) {
        clear(box); box.appendChild(el("p", "flash bad", e.message));
      });
    }, 250);
  }

  function lineRows(lines, taxable) {
    var intra = lines.length && lines[0].intra;
    var head = ["Lot / goods", "HSN", "Qty", "Price (Rs per unit)", "Value (Rs)"];
    if (taxable) head = head.concat(["Rate"], intra ? ["CGST (Rs)", "SGST (Rs)"] : ["IGST (Rs)"], ["Total (Rs)"]);
    head.push("Rate from");
    return table(head, lines.map(function (l) {
      var r = [l.description, l.hsn, l.qty + " " + l.unit, l.price, l.taxable];
      if (taxable) r = r.concat([l.rate + "%"], intra ? [l.cgst, l.sgst] : [l.igst], [l.total]);
      r.push(l.rateRowId + ": " + l.rateCite);
      return r;
    }));
  }

  function issuesList(issues) {
    var ul = el("ul", "findings");
    issues.forEach(function (i) {
      var li = el("li", i.level === "error" ? "bad" : i.level === "warn" ? "warn" : "");
      li.appendChild(el("strong", "", i.level === "error" ? "blocks" : i.level));
      li.appendChild(document.createTextNode(i.text));
      ul.appendChild(li);
    });
    return ul;
  }

  function applicabilityBox(a) {
    var box = el("div", "irnbox " + (a.status === "REQUIRED" ? "need" : a.status === "UNKNOWN" ? "unknown" : "none"));
    box.appendChild(el("strong", "", a.status === "REQUIRED" ? "IRN needed" : a.status === "UNKNOWN" ? "IRN: cannot tell yet" : "No IRN needed"));
    box.appendChild(el("p", "", a.reason));
    return box;
  }

  function drawComputed(box, c) {
    clear(box);
    var head = el("div", "result-primary");
    head.appendChild(el("div", "k", c.ok ? "Will be issued as" : "Draft: cannot be issued yet"));
    head.appendChild(el("div", "v", c.kind));
    head.appendChild(el("div", "sub", "Total Rs " + c.totals.total + (c.docType === "BOS" ? " · no tax: exempt or nil-rated goods" : " · tax Rs " +
      (c.intra ? c.totals.cgst + " CGST + " + c.totals.sgst + " SGST" : c.totals.igst + " IGST"))));
    box.appendChild(head);
    if (c.lines.length) box.appendChild(lineRows(c.lines, c.docType !== "BOS"));
    box.appendChild(applicabilityBox(c.applicability));
    if (c.issues.length) box.appendChild(issuesList(c.issues));
  }

  /* A date left at the day the page was loaded is moved to today before anything is issued, and the user looks again. */
  function freshDate(input) {
    var was = S.today;
    return api("GET", "/api/state").then(function (s) {
      if (s.today !== was && input.value === was) {
        input.value = s.today;
        throw new Error("The date was " + was + ", the day this page was opened. It is now " + s.today + ": check the date and press Issue again.");
      }
    });
  }

  byId("sale-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    freshDate(byId("s-date")).then(function () { return api("POST", "/api/issue", saleBody()); }).then(function (d) {
      flash(d.kind + " " + d.number + " issued for Rs " + d.total + ".", "ok");
      clear(byId("s-lines")); byId("s-note").value = ""; byId("s-date").value = ""; byId("s-buyer").value = ""; byId("s-pos").value = "";
      openDoc = d.id;
      return load();
    }).catch(fail);
  });

  /* ---------- register and one document ---------- */

  function drawRegister() {
    var box = byId("register");
    clear(box);
    if (!S.docs.length) { box.appendChild(el("p", "empty", "Nothing issued yet.")); return; }
    box.appendChild(table(["Number", "Date", "Document", "Buyer", "Total (Rs)", "IRN", ""], S.docs.map(function (d) {
      return [d.number, d.date, d.kind + (d.refNumber ? " against " + d.refNumber : ""), d.buyer, d.total, statusChip(d.status),
        button("Open", "btn ghost small", function () { openDoc = d.id; showDoc(d.id); })];
    })));
  }

  function showDoc(id) {
    api("GET", "/api/doc?id=" + id).then(drawDoc).catch(fail);
  }

  function drawDoc(d) {
    var panel = byId("doc-panel"), body = byId("doc-body");
    panel.hidden = false;
    byId("doc-title").textContent = d.kind + " " + d.number + " · " + d.date;
    clear(body);
    var meta = el("p", "hint", "Buyer " + d.buyer + (d.buyerGstin ? " (" + d.buyerGstin + ")" : " (unregistered)") + " · place of supply " + d.pos +
      " · issued " + d.recordedAt + (d.refNumber ? " · against " + d.refNumber : ""));
    body.appendChild(meta);
    var st = el("p"); st.appendChild(statusChip(d.status)); body.appendChild(st);
    body.appendChild(lineRows(d.lines, d.taxable));
    body.appendChild(el("p", "total", "Total Rs " + d.totals.total));
    if (d.status !== "IRN" && d.status !== "CANCELLED" && d.status !== "VOID") body.appendChild(applicabilityBox(d.applicability));
    if (d.window && d.window.text) body.appendChild(issuesList([d.window]));
    if (d.irn && d.irn.irn) {
      body.appendChild(table(["IRN", "Ack No", "Ack date", "QR signature"], [[d.irn.irn, d.irn.ackNo, d.irn.ackDt,
        d.irn.signatureVerified ? "checked against the IRP key" : "not checked (no IRP key on file); contents checked"]]));
    }
    d.events.forEach(function (e) {
      if (e.type !== "IRN") body.appendChild(el("p", "flash", (e.type === "CANCEL" ? "IRN cancellation recorded " : "Voided ") + e.at + ": " + (e.reason ? e.reason + ", " : "") + e.remark));
    });

    var acts = el("div", "btnrow");
    var print = el("a", "btn primary", "Open printable " + d.kind.toLowerCase());
    print.href = "/api/print?id=" + d.id; print.target = "_blank"; print.rel = "noopener";
    acts.appendChild(print);
    if (d.irpFile && !(d.window && d.window.level === "error")) {
      var f = el("a", "btn ghost", "Download IRP file (JSON)");
      f.href = "/api/irp.json?id=" + d.id;
      acts.appendChild(f);
    }
    body.appendChild(acts);

    if (d.irpFile) {
      body.appendChild(el("h4", "", "Record the IRP's reply"));
      body.appendChild(el("p", "hint", "Upload the file through your GSP, your accounting software or the IRP's own offline tool. Paste the whole reply here. The tool checks every field the IRP certified in the signed QR against this document before it keeps the IRN."));
      var lab = el("label", "", "IRP reply (JSON)"); lab.htmlFor = "irn-reply";
      var ta = el("textarea"); ta.id = "irn-reply"; ta.rows = 5;
      var f1 = el("div", "field"); f1.appendChild(lab); f1.appendChild(ta); body.appendChild(f1);
      body.appendChild(button("Check and record IRN", "btn primary", function () {
        api("POST", "/api/irn?id=" + d.id, { reply: ta.value }).then(function () { flash("IRN recorded on " + d.number + ".", "ok"); return load(); }).catch(fail);
      }));
    }
    if (d.status === "IRN") {
      body.appendChild(el("h4", "", "Record an IRN cancellation"));
      body.appendChild(el("p", "hint", "Cancel on the IRP first (it allows " + S.params.cancelHours + " hours from the acknowledgement), then record it here. The number is never used again. After the window, raise a credit note."));
      var g = el("div", "row3");
      var fr = el("div", "field"), lr = el("label", "", "Reason"); lr.htmlFor = "c-reason";
      var sr = el("select"); sr.id = "c-reason"; sr.appendChild(option("", "Choose"));
      S.cancelReasons.forEach(function (r) { sr.appendChild(option(r.code, r.code + " " + r.label)); });
      fr.appendChild(lr); fr.appendChild(sr);
      var fm = el("div", "field"), lm = el("label", "", "Remark"); lm.htmlFor = "c-remark";
      var im = el("input"); im.id = "c-remark"; fm.appendChild(lm); fm.appendChild(im);
      g.appendChild(fr); g.appendChild(fm); body.appendChild(g);
      body.appendChild(button("Record cancellation", "btn ghost", function () {
        api("POST", "/api/cancel?id=" + d.id, { reason: sr.value, remark: im.value }).then(function () { flash(d.number + " recorded as cancelled.", "ok"); return load(); }).catch(fail);
      }));
    }
    if (d.status === "IRN_NEEDED" || d.status === "IRN_UNKNOWN") {
      body.appendChild(el("h4", "", "Void (never reported to the IRP)"));
      var fv = el("div", "field"), lv = el("label", "", "Why it is void"); lv.htmlFor = "v-remark";
      var iv = el("input"); iv.id = "v-remark"; fv.appendChild(lv); fv.appendChild(iv); body.appendChild(fv);
      body.appendChild(button("Void " + d.number, "btn ghost", function () {
        api("POST", "/api/void?id=" + d.id, { remark: iv.value }).then(function () { flash(d.number + " voided. Its number stays used.", "ok"); return load(); }).catch(fail);
      }));
    }
    if (d.creditable.length && d.status !== "CANCELLED" && d.status !== "VOID") creditForm(body, d);
  }

  function creditForm(body, d) {
    body.appendChild(el("h4", "", "Raise a credit note against " + d.number));
    body.appendChild(el("p", "hint", "For goods taken back or a lower price. Tax is worked out at the rate " + d.number + " was issued at, whatever the rate table says now. Leave a line empty to leave it alone."));
    var fd = el("div", "field"), ld = el("label", "", "Credit note date"); ld.htmlFor = "cn-date";
    var date = el("input"); date.type = "date"; date.id = "cn-date"; date.value = S.today;
    fd.appendChild(ld); fd.appendChild(date); body.appendChild(fd);
    var inputs = [];
    d.creditable.forEach(function (c) {
      var g = el("div", "row3");
      g.appendChild(el("p", "hint", "Line " + (c.origLine + 1) + ": " + c.description + " · up to " + c.qtyLeft + " " + c.unit + " and Rs " + c.valueLeft));
      var fq = el("div", "field"), lq = el("label", "", "Quantity taken back (" + c.unit + ")"); lq.htmlFor = "cn-q-" + c.origLine;
      var q = el("input"); q.id = "cn-q-" + c.origLine; q.inputMode = "decimal"; fq.appendChild(lq); fq.appendChild(q);
      var fv = el("div", "field"), lv = el("label", "", "Value credited (Rs, before tax)"); lv.htmlFor = "cn-v-" + c.origLine;
      var v = el("input"); v.id = "cn-v-" + c.origLine; v.inputMode = "decimal"; fv.appendChild(lv); fv.appendChild(v);
      g.appendChild(fq); g.appendChild(fv); body.appendChild(g);
      inputs.push({ origLine: c.origLine, q: q, v: v });
    });
    var out = el("div"); body.appendChild(out);
    function cbody() {
      return { refId: d.id, date: date.value, lines: inputs.filter(function (i) { return i.q.value || i.v.value; })
        .map(function (i) { return { origLine: i.origLine, qty: i.q.value, value: i.v.value }; }) };
    }
    var t = 0;
    function cprev() {
      clearTimeout(t);
      t = setTimeout(function () {
        api("POST", "/api/credit/preview", cbody()).then(function (c) { drawComputed(out, c); }).catch(function (e) { clear(out); out.appendChild(el("p", "flash bad", e.message)); });
      }, 250);
    }
    inputs.forEach(function (i) { i.q.addEventListener("input", cprev); i.v.addEventListener("input", cprev); });
    date.addEventListener("change", cprev);
    body.appendChild(button("Issue credit note", "btn primary", function () {
      freshDate(date).then(function () { return api("POST", "/api/credit/issue", cbody()); }).then(function (c) {
        flash(c.kind + " " + c.number + " issued for Rs " + c.total + ".", "ok"); openDoc = c.id; return load();
      }).catch(fail);
    }));
  }

  /* ---------- lots ---------- */

  function pplValue() { var r = document.querySelector("input[name=l-ppl]:checked"); return r ? r.value : ""; }

  function drawLots() {
    var box = byId("lots");
    clear(box);
    if (!S.lots.length) { box.appendChild(el("p", "empty", "No lots yet.")); return; }
    var warn = S.lots.filter(function (l) { return l.warning; }).map(function (l) { return { level: "warn", text: l.warning }; });
    if (warn.length) box.appendChild(issuesList(warn));
    box.appendChild(table(["Lot", "Produce", "HSN", "Packed", "Quantity", "Left", ""], S.lots.map(function (l) {
      return [l.id, l.name, l.hsn, (l.ppl ? "pre-packaged and labelled, " : "not pre-packaged and labelled, ") + (l.packSize === "0" ? "loose" : l.packSize + " kg/L packs"),
        l.qty + " " + l.unit, l.balance + " " + l.unit, button("Edit", "btn ghost small", function () { editLot(l); })];
    })));
  }

  function editLot(l) {
    byId("l-id").value = l.id; byId("l-name").value = l.name; byId("l-hsn").value = l.hsn; byId("l-date").value = l.date;
    byId("l-qty").value = l.qty; byId("l-unit").value = l.unit; byId("l-pack").value = l.packSize; byId("l-notes").value = l.notes;
    document.querySelector("input[name=l-ppl][value=" + (l.ppl ? "yes" : "no") + "]").checked = true;
    byId("l-save").textContent = "Save lot " + l.id;
    byId("l-name").focus();
  }
  function resetLot() {
    byId("lot-form").reset(); byId("l-id").value = ""; byId("l-date").value = S.today; byId("l-save").textContent = "Save lot";
  }
  byId("l-new").addEventListener("click", resetLot);
  byId("lot-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    api("POST", "/api/lot", { id: byId("l-id").value, name: byId("l-name").value, hsn: byId("l-hsn").value, date: byId("l-date").value,
      qty: byId("l-qty").value, unit: byId("l-unit").value, packSize: byId("l-pack").value, ppl: pplValue(), notes: byId("l-notes").value })
      .then(function (r) { flash("Lot " + r.id + " saved.", "ok"); resetLot(); return load(); }).catch(fail);
  });

  /* ---------- buyers ---------- */

  var BF = ["gstin", "legalName", "tradeName", "addr1", "addr2", "loc", "pin", "state"];
  function drawBuyers() {
    var box = byId("buyers");
    clear(box);
    if (!S.buyers.length) { box.appendChild(el("p", "empty", "No buyers yet.")); return; }
    box.appendChild(table(["Id", "Buyer", "GSTIN", "Place", "State", ""], S.buyers.map(function (b) {
      return [b.id, b.legalName, b.gstin || "unregistered", b.loc + " " + b.pin, b.stateName, button("Edit", "btn ghost small", function () {
        byId("b-id").value = b.id;
        BF.forEach(function (f) { byId("b-" + f).value = f === "state" ? (b.gstin ? "" : String(b.state)) : b[f]; });
        byId("b-legalName").focus();
      })];
    })));
  }
  byId("b-new").addEventListener("click", function () { byId("buyer-form").reset(); byId("b-id").value = ""; });
  byId("buyer-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    var b = { id: byId("b-id").value };
    BF.forEach(function (f) { b[f] = byId("b-" + f).value; });
    api("POST", "/api/buyer", b).then(function (r) { flash("Buyer " + r.id + " saved.", "ok"); byId("buyer-form").reset(); byId("b-id").value = ""; return load(); }).catch(fail);
  });

  /* ---------- rates ---------- */

  var RF = ["hsn", "pack", "rate", "from", "to", "notification", "serial", "description", "source"];
  function drawRates() {
    var box = byId("rates");
    clear(box);
    if (!S.rates.length) { box.appendChild(el("p", "empty", "No rate rows. Add one per HSN and pack from the notification, or load the starter rows and check each.")); return; }
    var warns = S.rates.filter(function (r) { return r.oldSlab; }).map(function (r) {
      return { level: "warn", text: r.id + " is at " + r.rate + "% in force after 22 September 2025: only goods listed at that rate in " + r.cite + " qualify." };
    });
    if (warns.length) box.appendChild(issuesList(warns));
    box.appendChild(table(["Row", "HSN", "Covers", "Rate", "In force", "Citation", "Checked", ""], S.rates.map(function (r) {
      var acts = el("span", "acts");
      if (!r.confirmedOn) acts.appendChild(button("Confirm", "btn ghost small", function () {
        api("POST", "/api/rate/confirm?id=" + encodeURIComponent(r.id)).then(function () { flash(r.id + " confirmed.", "ok"); return load(); }).catch(fail);
      }));
      acts.appendChild(button("Edit", "btn ghost small", function () {
        byId("r-id").value = r.id;
        RF.forEach(function (f) { byId("r-" + f).value = f === "rate" ? r.rate : r[f]; });
        byId("r-hsn").focus();
      }));
      acts.appendChild(button("Delete", "btn ghost small", function () {
        api("DELETE", "/api/rate?id=" + encodeURIComponent(r.id)).then(function () { flash(r.id + " deleted.", "ok"); return load(); }).catch(fail);
      }));
      var cite = el("span", "", r.cite + " · " + r.description);
      if (r.source) cite.appendChild(el("span", "sub2", r.source));
      return [r.id, r.hsn, r.packLabel, r.rate + "%", r.from + " to " + (r.to || "now"), cite,
        r.confirmedOn ? chip("confirmed " + r.confirmedOn, "green") : chip("unconfirmed", "red"), acts];
    })));
  }
  byId("r-new").addEventListener("click", function () { byId("rate-form").reset(); byId("r-id").value = ""; });
  byId("rate-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    var b = { id: byId("r-id").value };
    RF.forEach(function (f) { b[f] = byId("r-" + f).value; });
    api("POST", "/api/rate", b).then(function (r) {
      flash(["Rate row saved, unconfirmed."].concat(r.notes).join(" "), r.notes.length ? "bad" : "ok");
      byId("rate-form").reset(); byId("r-id").value = ""; return load();
    }).catch(fail);
  });
  byId("r-starters").addEventListener("click", function () {
    api("POST", "/api/rate/starters").then(function (r) { flash(r.added + " starter rows loaded, all unconfirmed. Check each against the notification.", "ok"); return load(); }).catch(fail);
  });

  /* ---------- settings ---------- */

  var GF = ["gstin", "legalName", "tradeName", "addr1", "addr2", "loc", "pin", "highestTurnover", "aato", "invPrefix", "bosPrefix", "crnPrefix", "irpKeyPem"];
  var PF = ["eInvoiceThreshold", "thresholdFrom", "reportingAato", "reportingDays", "cancelHours", "schema12From"];
  var filled = false;
  function fillSettings() {
    if (filled) return;
    filled = true;
    GF.forEach(function (f) { byId("g-" + f).value = S.settings[f]; });
    PF.forEach(function (f) { byId("p-" + f).value = S.params[f]; });
  }
  byId("settings-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    var b = {};
    GF.forEach(function (f) { b[f] = byId("g-" + f).value; });
    api("PUT", "/api/settings", b).then(function () { flash("Business saved.", "ok"); filled = false; return load(); }).catch(fail);
  });
  byId("params-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    var b = {};
    PF.forEach(function (f) { b[f] = byId("p-" + f).value; });
    api("PUT", "/api/params", b).then(function () { flash("Figures saved.", "ok"); filled = false; return load(); }).catch(fail);
  });

  load().catch(fail);
})();
