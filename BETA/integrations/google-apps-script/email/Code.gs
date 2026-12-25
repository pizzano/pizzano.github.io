/** BestillOnline BETA E-post
 *  Provider: Google MailApp
 *  No timers or SMS.
 */

const BETA_CHANNEL = 'email';
const BETA_PROVIDER = 'MailApp';

const BETA_DB =
  'https://kol-grill-pizza-1-default-rtdb.firebaseio.com';

const BETA_ORDER_ID =
  /^ord_[0-9]{13}_[a-f0-9]{12}$/;

const BETA_EVENT_ID =
  /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i;

const BETA_EVENT_AGE = 24 * 60 * 60 * 1000;


// SCRIPT PROPERTIES

function betaProps_() {
  return PropertiesService.getScriptProperties();
}


// FIREBASE AUTHENTICATION

function betaToken_(props) {
  const cached = CacheService.getScriptCache();

  const key =
    'BETA_AUTH_' + props.getProperty('BETA_SERVICE_UID');

  const saved = cached.get(key);

  if (saved) return saved;

  const apiKey = props.getProperty('BETA_API_KEY');
  const email = props.getProperty('BETA_SERVICE_EMAIL');
  const password = props.getProperty('BETA_SERVICE_PASSWORD');
  const uid = props.getProperty('BETA_SERVICE_UID');

  if (!apiKey || !email || !password || !uid) {
    throw Error('Service authentication not configured');
  }

  const resp = UrlFetchApp.fetch(
    'https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=' +
      encodeURIComponent(apiKey),
    {
      method: 'post',
      contentType: 'application/json',
      payload: JSON.stringify({
        email,
        password,
        returnSecureToken: true
      }),
      muteHttpExceptions: true
    }
  );

  if (resp.getResponseCode() !== 200) {
    throw Error('Service authentication failed');
  }

  const data = JSON.parse(resp.getContentText());

  if (data.localId !== uid || !data.idToken) {
    throw Error('Unexpected service account');
  }

  cached.put(
    key,
    data.idToken,
    Math.max(
      60,
      Math.min(3000, Number(data.expiresIn) - 120 || 3000)
    )
  );

  return data.idToken;
}


// FIREBASE DATABASE
// ETag compatible. Do not use print=silent.

function betaDb_(token, path, method, value, headers) {
  const options = {
    method,
    headers: headers || {},
    muteHttpExceptions: true
  };

  if (method === 'put') {
    options.contentType = 'application/json';
    options.payload = JSON.stringify(value);
  }

  return UrlFetchApp.fetch(
    BETA_DB + '/' + path + '.json?auth=' +
      encodeURIComponent(token),
    options
  );
}


// ORDER VALIDATION
// accepted: approved order. rejected: refused or not confirmed in time.
// ready: staff pressed "Klar til henting".
// Each kind has its own order status, timestamp and receipt.

function betaKind_(kind) {
  if (kind === 'rejected') {
    return {
      field: 'rejectedAt', statuses: ['avvist'], receipt: BETA_CHANNEL
    };
  }

  if (kind === 'ready') {
    return {
      field: 'readyAt', statuses: ['klar'], receipt: 'readyEmail'
    };
  }

  return {
    field: 'acceptedAt',
    statuses: ['godkjent', 'klar'],
    receipt: BETA_CHANNEL
  };
}

function betaAllowed_(order, req, props, now) {
  const mode = props.getProperty('BETA_MODE');

  const since = Number(
    props.getProperty('BETA_ACTIVE_SINCE')
  );

  const kind = betaKind_(req.kind);
  const at = order?.[kind.field];

  return (
    ['TEST', 'LIVE'].includes(mode) &&
    since > 0 &&
    order &&
    order.id === req.orderId &&
    kind.statuses.includes(order.status) &&
    order.integrations?.eventId === req.eventId &&
    order.integrations[kind.field] === at &&
    Number.isFinite(at) &&
    at >= since &&
    at <= now + 10000 &&
    now - at <= BETA_EVENT_AGE &&
    (['rejected', 'ready'].includes(req.kind) ||
      (Number.isFinite(order.expectedReadyAt) &&
        order.expectedReadyAt > 0))
  );
}


// EMAIL VALIDATION

function betaEmail_(raw) {
  const email = String(raw || '').trim();

  return (
    email.length <= 200 &&
    /^[^\s@,;<>]+@[^\s@,;<>]+\.[^\s@,;<>]+$/.test(email)
  ) ? email : '';
}


// NORWEGIAN PICKUP TIME
// Includes the minutes staff chose. Orders for a later time have none.

function betaMinutes_(order) {
  const minutes = Number(order.prepMinutes);

  return Number.isInteger(minutes) && minutes > 0 && minutes < 100
    ? ' (om ca. ' + minutes +
      (minutes === 1 ? ' minutt)' : ' minutter)')
    : '';
}

function betaTime_(order) {
  return Utilities.formatDate(
    new Date(order.expectedReadyAt),
    'Europe/Oslo',
    'dd.MM.yyyy HH:mm'
  ) + betaMinutes_(order);
}


// STATUS LINK
// The order ID in a shorter form. The page shows only the
// public status, no personal data.

function betaLink_(order) {
  const id = order.id.split('_');

  return 'https://bestill.online/BETA/?o=' +
    Number(id[1]).toString(36) + id[2];
}


// REJECTION TEXT
// The page never supplies text. The reason is the one
// the restaurant stored on the order.

function betaRejection_(order) {
  const reason = String(order.rejectReason || '')
    .replace(/\s+/g, ' ').trim().slice(0, 180);

  if (reason === 'Ikke bekreftet innen 5 minutter') {
    return 'Beklager, restauranten rakk ikke å bekrefte bestillingen din. ' +
      'Den er kansellert. Ring oss gjerne.';
  }

  return 'Beklager, restauranten kan dessverre ikke ta imot bestillingen din. ' +
    'Den er kansellert.' +
    (reason
      ? ' Årsak: ' + reason.replace(/[.!?]+$/, '') + '.' : '') +
    ' Ring oss gjerne.';
}


// EMAIL CONTENT

function betaMail_(order, kind) {
  if (kind === 'ready') {
    return (
      'Hei ' + String(order.name || 'kunde') + '!\n\n' +
      'Bestillingen din er klar til henting.\n\n' +
      'Ordre #' +
      order.id.slice(-6).toUpperCase() + '\n' +
      'Totalt: ' +
      Number(order.total || 0) + ' kr\n\n' +
      'KØL Grill & Pizza'
    );
  }

  if (order.status === 'avvist') {
    return (
      'Hei ' + String(order.name || 'kunde') + '!\n\n' +
      betaRejection_(order) + '\n\n' +
      'Ordre #' +
      order.id.slice(-6).toUpperCase() + '\n\n' +
      'KØL Grill & Pizza'
    );
  }

  const rows = (
    Array.isArray(order.items) ? order.items : []
  ).map((item, index) => {

    const qty = Number(item.qty) || 0;
    const price = Number(item.unitPrice) || 0;

    const choices = (
      Array.isArray(item.choices) ? item.choices : []
    ).flatMap(group =>
      (
        Array.isArray(group.options) ? group.options : []
      ).map(opt =>
        String(group.group || 'Valg') + ': ' +
        (Number(opt.count) > 1 ? opt.count + ' × ' : '') +
        String(opt.label || '')
      )
    );

    const notes = [
      ...(Array.isArray(item.quickNotes)
        ? item.quickNotes : []),
      item.comment
    ].filter(Boolean);

    return (
      qty + ' × ' +
      String(item.name || 'Produkt') +

      (item.size?.label
        ? ' (' + item.size.label + ')' : '') +

      ' – ' + (qty * price) + ' kr' +

      (choices.length
        ? '\n  ' + choices.join('\n  ') : '') +

      (item.removedIngredients?.length
        ? '\n  Uten: ' +
          item.removedIngredients.join(', ') : '') +

      (notes.length
        ? '\n  Kommentar: ' +
          notes.join(' · ') : '') +

      (order.pizzaBonus?.index === index
        ? '\n  Pizzabonus: -' +
          Number(order.pizzaBonus.discount || 0) +
          ' kr' : '')
    );

  }).join('\n\n');

  return (
    'Hei ' + String(order.name || 'kunde') + '!\n\n' +

    'Bestillingen din er bekreftet.\n' +

    'Forventet hentetid: ' +
    betaTime_(order) + '\n' +

    'Ordre #' +
    order.id.slice(-6).toUpperCase() + '\n' +

    'Følg bestillingen: ' +
    betaLink_(order) + '\n\n' +

    rows + '\n\n' +

    'Totalt: ' +
    Number(order.total || 0) + ' kr\n\n' +

    'KØL Grill & Pizza'
  );
}


// MAILAPP PROVIDER

// The orders page stores the finished subject, text and HTML with
// the pending receipt in Firebase, where only the admin
// account can write them. The request itself can never
// supply text. Without them the standard texts are used.

function betaText_(value, limit) {
  return typeof value === 'string'
    ? value.trim().slice(0, limit) : '';
}

function betaProvider_(order, props, kind, receipt) {
  const mode = props.getProperty('BETA_MODE');

  const email = betaEmail_(order.email);

  if (!email) {
    console.log('MAIL: Invalid email address');
    return 'failed';
  }

  if (
    mode === 'TEST' &&
    email.toLowerCase() !==
      betaEmail_(
        props.getProperty('TEST_EMAIL')
      ).toLowerCase()
  ) {
    console.log('MAIL: TEST recipient mismatch');
    return 'failed';
  }

  const quota = MailApp.getRemainingDailyQuota();

  console.log('MAIL QUOTA: ' + quota);

  if (quota < 1) {
    console.log('MAIL: Daily quota exhausted');
    return 'failed';
  }

  const html = betaText_(receipt?.html, 100000);

  MailApp.sendEmail({
    to: email,
    subject: betaText_(receipt?.subject, 200) ||
      (kind === 'ready'
      ? 'Bestillingen er klar til henting'
      : order.status === 'avvist'
      ? 'Bestillingen er kansellert'
      : 'Bestillingen er bekreftet') + ' – KØL Grill & Pizza',
    body: betaText_(receipt?.text, 20000) ||
      betaMail_(order, kind),
    ...(html ? { htmlBody: html } : {}),
    name: 'KØL Grill & Pizza'
  });

  console.log('MAIL: Accepted by MailApp');

  return 'accepted';
}


// DUPLICATE PROTECTION
// Claim channel before sending.
// Never automatically resend attempted orders.

function betaProcessChannel_(token, order, props, kind) {
  const channel = betaKind_(kind).receipt;

  if (order.integrations[channel]?.state !== 'queued') {
    console.log('MAIL: Already processed or not queued');
    return 'ignored';
  }

  const path =
    'ORDERS/' + order.id + '/integrations/' + channel;

  const read = betaDb_(
    token,
    path,
    'get',
    null,
    { 'X-Firebase-ETag': 'true' }
  );

  if (read.getResponseCode() !== 200) {
    console.log('READ HTTP: ' + read.getResponseCode());
    return 'read_failed';
  }

  const headers = read.getAllHeaders();

  const etag = Object.keys(headers).find(
    key => key.toLowerCase() === 'etag'
  );

  const receipt = JSON.parse(
    read.getContentText() || 'null'
  );

  if (!etag || receipt?.state !== 'queued') {
    return 'already_processed';
  }

  const provider = BETA_PROVIDER;

  const claimed = betaDb_(
    token,
    path,
    'put',
    {
      state: 'attempted',
      at: Date.now(),
      provider
    },
    {
      'if-match': headers[etag]
    }
  );

  if (![200, 204].includes(claimed.getResponseCode())) {
    console.log('CLAIM HTTP: ' + claimed.getResponseCode());
    return 'claim_failed';
  }

  console.log('CLAIM: OK');

  let state = 'uncertain';

  try {
    state = betaProvider_(order, props, kind, receipt);
  } catch (error) {
    console.log('MAIL: Provider exception');
    // Do not retry automatically.
  }

  try {
    const result = betaDb_(
      token,
      path,
      'put',
      {
        state,
        at: Date.now(),
        provider
      }
    );

    if (![200, 204].includes(result.getResponseCode())) {
      console.log(
        'RECEIPT HTTP: ' + result.getResponseCode()
      );
      return 'receipt_not_saved';
    }

  } catch (error) {
    return 'receipt_not_saved';
  }

  console.log('EMAIL RESULT: ' + state);

  return state;
}


// WEB APP ENDPOINT

function doPost(e) {
  const result = (state, detail) => {
    console.log(
      'EMAIL: ' + state +
      (detail ? ' - ' + detail : '')
    );

    return ContentService
      .createTextOutput(
        JSON.stringify({
          channel: BETA_CHANNEL,
          state,
          detail: detail || ''
        })
      )
      .setMimeType(ContentService.MimeType.JSON);
  };

  let req;

  try {
    req = JSON.parse(
      String(e?.postData?.contents || '{}')
    );
  } catch {
    return result('invalid', 'Invalid JSON');
  }

  if (!['accepted', 'rejected', 'ready'].includes(req?.kind)) {
    return result('invalid', 'Invalid kind');
  }

  if (req.channel !== BETA_CHANNEL) {
    return result('invalid', 'Invalid channel');
  }

  if (!BETA_ORDER_ID.test(String(req.orderId || ''))) {
    return result('invalid', 'Invalid order ID');
  }

  if (!BETA_EVENT_ID.test(String(req.eventId || ''))) {
    return result('invalid', 'Invalid event ID');
  }

  try {
    const props = betaProps_();

    if (
      !['TEST', 'LIVE'].includes(
        props.getProperty('BETA_MODE')
      ) ||
      !Number(props.getProperty('BETA_ACTIVE_SINCE'))
    ) {
      return result('off', 'Service disabled');
    }

    const token = betaToken_(props);

    console.log('Firebase Authentication: OK');

    const read = betaDb_(
      token,
      'ORDERS/' + req.orderId,
      'get'
    );

    console.log(
      'Firebase HTTP: ' + read.getResponseCode()
    );

    if (read.getResponseCode() !== 200) {
      return result('not_eligible', 'Order read failed');
    }

    const order = JSON.parse(
      read.getContentText() || 'null'
    );

    if (!betaAllowed_(order, req, props, Date.now())) {
      return result('not_eligible', 'Order validation failed');
    }

    return result(
      betaProcessChannel_(token, order, props, req.kind)
    );

  } catch (error) {
    const message = String(error?.message || '');

    const safeErrors = [
      'Service authentication not configured',
      'Service authentication failed',
      'Unexpected service account'
    ];

    return result(
      'error',
      safeErrors.includes(message)
        ? message
        : 'Internal service error'
    );
  }
}
