// node books.js <old assets folder> <epub...> : every chapter of real books, laid out by the old page and by this one.
// Lists the chapters that look different and the words that can't be read before and after. SCROLL=1 for scrolling.
const {ASSETS,css,chromium}=require('./lib.js');const fs=require('fs'),cp=require('child_process'),os=require('os'),path=require('path');
const OLD=process.argv[2],books=process.argv.slice(3),paged=!process.env.SCROLL;
const LOOK=()=>{F.goFrac(0);const b=document.body,W=b.getBoundingClientRect().width||innerWidth,H=innerHeight,ox=F.paged?b.getBoundingClientRect().left:0;const w=document.createTreeWalker(b,NodeFilter.SHOW_TEXT);let t,off=0,all=0,sig='',ex='';const r=document.createRange();
 while(t=w.nextNode()){if(!t.data.trim()||/^(STYLE|SCRIPT|RT)$/i.test(t.parentNode.nodeName))continue;r.selectNodeContents(t);let clip=null;for(let p=t.parentNode;p&&p!==b;p=p.parentNode){const s=getComputedStyle(p);if(s.display!='inline'&&(s.overflowX!='visible'||s.overflowY!='visible')){clip=[...p.getClientRects()];break;}}
  for(const c of r.getClientRects()){if(c.width<2)continue;all++;const x=c.left-ox,p=F.paged?Math.floor((x+1)/W):0,l=x-p*W;sig+=Math.round(x)+','+Math.round(c.top)+';';
   if(l<-1||l+c.width>W+2||(F.paged&&(p<0||p>=F.pages||c.top<-2||c.bottom>H+2))||(clip&&!clip.some(k=>c.left>=k.left-3&&c.right<=k.right+3&&c.top>=k.top-6&&c.bottom<=k.bottom+6))){off++;ex=ex||t.data.trim().slice(0,30);}}}
 return {pages:F.pages,all,off,sig,ex,ms:window.__ms};};
(async()=>{const b=await chromium.launch();let worse=0;
for(const f of books){const d=fs.mkdtempSync(path.join(os.tmpdir(),'bk'));cp.spawnSync('unzip',['-qo',f,'-d',d]);
 const list=cp.spawnSync('find',[d,'-type','f','-regextype','posix-extended','-iregex','.*\\.x?html?$']).stdout.toString().trim().split('\n').filter(Boolean).sort();
 const res=[];for(const dir of [OLD,ASSETS]){const ctx=await b.newContext({viewport:{width:412,height:915},hasTouch:true}),page=await ctx.newPage(),js=fs.readFileSync(dir+'/folio.js','utf8');
  const P={css:css({assets:dir}),paged,frac:0,anchor:'',top:62,bottom:48,folds:[],hls:[],tap:0,turn:0,zoom:1};let errs=[];page.on('pageerror',e=>errs.push(String(e)));
  await page.addInitScript(P=>{window.Folio={params:()=>JSON.stringify(P),footnote:()=>''};for(const k of ['onPos','next','prev','toggle','onFold','setFolds','hlTap','image','zoom','ready','hitAt','leaving'])window.Folio[k]=()=>{};},P);
  await page.route('**/*',r=>{const u=new URL(r.request().url()),p=decodeURIComponent(u.pathname.slice(1));if(p==='__folio.js')return r.fulfill({contentType:'application/javascript',body:js});const q=path.join(d,p);if(u.hostname!=='folio.local'||!q.startsWith(d)||!fs.existsSync(q))return r.fulfill({status:404,body:''});
   if(/\.x?html?$/i.test(p)){let h=fs.readFileSync(q,'utf8').replace(/<(a|div|span|p|title|script|i|b|td|section)(\s[^<>]*?)?\s*\/>/gi,'<$1$2></$1>');const s='<meta name="viewport" content="width=device-width,initial-scale=1"><script src="https://folio.local/__folio.js"></script>';h=/<\/head>/i.test(h)?h.replace(/<\/head>/i,s+'</head>'):s+h;return r.fulfill({contentType:'text/html; charset=utf-8',body:h});}
   return r.fulfill({body:fs.readFileSync(q),contentType:({css:'text/css',svg:'image/svg+xml',jpg:'image/jpeg',png:'image/png'})[p.split('.').pop().toLowerCase()]||'application/octet-stream'});});
  const o={};for(const h of list){const rel=path.relative(d,h);try{await page.goto('https://folio.local/'+rel.split('/').map(encodeURIComponent).join('/'),{timeout:20000});await page.waitForFunction(()=>window.F&&F.ready,null,{timeout:9000});await page.waitForTimeout(80);o[rel]=await page.evaluate(LOOK);}catch(e){o[rel]={off:-1,sig:String(e).slice(0,80)};}}
  o.errs=errs;res.push(o);await ctx.close();}
 const [A,B]=res,ch=Object.keys(A).filter(k=>k!=='errs'&&A[k].sig!==B[k].sig);let a=0,c=0;for(const k in A)if(k!=='errs'){a+=Math.max(0,A[k].off);c+=Math.max(0,B[k].off);}
 if(c>a||B.errs.length>A.errs.length)worse++;
 console.log(path.basename(f).padEnd(42),list.length+' files',ch.length+' differ','lost lines '+a+' -> '+c,B.errs.slice(0,1).join());
 for(const k of ch.slice(0,+process.env.MORE||4))console.log('    ',k,'pages',A[k].pages,'->',B[k].pages,'lost',A[k].off,'->',B[k].off,B[k].ex||A[k].ex);
 fs.rmSync(d,{recursive:true,force:true});}
await b.close();process.exit(worse?1:0);})();
