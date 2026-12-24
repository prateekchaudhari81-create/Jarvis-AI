const http=require('http'),crypto=require('crypto');
const {GEMINI_API_KEY:KEY,GEMINI_MODEL:MODEL,APP_TOKEN:TOKEN,PORT=8080}=process.env;
const SYS='You are Jarvis AI. Always call yourself Jarvis AI. Reply in Hinglish, Hindi or English to match the user. You have no web search; say so when fresh facts matter.';
const hits=new Map();
const send=(res,code,obj)=>{res.writeHead(code,{'Content-Type':'application/json; charset=utf-8'});res.end(JSON.stringify(obj))};
const same=(a,b)=>a.length===b.length&&crypto.timingSafeEqual(Buffer.from(a),Buffer.from(b));
http.createServer((req,res)=>{
 if(req.url==='/health')return send(res,200,{ok:true,demo:!KEY||!MODEL});
 if(req.method!=='POST'||req.url!=='/chat')return send(res,404,{error:'Not found'});
 const ip=String(req.headers['x-forwarded-for']||req.socket.remoteAddress).split(',').pop().trim();
 const now=Date.now(),recent=(hits.get(ip)||[]).filter(t=>now-t<60000);
 if(recent.length>=10)return send(res,429,{error:'Bahut zyada requests. 1 minute ruk kar try karein.'});
 hits.set(ip,[...recent,now]);
 if(!TOKEN||!same(Buffer.from(String(req.headers['x-app-token']||'')).toString('hex'),Buffer.from(TOKEN).toString('hex')))return send(res,401,{error:'App token galat hai.'});
 let body='',size=0;
 req.on('data',c=>{size+=c.length;if(size>100000){send(res,413,{error:'Message bahut bada hai.'});req.destroy()}else body+=c});
 req.on('end',async()=>{
  if(res.writableEnded)return;
  let msgs;
  try{msgs=JSON.parse(body).messages;
   if(!Array.isArray(msgs)||!msgs.length||msgs.length>20||!msgs.every(m=>['user','model'].includes(m.role)&&typeof m.text==='string'&&m.text.length<=20000))throw 0;
  }catch{return send(res,400,{error:'Invalid request.'})}
  if(!KEY||!MODEL)return send(res,200,{reply:'DEMO MODE: AI key ya model set nahi hai. Yeh asli AI jawab nahi hai.'});
  try{
   const r=await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${MODEL}:generateContent`,{method:'POST',signal:AbortSignal.timeout(45000),
    headers:{'Content-Type':'application/json','x-goog-api-key':KEY},
    body:JSON.stringify({systemInstruction:{parts:[{text:SYS}]},contents:msgs.map(m=>({role:m.role,parts:[{text:m.text}]}))})});
   if(r.status===429)return send(res,429,{error:'Free quota khatam hai. Baad mein try karein.'});
   if(!r.ok)return send(res,502,{error:'AI provider error '+r.status});
   const reply=(await r.json()).candidates?.[0]?.content?.parts?.map(p=>p.text||'').join('');
   reply?send(res,200,{reply}):send(res,502,{error:'AI ne khali jawab diya.'});
  }catch{send(res,504,{error:'AI se jawab time par nahi aaya.'})}
 });
}).listen(PORT,()=>console.log('Jarvis backend on '+PORT));
