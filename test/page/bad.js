// node bad.js [case...] : badly made pages (QUIRKS=1: without a doctype): every letter must stand on a page, inside it, and not on top of another
const {ASSETS,open,wrap,chromium}=require('./lib.js');
const assets=ASSETS;
const S='It was a plain sort of day, and nobody in the house expected anything of it at all. ';
const P=n=>Array.from({length:n},(_,i)=>`<p>${i}. ${S.repeat(2)}</p>`).join('');
const C={
 plain:P(20),
 nowrap:`<p style="white-space:nowrap">${S.repeat(4)}</p>`+P(4),
 pre:`<pre>${S.repeat(4)}\n${'x'.repeat(200)}</pre>`+P(4),
 preTall:`<pre>${(S.slice(0,30)+'\n').repeat(90)}</pre>`+P(4),
 wideDiv:`<div style="width:900px;min-width:900px">${P(5)}</div>`+P(3),
 leftMargin:`<div style="margin-left:350px">${P(5)}</div>`+P(3),
 emMargin:`<div style="margin:0 9em">${P(5)}</div>`,
 padding:`<div style="padding:0 200px">${P(5)}</div>`+P(3),
 negMargin:`<div style="margin-left:-60px;margin-right:-60px">${P(5)}</div>`+P(3),
 negIndent:`<p style="text-indent:-3em">${S.repeat(4)}</p>`+P(3),
 fixedHeight:`<div style="height:300px">${P(12)}</div><p>AFTER ${S}</p>`,
 fixedHeightHidden:`<div style="height:300px;overflow:hidden">${P(12)}</div><p>AFTER ${S}</p>`,
 fullHeight:`<div style="height:100%;overflow:hidden">${P(30)}</div><p>AFTER ${S}</p>`,
 vh:`<div style="min-height:100vh;display:flex;flex-direction:column;justify-content:center">${P(30)}</div><p>AFTER ${S}</p>`,
 pHeight:`<style>p{height:1.2em}</style>`+P(12),
 lineHeight0:`<div style="line-height:0">${S.repeat(6)}</div>`+P(3),
 spanLine:`<p><span style="line-height:4px;font-size:30px">${S.repeat(3)}</span></p>`+P(3),
 absolute:`<div style="position:absolute;top:0;left:0">${P(3)}</div>`+P(6),
 absolutePar:`<div style="position:relative;height:400px"><p style="position:absolute;top:10px;left:20px">${S}</p><p style="position:absolute;top:200px;left:500px">RIGHT ${S}</p></div>`+P(6),
 fixed:`<div style="position:fixed;top:0">RUNNING HEAD</div>`+P(12),
 relative:`<div style="position:relative;left:300px">${P(4)}</div>`+P(3),
 transform:`<div style="transform:translateX(500px)">${P(3)}</div>`+P(3),
 floatWide:`<div style="float:left;width:900px">${P(3)}</div>`+P(6),
 dropCap:`<p><span style="float:left;font-size:80px;line-height:70px;margin-top:-10px">I</span>t was ${S.repeat(5)}</p>`+P(3),
 columns:`<div style="columns:2">${P(10)}</div>`+P(3),
 columnsMany:`<div style="column-width:100px">${P(10)}</div>`,
 avoid:`<div style="page-break-inside:avoid;break-inside:avoid">${P(25)}</div>`+P(3),
 inlineBlock:`<div style="display:inline-block;width:1200px">${P(25)}</div>`,
 inlineBlockTall:`<div style="display:inline-block">${P(30)}</div><p>AFTER ${S}</p>`,
 flexRow:`<div style="display:flex"><div style="flex:0 0 400px">${P(6)}</div><div style="flex:0 0 400px">${P(6)}</div></div>`+P(3),
 grid:`<div style="display:grid;grid-template-columns:300px 300px 300px">${P(9)}</div>`+P(3),
 tableLayout:`<table width="900"><tr><td width="450">${P(12)}</td><td>${P(12)}</td></tr></table>`+P(3),
 tableOneCell:`<table><tr><td>${P(40)}</td></tr></table><p>AFTER ${S}</p>`,
 tableTall:`<table>${Array.from({length:80},(_,i)=>`<tr><td>${i}</td><td>${S}</td></tr>`).join('')}</table>`+P(2),
 tableNested:`<table width=100%><tr><td><table width="800"><tr><td>${P(3)}</td><td>${P(3)}</td></tr></table></td></tr></table>`+P(3),
 longWord:`<p>${'Donaudampfschiff'.repeat(12)}</p><h1>${'Superlong'.repeat(9)}</h1>`+P(3),
 url:`<p>See <a href="#">https://www.example.com/${'a/very/long/address/'.repeat(9)}</a></p>`+P(3),
 hugeFont:`<h1 style="font-size:200px">Chapter</h1>`+P(3),
 bigFontEm:`<div style="font-size:3em"><div style="font-size:3em">Big words here</div></div>`+P(3),
 tinyFont:`<div style="font-size:3px">${S.repeat(3)}</div>`+P(3),
 imgWide:`<img width="3000" height="100" src="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' width='3000' height='100'><rect width='3000' height='100' fill='red'/></svg>">`+P(3),
 quoteNest:`<blockquote>`.repeat(9)+P(4)+`</blockquote>`.repeat(9)+P(2),
 listNest:`<ul><li>x`.repeat(12)+S+`</li></ul>`.repeat(12)+P(2),
 htmlHeight:`<style>html,body{height:100%;overflow:hidden;width:600px;margin:0 100px;position:relative}</style>`+P(20),
 bodyAbs:`<style>body{position:absolute;left:50px;top:50px;width:500px}</style>`+P(20),
 bodyFlex:`<style>body{display:flex}</style>`+P(20),
 bodyGrid:`<style>body{display:grid}</style>`+P(20),
 bodyCols:`<style>body{columns:2;column-gap:9px}</style>`+P(20),
 bodyFloat:`<style>body{float:left}</style>`+P(20),
 bodyNowrap:`<style>*{white-space:nowrap}</style>`+P(8),
 spanBlocks:`<span style="display:block;width:150%">${S.repeat(5)}</span>`+P(3),
 vertical:`<div style="writing-mode:vertical-rl">${P(5)}</div><p>AFTER</p>`,
 letterSpacing:`<p style="letter-spacing:2em">${S}</p>`+P(3),
 nbsp:`<p>${S.replace(/ /g,'&#160;').repeat(4)}</p>`+P(3),
 centerTag:`<center><font size=7>${S.repeat(3)}</font></center>`+P(3),
 details:`<details><summary>More</summary>${P(3)}</details>`+P(3),
 iframe:`<iframe src="x.html" width=900></iframe>`+P(3),
 clip:`<div style="overflow:auto;max-height:200px">${P(10)}</div><p>AFTER ${S}</p>`,
 hiddenNarrow:`<div style="width:60px;overflow:hidden">${S.repeat(3)}</div>`+P(3),
 pagenum:`<style>.pagenum{position:absolute;left:92%;font-size:smaller;text-align:right}</style>`+Array.from({length:12},(_,i)=>`<p>${S}<span class="pagenum">[Pg ${i+40}]</span>${S.repeat(2)}</p>`).join(''),
 sidenote:`<style>.sn{position:absolute;right:2%;width:80px;font-size:.7em}</style>`+Array.from({length:8},(_,i)=>`<div class="sn">A side note here</div><p>${S.repeat(3)}</p>`).join(''),
 ruby:`<p>${'<ruby>\u6f22<rt>kan</rt></ruby><ruby>\u5b57<rt>ji</rt></ruby>'.repeat(30)}</p>`+P(3),
 verse:`<div style="margin-left:4em;text-indent:-2em">${S}<br/>${S}</div>`+P(3),
 poster:`<div style="position:relative"><img width=400 height=500 src="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' width='400' height='500'><rect width='400' height='500' fill='red'/></svg>"><p style="position:absolute;top:20px;left:20px">On the picture</p></div>`+P(3),
 pdfLike:Array.from({length:30},(_,i)=>`<div style="position:absolute;top:${i*30+40}px;left:${i%2?60:480}px;white-space:nowrap">${i} ${S}</div>`).join(''),
 lastBreak:P(8)+'<p style="page-break-after:always">end</p>',
 breaks:Array.from({length:6},(_,i)=>`<div style="page-break-before:always;page-break-after:always"><p>${i} short</p></div>`).join('')+P(2),
 rowspan:`<table border=1><tr><td rowspan=60>side</td><td>0</td></tr>${Array.from({length:59},(_,i)=>`<tr><td>${i} ${S}</td></tr>`).join('')}</table>`+P(1),
};
let wrongs=0;
(async()=>{const b=await chromium.launch();const only=process.argv.slice(2);
for(const mode of [true,false])for(const [n,html] of Object.entries(C)){if(only.length&&!only.includes(n))continue;
 let q;try{q=await open({browser:b,assets,paged:mode,html:process.env.QUIRKS?wrap(html).replace('<!DOCTYPE html>',''):wrap(html)});}catch(e){console.log(mode?'pages ':'scroll',n,'DIDN\'T OPEN',String(e).slice(0,120));continue;}
 const r=await q.page.evaluate(paged=>{F.goFrac(0);const Wd=document.body.getBoundingClientRect().width||innerWidth,H=innerHeight;const out={pages:F.pages,off:0,cut:0,over:0,clip:0,all:0,ex:''};
  const w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);let t;const lines=[];const ox=paged?document.body.getBoundingClientRect().left:0;
  const vw=paged?Wd:innerWidth;const full=document.documentElement.scrollHeight;
  while(t=w.nextNode()){if(!t.data.trim()||['STYLE','SCRIPT'].includes(t.parentNode.nodeName))continue;const cs=getComputedStyle(t.parentNode);if(cs.visibility=='hidden')continue;
   const rg=document.createRange();rg.selectNodeContents(t);
   let clipBox=null;for(let p=t.parentNode;p&&p!==document.body;p=p.parentNode){const s=getComputedStyle(p);if(s.overflowX!='visible'||s.overflowY!='visible'){clipBox=[p,s];break;}}
   for(const c of rg.getClientRects()){if(c.width<1)continue;out.all++;const x=c.left-ox,p=Math.floor((x+1)/vw);const l=x-p*vw,rr=l+c.width;
    const bad=(k)=>{out[k]++;if(!out.ex)out.ex=k+': '+t.data.trim().slice(0,24)+' '+[Math.round(x),Math.round(c.top),Math.round(c.width),Math.round(c.height)]};
    if(paged){if(p<0||p>=F.pages||c.top<-2||c.bottom>H+2)bad('off');else if(rr>vw+2||l<1)bad('cut');}else{if(c.left<-1||c.right>vw+2||c.top+scrollY<0||c.bottom+scrollY>full+2)bad('off');}
    if(clipBox){const [p2,s]=clipBox;const canX=/auto|scroll/.test(s.overflowX),canY=/auto|scroll/.test(s.overflowY);let inside=false;for(const pr of p2.getClientRects())if(c.left>=pr.left-2&&c.right<=pr.right+2&&c.top>=pr.top-2&&c.bottom<=pr.bottom+3)inside=true;if(!inside&&!(canX||canY))bad('clip');else if(!inside&&paged)bad('clip');}
    lines.push([c.left,c.top,c.right,c.bottom,t]);}}
  // on top of each other
  lines.sort((a,b)=>a[1]-b[1]);for(let i=0;i<lines.length;i++)for(let k=i+1;k<lines.length&&lines[k][1]<lines[i][3];k++){const a=lines[i],d=lines[k];if(a[4]===d[4]&&Math.abs(a[1]-d[1])<1||a[4].parentNode.nodeName=='RT'||d[4].parentNode.nodeName=='RT')continue;const ox2=Math.min(a[2],d[2])-Math.max(a[0],d[0]),oy=Math.min(a[3],d[3])-Math.max(a[1],d[1]);if(ox2>4&&oy>0.45*Math.min(a[3]-a[1],d[3]-d[1])){out.over++;if(!out.ex)out.ex='over: '+a[4].data.trim().slice(0,20)+' / '+d[4].data.trim().slice(0,20);}}
  return out;},mode);
 const bad=r.off||r.cut||r.over||r.clip;if(bad)wrongs++;if(bad||q.calls.some(c=>c[0]=='ERR'))console.log(mode?'pages ':'scroll',n.padEnd(18),JSON.stringify(r),q.calls.filter(c=>c[0]=='ERR').slice(0,2).map(String).join());
 await q.ctx.close();}
await b.close();console.log(wrongs?wrongs+' layouts lose words':'every layout can be read');process.exit(wrongs?1:0);})();
