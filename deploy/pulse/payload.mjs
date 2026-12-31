const labels = {
  en: ['Flight update', 'Gate', 'Terminal', 'Aircraft', 'Departure', 'Arrival', 'Baggage belt'],
  pl: ['Aktualizacja lotu', 'Bramka', 'Terminal', 'Samolot', 'Odlot', 'Przylot', 'Taśma bagażowa'],
  de: ['Flugaktualisierung', 'Gate', 'Terminal', 'Flugzeug', 'Abflug', 'Ankunft', 'Gepäckband'],
  fr: ['Mise à jour du vol', 'Porte', 'Terminal', 'Avion', 'Départ', 'Arrivée', 'Tapis à bagages'],
  it: ['Aggiornamento volo', 'Gate', 'Terminal', 'Aereo', 'Partenza', 'Arrivo', 'Nastro bagagli'],
  es: ['Actualización del vuelo', 'Puerta', 'Terminal', 'Avión', 'Salida', 'Llegada', 'Cinta de equipaje'],
  pt: ['Atualização do voo', 'Porta', 'Terminal', 'Avião', 'Partida', 'Chegada', 'Tapete de bagagem']
};
export function payload(m, now = Date.now()) {
  const idx = ['UPDATE','GATE','TERMINAL','TAIL','DEPARTURE','ARRIVAL','BELT'].indexOf(m.field);
  if (idx < 0 || !Object.hasOwn(labels, m.locale) || !(m.expires > now && m.expires <= now + 300000)) return null;
  const {flight, device, event, expires} = m;
  const text = idx ? ' · ' + (m.before ? m.before + ' → ' : '') + (m.after || '—') : '';
  return {flight,device,event,expires,body:labels[m.locale][idx]+text,urgent:String(m.urgent === 'true')};
}
export function webSubscription(token) {
  const {endpoint, keys} = JSON.parse(token);
  const u = new URL(endpoint);
  if (u.protocol !== 'https:' || u.port || u.username || u.password || u.hash ||
      !['fcm.googleapis.com','updates.push.services.mozilla.com','web.push.apple.com'].includes(u.hostname)) throw Error();
  return {endpoint:u.href, keys:{auth:keys.auth,p256dh:keys.p256dh}};
}
