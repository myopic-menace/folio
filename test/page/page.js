// node page.js <assets dir>: highlights in one go, search for İ, swipes that are called off (3.4.1 audit)
const {ASSETS,open,wrap,chromium}=require('./lib.js'); const crypto=require('crypto');
const assets=ASSETS; let bad=0; const ok=(n,c,x)=>{if(!c)bad++;console.log(c?'ok  ':'FAIL',n,x===undefined?'':JSON.stringify(x));};
let P='';for(let i=0;i<900;i++)P+=`<p>Paragraph ${i} has <b>some <i>bold</i></b> words, enough to fill a&shy; line or  two of this page.</p>\n`;
let seed=7;const rnd=n=>{seed=(seed*1103515245+12345)&0x7fffffff;return seed%n;};
(async()=>{const b=await chromium.launch();const go=(html,params,o)=>open(Object.assign({browser:b,assets,html:wrap(html),params},o||{}));
 let a=await go(P);const text=await a.page.evaluate(()=>F._text());await a.ctx.close();
 const apart=[];for(let p=10,i=0;p<text.length-300&&i<250;i++){const s=p+rnd(200),e=s+1+rnd(80);apart.push({id:'h'+i,start:s,end:e,c:'ybgp'[i%4],t:text.slice(s,e)});p=e+rnd(3);}
 const mixed=apart.slice(0,40).concat([{id:'o1',start:apart[3].start+1,end:apart[5].end+4,c:'b',t:''},{id:'o2',start:apart[3].start,end:apart[4].end,c:'g',t:''}]);
 const shuffled=apart.slice().sort((x,y)=>x.id<y.id?-1:1);
 for(const [n,h] of [['apart',apart],['shuffled',shuffled],['overlapping',mixed]]){const q=await go(P,{hls:h});
  const r=await q.page.evaluate(()=>({html:document.body.innerHTML,t:F._text(),m:document.querySelectorAll('mark').length}));
  console.log('dom '+n,crypto.createHash('md5').update(r.html).digest('hex'),r.m,'marks, text same:',r.t===text);await q.ctx.close();}
 let q=await go(P);const ms=await q.page.evaluate(h=>{const t=performance.now();h.forEach(F.addHl);return Math.round(performance.now()-t);},apart);console.log('one at a time',ms,'ms');await q.ctx.close();
 {const c=await b.newContext();await c.close();const t0=Date.now();q=await go(P,{hls:apart});console.log('opening with 250 highlights',Date.now()-t0,'ms');await q.ctx.close();}
 q=await go('<p>Hello there.</p><p>In İstanbul and ΟΔΟΣ now</p>');
 ok('finds İstanbul',await q.page.evaluate(()=>{const s=F._text().indexOf('İ');return F.find(s,8,'İstanbul');}));
 ok('finds ΟΔΟΣ',await q.page.evaluate(()=>{const s=F._text().indexOf('ΟΔΟΣ');return F.find(s,4,'οδοσ');}));await q.ctx.close();
 q=await go(P);
 const touch=(type,pts,ch)=>q.page.evaluate(([type,pts,ch])=>{const el=document.body;const T=p=>new Touch({identifier:p[2]||0,target:el,clientX:p[0],clientY:p[1]});el.dispatchEvent(new TouchEvent(type,{bubbles:true,touches:pts.map(T),changedTouches:(ch||pts).map(T)}));},[type,pts,ch]);
 const x=()=>q.page.evaluate(()=>new DOMMatrix(getComputedStyle(document.body).transform).m41+F.page*innerWidth);
 await q.page.evaluate(()=>F.goFrac(.5));
 await touch('touchstart',[[300,400]]);await touch('touchmove',[[200,400]]);ok('the page follows the finger',Math.abs(await x())>50,await x());await touch('touchcancel',[],[[200,400]]);await q.page.waitForTimeout(500);ok('called off: the page is back',Math.abs(await x())<1,await x());
 await q.page.evaluate(()=>F.goFrac(.5));await touch('touchstart',[[300,400]]);await touch('touchmove',[[200,400]]);await touch('touchstart',[[200,400],[100,500,1]]);await touch('touchend',[[100,500,1]],[[200,400]]);await touch('touchend',[],[[100,500,1]]);await q.page.waitForTimeout(500);ok('second finger: the page is back',Math.abs(await x())<1,await x());
 const pg=await q.page.evaluate(()=>F.page);await touch('touchstart',[[300,400]]);await touch('touchmove',[[150,400]]);await touch('touchend',[],[[150,400]]);await q.page.waitForTimeout(500);ok('a swipe still turns',await q.page.evaluate(()=>F.page)===pg+1);
 ok('no errors',!q.calls.length,q.calls);await b.close();process.exit(bad);})();
