const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const base = '../services/diagnostic-relay/lib/';
const sample = (extra = {}) => ({schema:1, reportId:crypto.randomUUID(), appVersion:'0.3.6', runtime:'codex_01621', errorCode:'initialize_timeout', operation:'login', stage:'initialize_sent', homeKind:'pending', elapsedMs:60000, spawnMs:0, writeMs:0, firstByteMs:-1, responseMs:-1, processAlive:true, exitCode:-1, stdoutBytes:0, stdoutLines:0, invalidJson:0, unmatchedIds:0, stderrBytes:32, stderrCategory:'none', androidApi:35, abi:'arm64', manufacturer:'samsung', deviceClass:'phone', ramClass:'le8gb', pageSize:'4k', ...extra});
const missingMeasurements = require('../app/src/test/resources/diagnostic-v2.json');
const loginCompletion = require('../app/src/test/resources/diagnostic-login-v3.json');
test('schema 2 accepts real release versions and fixed failure categories, while v1 stays unchanged',async()=>{
  const {reportPayload,signature}=await import(base+'schema.mjs');
  const parse=report=>reportPayload(JSON.stringify({...report,challengeId:'a'.repeat(48),proof:0})).report;
  const codes=['request_timeout','permission_denied','invalid_response','storage_failure','io_failure','login_failed',
    'rpc_invalid_request','rpc_method_missing','rpc_internal','rpc_rejected','turn_failed','context_limit','usage_limit',
    'upstream_connection','upstream_auth','upstream_bad_request','upstream_internal','sandbox_failure'];
  const java=require('node:fs').readFileSync('app/src/main/java/dev/mobilecodex/app/core/DiagnosticReport.java','utf8');
  for(const code of codes) {
    assert.ok(java.includes('"'+code+'"'));
    assert.equal(parse({...missingMeasurements,appVersion:'0.3.8',errorCode:code}).errorCode,code);
    assert.throws(()=>parse({...sample(),errorCode:code}));
  }
  for(const version of ['0.3.7','0.3.8','1.20.300','unknown']) assert.equal(parse({...missingMeasurements,appVersion:version}).appVersion,version);
  for(const version of ['private','01.2.3','1.2.3.4','9999.0.0']) assert.throws(()=>parse({...missingMeasurements,appVersion:version}));
  assert.throws(()=>parse({...sample(),appVersion:'0.3.8'}));
  assert.throws(()=>parse({...missingMeasurements,errorCode:'private'}));
  assert.notEqual(signature({...missingMeasurements,errorCode:'usage_limit'}),signature({...missingMeasurements,errorCode:'request_timeout'}));
});
class MemoryStore {
  constructor(){ this.values = new Map(); this.rates = new Map(); }
  async get(key){return this.values.get(key) || null;}
  async set(key,value){this.values.set(key, structuredClone(value));}
  async setOnce(key,value){if(this.values.has(key))return false;this.values.set(key,structuredClone(value));return true;}
  async rate(key,limit){const count=(this.rates.get(key)||0)+1;this.rates.set(key,count);return count<=limit;}
  async consume(key,value){if(JSON.stringify(this.values.get(key))!==JSON.stringify(value))return false;this.values.delete(key);return true;}
  async unlock(key,value){if(this.values.get(key)===value)this.values.delete(key);}
}
async function fixture() {
  const {createRelay}=await import(base+'relay.mjs'), {proofValid}=await import(base+'schema.mjs');
  const store=new MemoryStore(), issues=[], comments=[];
  const github={
    async create(report,marker){const issue={number:100+issues.length,url:'https://github.com/nokryong/mobile-codex/issues/'+(100+issues.length)};issues.push({report,marker,...issue});return issue;},
    async comment(number,report,marker){comments.push({number,report,marker});return {number,url:'https://github.com/nokryong/mobile-codex/issues/'+number};},
    async find(marker,number){return (number?comments:issues).find(row=>row.marker===marker) || null;}
  };
  const handle=createRelay({store,github,now:()=>1793628000000});
  const request=(route,payload,ip='192.0.2.1')=>handle(new Request('https://relay.test/api/'+route,{method:'POST',headers:{'content-type':'application/json','x-forwarded-for':ip},body:typeof payload==='string'?payload:JSON.stringify(payload)}),route);
  async function payload(report,ip){const challenge=await (await request('challenge',{reportId:report.reportId},ip)).json();assert.ok(challenge.challengeId);let proof=0;while(!proofValid(challenge.challengeId,proof))proof++;return {...report,challengeId:challenge.challengeId,proof};}
  async function send(report,ip){return request('reports',await payload(report,ip),ip);}
  return {store,github,issues,comments,handle,request,payload,send};
}
test('v2 native fixture preserves unavailable values through the mocked relay and public issue', async()=>{
  const fx=await fixture(), report={...missingMeasurements};
  assert.equal((await fx.send(report)).status,200);
  assert.deepEqual(fx.issues[0].report,report);
  const {publicBody}=await import(base+'schema.mjs');
  const body=publicBody(fx.issues[0].report,'fixture');
  assert.match(body,/"stdoutBytes": null/); assert.match(body,/"processAlive": null/);
});
test('login observations and legacy reports reach the final issue and comment bodies unchanged', async () => {
  const {GitHubReporter} = await import(base + 'github.mjs');
  const fx = await fixture(), writes = [];
  let number = 100;
  const reporter = new GitHubReporter('private-test-token', async (url, options) => {
    if (url === 'https://api.github.com/user') return Response.json({login:'nokryong'});
    assert.equal(options.method, 'POST');
    writes.push({url, ...JSON.parse(options.body)});
    if (url.endsWith('/comments')) return Response.json({});
    number++;
    return Response.json({number, html_url:'https://github.com/nokryong/mobile-codex/issues/' + number});
  });
  fx.github.create = reporter.create.bind(reporter);
  fx.github.comment = reporter.comment.bind(reporter);
  const reports = [
    loginCompletion, {...loginCompletion, elapsedMs:100},
    {...loginCompletion, stage:'login_prepare', errorCode:'login_failed', failureKind:'busy'},
    {...loginCompletion, stage:'login_rpc', errorCode:'request_timeout', failureKind:'timeout'},
    {...loginCompletion, stage:'login_account_apply', errorCode:'storage_failure', failureKind:'file_missing'},
    {...loginCompletion, stage:'login_account_apply', errorCode:'storage_failure', failureKind:'permission_denied'},
    {...missingMeasurements, appVersion:'0.4.0', errorCode:'login_failed'}, sample()
  ];
  for (const [index, item] of reports.entries()) {
    const report = {...item, reportId:crypto.randomUUID()};
    assert.equal((await fx.send(report, '192.0.' + index + '.1')).status, 200);
    assert.deepEqual(JSON.parse(writes[index].body.split('```')[1].slice(4)), report);
    assert.equal(writes[index].url.endsWith('/comments'), index === 1);
    assert.doesNotMatch(writes[index].body, /private-test-token|challengeId|"proof"/);
  }
});
test('new login outcome categories remain fixed, private and independently grouped', async () => {
  const {reportPayload,signature}=await import(base+'schema.mjs');
  const parse=report=>reportPayload(JSON.stringify({...report,challengeId:'a'.repeat(48),proof:0})).report;
  const kinds=['cancelled','token_exchange','device_poll_http','device_poll_rate_limited','device_poll_server_error'];
  const java=require('node:fs').readFileSync('app/src/main/java/dev/mobilecodex/app/core/DiagnosticReport.java','utf8');
  const fx=await fixture();
  for (const [i,kind] of kinds.entries()) {
    const report={...loginCompletion,reportId:crypto.randomUUID(),failureKind:kind};
    assert.ok(java.includes('"'+kind+'"'));
    assert.deepEqual(parse(report),report);
    assert.notEqual(signature(report),signature(loginCompletion));
    assert.equal((await fx.send(report,'192.0.'+i+'.1')).status,200);
    assert.deepEqual(fx.issues[i].report,report);
  }
  assert.equal(new Set(fx.issues.map(row=>signature(row.report))).size,kinds.length);
  for(const failureKind of ['device_poll_429','private-token','token_exchange_private','device_poll_server_error@example.test'])
    assert.throws(()=>parse({...loginCompletion,failureKind}));
});
test('unknown native observations are valid fixed sentinels; unsupported wire values and extra fields are rejected', async () => {
  const {reportPayload} = await import(base + 'schema.mjs');
  const parse = report => reportPayload(JSON.stringify({...report, challengeId:'a'.repeat(48), proof:0})).report;
  assert.equal(parse({...loginCompletion, stage:'unknown'}).failureKind, 'unknown');
  for (const change of [{failureKind:'unrecognized'}, {stage:'unrecognized'}, {operation:'chat'}, {schema:2},
    {token:'private'}, {email:'private@example.test'}, {loginId:'private'}, {exception:'/private/path'},
    {stderr:'private log'}, {message:'private conversation'}]) assert.throws(() => parse({...loginCompletion, ...change}));
  assert.throws(() => parse({...missingMeasurements, stage:'login_result'}));
});
test('v1 validation and grouping stay compatible; v2 retains measured zeros and rejects invalid values', async()=>{
  const {reportPayload,signature,hash}=await import(base+'schema.mjs');
  const parse=report=>reportPayload(JSON.stringify({...report,challengeId:'a'.repeat(48),proof:0})).report;
  const old=sample(); assert.deepEqual(parse(old),old);
  assert.equal(signature(old),hash(JSON.stringify([old.appVersion,old.runtime,old.errorCode,old.operation,old.stage,old.androidApi,old.abi,old.pageSize])));
  assert.notEqual(signature(old),signature({...old,schema:2}));
  assert.equal(signature({...old,schema:2}),hash(JSON.stringify([2,old.appVersion,old.runtime,old.errorCode,old.operation,old.stage,old.androidApi,old.abi,old.pageSize])));
  assert.notEqual(signature(old),signature({...old,operation:'chat'}));
  const zero={...old,schema:2,elapsedMs:0,processAlive:false,stderrBytes:0};
  assert.deepEqual(parse(zero),zero);
  for(const key of ['elapsedMs','processAlive','stdoutBytes','stdoutLines','invalidJson','unmatchedIds','stderrBytes']) {
    assert.throws(()=>parse({...old,[key]:null}));
    assert.equal(parse({...zero,[key]:null})[key],null);
  }
  for(const extra of [{schema:3},{stdoutBytes:-1},{stdoutBytes:'0'},{stdoutBytes:{}},{processAlive:0},{stderrCategory:null},{operation:null},{stdout:null}])
    assert.throws(()=>parse({...zero,...extra}));
  assert.throws(()=>parse({...zero,spawnMs:null}));
});
test('relay rejects private/free-form/nested/duplicate payloads before storage or GitHub',async()=>{
  const {parseFlat,reportPayload}=await import(base+'schema.mjs');
  for(const text of ['{"reportId":"x","reportId":"y"}','{"token":"secret"}','{"schema":1,"nested":{}}','{"schema":1,}','{"schema":1,"body":"@someone"}']) assert.throws(()=>reportPayload(text));
  assert.throws(()=>parseFlat('{"schema":1,"schema":1}'));
  const fx=await fixture();let called=false;fx.store.get=()=>{called=true;throw Error('should not read');};
  for(const extra of [{token:'secret'}, {stdout:'account secret'}, {repository:'someone/repo'}, {manufacturer:'private-model'}, {elapsedMs:Infinity}]){
    const value={...sample(),challengeId:'a'.repeat(48),proof:1,...extra};const response=await fx.request('reports',value);assert.equal(response.status,400);
  }
  assert.equal(called,false);assert.equal(fx.issues.length,0);
});
test('bounded request reader, methods and fail-closed unconfigured deployment',async()=>{
  const {createRelay}=await import(base+'relay.mjs');const handle=createRelay();
  assert.equal((await handle(new Request('https://r/api/health'),'health')).status,503);
  assert.equal((await handle(new Request('https://r/api/reports'),'reports')).status,405);
  const fx=await fixture();assert.equal((await fx.request('reports','x'.repeat(4097))).status,413);
  assert.equal((await fx.handle(new Request('https://r',{method:'POST',body:'x'}),'reports')).status,415);
});
test('explicit report creates once, same payload retries and duplicate click return original issue',async()=>{
  const fx=await fixture(),report=sample();const first=await fx.send(report);assert.equal(first.status,200);
  const result=await first.json();assert.match(result.url,/issues\/100$/);
  const retry=await fx.send(report);assert.equal((await retry.json()).url,result.url);assert.equal(fx.issues.length,1);assert.equal(fx.comments.length,0);
  const duplicate=await fx.send({...report,reportId:crypto.randomUUID()});assert.equal((await duplicate.json()).url,result.url);assert.equal(fx.issues.length,1);
});
test('distinct safe samples append bounded comments without changing original report',async()=>{
  const fx=await fixture(),report=sample();await fx.send(report);
  const original=JSON.stringify(fx.issues[0]);
  for(let i=1;i<=5;i++) {const response=await fx.send(sample({stderrBytes:i}),'198.51.'+i+'.1');assert.equal(response.status,200);}
  assert.equal(fx.issues.length,1);assert.equal(fx.comments.length,3);assert.equal(JSON.stringify(fx.issues[0]),original);
});
test('challenge is single-use, report-bound and network-bound',async()=>{
  const fx=await fixture(),report=sample(),payload=await fx.payload(report);
  assert.equal((await fx.request('reports',payload,'203.0.113.1')).status,409);
  assert.equal((await fx.request('reports',{...payload,reportId:crypto.randomUUID()})).status,409);
  assert.equal((await fx.request('reports',payload)).status,200);
  assert.equal((await fx.request('reports',payload)).status,409);assert.equal(fx.issues.length,1);
});
test('simultaneous report attempts cannot create duplicate issues',async()=>{
  const fx=await fixture(),report=sample();const a=await fx.payload(report),b=await fx.payload(report);
  const results=await Promise.all([fx.request('reports',a),fx.request('reports',b)]);
  assert.deepEqual(results.map(r=>r.status).sort(),[200,409]);assert.equal(fx.issues.length,1);
});
test('unknown GitHub POST outcome reconciles marker, never writes again',async()=>{
  const fx=await fixture(),report=sample(),create=fx.github.create;
  fx.github.create=async(...args)=>{await create(...args);throw Error('response lost');};
  assert.equal((await fx.send(report)).status,503);
  assert.equal((await fx.send(report)).status,200);assert.equal(fx.issues.length,1);
});
test('unknown POST with no marker stays pending instead of duplicating',async()=>{
  const fx=await fixture(),report=sample();let writes=0;fx.github.create=async()=>{writes++;throw Error('unknown');};
  assert.equal((await fx.send(report)).status,503);assert.equal((await fx.send(report)).status,503);assert.equal(writes,1);
});
test('report ID cannot be reused with altered diagnostics',async()=>{
  const fx=await fixture(),report=sample();await fx.send(report);
  assert.equal((await fx.send({...report,stdoutBytes:100})).status,409);assert.equal(fx.issues.length,1);
});
test('durable storage outage and network abuse do not bypass protections',async()=>{
  const fx=await fixture();fx.store.setOnce=async()=>{throw Error('redis down');};assert.equal((await fx.request('challenge',{reportId:crypto.randomUUID()})).status,503);assert.equal(fx.issues.length,0);
  const limited=await fixture();for(let n=0;n<30;n++)assert.equal((await limited.request('challenge',{reportId:crypto.randomUUID()})).status,200);
  assert.equal((await limited.request('challenge',{reportId:crypto.randomUUID()})).status,429);
  assert.ok([...limited.store.values.keys()].every(key=>!key.includes('192.0.2')));
});
test('GitHub adapter pins repository/template, validates links and never exposes upstream errors',async()=>{
  const {GitHubReporter}=await import(base+'github.mjs');const calls=[];
  const github=new GitHubReporter('not-a-real-token',async(url,options)=>{if(url==='https://api.github.com/user')return Response.json({login:'nokryong'});calls.push({url,options});return Response.json({number:10,html_url:'https://github.com/nokryong/mobile-codex/issues/10'});});
  await github.create(sample(),'mcdiag-'+'a'.repeat(48));
  assert.equal(calls[0].url,'https://api.github.com/repos/nokryong/mobile-codex/issues');
  const data=JSON.parse(calls[0].options.body);assert.match(data.title,/initialize_timeout/);assert.equal(data.body.includes('not-a-real-token'),false);
  const broken=new GitHubReporter('secret',async()=>{throw Error('secret upstream dump');});await assert.rejects(broken.create(sample(),'marker'),error=>error.code==='reporter_not_authorized'&&!error.message.includes('secret'));
  let wrongWrites=0;const wrong=new GitHubReporter('wrong-account',async(url)=>{if(url==='https://api.github.com/user')return Response.json({login:'someone-else'});wrongWrites++;return Response.json({});});
  await assert.rejects(wrong.create(sample(),'marker'),error=>error.code==='reporter_not_authorized');assert.equal(wrongWrites,0);
});
test('Redis adapter uses atomic TTL primitives and never an in-memory fallback',async()=>{
  const {RedisStore}=await import(base+'redis.mjs');const calls=[];
  const store=new RedisStore('https://example.upstash.io','not-a-real-token',async(url,options)=>{calls.push(JSON.parse(options.body));return Response.json({result:1});});
  assert.equal(await store.rate('a',3,3600),true);assert.equal(calls[0][0],'EVAL');assert.equal(calls[0][3],'mcdiag:a');
  await store.consume('b',{reportId:'x'});assert.match(calls[1][1],/DEL/);
  assert.throws(()=>new RedisStore('http://untrusted.local','token'));
});
test('production configuration accepts a complete Vercel REST pair without reading other integration keys',async()=>{
  const {productionRelay}=await import(base+'relay.mjs');const original=global.fetch,calls=[];
  global.fetch=async(url,options)=>{calls.push({url,authorization:options.headers.authorization});return Response.json({result:null});};
  try {
    const configurations=[
      {REPORT_GITHUB_TOKEN:'test-github',KV_REST_API_URL:'https://integration.upstash.io',KV_REST_API_TOKEN:'test-integration'},
      {REPORT_GITHUB_TOKEN:'test-github',UPSTASH_REDIS_REST_URL:'https://legacy.upstash.io',UPSTASH_REDIS_REST_TOKEN:'test-legacy',KV_REST_API_URL:'https://integration.upstash.io',KV_REST_API_TOKEN:'test-integration'},
      {REPORT_GITHUB_TOKEN:'test-github',UPSTASH_REDIS_REST_URL:'https://incomplete.upstash.io',KV_REST_API_URL:'https://integration.upstash.io',KV_REST_API_TOKEN:'test-integration'}
    ];
    for(const values of configurations){
      const environment=new Proxy(values,{get(target,key){assert.ok(!['KV_URL','REDIS_URL','KV_REST_API_READ_ONLY_TOKEN'].includes(key));return target[key];}});
      assert.equal((await productionRelay(environment)(new Request('https://relay.test/api/health'),'health')).status,200);
    }
    assert.deepEqual(calls.map(call=>call.url),['https://integration.upstash.io','https://legacy.upstash.io','https://integration.upstash.io']);
    assert.deepEqual(calls.map(call=>call.authorization),['Bearer test-integration','Bearer test-legacy','Bearer test-integration']);
    const incomplete={REPORT_GITHUB_TOKEN:'test-github',KV_REST_API_URL:'https://integration.upstash.io',KV_REST_API_READ_ONLY_TOKEN:'wrong-scope'};
    assert.equal((await productionRelay(incomplete)(new Request('https://relay.test/api/health'),'health')).status,503);
    assert.equal(calls.length,3);
  }finally{global.fetch=original;}
});

test('schema 4 keeps coarse non-login stages, rejects cross-operation or arbitrary fields, and preserves earlier schemas', async () => {
  const {reportPayload,signature,publicBody}=await import(base+'schema.mjs');
  const parse = value=>reportPayload(JSON.stringify({...value,challengeId:'a'.repeat(48),proof:0})).report;
  const v4=sample({schema:4,appVersion:'0.6.9',errorCode:'io_failure',operation:'chat',stage:'chat_turn',elapsedMs:null,processAlive:null,stdoutBytes:null,stdoutLines:null,invalidJson:null,unmatchedIds:null,stderrBytes:null});
  for(const stage of ['chat_turn','chat_queue','chat_history','chat_metadata']) {
    const result=parse({...v4,stage}); assert.equal(result.stage,stage);assert.equal(Object.keys(result).length,27);
  }
  for(const stage of ['account_read','limits_read','conversation_restore']) assert.equal(parse({...v4,operation:'other',stage,errorCode:'rpc_internal'}).stage,stage);
  for(const stage of ['files_action','models_action','storage_action','terminal_action','settings_action','workspace_action','runtime_action']) assert.equal(parse({...v4,operation:'other',stage}).stage,stage);
  assert.notEqual(signature(v4), signature({...v4,stage:'chat_queue'}));
  for(const change of [{stage:'private-token'}, {stage:'chat_history',operation:'other'}, {stage:'files_action',operation:'chat'},
    {operation:'login'}, {schema:2}, {failureKind:'unknown'}, {_scope:'private-id'}]) assert.throws(()=>parse({...v4,...change}));
  assert.equal(parse({...v4,schema:2,stage:'unknown'}).stage,'unknown');
  assert.equal(parse({...v4,schema:3,operation:'login',stage:'login_rpc',failureKind:'unknown'}).stage,'login_rpc');
  const body=publicBody(parse(v4),'marker'); assert.equal(JSON.parse(body.match(/\x60\x60\x60json\n([\s\S]*?)\n\x60\x60\x60/)[1]).stage,'chat_turn');
});

test('schema 4 action and startup observations remain distinct through explicit relay submissions',async()=>{
  const fx=await fixture(), reports=[
    {...missingMeasurements,schema:4,appVersion:'0.6.9',operation:'chat',stage:'chat_turn',errorCode:'storage_failure'},
    {...missingMeasurements,schema:4,appVersion:'0.6.9',operation:'chat',stage:'chat_queue',errorCode:'io_failure'},
    {...missingMeasurements,schema:4,appVersion:'0.6.9',operation:'other',stage:'account_read',errorCode:'rpc_internal'}
  ];
  for(const [i,value] of reports.entries()){
    const report={...value,reportId:crypto.randomUUID()};
    assert.equal((await fx.send(report,'192.0.'+i+'.1')).status,200);
    assert.deepEqual(fx.issues[i].report,report);
  }
  assert.equal(fx.issues.length,3);
});
