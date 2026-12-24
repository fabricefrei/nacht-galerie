/* ---- Sicherung: Favoriten, Stichworte, eigene Alben und Bearbeitungswerte ----
   Android vergibt die Nummern der Bilder nach einer Neuinstallation oder auf einem neuen Handy anders. In der Sicherung
   steht darum zu jedem Bild, woran es sich wiedererkennen lässt: Name, Grösse, Zeit und Ordner, dazu die Kennung auf Immich.
   Aufbau: b = Bilder [{n,g,t,o,i,w:Werte,orig:Stelle des Originals in b}], alb = Alben [{n,b:[Stellen in b]}] */
const SICHART='nacht-galerie-sicherung',IMID=/^i[0-9a-f-]{36}$/i;
function sichDaten(){const b=[],wo=new Map,stelle=id=>{if(wo.has(id))return wo.get(id);const p=PM.get(id),i=p?imK(p):IMID.test(id)?id:null;if(!p&&!i)return-1;b.push({...(p?{n:p.name,g:p.gr,t:+p.d,o:p.ord}:{}),...(i?{i}:{})});wo.set(id,b.length-1);return b.length-1};
const nimm=(id,w)=>{const{orig,z,fs,ts,iw,...r}=w;if(!Object.keys(r).length)return;const k=stelle(id);if(k<0)return;b[k].w=r;if(orig){const o=stelle(orig);if(o>=0)b[k].orig=o}};
for(const id in ZU.weg_)if(IMID.test(id))nimm(id,ZU.weg_[id]);
for(const p of[...P,...ALBX.values()])if(String(p.id)[0]!=='x')nimm(p.id,werte(p));
const alb=ALB.map(a=>({n:a.n,b:a.ids.map(stelle).filter(k=>k>=0)}));return{art:SICHART,v:1,b,alb,aus:EIN.aus}}
/* Automatisch nach jeder Änderung. Sieht die App nicht alle Fotos, bliebe die Sicherung lückenhaft und ersetzte eine vollständige. */
let siT;function sichBald(){clearTimeout(siT);siT=setTimeout(async()=>{if(!STAT.alles)return;const d=sichDaten();if(!d.b.length&&!d.alb.length)return;try{await hol('sicherung/auto',{method:'POST',body:JSON.stringify(d)})}catch(e){console.warn(e)}},3000)}

/* Die Datei kann von überall kommen: nur übernehmen, was die Form hat, die die App selbst schreibt */
const zahlO=x=>typeof x==='number'&&isFinite(x)?x:undefined,ohneHtml=(x,k)=>typeof x==='string'?k==='t'?x:x.replace(/[<>"'&]/g,''):Array.isArray(x)?x.map(y=>ohneHtml(y)):x&&typeof x==='object'?Object.fromEntries(Object.entries(x).map(([n,y])=>[n,ohneHtml(y,n)])):x;
function sichWerte(w){const o={};if(!w||typeof w!=='object')return o;if(w.fav===true)o.fav=true;if(Array.isArray(w.tags))o.tags=w.tags.filter(t=>typeof t==='string'&&t);if(w.f&&['b','c','s','w'].every(k=>zahlO(w.f[k])!==undefined))o.f={b:w.f.b,c:w.f.c,s:w.f.s,w:w.f.w};for(const k of['von','bis'])if(zahlO(w[k]))o[k]=w[k];
if(w.ed&&typeof w.ed==='object'&&w.ed.c&&w.ed.a&&Array.isArray(w.ed.m))o.ed={...kop(LEER),...ohneHtml(w.ed)};return o}
/* Ergänzt, was schon da ist, und überschreibt nichts. Darum lässt sich dieselbe Sicherung auch mehrmals einspielen. */
function sichEin(s){if(!s||s.art!==SICHART||!Array.isArray(s.b)||!Array.isArray(s.alb))throw Error('Das ist keine Sicherung der Nacht Galerie');if(s.v!==1)throw Error('Diese Sicherung stammt von einer neueren Version der App');
const NG=new Map,NZ=new Map,rein=(m,k,p)=>{const l=m.get(k);l?l.push(p):m.set(k,[p])};for(const p of P){if(String(p.id)[0]==='x')continue;const n=p.name.toLowerCase();if(p.gr)rein(NG,n+'|'+p.gr,p);rein(NZ,n+'|'+Math.floor(p.d/1000),p)}
const finden=b=>{if(!b||typeof b!=='object')return null;const i=IMID.test(b.i)?b.i:null,da=i&&(IMM.get(i)||PM.get(i));if(da)return da;const n=String(b.n||'').toLowerCase(),u=Math.floor(b.t/1000),nah=p=>Math.abs(p.d-b.t)<2000,gut=p=>(p.weg?0:8)+(nah(p)?4:0)+(p.srv?0:2)+(p.ord===b.o?1:0),l=n?NG.get(n+'|'+b.g)||[u,u-1,u+1].flatMap(x=>NZ.get(n+'|'+x)||[]):[];return l.length?l.reduce((a,p)=>gut(p)>gut(a)?p:a):i};
const da=s.b.map(finden),id=k=>{const x=da[k];return x&&typeof x==='object'?x.id:x||null},herz=[];let gut=0,fehlt=0;
s.b.forEach((b,k)=>{if(!b||!b.w)return;const p=da[k],w=sichWerte(b.w);if(!p){fehlt++;return}
/* Noch nicht sichtbare Bilder von Immich bekommen ihre Werte, sobald sie auftauchen */
const o=typeof p==='object'?p:(ZU.weg_||={})[p]||={};typeof p==='object'?gut++:fehlt++;
if(w.fav&&!o.fav&&!o.frd){o.fav=true;if(o.srv)herz.push(o);else o.fs=null}if(w.tags)o.tags=[...new Set([...(o.tags||[]),...w.tags])];if(!o.f&&w.f)o.f=w.f;if(!o.von&&!o.bis)for(const n of['von','bis'])if(w[n])o[n]=w[n];if(!o.ed&&w.ed){o.ed=w.ed;const q=id(b.orig);if(q)o.orig=q}o._t=null});
let alben=0;for(const a of s.alb){if(!a||typeof a.n!=='string'||!Array.isArray(a.b))continue;let z=ALB.find(x=>x.n===a.n);if(!z)ALB.push(z={id:++albNr,n:a.n,ids:[]});alben++;z.ids=[...new Set([...z.ids,...a.b.map(id).filter(Boolean)])]}
if(Array.isArray(s.aus))EIN.aus=[...new Set([...EIN.aus,...s.aus.filter(n=>typeof n==='string')])];cAlle=null;speichern();if(herz.length)favS(herz);favAb();tagBald();return{gut,fehlt,alben,server:s.b.some((b,k)=>b&&b.i&&typeof da[k]!=='object')}}

async function sichB(){let s={};try{s=await hol('sicherung/stand')}catch(e){console.warn(e)}
blatt(`<h2>Sicherung</h2><p class="in">Enthält Favoriten, Stichworte, Alben aus dieser App und Bearbeitungswerte. Die Fotos selbst und der Schlüssel für Immich gehören nicht dazu.</p><p class="in">${!STAT.alles?'Automatisch gesichert wird erst, wenn die App alle Fotos sehen darf.':s.fehler?`<span style="color:#FF9F8A">Die letzte automatische Sicherung hat nicht geklappt: ${esc(s.fehler)}</span>`:(s.zuletzt?'Zuletzt gesichert '+zp(s.zuletzt)+'.':'Noch nichts gesichert.')+' Das geschieht nach jeder Änderung von selbst, im Ordner «Documents/Nacht Galerie» auf diesem Handy. Dort bleibt die Sicherung auch, wenn du die App deinstallierst.'}</p><div class="liste"><button data-a="sichex">${ic('hoch')}An einem anderen Ort speichern</button><button data-a="sichim">${ic('neu')}Wiederherstellen</button></div><p class="in" style="padding-top:8px">Speichere sie ab und zu auch ausserhalb des Handys, falls es verloren geht. Wiederherstellen ergänzt nur, was fehlt.</p>`)}
Object.assign(A,{sich(){sichB()},
async sichex(){try{const x=await hol('sicherung/speichern',{method:'POST',body:JSON.stringify(sichDaten())});if(x.ok){zuBl();toast('Sicherung gespeichert')}}catch(e){toast(e.message)}},
async sichim(){try{const r=await fetch('sicherung/laden',{method:'POST'}),t=await r.text();if(!r.ok)throw Error(t);if(t==='null')return;let s=null;try{s=JSON.parse(t)}catch(e){}const x=sichEin(s);zuBl();zeig(true);
blatt(`<h2>Wiederhergestellt</h2><p class="in">${mz(x.gut,'Bild hat','Bilder haben')} die gesicherten Werte zurück${x.alben?', dazu '+mz(x.alben,'Album','Alben'):''}.</p>${x.fehlt?`<p class="in">${mz(x.fehlt,'Bild','Bilder')} aus der Sicherung ${x.fehlt===1?'ist':'sind'} hier nicht zu finden.</p>`:''}${x.server?`<p class="in">${IM.da?'Einige Bilder lagen auf Immich und sind noch nicht zu sehen. Gleiche Immich ab und stelle die Sicherung danach nochmals wieder her.':'Einige Bilder lagen auch auf Immich. Verbinde Immich und stelle die Sicherung danach nochmals wieder her.'}</p>`:''}<div class="in"><button class="pill pri" data-a="blattzu" style="width:100%">Fertig</button></div>`)}catch(e){toast(e.message)}}});
