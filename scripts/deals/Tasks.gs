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
    let seen = 0, added = 0, repeated = 0, empty = 0;
    do {
      let page;
      try { page = Tasks.Tasks.list(list, args); }
      catch (_) { return "READ_FAILED"; }
      for (const task of page.items || []) {
        if (!/^TV-DEALS-v1 /.test(task.title || "")) continue;
        seen++;
        let batch;
        try { batch = JSON.parse(task.notes); }
        catch (_) { return "FORMAT"; }
        if (!batch || batch.version !== 1 || typeof batch.test !== "boolean" ||
            !Array.isArray(batch.results) || batch.results.length > 20 ||
            Object.keys(batch).some(k => !["version","test","results"].includes(k))) return "FORMAT";
        if (!batch.results.length) empty++;
        if (!send) continue;
        const ack = deliverDeals_(props, JSON.stringify(batch));
        if (!ack || ack.rejected !== 0 || !Number.isInteger(ack.new) || !Number.isInteger(ack.repeated) ||
            ack.new + ack.repeated !== batch.results.length) return "NO_ACK";
        added += ack.new;
        repeated += ack.repeated;
      }
      args.pageToken = page.nextPageToken;
    } while (args.pageToken);
    if (!seen) return "NO_RUN";
    if (send) props.setProperty(checkpoint, start.toISOString());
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
  return response.getResponseCode() === 200 ? JSON.parse(response.getContentText()) : null;
}
