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
const task={id:"TEST1",updated:row.observed,title:"TV-DEALS-v1 TEST",notes:JSON.stringify({version:1,test:true,results:[row]})};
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
