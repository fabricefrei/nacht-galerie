/* ---- Stapel: Serienbilder und zusammengelegte Bilder stehen in «Fotos» nur einmal ----
   Drei Arten: von Immich (im), eigene in dieser App (ap, solange nicht alle Bilder auf Immich liegen) und automatisch
   erkannte Serien (auto). Automatische ändern nichts an den Bildern und lassen sich auflösen. */
let STS=[],STC=null,STM=new Map;
async function stHol(frisch_){const alt=JSON.stringify(STS);if(!frisch_)STS=await hol('immich/stapel').catch(()=>[]);else{try{STS=await imTu('stapel')}catch(e){console.warn(e);return}await stHoch()}if(JSON.stringify(STS)!==alt){STC=null;veraltet=true;nachziehen()}}
const stBild=i=>PM.get(i)||P.find(p=>p.im&&p.im===i);
/* Bilder aus einer schnellen Folge: mindestens drei, höchstens eine Sekunde auseinander, im selben Ordner. Ohne echtes Aufnahmedatum zählt es nicht: Zusammen kopierte Dateien haben oft dieselbe Zeit. Oder die App der Kamera nennt sie so. */
const stSerie=p=>/BURST-?(\d{10,})/i.exec(p.name)?.[1]||/^(.{8,}?)[._-]BURST/i.exec(p.name)?.[1]||'';
function stG(){const a=alle();if(STC===a)return STM;STC=a;STM=new Map;if(S.pick)return STM;const rein=(art,id,l)=>{l=[...new Set(l)].filter(p=>p&&!p.weg&&!STM.has(p.id));if(l.length<2)return;const g={art,id,l,haupt:l[0]};for(const p of l)STM.set(p.id,g)};
for(const[id,l]of STS)rein('im',id,l.map(i=>IMM.get(i)));for(const l of EIN.stp)rein('ap','',l.map(stBild));if(!EIN.ser)return STM;
const nein=new Set(EIN.serN),auto=l=>{const g=l.filter(p=>!STM.has(p.id));if(g.length>2&&!nein.has(+l.at(-1).d))rein('auto',+l.at(-1).d,[g.find(p=>p.fav)||g.find(p=>/COVER/i.test(p.name))||g[0],...g])},namen=new Map;
for(const p of a)if(!p.vid){const k=stSerie(p);if(k)namen.has(k)?namen.get(k).push(p):namen.set(k,[p])}for(const l of namen.values())auto(l);
let f=[];for(const p of a){if(p.vid||p.frd||!p.ech&&!(p.kamR||'').trim()||/screenshot|whatsapp|download|bildschirm/i.test(p.ord))continue;const v=f.at(-1);if(v&&v.d-p.d<=1000&&v.ord===p.ord&&Math.max(v.w,v.h)===Math.max(p.w,p.h)){f.push(p);continue}if(f.length>2)auto(f);f=[p]}if(f.length>2)auto(f);return STM}
const stK=p=>S.tab==='foto'&&!suchAuf&&!KA.an?(g=>g?.haupt===p?g:null)(stG().get(p.id)):null,stOben=p=>{const g=stG().get(p.id);return!g||g.haupt===p},stH=p=>stG().get(p.id)?.haupt||p;
/* Im Betrachter: die übrigen Bilder des Stapels als eigene Reihe */
function stAkt(p){const e=B.box.querySelector('.stl'),g=B.fremd||p.weg?null:stG().get(p.id),an=g&&!g.l.some(q=>q!==p&&B.v.includes(q));B.stl=an?g.l:null;e.hidden=!an;if(!an)return;const l=[...g.l].sort((a,b)=>a.d-b.d||(a.name<b.name?-1:1));e.innerHTML=`<div class="stb">${l.map(q=>`<button data-a="stz" data-id="${q.id}" class="${q===p?'an':''}" aria-label="${q===g.haupt?'Hauptbild':'Bild im Stapel'}">${bild(q)}${q===g.haupt?`<i></i>`:''}</button>`).join('')}</div><div class="chips">${p===g.haupt?'':'<button data-a="sthaupt">Als Hauptbild</button>'}<button data-a="stweg">Stapel auflösen</button></div>`;e.querySelector('.an')?.scrollIntoView({inline:'center',block:'nearest'})}
/* Ein anderes Bild des Stapels an die gleiche Stelle setzen */
function stZu(p){const alt=B.l[B.i];if(p===alt)return;if(Z)zoomAus();B.v=B.v.map(q=>q===alt?p:q);B.l[B.i]=p;B.box.querySelector(`.s[data-j="${B.i}"]`).innerHTML='';B.box.querySelector('#streif').children[B.i].innerHTML=bild(p);akt(true)}
async function stNeu(l){l=l.filter(p=>!p.vid);if(l.length<2){toast('Für einen Stapel braucht es mindestens zwei Fotos');return}if(l.some(p=>p.frd)){toast('Fotos von anderen lassen sich nicht stapeln');return}
/* Was schon in einem Stapel lag, kommt in den neuen mit */
const s=new Set(l);EIN.stp=EIN.stp.map(x=>x.filter(i=>!s.has(stBild(i)))).filter(x=>x.length>1);try{if(IM.da&&l.every(imK)){STS=await imTu('stapel',{tu:'neu',ids:l.map(imK)})}else EIN.stp.push(l.map(p=>p.id))}catch(e){toast(e.message);return}STC=null;speichern();fertig();toast(mz(l.length,'Foto','Fotos')+' gestapelt')}
/* Liegen inzwischen alle Bilder eines eigenen Stapels auf Immich, wandert er dorthin */
async function stHoch(){for(const l of[...EIN.stp]){const b=l.map(stBild).filter(p=>p&&!p.weg);if(b.length<2){if(l.some(i=>!stBild(i)))continue;EIN.stp=EIN.stp.filter(x=>x!==l);continue}if(!b.every(p=>p.imT||p.srv))continue;try{STS=await imTu('stapel',{tu:'neu',ids:b.map(imK)});EIN.stp=EIN.stp.filter(x=>x!==l);speichern()}catch(e){console.warn(e);return}}}
Object.assign(A,{stz(e){stZu(von(e.dataset.id))},
async sthaupt(){const p=B.l[B.i],g=stG().get(p.id);try{if(g.art==='im')STS=await imTu('stapel',{tu:'haupt',id:g.id,bild:imK(p)});else{const l=[p,...g.l.filter(q=>q!==p)];if(g.art==='auto'&&IM.da&&l.every(imK))STS=await imTu('stapel',{tu:'neu',ids:l.map(imK)});else{EIN.stp=EIN.stp.filter(x=>!x.some(i=>stBild(i)===p));EIN.stp.push(l.map(q=>q.id))}}STC=null;veraltet=true;speichern();akt(true);toast('Hauptbild geändert')}catch(e){toast(e.message)}},
async stweg(){const p=B.l[B.i],g=stG().get(p.id);try{if(g.art==='im')STS=await imTu('stapel',{tu:'weg',id:g.id});else if(g.art==='ap')EIN.stp=EIN.stp.filter(x=>!x.some(i=>g.l.includes(stBild(i))));if(EIN.ser)EIN.serN=[...EIN.serN,g.art==='auto'?g.id:Math.min(...g.l.map(q=>+q.d))].slice(-2000);STC=null;veraltet=true;speichern();const s=new Set(g.l),v=B.v.flatMap(q=>q===p?[...g.l].sort(nachZeit):s.has(q)?[]:[q]);betr(v,v.indexOf(p));toast('Stapel aufgelöst')}catch(e){toast(e.message)}},
erst(){erstB(gew())}});
