// scrolling: pulling on past the end of a chapter opens the next, pulling down at its start the one before; an ordinary scroll doesn't
const {open,wrap,chromium}=require('./lib.js');let bad=0;const ok=(c,m)=>{if(!c)bad++;console.log(c?'ok  ':'BAD ',m)};
(async()=>{const b=await chromium.launch();const q=await open({browser:b,paged:false,html:wrap(Array.from({length:40},(_,i)=>`<p>Paragraph ${i} has words enough to fill a line or two of this page.</p>`).join(''))}),p=q.page,c=await p.context().newCDPSession(p);
const pull=async(from,to)=>{await p.evaluate(()=>{window.__calls=[]});await c.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:200,y:from}]});for(let i=1;i<=8;i++)await c.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:202,y:from+(to-from)*i/8}]});await c.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await p.waitForTimeout(250);return p.evaluate(()=>window.__calls.map(x=>x[0]).filter(x=>/next|prev|toggle/.test(x)).join())};
ok(await pull(700,400)==='','a scroll in the middle stays in the chapter');await p.waitForTimeout(1500);await p.evaluate(()=>scrollTo(0,0));await p.waitForTimeout(200);
ok(await pull(300,600)==='prev','pulled down at the start');
await p.evaluate(()=>scrollTo(0,1e6));await p.waitForTimeout(200);ok(await pull(700,400)==='next','pulled on at the end');
ok(await pull(700,660)==='','a small move at the end does nothing');
await b.close();process.exit(bad?1:0);})();
