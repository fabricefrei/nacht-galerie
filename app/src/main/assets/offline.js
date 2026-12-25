/* ---- Alben von Immich ohne Verbindung ansehen: Die App hält Vorschaubilder und Videos fest (Offline.java) ---- */
let OFF={l:[]},offT;
async function offHol(){clearTimeout(offT);try{OFF=await hol('offline')}catch(e){console.warn(e)}offMal();if(OFF.jetzt)offT=setTimeout(offHol,900)}
const offText=id=>!OFF.l.includes(id)?'Offline speichern':OFF.jetzt===id?`Lädt ${OFF.nr} von ${OFF.gesamt||'…'}`:OFF.jetzt?'Wartet':OFF.fehler?'Offline unvollständig':'Offline verfügbar';
const offChip=a=>`<button data-a="offl" data-id="${a.id}" class="${OFF.l.includes(a.id)?'an':''}" aria-pressed="${OFF.l.includes(a.id)}">${ic('laden',17)}<span>${offText(a.id)}</span></button>`;
function offMal(){const k=$('#haupt [data-a=offl]');if(!k)return;const an=OFF.l.includes(k.dataset.id);k.classList.toggle('an',an);k.setAttribute('aria-pressed',an);k.lastChild.textContent=offText(k.dataset.id)}
Object.assign(A,{async offl(e){const id=e.dataset.id,an=!OFF.l.includes(id),a=IA.find(x=>x.id===id);if(!an&&!await frage('Nicht mehr offline speichern?',`Die Kopien von «${esc(a.n)}» in der App werden entfernt. Das Album selbst bleibt.`,'Kopien entfernen'))return;try{OFF=await hol('offline',{method:'POST',body:JSON.stringify({id,an})});if(an)toast('Bilder in Bildschirmgrösse und Videos werden gespeichert. Neue kommen von selbst dazu.');offHol()}catch(x){toast(x.message)}}});
