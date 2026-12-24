const {ASSETS,open,wrap,chromium}=require('./lib.js');const lib=require('./lib.js');
const assets=ASSETS;let bad=0;const ok=(c,m)=>{if(!c)bad++;console.log(c?'ok  ':'FAIL',m)};
const para=n=>Array.from({length:n},(_,i)=>`<p>Paragraph ${i} has words enough to fill a line or two of this page, more or less.</p>`).join('');
const book=para(20)+[1,2,3,4].map(c=>`<h2 id="c${c}">Chapter ${c}</h2>`+para(c==4?2:30)).join('');
const orn='<div style="height:80vh">*</div><div style="height:80vh">*</div><h2 id="c1">Chapter 1</h2>'+para(40);
(async()=>{const b=await chromium.launch();
for(const paged of [true,false]){
 const heads=['c1','c2','c3','c4','gone'];
 const init=async(html,params)=>{const q=await open({browser:b,assets,paged,html:wrap(html).replace('<script','<script>window.Folio.onHead=(...a)=>{window.__h=a}</script><script'),params});return q};
 const q=await init(book,{heads,anchor:'c3'});const at=()=>q.page.evaluate(()=>[window.__h,F.page,F.pages]);
 let r=await at();ok(r[0][0]==2,paged+' anchor c3 '+JSON.stringify(r));
 await q.page.evaluate(()=>F.goFrac(0));r=await at();ok(r[0][0]==-1,'start is before '+JSON.stringify(r));
 await q.page.evaluate(()=>F.goAnchor('c4'));r=await at();ok(r[0][0]==3,'short last chapter '+JSON.stringify(r));
 await q.page.evaluate(()=>F.goAnchor('c2'));r=await at();ok(r[0][0]==1,'c2 '+JSON.stringify(r));
 if(paged){ // truth: walk pages
  const w=await q.page.evaluate(()=>{const o=[];F.goFrac(0);for(let i=0;i<F.pages;i++){F.goFrac((i+.5)/F.pages);const on=[...document.querySelectorAll('h2')].filter(h=>{const l=h.getBoundingClientRect().left;return l>=0&&l<innerWidth}).map(h=>h.textContent);o.push([i,on.join(),...window.__h]);}return o});console.log(JSON.stringify(w));
  await q.page.evaluate(()=>{F.goFrac(0)});await q.page.evaluate(async()=>{for(let i=0;i<F.pages;i++){F.next();await new Promise(r=>setTimeout(r,30))}});r=await at();ok(r[0][0]==3,'turned to the end '+JSON.stringify(r));
 }
 const s=await init(orn,{heads:['c1']});ok((await s.page.evaluate(()=>window.__h))[0]==0,'ornament page belongs to its chapter');
 const n=await init(book,{});ok((await n.page.evaluate(()=>window.__h))===undefined,'no heads, no reports');
 const e=await init(book,{heads:['','c2']});ok((await e.page.evaluate(()=>window.__h))[0]==0,'file start entry');
 console.log([...q.calls,...s.calls,...n.calls,...e.calls].filter(c=>c[0]=='ERR'));
}await b.close();process.exit(bad)})();
