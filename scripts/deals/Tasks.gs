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
    const args = {maxResults:100, showCompleted:true, showHidden:true};
    if (cursor) args.updatedMin = new Date(Date.parse(cursor)-300000).toISOString();
    const done = JSON.parse(props.getProperty(checkpoint + "_partial") || "[]");
    let malformed = false;
    let seen = 0, added = 0, repeated = 0, empty = 0;
    do {
      let page;
      try { page = Tasks.Tasks.list(list, args); }
      catch (_) { return "READ_FAILED"; }
      for (const task of page.items || []) {
        if (!/^TV-DEALS-v1 /.test(task.title || "")) continue;
        seen++;
        const marker = task.id + "@" + task.updated;
        if (send && done.includes(marker)) { repeated++; continue; }
        let batch;
        try { batch = JSON.parse(task.notes); }
        catch (_) { malformed = true; continue; }
        if (!batch || batch.version !== 1 || typeof batch.test !== "boolean" ||
            !Array.isArray(batch.results) || batch.results.length > 20 ||
            Object.keys(batch).some(k => !["version","test","results"].includes(k)) ||
            !batch.results.every(validDeal_)) { malformed = true; continue; }
        if (!batch.results.length) empty++;
        if (!send) continue;
        const ack = deliverDeals_(props, JSON.stringify(batch));
        if (ack === "FORMAT") { malformed = true; continue; }
        if (!ack || !Number.isInteger(ack.rejected) || !Number.isInteger(ack.new) || !Number.isInteger(ack.repeated) ||
            ack.new + ack.repeated + ack.rejected !== batch.results.length) return "NO_ACK";
        if (ack.rejected) malformed = true;
        done.push(marker);
        props.setProperty(checkpoint + "_partial", JSON.stringify(done));
        added += ack.new;
        repeated += ack.repeated;
      }
      args.pageToken = page.nextPageToken;
    } while (args.pageToken);

    if (send && !malformed) props.setProperty(checkpoint + "_partial", "[]");
    if (!seen) return "NO_RUN";
    if (send && !malformed) props.setProperty(checkpoint, start.toISOString());
    if (malformed) return "FORMAT";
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
