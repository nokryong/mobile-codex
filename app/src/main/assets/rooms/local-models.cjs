'use strict';
// Based on CodePet's loopback-only OpenAI-compatible model support.
// No credentials, redirects, tools, filesystem or remote host connections.
function localBaseUrl(value) {
  let u;
  try{u=new URL(value);}catch{throw new Error('로컬 서버 주소를 확인해 주세요.');}
  if(!['http:','https:'].includes(u.protocol)||!['localhost','127.0.0.1','[::1]'].includes(u.hostname)||
    u.username||u.password||u.search||u.hash||!['/','/v1','/v1/'].includes(u.pathname)||u.port==='0')
    throw new Error('로컬 서버는 localhost 또는 루프백 주소의 /v1 API만 지원합니다.');
  u.pathname='/v1';return u.href.replace(/\/$/,'');
}
function modelId(value){return typeof value==='string'&&value.trim()&&value.length<=256&&!/[\p{Cc}\p{Cf}]/u.test(value)?value.trim():'';}
async function jsonRequest(base,suffix,options,limit,signal,timeout,fetchImpl){
  const controller=new AbortController();
  const cancel=()=>controller.abort();
  if(signal?.aborted)cancel();else signal?.addEventListener('abort',cancel,{once:true});
  const timer=setTimeout(cancel,timeout);
  try{
    const res=await fetchImpl(localBaseUrl(base)+suffix,{...options,redirect:'error',signal:controller.signal});
    if(!res.ok){await res.body?.cancel();throw new Error('로컬 서버 HTTP '+res.status);}
    if(!res.body)throw new Error('로컬 서버 응답이 비어 있습니다.');
    const chunks=[];let size=0;
    for await(const bytes of res.body){size+=bytes.length;if(size>limit){cancel();throw new Error('로컬 서버 응답이 너무 큽니다.');}chunks.push(Buffer.from(bytes));}
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  }finally{clearTimeout(timer);signal?.removeEventListener('abort',cancel);}
}
async function listLocalModels(base,fetchImpl=fetch){
  const data=await jsonRequest(base,'/models',{method:'GET',headers:{Accept:'application/json'}},1024*1024,null,8000,fetchImpl);
  if(!Array.isArray(data?.data))throw new Error('모델 목록 응답 형식이 올바르지 않습니다.');
  return [...new Set(data.data.map(x=>modelId(x?.id)).filter(Boolean))].slice(0,200);
}
async function runLocalModel(profile,prompt,signal,fetchImpl=fetch){
  const model=modelId(profile?.model);
  if(!model||typeof prompt!=='string'||!prompt.trim()||prompt.length>200000)throw new Error('로컬 모델 또는 대화 입력을 확인해 주세요.');
  const data=await jsonRequest(profile.baseUrl,'/chat/completions',{method:'POST',headers:{'Content-Type':'application/json',Accept:'application/json'},
    body:JSON.stringify({model,stream:false,messages:[{role:'user',content:prompt}]})},8*1024*1024,signal,600000,fetchImpl);
  const text=data?.choices?.[0]?.message?.content;
  if(typeof text!=='string'||!text.trim()||text.length>1000000)throw new Error('로컬 모델에서 유효한 텍스트 답변을 받지 못했습니다.');
  return text;
}
module.exports={localBaseUrl,listLocalModels,runLocalModel};
