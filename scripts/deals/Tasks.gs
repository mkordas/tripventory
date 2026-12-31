// v1. Install only in the approved test project. The default manifest cannot send.
function previewDeals() { return collectDeals_(false); }
function sendDeals() { return collectDeals_(true); }

function collectDeals_(send) {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(1000)) return "BUSY";
  try {
    const props = PropertiesService.getScriptProperties();
    const list = props.getProperty("DEALS_LIST");
    if (!list) return "NO_LIST";
    const checkpoint = "ACK_" + list;
    const cursor = props.getProperty(checkpoint);
    const start = new Date();
    const last = props.getProperty(checkpoint + "_last");
    const started = props.getProperty(checkpoint + "_started");
    if (send && !started) props.setProperty(checkpoint + "_started",start.toISOString());
    let latest = last ? Date.parse(last) : 0;
    const args = {maxResults:100, showCompleted:true, showHidden:true};
    if (cursor) args.updatedMin = new Date(Date.parse(cursor)-300000).toISOString();
    const done = JSON.parse(props.getProperty(checkpoint + "_partial") || "[]");
    let malformed = false, denied = false;
    let seen = 0, added = 0, repeated = 0, empty = 0;
    do {
      let page;
      try { page = Tasks.Tasks.list(list, args); }
      catch (_) { return "READ_FAILED"; }
      for (const task of page.items || []) {
        if (!/^TV-DEALS-v1 /.test(task.title || "")) continue;
        const updated = Date.parse(task.updated);
        if (!Number.isFinite(updated) || updated > start.getTime()+300000) { malformed=true; continue; }
        seen++;
        const marker = task.id + "@" + task.updated;
        if (send && done.includes(marker)) { repeated++; continue; }
        if (!task.notes || task.notes.length > 8000) { malformed=true; continue; }
        let batch;
        try { batch = JSON.parse(task.notes); }
        catch (_) { malformed = true; continue; }
        const rich = batch && Array.isArray(batch.offers);
        if (rich) {
          try { batch=normalizeDeals_(batch); }
          catch (_) { malformed=true; continue; }
          if (batch.status === "NO_ACCESS") denied=true;
        }
        if (!batch || batch.version !== 1 || typeof batch.test !== "boolean" ||
            !Array.isArray(batch.results) || batch.results.length > 20 ||
            (!rich && (Object.keys(batch).some(k => !["version","test","results"].includes(k)) ||
            !batch.results.every(validDeal_)))) { malformed = true; continue; }
        if (!batch.results.length) empty++;
        if (!send) continue;
        const ack = deliverDeals_(props, JSON.stringify(batch));
        if (ack === "FORMAT") { malformed = true; continue; }
        if (!ack || !Number.isInteger(ack.rejected) || !Number.isInteger(ack.new) || !Number.isInteger(ack.repeated) ||
            Math.min(ack.new,ack.repeated,ack.rejected) < 0 || ack.new + ack.repeated + ack.rejected !== batch.results.length) return "NO_ACK";
        if (ack.rejected) { malformed = true; continue; }
        latest = Math.max(latest,updated);
        done.push(marker);
        // The server deduplicates observations across retries. Evict old ACKs
        // rather than blocking new deliveries behind a malformed older task.
        while (JSON.stringify(done).length > 8000) done.shift();
        props.setProperty(checkpoint + "_partial", JSON.stringify(done));
        added += ack.new;
        repeated += ack.repeated;
      }
      args.pageToken = page.nextPageToken;
    } while (args.pageToken);

    if (send && !malformed) {
      if (latest) props.setProperty(checkpoint + "_last",new Date(latest).toISOString());
      props.setProperty(checkpoint,start.toISOString());
    }
    if (!seen || (send && !added && !malformed && !denied)) {
      const reference = latest || (started && Date.parse(started));
      if (reference && start.getTime()-reference>12600000) return "STALE";
      if (!seen && !malformed) return "NO_RUN";
    }
    if (malformed) return "FORMAT";
    if (denied) return "NO_ACCESS";
    return empty === seen ? "NONE" : send ? {added, repeated} : "PREVIEW";
  } finally { lock.releaseLock(); }
}

function deliverDeals_(props, body) {
  const secret = props.getProperty("DEALS_SECRET");
  const url = props.getProperty("DEALS_ENDPOINT");
  if (!secret || secret.length < 32 || !/^https:\/\/[a-z0-9.-]+\/api\/internal\/deals\/observations$/.test(url)) return null;
  const time = String(Math.floor(Date.now()/1000)), nonce = Utilities.getUuid();
  const signature = Utilities.computeHmacSha256Signature(time+"\n"+nonce+"\n"+body, secret, Utilities.Charset.UTF_8)
      .map(n => ("0"+(n & 255).toString(16)).slice(-2)).join("");
  const response = UrlFetchApp.fetch(url, {method:"post", contentType:"application/json",
    payload:body, followRedirects:false, muteHttpExceptions:true,
    headers:{"X-Deal-Time":time,"X-Deal-Nonce":nonce,"X-Deal-Signature":signature}});
  if (response.getResponseCode() === 400) return "FORMAT";
  return response.getResponseCode() === 200 ? JSON.parse(response.getContentText()) : null;
}

function validDeal_(row) {
  const keys = ["id","observed","origin","destination","departure","returnDate","region","amountMinor","fare","url"];
  const date = /^\d{4}-\d{2}-\d{2}$/;
  return row && Object.keys(row).length === keys.length && keys.every(k => Object.hasOwnProperty.call(row,k)) &&
    keys.every(k => typeof row[k] === "string" || k === "amountMinor" || (k === "returnDate" && row[k] === null)) &&
    /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(row.id) &&
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(row.observed) &&
    ["KRK","KTW"].includes(row.origin) && /^[A-Z]{3}$/.test(row.destination) &&
    date.test(row.departure) && (row.returnDate === null || date.test(row.returnDate)) &&
    /^(EUROPE|CANARIES_MADEIRA|MIDDLE_EAST|NORTH_AFRICA|SOUTH_ASIA|SOUTHEAST_ASIA|SUB_SAHARAN_AFRICA|NORTH_AMERICA|CARIBBEAN|SOUTH_AMERICA|AUSTRALIA_OCEANIA|OTHER)$/.test(row.region) &&
    Number.isSafeInteger(row.amountMinor) && row.amountMinor > 0 && row.amountMinor <= 100000000 &&
    ["REGULAR","WDC"].includes(row.fare) &&
    /^https:\/\/(www\.kayak\.pl|www\.ryanair\.com|wizzair\.com)\/[a-zA-Z0-9/_-]{0,300}$/.test(row.url);
}

// Gemini notes and the signed wire format have separate, closed allowlists.
function normalizeDeals_(doc) {
  if (!doc || !Array.isArray(doc.offers) || doc.offers.length > 10 ||
      Object.keys(doc).sort().join() !== "offers,ruleVersion,status,test,version" ||
      !Number.isSafeInteger(doc.ruleVersion) || doc.ruleVersion < 1 ||
      !["OK","NONE","NO_ACCESS"].includes(doc.status) || (doc.status === "OK") !== !!doc.offers.length)
    throw Error("FORMAT");
  const results = doc.offers.map(o => {
    const keys = ["id","origin","destinationIata","countryIso2","departureDate","returnDate","tripType",
      "carrier","amount","currency","membership","charter","stops","selfTransfer","baggage","sourceUrl",
      "region","observedAt","publishedAt"];
    const nullable = (v,fn) => v === null || fn(v);
    const flag = v => typeof v === "boolean";
    const text = pattern => v => typeof v === "string" && pattern.test(v);
    if (!o || Object.keys(o).sort().join() !== keys.sort().join() ||
        o.currency !== "PLN" || !text(/^[0-9]{1,6}\.[0-9]{2}$/)(o.amount) ||
        o.tripType !== (o.returnDate === null ? "OW" : "RT") ||
        !nullable(o.countryIso2,text(/^[A-Z]{2}$/)) || !nullable(o.carrier,text(/^[A-Z0-9]{2}$/)) ||
        !nullable(o.charter,flag) || !nullable(o.selfTransfer,flag) ||
        !nullable(o.stops,v=>Number.isInteger(v)&&v>=0&&v<=12) ||
        !nullable(o.baggage,v=>Number.isInteger(v)&&v>=0&&v<=100) ||
        !nullable(o.publishedAt,text(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/))) throw Error("FORMAT");
    const row = {id:o.id,origin:o.origin,destination:o.destinationIata,observed:o.observedAt,
      departure:o.departureDate,returnDate:o.returnDate,region:o.region,fare:o.membership,
      amountMinor:Number(o.amount.replace(".","")),url:o.sourceUrl};
    if (!validDeal_(row)) throw Error("FORMAT");
    return Object.assign(row,{countryIso2:o.countryIso2,carrier:o.carrier,charter:o.charter,stops:o.stops,
      selfTransfer:o.selfTransfer,baggage:o.baggage,publishedAt:o.publishedAt});
  });
  return {version:doc.version,ruleVersion:doc.ruleVersion,test:doc.test,status:doc.status,results};
}
