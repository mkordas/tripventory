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
const task={title:"TV-DEALS-v1 TEST",notes:'{"version":1,"test":true,"results":[{}]}'};
pages=[{items:[{title:"unrelated"},task],nextPageToken:"1"},{items:[task]}];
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
