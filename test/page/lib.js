const fs=require('fs');
// The reader page (assets/folio.js, reader.css) in a real Chromium, with the app's side of it played by a stub.
const path=require('path');const ASSETS=process.env.ASSETS||path.join(__dirname,'../../assets');
let pw;try{pw=require('playwright');}catch(e){pw=require('playwright-core');}
const chromium={launch:()=>pw.chromium.launch(process.env.CHROME?{executablePath:process.env.CHROME}:{})};
const THEMES=[["#070B1A","#DCE4F2","#A9B5CA","#9FE8D2","rgba(220,228,242,.14)","rgba(255,255,255,.06)","#131A33"],["#000000","#C4CCD6","#7D8A9C","#A8E4F2","rgba(196,204,214,.14)","rgba(255,255,255,.07)","#121417"],["#F4ECDD","#43341F","#86745C","#0E7C99","rgba(67,52,31,.16)","rgba(67,52,31,.07)","#FBF5EA"],["#FBFBF8","#1F242B","#6B7480","#0A7EA4","rgba(31,36,43,.13)","rgba(31,36,43,.05)","#FFFFFF"]];
function css(o){ // port of ReaderActivity.css(); old=true gives 3.0's
  const t=THEMES[o.theme||0], light=(o.theme||0)>=2, m=o.m||24; const dir=o.assets||ASSETS;
  let s=fs.readFileSync(dir+'/reader.css','utf8');
  const link=light?(o.old?'#606E6C':t[3]):'#D6F6F2';
  const acc=light&&!o.old?[1,3,5].map(i=>parseInt(t[3].substr(i,2),16)).join(','):'214,246,242';
  const f='font-family: "Noto Serif", Georgia, serif !important;';
  const R={BG:t[0],TEXT:t[1],TEXT2:t[2],LINK:link,ACC:acc,RULE:t[4],CODEBG:t[5],CALLOUTBG:t[5],CALLOUTBORDER:t[4],HITA:light?'0.32':'0.9',HITTEXT:light?'inherit':'#060A14',HLA:light?'0.42':'0.30',POPBG:t[6],POPBOTTOM:'18',IMGFILTER:'none',INKFILTER:light?'none':'invert(0.86) hue-rotate(180deg)',SIZE:o.size||19,LH:o.lh||1.6,BODYFONT:f,FONT:f,HFONT:f,DOCFONT:'',JUSTIFY:'',COWARN:light?'#855200':'#F5B94A',COSTOP:light?'#B3261E':'#FF6B7A',COGOOD:light?'#14693A':'#4FE3A2',COSAID:light?'#5F3FC0':'#A98BFF',CD:light?'rgb(var(--c))':'inherit',CL:light?'inherit':'rgb(var(--c))',FILLA:light?'0.55':'0.28',LMIN:light?'0':(o.old?'62':'0.69'),LMAX:light?(o.old?'40':'0.5'):(o.old?'100':'1'),HEADBG:t[6],CUT:0,T:o.t||62,B:48,M2:m*2,M:m};
  for(const k in R) s=s.split('{'+k+'}').join(String(R[k]));
  return s;
}
async function open(o){ // o: html, css opts, params
  const b=o.browser, ctx=await b.newContext({viewport:o.vp||{width:412,height:915},deviceScaleFactor:o.dsf||1,hasTouch:true});
  const page=await ctx.newPage();
  const calls=[]; await page.exposeFunction('__rec',(...a)=>{calls.push(a)});
  page.on('pageerror',e=>calls.push(['ERR',String(e)]));
  const P=Object.assign({css:css(o),paged:o.paged!==false,frac:0,anchor:'',top:62,bottom:48,folds:[],hls:[],tap:0,turn:0,zoom:1},o.params||{});
  await page.addInitScript((P)=>{ const F={}; window.Folio={params:()=>JSON.stringify(P)}; for(const k of ['onPos','next','prev','toggle','onFold','setFolds','hlTap','image','zoom','ready','hitAt']) window.Folio[k]=(...a)=>{ (window.__calls=window.__calls||[]).push([k,...a]); }; window.Folio.footnote=()=>''; },P);
  const js=fs.readFileSync((o.assets||ASSETS)+'/folio.js','utf8');
  await page.route('**/*',async r=>{ const u=new URL(r.request().url()); if(u.hostname!=='folio.local') return r.fulfill({status:404,body:''});
    const p=decodeURIComponent(u.pathname.slice(1)); if(p==='__folio.js') return r.fulfill({contentType:'application/javascript',body:js});
    if(p==='p.html') return r.fulfill({contentType:'text/html; charset=utf-8',body:o.html});
    if(o.files&&o.files[p]){ if(o.delay) await new Promise(z=>setTimeout(z,o.delay)); return r.fulfill(o.files[p]); }
    return r.fulfill({status:404,body:''}); });
  await page.goto('https://folio.local/p.html');
  await page.waitForFunction(()=>window.F&&F.ready);
  await page.waitForTimeout(150);
  return {page,ctx,calls};
}
function wrap(body,cls){return '<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no"><script src="https://folio.local/__folio.js"></script></head><body class="'+(cls||'')+'">'+body+'</body></html>';}
module.exports={ASSETS,css,open,wrap,chromium,THEMES};
