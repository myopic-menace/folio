// the page count stays right wherever in the chapter it is taken, and taking it again costs next to nothing
const {ASSETS,open,wrap,chromium}=require('./lib.js');let bad=0;const ok=(c,m)=>{if(!c)bad++;console.log(c?'ok  ':'BAD ',m)};
(async()=>{const b=await chromium.launch();const S='It was a plain sort of day, and nobody in the house expected anything of it at all. ';
for(const q of [0,1]){let h=wrap(Array.from({length:120},(_,i)=>`<p>${i} ${S.repeat(3)}</p>`).join(''));if(q)h=h.replace('<!DOCTYPE html>','');
const p=(await open({browser:b,html:h})).page;const o=await p.evaluate(async()=>{const w=t=>new Promise(r=>setTimeout(r,t)),o=[F.pages];F.goFrac(0.6);const at=F.page;
 dispatchEvent(new Event('resize'));await w(200);o.push(F.pages,F.page-at);dispatchEvent(new Event('load'));await w(100);o.push(F.pages,F.page-at);
 F.next();await w(400);dispatchEvent(new Event('load'));await w(100);o.push(F.pages,F.page-at-1);return o;});
ok(o[0]>20&&o[1]===o[0]&&o[3]===o[0]&&o[5]===o[0]&&!o[2]&&!o[4]&&!o[6],(q?'without a doctype ':'with a doctype ')+o);}
const big=wrap(Array.from({length:1500},(_,i)=>`<p>${i} ${S.repeat(5)}<i>word</i> ${S}</p>`).join(''));const p=(await open({browser:b,html:big})).page;
const ms=await p.evaluate(()=>{const t=performance.now();for(let i=0;i<5;i++)dispatchEvent(new Event('load'));return (performance.now()-t)/5;});ok(ms<60,'a long chapter is counted again in '+ms.toFixed(1)+' ms');
await b.close();process.exit(bad?1:0);})();
