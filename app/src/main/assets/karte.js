/* ---- Kameradaten und Aufnahmeorte ---- */
let META={},metaT;
/* "SONY", "ILCE-7M3" -> "Sony A7 III" */
function kamN(ma,mo){ma=(ma||'').trim();mo=(mo||'').trim();if(!mo)return'';let m=ma.split(/[\s,]+/)[0]||'';if(m===m.toUpperCase()&&m.length>3||m===m.toLowerCase())m=m.charAt(0).toUpperCase()+m.slice(1).toLowerCase();const s=/^ILCE-(\d+)([A-Z]*?)(?:M(\d))?$/.exec(mo);if(s)mo='A'+s[1]+s[2]+(s[3]?' '+['','I','II','III','IV','V','VI','VII'][+s[3]]:'');if(m&&mo.toLowerCase().startsWith(m.toLowerCase()))return m+mo.slice(m.length);return(m+' '+mo).trim()}
const hatOrt=p=>p.lat!=null&&p.lon!=null;
/* Daten vom Handy und von Immich an die Bilder hängen */
function metaAn(){const fern=new Map;for(const p of[...P,...ALBX.values()]){const a=p.srv?null:META[p.id],m=a&&a[0]===p.g?a.slice(2):null,s=p.imM,ma=m?.[1]?m:s||m||[],o=m&&m[3]!=null?m:s&&s[3]!=null?s:null;p.kam=kamN(ma[0],ma[1]);p.kamR=(ma[0]||'')+' '+(ma[1]||'');p.obj=m?.[2]||s?.[2]||'';p.lat=o?o[3]:null;p.lon=o?o[4]:null;p.stadt=s?.[5]||'';p.land=s?.[6]||'';p.gel=!!a||p.srv;p._t=null;if(p.stadt&&hatOrt(p)){const k=Math.round(p.lat*25)+'|'+Math.round(p.lon*18);if(!fern.has(k))fern.set(k,p)}}
/* Ortsnamen kennt nur Immich. Bilder vom Handy bekommen den Namen eines Bildes, das ganz in der Nähe entstand. */
for(const p of P)if(!p.stadt&&hatOrt(p)){const q=fern.get(Math.round(p.lat*25)+'|'+Math.round(p.lon*18));if(q){p.stadt=q.stadt;p.land=q.land}}}
let metaS={laeuft:false,nr:0,gesamt:0};
async function metaHol(){clearTimeout(metaT);try{const x=await hol('meta');META=x.d;metaS=x;metaAn();nachMeta();metaT=setTimeout(metaWarte,900)}catch(e){console.warn(e)}}
async function metaWarte(){try{const alt=metaS;metaS=await hol('meta/kurz');if(metaS.laeuft){if(metaS.nr-(alt.voll||0)>1500){META=(await hol('meta')).d;metaAn();nachMeta();metaS.voll=metaS.nr}else{metaS.voll=alt.voll;nachMeta(true)}metaT=setTimeout(metaWarte,2000)}else if(metaS.nr){META=(await hol('meta')).d;metaS.laeuft=false;metaAn();nachMeta()}else nachMeta(true)}catch(e){console.warn(e)}}
function nachMeta(nurStand){if(KA.an)karFrisch(nurStand);if(!nurStand&&suchAuf&&!B&&!$('#blatt .sheet'))erg();if($('.fil'))filMal()}

/* ---- Filter für Suche und Karte ---- */
S.fi={};
const ENDE=p=>{const e=(/\.([a-z0-9]{2,5})$/i.exec(p.name)||[])[1]?.toLowerCase()||'';return e==='jpeg'?'jpg':e==='heif'?'heic':e};
const FELDER=[['lage','Speicherort',p=>[ORT[ortA(p)][1]],()=>IM.da],['end','Dateiendung',p=>[ENDE(p)]],['kam','Kamera',p=>[p.kam]],['obj','Objektiv',p=>[p.obj]],['stadt','Ort',p=>[p.stadt]],['jahr','Jahr',p=>[String(p.d.getFullYear())]],['mehr','Ausserdem',p=>[hatOrt(p)?'Mit Aufnahmeort':'Ohne Aufnahmeort',p.fav?'Favorit':'',p.ed?'Bearbeitet':'',p.tags.length?'Mit Stichwort':'']]];
const filN=()=>FELDER.reduce((n,f)=>n+(S.fi[f[0]]?.length||0),0)+(S.fi.von?1:0)+(S.fi.bis?1:0);
const tagZ=(s,ende)=>{const[a,b,c]=s.split('-').map(Number);return+new Date(a,b-1,c+(ende?1:0))};
function passt(p,ohne,f=S.fi){if(f.von&&p.d<tagZ(f.von))return false;if(f.bis&&p.d>=tagZ(f.bis,true))return false;for(const[k,,w]of FELDER)if(k!==ohne&&f[k]?.length&&!w(p).some(x=>f[k].includes(x)))return false;return true}
const typOk=(p,t=S.typ)=>t==='alles'||(t==='foto'?!p.vid:t==='video'?p.vid:t==='raw'?p.raw:p.fav);
const filMenge=()=>finde(S.q,true);
/* Kleine Knöpfe mit den gesetzten Filtern, antippen entfernt sie */
const filChips=()=>[...FELDER.flatMap(([k])=>(S.fi[k]||[]).map(v=>[k,v,k==='end'?'.'+v:v])),...(S.fi.von?[['von','','ab '+dat(S.fi.von)]]:[]),...(S.fi.bis?[['bis','','bis '+dat(S.fi.bis)]]:[])].map(([k,v,n])=>`<button class="fs" data-a="filweg" data-k="${k}" data-v="${esc(v)}" aria-label="Filter ${esc(n)} entfernen">${esc(n)}${ic('x',13)}</button>`).join('');
const dat=s=>s.split('-').reverse().map(Number).join('.');
const filKnopf=()=>{const n=filN();return`<button data-a="filter" class="${n?'an':''}">${ic('regler',17)}Filter${n?' '+n:''}</button>`};
let filAuf={};
function filterB(){filAuf={};blatt('<h2>Filter</h2><div class="fil"></div><div class="filu"><button class="pill" data-a="fil0">Zurücksetzen</button><button class="pill pri" data-a="blattzu" id="filz"></button></div>');filMal()}
function filMal(){const b=$('.fil');if(!b)return;const alle_=filMenge();let h='';for(const[k,n,w,wenn]of FELDER){if(wenn&&!wenn())continue;const z=new Map;for(const p of alle_)if(passt(p,k))for(const v of w(p))if(v)z.set(v,(z.get(v)||0)+1);for(const v of S.fi[k]||[])if(!z.has(v))z.set(v,0);if(!z.size)continue;let l=[...z].sort(k==='jahr'?(x,y)=>y[0]-x[0]:(x,y)=>y[1]-x[1]);const viel=l.length>10&&!filAuf[k];if(viel)l=l.filter(([v],i)=>i<8||S.fi[k]?.includes(v));
h+=`<h3>${n}</h3><div class="chips">${l.map(([v,c])=>`<button data-a="filan" data-k="${k}" data-v="${esc(v)}" class="${S.fi[k]?.includes(v)?'an':''}" aria-pressed="${!!S.fi[k]?.includes(v)}">${esc(k==='end'?'.'+v:v)}<small>${c}</small></button>`).join('')}${viel?`<button data-a="filalle" data-k="${k}">Alle ${z.size}</button>`:''}</div>`;
if(k==='jahr')h+=`<h3>Zeitraum</h3><div class="in zr"><label>Von<input type="date" data-z="von" value="${S.fi.von||''}"></label><label>Bis<input type="date" data-z="bis" value="${S.fi.bis||''}"></label></div>`}
if(metaS.laeuft&&metaS.gesamt)h+=`<p class="in" style="padding-top:12px">Kameras und Orte werden noch eingelesen, ${metaS.nr} von ${metaS.gesamt}.</p>`;b.innerHTML=h;const n=alle_.filter(p=>passt(p)).length;$('#filz').textContent=REGB?regText(n):n?mz(n,'Bild','Bilder')+' zeigen':'Keine Treffer'}
document.addEventListener('change',e=>{const k=e.target.dataset?.z;if(k){S.fi[k]=e.target.value;filMal();filNach()}});
function filNach(){if(REGB)return;if(suchAuf)erg();if(KA.an)karFrisch()}

/* ---- Karte: Bilder von OpenStreetMap, geladen über die App ---- */
const kX=l=>(l+180)/360,kY=l=>{const s=Math.sin(Math.max(-85,Math.min(85,l))*Math.PI/180);return.5-Math.log((1+s)/(1-s))/(4*Math.PI)};
class Karte{
constructor(el,o={}){this.el=el;this.o=o;this.x=kX(8.3);this.y=kY(46.8);this.z=6;this.T=new Map;this.Q=new Set;this.aktiv=0;this.M=new Map;this.p=[];this.c=null;el.classList.add('karte');el.innerHTML='<canvas class="kt"></canvas><div class="km"></div><p class="kf" hidden>Die Karte ist gerade nicht erreichbar.</p><button class="osm" data-a="osm">© OpenStreetMap-Mitwirkende</button>';[this.t,this.m,this.f]=el.children;if(!o.fest)this.gesten();/* Grösse merken: Nachfragen in jedem Einzelbild würde den Browser zum Neuberechnen zwingen */this.W=el.clientWidth;this.H=el.clientHeight;this.ro=new ResizeObserver(()=>{this.W=el.clientWidth;this.H=el.clientHeight;this.mal()});this.ro.observe(el)}
weg(){this.ro.disconnect();cancelAnimationFrame(this.a);clearTimeout(this.w);clearTimeout(this.sp);this.Q.clear();for(const k of[...this.T.keys()])this.wegT(k);this.t.width=this.t.height=0;this.el.innerHTML=''}
setz(x,y,z){this.still=false;this.z=Math.max(1.5,Math.min(19,z));const h=(this.H||1)/2/(256*2**this.z);this.x=((x%1)+1)%1;this.y=h>=.5?.5:Math.max(h,Math.min(1-h,y));this.mal();clearTimeout(this.w);this.w=setTimeout(()=>this.ruh(),170)}
/* Die Karte steht: scharf zeichnen und holen, was fehlt. Nach einem Flug sofort, nach den Fingern mit kurzer Pause: Wer mehrmals nachgreift, soll nicht jede Zwischenstufe laden */
ruh(){clearTimeout(this.w);this.still=true;this.mal(true);this.o.ruhe?.()}
ort(lat,lon,z){this.setz(kX(lon),kY(lat),z)}
punkte(l){this.p=l.map(p=>({p,x:kX(p.lon),y:kY(p.lat)}));this.st=null;this.mal()}
/* so weit herauszoomen, dass alle Punkte Platz haben */
passend(l,ms){if(!l.length)return;let a=1,b=1,c=0,d=0;for(const q of l){a=Math.min(a,q.x);c=Math.max(c,q.x);b=Math.min(b,q.y);d=Math.max(d,q.y)}const r=this.o.rand?.()||{o:0,u:0},W=this.el.clientWidth-110,H=this.el.clientHeight-r.o-r.u-110,z=Math.min(Math.log2(W/256/Math.max(c-a,1e-9)),Math.log2(Math.max(80,H)/256/Math.max(d-b,1e-9)),l.length>1?17:15),y=(b+d)/2+(r.u-r.o)/2/(256*2**z);if(ms)this.flieg((a+c)/2,y,z,ms);else this.setz((a+c)/2,y,z)}
flieg(x,y,z,ms=420){cancelAnimationFrame(this.a);if(RUHIG.matches){this.setz(x,y,z);return}const a=this.x,b=this.y,c=this.z,t0=performance.now();this.vorab(x,y,z);const s=t=>{const q=Math.min(1,(t-t0)/ms),e=1-(1-q)**3,Z=c+(z-c)*e,
/* beim Zoomen bleibt der Zielpunkt ruhig stehen */k=Math.abs(z-c)<.01?e:(1-2**(c-Z))/(1-2**(c-z));this.setz(a+(x-a)*k,b+(y-b)*k,Z);if(q<1)this.a=requestAnimationFrame(s);else this.ruh()};this.a=requestAnimationFrame(s)}
zoomUm(px,py,z,ms){z=Math.max(1.5,Math.min(19,z));const W=this.el.clientWidth/2,H=this.el.clientHeight/2,s=256*2**this.z,n=256*2**z,x=this.x+(px-W)/s-(px-W)/n,y=this.y+(py-H)/s-(py-H)/n;if(ms)this.flieg(x,y,z,ms);else this.setz(x,y,z)}
mal(ruhig){if(ruhig)this.neu=true;if(this.r)return;this.r=requestAnimationFrame(()=>{this.r=0;const n=this.neu;this.neu=false;if(this.el.isConnected)this.zeichne(n)})}
/* Pro Einzelbild wird nur eine fertige Fläche verschoben und skaliert, das macht der Grafikchip. Neu gezeichnet wird sie in Ruhe,
   oder unterwegs höchstens alle 220 ms, wenn der gezeichnete Bereich nicht mehr reicht. */
zeichne(ruhig){const{W,H}=this;if(!W||!H)return;const g=256*2**this.z,x0=this.x*g-W/2,y0=this.y*g-H/2,jetzt=performance.now();let b=this.b;
const lage=()=>{const s=g/b.g,k=Math.round(this.x-b.x)*g;return[s,(b.x0-b.m)*s-x0+k,(b.y0-b.n)*s-y0]};let noetig=ruhig||this.dreck||!b||b.W!==W||b.H!==H;if(!noetig){const[s,l,o]=lage();noetig=s<.62||s>1.8||l>0||o>0&&y0>-o||l+b.w*s<W||o+b.h*s<H}
if(noetig){if(ruhig||!b||jetzt-b.t>(this.still?50:220)){this.flaeche(ruhig,W,H,g,x0,y0,jetzt);b=this.b}else if(!this.sp)this.sp=setTimeout(()=>{this.sp=0;this.mal()},(this.still?60:230)-(jetzt-b.t))}
const[s,l,o]=lage();this.t.style.transform=`translate(${l}px,${o}px) scale(${s})`;this.marken(g,x0,y0,W,H,b.st)}
/* Ein Teil vormerken. Geholt wird es in pumpe(), dann gleich dunkel gefärbt. Bis zu 140 Teile bleiben im Speicher.
   r: Reihenfolge, kleiner kommt zuerst. */
teil(z,i,j,r=0){const N=2**z,k=z+'/'+(((i%N)+N)%N)+'/'+j;let t=this.T.get(k);if(!t){t={k,e:null,ok:false};this.T.set(k,t);this.Q.add(t)}else if(t.weg&&performance.now()-t.weg>15000){this.T.delete(k);return this.teil(z,i,j,r)}t.n=this.lauf;t.r=r;return t}
hol(t){const e=t.e=new Image,fertig=()=>{t.ok=true;t.e=null;this.aktiv--;this.pumpe()};this.aktiv++;e.fetchPriority='high';e.onload=()=>{const q=document.createElement('canvas');q.width=q.height=256;const x=q.getContext('2d');x.filter='invert(1) hue-rotate(180deg) brightness(.92) contrast(.86) saturate(.7)';x.drawImage(e,0,0,256,256);t.b=q;fertig();this.f.hidden=true;this.dreck=true;this.mal()};e.onerror=()=>{t.weg=performance.now();fertig();if(![...this.T.values()].some(q=>q.b))this.f.hidden=false};e.src='kachel/'+t.k}
/* Höchstens zehn zugleich: sechs lädt der Browser, der Rest steht bereit, damit bei schon geladenen Teilen keine Pause entsteht.
   Aus dem Internet holt die App weiterhin höchstens sechs auf einmal. Was wartet und nicht mehr zu sehen ist, wird gar nicht erst geholt. */
pumpe(){for(const t of this.Q)if(t.n!==this.lauf&&!t.v){this.Q.delete(t);this.T.delete(t.k)}while(this.aktiv<10&&this.Q.size){let a=null;for(const t of this.Q)if(!a||t.r<a.r)a=t;this.Q.delete(a);this.hol(a)}}
wegT(k){const t=this.T.get(k);if(!t)return;if(t.e){t.e.onload=t.e.onerror=null;t.e.src='';t.e=null;this.aktiv--}if(t.b)t.b.width=t.b.height=0;this.Q.delete(t);this.T.delete(k)}
/* Stufe der Kartenbilder: Erst ab drei Vierteln die feinere. Das braucht rund ein Drittel weniger Bilder, und die Schrift bleibt grösser. */
stufe(z){return Math.max(0,Math.min(19,Math.floor(z+.25)))}
/* Beim Hinfliegen gleich das Ziel holen, nicht die Stufen dazwischen */
vorab(x,y,z){const Z=this.stufe(z),N=2**Z,s=256*2**z/N,a=x*N,b=y*N,w=this.W/2/s,h=this.H/2/s;for(const t of this.T.values())t.v=false;if(Z>3)for(let j=Math.max(0,Math.floor(b-h));j<=Math.min(N-1,Math.floor(b+h));j++)for(let i=Math.floor(a-w);i<=Math.floor(a+w);i++)this.teil(Z-3,i>>3,j>>3,-1).v=true;
for(let j=Math.max(0,Math.floor(b-h));j<=Math.min(N-1,Math.floor(b+h));j++)for(let i=Math.floor(a-w);i<=Math.floor(a+w);i++)this.teil(Z,i,j,Math.hypot(i+.5-a,j+.5-b)).v=true;this.pumpe()}
flaeche(ruhig,W,H,g,x0,y0,jetzt){this.dreck=false;this.lauf=(this.lauf||0)+1;const m=Math.ceil(W*.4/8)*8,n=Math.ceil(H*.3/8)*8,w=W+2*m,h=H+2*n,dp=Math.min(1.5,devicePixelRatio||1),cw=Math.round(w*dp),ch=Math.round(h*dp),c=this.t,z=this.stufe(this.z),N=2**z,s=g/N,/* mitten im Zoomen nichts holen, die Stufe wechselt gleich wieder */zoomt=!ruhig&&!this.still&&this.b&&Math.abs(Math.log2(g/this.b.g))>.02;if(ruhig)for(const t of this.T.values())t.v=false;
if(c.width!==cw||c.height!==ch){c.width=cw;c.height=ch;c.style.width=w+'px';c.style.height=h+'px'}const x=c.getContext('2d',{alpha:false});x.fillStyle='#17181a';x.fillRect(0,0,cw,ch);
/* Alles in ein Bild, auf ganze Bildschirmpunkte gerundet: einzelne Teile nebeneinander zeigten beim Zoomen feine Linien.
   Geladen wird nur, was zu sehen ist, dazu eine viel gröbere Fassung als Rückhalt beim Schieben. */
for(let j=Math.max(0,Math.floor((y0-n)/s));j<=Math.min(N-1,Math.floor((y0+H+n)/s));j++)for(let i=Math.floor((x0-m)/s);i<=Math.floor((x0+W+m)/s);i++){const nah=(i+1)*s>x0-30&&i*s<x0+W+30&&(j+1)*s>y0-30&&j*s<y0+H+30,l=Math.round((i*s-x0+m)*dp),o=Math.round((j*s-y0+n)*dp),r=Math.round(((i+1)*s-x0+m)*dp),u=Math.round(((j+1)*s-y0+n)*dp);let t=nah&&!zoomt?this.teil(z,i,j,Math.hypot((i+.5)*s-x0-W/2,(j+.5)*s-y0-H/2)/s):this.T.get(z+'/'+(((i%N)+N)%N)+'/'+j);/* die grobe zuerst: So ist sofort etwas zu sehen */if(z>3&&nah&&!zoomt)this.teil(z-3,i>>3,j>>3,-1);if(t?.b){t.n=this.lauf;x.drawImage(t.b,l,o,r-l,u-o);continue}
for(let a=1;a<=6&&a<=z;a++){const M=2**(z-a),q=this.T.get((z-a)+'/'+((((i>>a)%M)+M)%M)+'/'+(j>>a));if(q?.b){q.n=this.lauf;const f=256/2**a;x.drawImage(q.b,(i-(i>>a)*2**a)*f,(j-(j>>a)*2**a)*f,f,f,l,o,r-l,u-o);break}}}
if(!zoomt)this.pumpe();if(this.T.size>140)for(const[k]of[...this.T].filter(([,t])=>t.n!==this.lauf&&!t.v).sort((a,b)=>a[1].n-b[1].n).slice(0,this.T.size-110))this.wegT(k);
this.b={g,x:this.x,x0,y0,m,n,w,h,W,H,t:jetzt,st:Math.max(1,Math.min(19,Math.floor(this.z)))}}
/* Nahe beieinander liegende Bilder zu einem Stapel zusammenfassen */
gruppen(z){if(!this.st)this.stufen();return this.st[z]}
/* Alle Zoomstufen einmal im Voraus: jede entsteht aus der nächstfeineren, beim Zoomen ist dann nichts mehr zu rechnen */
stufen(){this.st=[];let v=this.p.map(q=>({q,n:1,x:q.x,y:q.y,p:q.p}));for(let z=19;z>0;z--){const g=256*2**z/64,m=new Map;for(const c of v){const k=Math.floor(c.x*g)*4194304+Math.floor(c.y*g),a=m.get(k);if(a){a.t.push(c);a.n+=c.n;a.sx+=c.x*c.n;a.sy+=c.y*c.n;if(c.p.d>a.p.d)a.p=c.p}else m.set(k,{t:[c],n:c.n,sx:c.x*c.n,sy:c.y*c.n,p:c.p})}
const da=new Map,r=[];for(const c of[...m.values()].sort((a,b)=>b.n-a.n)){c.x=c.sx/c.n;c.y=c.sy/c.n;const i=Math.floor(c.x*g),j=Math.floor(c.y*g);let zu=null;for(let a=-1;a<2&&!zu;a++)for(let b=-1;b<2&&!zu;b++)for(const q of da.get((i+a)*4194304+j+b)||[])if(Math.hypot(q.x-c.x,q.y-c.y)*g*64<54){zu=q;break}if(zu){zu.t.push(...c.t);zu.n+=c.n;if(c.p.d>zu.p.d)zu.p=c.p}else{r.push(c);const k=i*4194304+j;da.has(k)?da.get(k).push(c):da.set(k,[c])}}
for(const c of r)c.k=z+':'+c.n+':'+c.p.id;this.st[z]=v=r}}
static inhalt(c){const r=[],s=[c];while(s.length){const x=s.pop();if(x.q)r.push(x.q);else s.push(...x.t)}return r}
marken(g,x0,y0,W,H,st){const da=new Set;if(this.o.nadel){const q=this.o.nadel;if(!this.n){this.n=document.createElement('i');this.n.className='nadel';this.m.append(this.n)}this.n.style.transform=`translate(${kX(q.lon)*g-x0}px,${kY(q.lat)*g-y0}px)`}
if(!this.p.length&&!this.M.size)return;for(const c of this.gruppen(st)){let x=c.x*g-x0;const y=c.y*g-y0;if(x<-40)x+=g;else if(x>W+40)x-=g;if(x<-40||x>W+40||y<-40||y>H+40)continue;da.add(c.k);let e=this.M.get(c.k);if(!e){e=document.createElement('button');e.className='kb';e.setAttribute('aria-label',mz(c.n,'Bild','Bilder')+(c.p.stadt?' in '+c.p.stadt:''));e.innerHTML=`<span>${bild(c.p)}</span>${c.n>1?`<b>${c.n>999?String(Math.round(c.n/100)/10).replace('.',',')+'k':c.n}</b>`:''}`;e.gruppe=c;this.M.set(c.k,e);this.m.append(e)}e.style.transform=`translate(${x}px,${y}px)`}for(const[k,e]of this.M)if(!da.has(k)){e.remove();this.M.delete(k)}}
sichtbar(){const g=256*2**this.z,W=this.el.clientWidth/2/g,r=this.o.rand?.()||{o:0,u:0},H=this.el.clientHeight/2/g;return this.p.filter(q=>{let d=Math.abs(q.x-this.x);d=Math.min(d,1-d);const y=q.y-this.y;return d<=W&&y>=-H+r.o/g&&y<=H-r.u/g}).map(q=>q.p)}
gesten(){const e=this.el,F=new Map;let g=null,tipp=0;const lage=x=>{const r=e.getBoundingClientRect();return[x.clientX-r.left,x.clientY-r.top]},an=()=>{const l=[...F.values()];g=l.length>1?{zwei:true,d:Math.hypot(l[0][0]-l[1][0],l[0][1]-l[1][1]),m:[(l[0][0]+l[1][0])/2,(l[0][1]+l[1][1])/2]}:l.length?{m:l[0],v:[0,0],t:0,weit:g?.weit||0}:null};
e.addEventListener('pointerdown',x=>{if(x.target.closest('.osm')||F.size>1)return;cancelAnimationFrame(this.a);F.set(x.pointerId,lage(x));an()});
e.addEventListener('pointermove',x=>{if(!F.has(x.pointerId)||!g)return;const q=lage(x);F.set(x.pointerId,q);if(g.zwei){const l=[...F.values()],d=Math.hypot(l[0][0]-l[1][0],l[0][1]-l[1][1]),m=[(l[0][0]+l[1][0])/2,(l[0][1]+l[1][1])/2],s=256*2**this.z;this.x-=(m[0]-g.m[0])/s;this.y-=(m[1]-g.m[1])/s;this.zoomUm(m[0],m[1],this.z+Math.log2(d/g.d));g.d=d;g.m=m;g.weit=99;sperr=true;return}
const dx=q[0]-g.m[0],dy=q[1]-g.m[1];g.weit+=Math.hypot(dx,dy);if(g.weit<7){return}if(!g.los){g.los=true;sperr=true;try{e.setPointerCapture(x.pointerId)}catch(z){}}const dt=Math.max(1,x.timeStamp-(g.t||x.timeStamp-16)),s=256*2**this.z;g.v=[g.v[0]*.6+dx/dt*.4,g.v[1]*.6+dy/dt*.4];g.t=x.timeStamp;g.m=q;this.setz(this.x-dx/s,this.y-dy/s,this.z)});
const ende=x=>{if(!F.delete(x.pointerId))return;const h=g;if(F.size){an();if(g)g.weit=99;return}g=null;if(h?.weit>=7||h?.zwei)setTimeout(()=>sperr=false,60);if(h?.los&&x.type==='pointerup'&&x.timeStamp-h.t<60&&Math.hypot(...h.v)>.15&&!RUHIG.matches){let[a,b]=h.v,t0=performance.now();const s=t=>{const d=Math.min(40,t-t0);t0=t;const w=256*2**this.z;this.setz(this.x-a*d/w,this.y-b*d/w,this.z);const f=.994**d;a*=f;b*=f;if(Math.hypot(a,b)>.02)this.a=requestAnimationFrame(s)};this.a=requestAnimationFrame(s)}};e.addEventListener('pointerup',ende);e.addEventListener('pointercancel',ende);
e.addEventListener('click',x=>{const k=x.target.closest('.kb');if(sperr||x.target.closest('.osm'))return;x.stopPropagation();if(k){tipp=0;this.o.tipp(k.gruppe,k);return}const n=performance.now();if(n-tipp<320){tipp=0;const[a,b]=lage(x);this.zoomUm(a,b,this.z+1.2,260)}else tipp=n});
e.addEventListener('wheel',x=>{x.preventDefault();const[a,b]=lage(x);this.zoomUm(a,b,this.z-x.deltaY/300)},{passive:false})}}

/* ---- Kartenansicht: eigener Reiter unten, oder über Suche und Betrachter ---- */
const KA={an:false,tab:false,k:null,l:null,liste:[]};
const karBild=()=>(KA.l||(suchAuf&&!KA.tab?filMenge():alle())).filter(p=>hatOrt(p)&&(KA.l||passt(p)));
function karAuf(o={}){const e=$('#kar'),war=KA.an;KA.tab=!!o.tab;KA.l=o.l||null;KA.an=true;KA.titel=o.titel||'';e.hidden=false;e.className=o.tab?'tab':o.hoch?'hoch':'';if(!KA.k||!war){KA.k?.weg();e.innerHTML='<div id="kfl"></div><div class="kk"></div><div class="kl"></div>';KA.k=new Karte($('#kfl'),{rand:()=>({o:70,u:$('#kar .kl').offsetHeight+(KA.tab?100:20)}),ruhe:karUnten,tipp:karTipp})}
karFrisch();const k=KA.k;if(o.p)k.ort(o.p.lat,o.p.lon,15);else if(KA.lage&&KA.tab)k.setz(...KA.lage);else if(k.p.length)k.passend(k.p);if(!war)anim(e,o.tab?[{opacity:0},{opacity:1}]:[{opacity:0,transform:'translateY(22px)'},{opacity:1,transform:'none'}],280)}
function karZu(leise){const e=$('#kar');if(!KA.an)return;if(KA.tab)KA.lage=[KA.k.x,KA.k.y,KA.k.z];KA.k.weg();KA.k=null;KA.an=false;KA.sig='';e.hidden=true;e.innerHTML='';e.className=''}
function karFrisch(nurStand){if(!KA.an)return;if(!nurStand){const l=karBild(),s=l.length+'|'+(l[0]?.id||'')+'|'+(l.at(-1)?.id||'');if(s!==KA.sig){const leer=!KA.sig||KA.sig.startsWith('0|');KA.sig=s;KA.k.punkte(l);if(leer&&!KA.lage&&KA.tab&&l.length)KA.k.passend(KA.k.p)}KA.k.mal()}
$('#kar .kk').innerHTML=`${KA.tab?'':knopf('karzu','zur','Karte schliessen')}<div class="chips quer">${KA.l?'':filKnopf()+filChips()}</div>`;karUnten()}
function karUnten(){if(!KA.an)return;const u=$('#kar .kl'),v=KA.k.sichtbar().sort(nachZeit),stand=metaS.laeuft&&metaS.gesamt?`<p>Aufnahmeorte werden eingelesen, ${metaS.nr} von ${metaS.gesamt}</p>`:'',recht=!STAT.ort?'<p>Die App darf die Aufnahmeorte noch nicht lesen.</p><button class="pill pri" data-a="ortsrecht">Erlauben</button>':'',s=v.length+'|'+(v[0]?.id||'')+'|'+(v.at(-1)?.id||'')+stand+recht+KA.k.p.length;if(u.dataset.s===s)return;u.dataset.s=s;KA.liste=v;const orte=[...new Set(v.map(p=>p.stadt).filter(Boolean))];
u.innerHTML=`<h2>${v.length?mz(v.length,'Bild','Bilder')+(orte.length===1?' in '+esc(orte[0]):' in diesem Ausschnitt'):KA.k.p.length?'Hier sind keine Bilder':'Noch keine Bilder mit Aufnahmeort'}</h2>${v.length?`<div class="ks">${v.slice(0,60).map(zelle).join('').replaceAll('<img ','<img loading="lazy" fetchpriority="low" ')}</div>`:KA.k.p.length?'<button class="pill" data-a="karalle">Alle Bilder zeigen</button>':''}${stand}${recht}`}
/* Stapel antippen: hineinzoomen, bis die Bilder einzeln liegen. Liegen alle am selben Ort, gehen sie direkt auf. */
function karTipp(c,e){const k=KA.k,pl=Karte.inhalt(c);let a=1,b=1,x=0,y=0;for(const q of pl){a=Math.min(a,q.x);x=Math.max(x,q.x);b=Math.min(b,q.y);y=Math.max(y,q.y)}if(pl.length>1&&k.z<18&&Math.max(x-a,y-b)*256*2**18>40){k.passend(pl,460);return}const l=pl.map(q=>q.p).sort(nachZeit);oeffne(e,l,0,()=>$('#kar').classList.remove('hoch'))}
/* kleine Karte unter den Angaben zu einem Foto */
let MK=null;function miniK(p){const e=$('#mk');if(!e||!hatOrt(p))return;e.hidden=false;$('#mko').textContent=[p.stadt,p.land].filter(Boolean).join(', ')||`${Math.abs(p.lat).toFixed(4).replace('.',',')}° ${p.lat<0?'S':'N'}, ${Math.abs(p.lon).toFixed(4).replace('.',',')}° ${p.lon<0?'W':'O'}`;MK?.weg();MK=new Karte($('#mkk'),{fest:true,nadel:p});MK.ort(p.lat,p.lon,14)}
