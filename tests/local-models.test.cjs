const {test}=require('node:test');
const assert=require('node:assert/strict');
const {localBaseUrl,listLocalModels,runLocalModel}=require('../app/src/main/assets/rooms/local-models.cjs');
test('loopback only, rejects credentials, query, fragments and arbitrary API paths',()=>{
 assert.equal(localBaseUrl('http://localhost:11434'),'http://localhost:11434/v1');
 assert.equal(localBaseUrl('http://[::1]:8000/v1/'),'http://[::1]:8000/v1');
 for(const bad of ['https://example.org/v1','http://localhost.evil.org','http://u:p@localhost:8000/v1','http://localhost:8000/admin','http://localhost:8000/v1?q=x','file:///tmp/x'])
   assert.throws(()=>localBaseUrl(bad));
});
test('discovery reads bounded model IDs and refuses redirects',async()=>{
 const models=await listLocalModels('http://127.0.0.1:11434',async(url,options)=>{
   assert.equal(url,'http://127.0.0.1:11434/v1/models');assert.equal(options.redirect,'error');
   return new Response(JSON.stringify({data:[{id:'m1'},{id:'m1'},{id:'m2'},{id:'bad\n'}]}),{status:200});
 });
 assert.deepEqual(models,['m1','m2']);
});
test('local completion sends only text, no tool definitions, credentials or automatic provider fallback',async()=>{
 const result=await runLocalModel({baseUrl:'http://127.0.0.1:11434/v1',model:'m1'},'hello',new AbortController().signal,async(url,options)=>{
   assert.equal(url,'http://127.0.0.1:11434/v1/chat/completions');assert.equal(options.redirect,'error');
   assert.deepEqual(JSON.parse(options.body),{model:'m1',stream:false,messages:[{role:'user',content:'hello'}]});
   assert.equal(options.headers.Authorization,undefined);
   return new Response(JSON.stringify({choices:[{message:{content:'answer'}}]}));
 });
 assert.equal(result,'answer');
});
test('HTTP failures never trigger another request',async()=>{
 let calls=0;await assert.rejects(runLocalModel({baseUrl:'http://localhost:8000/v1',model:'m'},'hello',null,async()=>{calls++;return new Response('error',{status:429});}),/429/);
 assert.equal(calls,1);
});
