/* ---- Teilen: auf Wunsch ohne Ort, Kamera und Aufnahmezeit ----
   Gefragt wird nur, wenn in den gewählten Dateien etwas davon steht oder die App sie noch nicht gelesen hat. */
function teilen(l){const v=l.filter(p=>hatOrt(p)||p.kam||!p.gel);if(EIN.teil==='ohne')teilOhne(l);else if(EIN.teil==='orig'||!v.length)teilOrig(l);else teilFrage(l)}
function teilFrage(l){const o=l.filter(hatOrt),n=l.length,ein=n===1,s=ein&&[l[0].stadt,l[0].land].filter(Boolean).join(', '),um=l.some(p=>!p.vid&&!/jpe?g|png|webp|gif/.test(p.mime));
blatt(`<h2>Ort und Kameradaten mitschicken?</h2><p class="in">${o.length?ein?`In der Datei steht, wo sie entstanden ist${s?': '+esc(s):''}.`:`In ${o.length===n?'allen':o.length+' von '+n} Dateien steht, wo sie entstanden sind.`:`${ein?'In der Datei stehen':'In den Dateien stehen'} Angaben wie Kamera und Aufnahmezeit.`}${um?' Ohne diese Angaben kommen HEIC und RAW als JPG an.':''}</p><div class="in" style="display:grid;gap:8px"><button class="pill pri" id="to">Ohne diese Angaben teilen</button><button class="pill" id="tu">Unverändert teilen</button></div><div class="liste"><button id="tm" role="switch" aria-checked="false">Nicht mehr fragen<i class="sw"></i></button></div>`);
const m=$('#tm');m.onclick=()=>{const an=m.getAttribute('aria-checked')!=='true';m.setAttribute('aria-checked',an);m.lastChild.classList.toggle('an',an)};
for(const[id,w,f]of[['#to','ohne',teilOhne],['#tu','orig',teilOrig]])$(id).onclick=e=>{e.stopPropagation();if(m.getAttribute('aria-checked')==='true'){EIN.teil=w;speichern()}zuBl();f(l)}}
const teilHin=l=>{if(l.some(p=>p.vid&&(p.f||p.von||p.bis)))toast('Schnitt und Farben sind noch nicht gesichert. Geteilt wird das Original.')};
/* Was nur auf Immich liegt, geht über den Zwischenspeicher und bleibt nicht auf dem Handy */
function teilOrig(l){if(l.some(p=>p.srv)){teilOhne(l,true);return}teilHin(l);tu('teilen',l)}
/* Die App legt bereinigte Kopien an und gibt nur diese weiter. Die Originale bleiben, wie sie sind. */
async function teilOhne(l,orig){if(VL){toast('Es wird gerade ein Video gesichert');return}VL=true;const L=ladeAuf('Wird zum Teilen vorbereitet');L.a.signal.addEventListener('abort',()=>vidTu('abbruch',{}).catch(()=>{}));$('#lb').classList.add('lauf');$('#lt').textContent=orig?'Lädt von Immich …':'Ort und Kameradaten werden entfernt …';
try{await vidAb('teilen',{l:l.map(p=>[String(p.id),p.vid?1:0,p.name]),orig:!!orig});if(LA===L)ladeZu();teilHin(l)}catch(e){if(LA===L)ladeZu();if(e.message!=='abgebrochen')toast(e.message)}finally{VL=false}}
