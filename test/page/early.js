// node early.js <assets dir>: settings pushed while a chapter is still loading must not lose the place
const {ASSETS,open,wrap,chromium}=require('./lib.js'),lib=require('./lib.js');const assets=ASSETS;let bad=0;
let P='';for(let i=0;i<400;i++)P+=`<p>Paragraph ${i} has words enough to fill a line or two of this page.</p>`;
(async()=>{const b=await chromium.launch();for(const paged of [true,false]){
 // the push lands just before the page is ready, as when the screen's edges are told late
 const css=JSON.stringify(lib.css({assets}));const push=`<script>window.addEventListener('DOMContentLoaded',function(){},true);(window.F&&F.setCss(${css},${paged},70,48))</script>`;
 const q=await open({browser:b,assets,paged,html:wrap(P+push),params:{frac:.5}});await q.page.waitForTimeout(400);
 const f=await q.page.evaluate(()=>F.frac());const ok=Math.abs(f-.5)<.02&&!q.calls.length;if(!ok)bad++;console.log(ok?'ok  ':'FAIL',paged?'pages':'scroll','place',f.toFixed(3),q.calls.join());await q.ctx.close();}
await b.close();process.exit(bad);})();
