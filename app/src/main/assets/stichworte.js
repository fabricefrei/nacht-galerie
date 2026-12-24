/* ---- Stichworte in beide Richtungen mit den Tags von Immich abgleichen ----
   ts merkt sich je Bild, welche Stichworte zuletzt auf beiden Seiten standen: {k:Kennung auf Immich, t:[Stichworte]}. So ist klar,
   welche Seite etwas geändert hat. Beim ersten Mal fehlt ts, dann kommt alles von beiden Seiten zusammen und nichts verschwindet. */
let TAGF='',TAGL=false,TAGW=false,TAGZ=0,tagT;
/* Immich trennt mit / Ebenen und kürzt Leeres weg */
const tagK=t=>t.split('/').map(x=>x.trim()).filter(Boolean).join('/'),tagHat=(p,t)=>p.tags.some(x=>tagK(x)===t),tagB=p=>p.ts&&p.ts.k===imK(p)?p.ts.t:[];
const tagBS=(p,t,an)=>{const l=tagB(p).filter(x=>x!==t);if(an)l.push(t);p.ts=l.length?{k:imK(p),t:l}:null};
/* Im offenen Blatt mit den Details ändert sich nichts unter dem Finger, das kommt beim nächsten Mal */
const tagOffen=p=>!!$('#tagneu')&&B&&B.l[B.i]===p,tagBilder=()=>P.filter(p=>!p.weg&&!p.frd&&(p.srv||p.imT));
const tagBald=()=>{clearTimeout(tagT);tagT=setTimeout(()=>tagAb(),1500)};
/* voll: auch holen, was auf Immich dazugekommen oder weggefallen ist, höchstens alle zehn Minuten. Sonst nur Eigenes übertragen. */
async function tagAb(voll){if(!IM.da||!bereit)return;if(TAGL){TAGW=true;return}TAGL=true;try{if(voll&&Date.now()-TAGZ>=6e5){await tagHolen();TAGZ=Date.now()}await tagSenden();TAGF=''}
catch(e){console.warn(e);if(/Schlüssel/.test(e.message)){if(!TAGF)toast('Stichworte bleiben nur in der App. '+e.message);TAGF=e.message;TAGZ=Date.now()}}finally{TAGL=false;if($('#imz'))imZ();if(TAGW){TAGW=false;tagBald()}}}
async function tagHolen(){const x=await imTu('stichworte'),da=new Map,unklar=new Set;for(const{v,a}of x)for(const i of a){if(!da.has(i))da.set(i,new Set);da.get(i).add(v)}
/* Bei einem Tag mit Unterebenen liefert Immich auch deren Bilder. Ob das obere selbst gesetzt ist, bleibt dort offen. */
for(const[i,s]of da)for(const v of s)if([...s].some(y=>y.startsWith(v+'/')))unklar.add(i+'|'+v);
const frage_=[],nichts=new Set;for(const p of tagBilder()){if(tagOffen(p))continue;const k=imK(p),s=da.get(k)||nichts;
for(const t of s){if(unklar.has(k+'|'+t)||tagB(p).includes(t))continue;if(!tagHat(p,t)){p.tags.push(t);p._t=null}tagBS(p,t,true)}
for(const t of tagB(p))if(!s.has(t)){if(tagHat(p,t)){if(!frage_.includes(p))frage_.push(p)}else tagBS(p,t,false)}}
/* Bevor hier ein Stichwort verschwindet, beim einzelnen Bild nachfragen: Es könnte auch archiviert oder gerade nicht lesbar sein */
if(frage_.length){const l=frage_.slice(0,200),y=await imTu('stichwortVon',{ids:l.map(imK)});for(const p of l){const s=y[imK(p)];if(!s||tagOffen(p))continue;for(const t of tagB(p))if(!s.includes(t)&&tagHat(p,t)){p.tags=p.tags.filter(q=>tagK(q)!==t);p._t=null;tagBS(p,t,false)}}}
speichern()}
async function tagSenden(){const rein=new Map,raus=new Map,wo=new Map,dazu=(m,t,p)=>{m.has(t)||m.set(t,[]);m.get(t).push(imK(p))};for(const p of tagBilder()){const b=tagB(p);if(!p.tags.length&&!b.length)continue;wo.set(imK(p),p);for(const t of new Set(p.tags.map(tagK)))if(t&&!b.includes(t))dazu(rein,t,p);for(const t of b)if(!tagHat(p,t))dazu(raus,t,p)}
for(const[m,an]of[[rein,true],[raus,false]])for(const[t,ids]of m){const x=await imTu('stichwortTu',{tag:t,ids,an});for(const i of x.ok)tagBS(wo.get(i),t,an);speichern()}}
