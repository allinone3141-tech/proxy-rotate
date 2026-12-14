/**
 * Proxy Rotate — serveur relais (Google Apps Script)
 *
 * Il se connecte a Majest avec TON compte, et donne aux autres seulement :
 *   - les infos du proxy a jour (serveur, port, identifiant, mot de passe)
 *   - un bouton pour changer l'IP
 * Ils ne voient jamais ton compte Majest.
 *
 * A remplir dans : Parametres du projet (roue dentee) > Proprietes du script
 *   MAJEST_USER  ton identifiant Majest
 *   MAJEST_PASS  ton mot de passe Majest
 *   CODES        un code par personne, separes par des virgules :
 *                ali:K7f9Qx2mZt, sara:P0qq81zzWe
 *                (pour couper l'acces a quelqu'un, retire son code)
 *   PROXY_TYPE   facultatif, SOCKS5 par defaut
 *
 * Lien d'acces a donner a une personne :
 *   <URL de l'application Web>?key=<son code>
 */

var BASE = 'https://www.majestapi.com';

function doGet(e) {
  var p = (e && e.parameter) || {};
  var who = checkCode_(p.key);
  if (!who) return json_({ ok: false, error: "Code d'accès invalide ou retiré." });
  try {
    var action = p.action || 'info';
    if (action === 'info') return json_(info_());
    if (action === 'rotate') return json_(rotate_(who));
    return json_({ ok: false, error: 'Action inconnue.' });
  } catch (err) {
    return json_({ ok: false, error: String((err && err.message) || err) });
  }
}

/** Infos du proxy a jour, sans le lien de rotation du fournisseur. */
function info_() {
  var r = majest_('get', '/api/proxy/moi');
  var b = r.body || {};
  if (r.code !== 200 || !b.proxy) {
    return { ok: false, error: b.error || ('Proxy introuvable chez Majest (code ' + r.code + ').') };
  }
  var px = b.proxy;
  var s = b.sante || {};
  return {
    ok: true,
    proxy: {
      type: prop_('PROXY_TYPE') || 'SOCKS5',
      server: px.server || '',
      port: String(px.port || ''),
      username: px.proxyUsername || '',
      password: px.proxyPassword || ''
    },
    ip: s.ip || null,
    etat: s.etat || null
  };
}

/** Change l'IP via Majest (meme requete que le bouton "Rotate IP" du dashboard). */
function rotate_(who) {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) {
    return { ok: false, severity: 'error', message: 'Un changement d\'IP est déjà en cours, réessaie dans un instant.', newIp: null, attenteMs: null };
  }
  try {
    var r = majest_('post', '/api/proxy/rotate');
    var b = r.body || {};
    console.log('Rotation demandée par ' + who + ' : code ' + r.code + ', ' + (b.severity || '?') + ', ' + (b.message || ''));
    return {
      ok: b.severity === 'success',
      severity: b.severity || 'error',
      message: b.message || b.error || ('Réponse inattendue de Majest (code ' + r.code + ').'),
      newIp: b.newIp || null,
      attenteMs: typeof b.attenteMs === 'number' ? b.attenteMs : null
    };
  } finally {
    lock.releaseLock();
  }
}

/** Appel a l'API Majest avec la session ; se reconnecte une fois si la session a expire. */
function majest_(method, path, retried) {
  var res = UrlFetchApp.fetch(BASE + path, {
    method: method,
    headers: {
      Cookie: 'majest_token=' + token_(false),
      Origin: BASE,
      Referer: BASE + '/dashboard'
    },
    muteHttpExceptions: true,
    followRedirects: false
  });
  var code = res.getResponseCode();
  if (!retried && (code === 401 || code === 403 || (code >= 300 && code < 400))) {
    token_(true);
    return majest_(method, path, true);
  }
  return { code: code, body: parse_(res.getContentText()) };
}

/** Jeton de session Majest, garde 6 h en cache. */
function token_(force) {
  var cache = CacheService.getScriptCache();
  if (!force) {
    var cached = cache.get('majest_token');
    if (cached) return cached;
  }
  var user = prop_('MAJEST_USER');
  var pass = prop_('MAJEST_PASS');
  if (!user || !pass) throw new Error('Serveur mal configuré : MAJEST_USER ou MAJEST_PASS manquant.');

  var res = UrlFetchApp.fetch(BASE + '/api/auth/login', {
    method: 'post',
    contentType: 'application/json',
    payload: JSON.stringify({ username: user, password: pass }),
    muteHttpExceptions: true,
    followRedirects: false
  });
  var body = parse_(res.getContentText()) || {};
  if (res.getResponseCode() !== 200) {
    var why = String(body.error || ('code ' + res.getResponseCode())).replace(/[.\s]+$/, '');
    throw new Error('Connexion à Majest refusée : ' + why + '. Vérifie MAJEST_USER / MAJEST_PASS.');
  }
  if (body.step) {
    throw new Error('Le compte Majest demande une double authentification (2FA) : le serveur ne peut pas se connecter seul.');
  }

  var headers = res.getAllHeaders();
  var raw = [];
  for (var k in headers) {
    if (k.toLowerCase() === 'set-cookie') raw = raw.concat(headers[k]);
  }
  var token = null;
  raw.forEach(function (c) {
    var m = /(?:^|\s|;)majest_token=([^;]+)/.exec(String(c));
    if (m && m[1]) token = m[1];
  });
  if (!token) throw new Error('Connexion à Majest réussie mais jeton introuvable.');
  cache.put('majest_token', token, 21600);
  return token;
}

function checkCode_(key) {
  if (!key) return null;
  var entries = String(prop_('CODES') || '').split(',');
  for (var i = 0; i < entries.length; i++) {
    var parts = entries[i].split(':');
    var name = (parts[0] || '').trim();
    var code = (parts[1] || '').trim();
    if (code.length >= 6 && code === String(key).trim()) return name || 'sans nom';
  }
  return null;
}

function prop_(name) {
  return PropertiesService.getScriptProperties().getProperty(name);
}

function parse_(text) {
  try { return JSON.parse(text); } catch (e) { return null; }
}

function json_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

/* ---------- Outils a lancer depuis l'editeur (bouton Executer) ---------- */

/** Verifie la connexion a Majest et affiche le proxy (mot de passe masque). Ne change PAS l'IP. */
function tester() {
  var r = info_();
  if (r.ok) r.proxy.password = r.proxy.password ? r.proxy.password.slice(0, 2) + '…' : '';
  console.log(JSON.stringify(r, null, 2));
}

/** Genere un code d'acces aleatoire a mettre dans CODES. */
function genererCode() {
  var chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789';
  var out = '';
  for (var i = 0; i < 12; i++) out += chars.charAt(Math.floor(Math.random() * chars.length));
  console.log('Nouveau code : ' + out);
}
