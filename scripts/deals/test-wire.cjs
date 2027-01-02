// Run only against a disposable local-profile instance on loopback. No Google APIs.
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { execFileSync } = require("node:child_process");
const vm = require("node:vm");
const secret = process.env.TRIPVENTORY_DEALS_INGEST_SECRET;
assert.ok(secret && secret.length >= 32);
const props = new Map([["DEALS_LIST","TEST"],["DEALS_SECRET",secret],
  ["DEALS_ENDPOINT","https://example.invalid/api/internal/deals/observations"]]);
const updated = new Date().toISOString();
const valid = {id:"wire",updated,title:"TV-DEALS-v1 TEST",notes:JSON.stringify({version:1,test:true,
  results:[{id:crypto.randomUUID(),origin:"KRK",destination:"GDN",region:"EUROPE",amountMinor:6600,
    fare:"REGULAR",url:"https://www.kayak.pl/loty/",observed:updated,
    departure:new Date(Date.now()+864000000).toISOString().slice(0,10),returnDate:null}]})};
let requests=0, drop=true, malformed=true;
function post({headers,payload}) {
  const args=["--noproxy","*","--max-time","8","--silent","--show-error",
    "--header","Content-Type: application/json","--data-binary","@-","--write-out","\n%{http_code}"];
  for (const [k,v] of Object.entries(headers)) args.push("--header",k+": "+v);
  args.push("http://127.0.0.1:8081/api/internal/deals/observations");
  const response=execFileSync("curl",args,{input:Buffer.from(payload),encoding:"utf8"});
  return {getResponseCode:()=>Number(response.slice(-3)),getContentText:()=>response.slice(0,-4)};
}
const ctx=vm.createContext({
  LockService:{getScriptLock:()=>({tryLock:()=>true,releaseLock(){}})},
  PropertiesService:{getScriptProperties:()=>({getProperty:k=>props.get(k),setProperty:(k,v)=>props.set(k,v)})},
  Tasks:{Tasks:{list:(_,args)=>args.pageToken ? {items:[valid]} :
    {items:malformed?[{...valid,id:"broken",notes:"{"}]:[],nextPageToken:"2"}}},
  Utilities:{getUuid:crypto.randomUUID,Charset:{UTF_8:"utf8"},
    computeHmacSha256Signature:(data,key,encoding)=>Array.from(new Int8Array(
      crypto.createHmac("sha256",key).update(data,encoding).digest()))},
  UrlFetchApp:{fetch(url,options){
    assert.equal(url,props.get("DEALS_ENDPOINT"));
    assert.equal(options.followRedirects,false);
    requests++;
    const response=post(options);
    assert.equal(response.getResponseCode(),200);
    if(drop){
      drop=false;
      assert.equal(JSON.parse(response.getContentText()).new,1);
      assert.equal(post(options).getResponseCode(),409);
      assert.equal(post({...options,payload:options.payload+" "}).getResponseCode(),401);
      return {getResponseCode:()=>503};
    }
    assert.equal(JSON.parse(response.getContentText()).repeated,1);
    return response;
  }}
});
vm.runInContext(require("node:fs").readFileSync(__dirname+"/Tasks.gs","utf8"),ctx);
assert.equal(ctx.previewDeals(),"FORMAT");
assert.equal(requests,0);
assert.equal(ctx.sendDeals(),"NO_ACK");
assert.equal(ctx.sendDeals(),"FORMAT");
assert.ok(!props.has("ACK_TEST"));
malformed=false;
assert.equal(ctx.sendDeals().repeated,1);
assert.ok(props.has("ACK_TEST"));
assert.equal(requests,2);
console.log("Loopback signed import, replay, lost ACK and recovery passed");
ctx.UrlFetchApp.fetch=(_,options)=>post(options);
for (const status of ["NONE","NO_ACCESS"]) {
  const payload=JSON.stringify({version:1,test:true,status,results:[]});
  ctx.Date=class extends Date { static now(){return Date.now()-600000;} };
  assert.equal(ctx.deliverDeals_(ctx.PropertiesService.getScriptProperties(),payload),null);
  ctx.Date=Date;
  const ack=ctx.deliverDeals_(ctx.PropertiesService.getScriptProperties(),payload);
  assert.equal(ack.new+ack.repeated+ack.rejected,0);
}
console.log("Clock skew, NONE and NO_ACCESS passed");
