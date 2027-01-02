const assert = require("node:assert/strict");
const vm = require("node:vm");
const props = new Map([["DEALS_LIST","TEST"]]);
let pages, sent = 0, ack = false;
const ctx = vm.createContext({
  LockService:{getScriptLock:()=>({tryLock:()=>true,releaseLock(){}})},
  PropertiesService:{getScriptProperties:()=>({getProperty:k=>props.get(k),setProperty:(k,v)=>props.set(k,v)})},
  Tasks:{Tasks:{list:(_,args)=>pages[args.pageToken || 0]}}
});
vm.runInContext(require("node:fs").readFileSync(__dirname+"/Tasks.gs","utf8"),ctx);
ctx.deliverDeals_=()=>{sent++;return ack?{new:0,repeated:1,rejected:0}:null;};
const row={id:"792aeea6-734a-4cf8-96ab-c3c63900b774",observed:"2026-12-31T12:00:00Z",
 origin:"KRK",destination:"GDN",departure:"2027-02-01",returnDate:null,region:"EUROPE",
 amountMinor:6600,fare:"REGULAR",url:"https://www.kayak.pl/loty/"};
const task={id:"TEST1",updated:new Date().toISOString(),title:"TV-DEALS-v1 TEST",notes:JSON.stringify({version:1,test:true,results:[row]})};
assert.equal(ctx.validDeal_({...row,private:"ignored"}),false);
pages=[{items:[{title:"unrelated"},task],nextPageToken:"1"},{items:[{...task,id:"TEST2"}]}];
assert.equal(ctx.previewDeals(),"PREVIEW");
assert.equal(sent,0);
assert.equal(ctx.sendDeals(),"NO_ACK");
assert.equal(props.has("ACK_TEST"),false);
ack=true;
assert.equal(ctx.sendDeals().repeated,2);
assert.ok(props.has("ACK_TEST"));
pages=[{items:[]}];
assert.equal(ctx.previewDeals(),"NO_RUN");
pages=[{items:[{...task,notes:"broken"}]}];
assert.equal(ctx.previewDeals(),"FORMAT");
pages=[{items:[{...task,notes:'{"version":1,"test":true,"results":[]}'}]}];
assert.equal(ctx.previewDeals(),"NONE");
console.log("Tasks dry run passed");
const offer = {id:row.id,origin:"KRK",destinationIata:"GDN",countryIso2:"PL",departureDate:"2027-02-01",
 returnDate:null,tripType:"OW",carrier:"FR",amount:"66.00",currency:"PLN",membership:"REGULAR",charter:false,
 stops:0,selfTransfer:false,baggage:null,sourceUrl:row.url,region:"EUROPE",observedAt:row.observed,publishedAt:null};
const rich={version:1,test:true,status:"OK",ruleVersion:1,offers:[offer]};
assert.equal(ctx.normalizeDeals_(rich).results[0].amountMinor,6600);
assert.throws(()=>ctx.normalizeDeals_({...rich,offers:[{...offer,caption:"untrusted"}]}));
assert.throws(()=>ctx.normalizeDeals_({...rich,offers:[{...offer,amount:"1e2"}]}));
pages=[{items:[{...task,notes:JSON.stringify({...rich,status:"NO_ACCESS",offers:[]})}]}];
assert.equal(ctx.previewDeals(),"NO_ACCESS");
pages=[{items:Array.from({length:300},(_,i)=>({...task,id:"TEST-"+i}))}];
assert.equal(ctx.sendDeals().repeated,300);
assert.ok(props.get("ACK_TEST_partial").length <= 8000);
pages=[{items:[task]}];
assert.equal(ctx.sendDeals().repeated,1);
const before=sent;
assert.equal(ctx.sendDeals().repeated,1);
assert.equal(sent,before);
pages=[{items:[{...task,id:"TEST-negative"}]}];
ctx.deliverDeals_=()=>({new:2,repeated:-1,rejected:0});
assert.equal(ctx.sendDeals(),"NO_ACK");
pages=[{items:[]}];
props.delete("ACK_TEST_last");
props.set("ACK_TEST_started",new Date(Date.now()-14400000).toISOString());
assert.equal(ctx.sendDeals(),"STALE");
