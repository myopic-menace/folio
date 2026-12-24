// notes in every form, near misses, tables that keep their numbers
const {ASSETS,open,wrap,chromium}=require('./lib.js');
const N=[['sup','<sup><a href="#n1">1</a></sup>','<p id="n1"><a href="#r1">1.</a> First text.</p><p id="n2">2. next</p>','1. First text.'],
['paras','<a class="noteref" href="#n1">[1]</a>','<p><a id="n1" href="#r1">[1]</a> One.</p><p>Two.</p><p><a id="n2">[2]</a> next</p>','One.Two.'],
['cell','<sup><a href="#n4">4</a></sup>','<table><tr><td id="n4">4</td><td>Cell text.</td></tr><tr><td id="n5">5</td><td>next</td></tr></table>','Cell text.'],
['dl','<sup><a href="#n5">5</a></sup>','<dl><dt id="n5">5</dt><dd>Listed.</dd><dt id="n6">6</dt><dd>next</dd></dl>','Listed.'],
['last','<sup><a href="#n9">9</a></sup>','<p id="n9">9. Last.</p><p>THE END of the book</p>','9. Last.']];
let bad=0;const ok=(n,c,x)=>{if(!c)bad++;console.log(c?'ok  ':'BAD ',n,c?'':x)};
(async()=>{const b=await chromium.launch();
for(const [n,ref,note,want] of N){const q=await open({browser:b,html:wrap('<p>Some text here '+ref+' and on it goes for a while.</p><p style="margin-top:300px">x</p>'+note)});const p=q.page;
 const r=await p.evaluate(()=>{const c=document.querySelector('a').getClientRects()[0];return [c.left,c.top,c.right,c.bottom]});
 for(const [k,x,y] of [['on',(r[0]+r[2])/2,(r[1]+r[3])/2],['6 left',r[0]-6,(r[1]+r[3])/2],['12 right',r[2]+12,(r[1]+r[3])/2],['7 under',(r[0]+r[2])/2,r[3]+7]]){
  await p.evaluate(()=>{window.__calls=[]});await p.touchscreen.tap(x,y);await p.waitForTimeout(350);
  const g=await p.evaluate(()=>({t:(document.querySelector('.folio-pop-body')||{}).textContent,c:(window.__calls||[]).map(c=>c[0]).filter(c=>/toggle|next|prev/.test(c))}));
  ok(n+' '+k,g.t&&g.t.trim().replace(/\s+/g,' ')===want&&!g.c.length,JSON.stringify(g));
  await p.evaluate(()=>F.closePop());await p.waitForTimeout(800);}
 await p.evaluate(()=>{window.__calls=[]});await p.touchscreen.tap(206,700);await p.waitForTimeout(100);ok(n+' far away shows the menu',(await p.evaluate(()=>window.__calls.some(c=>c[0]=='toggle'))),'');
 await q.ctx.close();}
const rows=Array.from({length:20},(_,i)=>'<tr>'+['Name of the item '+i,'1,2'+(10+i),'Extraordinarily-long-hyphenated-word','\u00a3'+i+'.50','yes','no','Remarks that go on for a while'].map(w=>`<td>${w}</td>`).join('')+'</tr>').join('');
for(const paged of [true,false]){const q=await open({browser:b,paged,html:wrap('<table border="1" width="900">'+rows+'</table>')});
 const g=await q.page.evaluate(()=>{const o=[];for(const c of document.querySelectorAll('td')){if(c.textContent.length<7){const r=document.createRange();r.selectNodeContents(c);if(r.getClientRects().length>1)o.push(c.textContent)}}return {broken:o.length,ex:o[0],wide:document.querySelector('table').getBoundingClientRect().right,cls:document.querySelector('table').className}});
 ok('table '+paged,!g.broken&&!/tight/.test(g.cls),JSON.stringify(g));await q.ctx.close();}
await b.close();console.log(bad?bad+' BAD':'all fine');process.exit(bad?1:0);})();
