import assert from 'node:assert/strict';
import { readFileSync, writeFileSync } from 'node:fs';
import { inflateRawSync } from 'node:zlib';

const [phase, statePath] = process.argv.slice(2);
assert.ok(['create', 'verify'].includes(phase) && statePath,
  'Usage: node --env-file=.env scripts/smoke-reviewed-export.mjs <create|verify> <temporary-state-file>');
const proxy = `http://127.0.0.1:${process.env.FRONTEND_PORT || '5173'}`;
const organizer = process.env.APP_BOOTSTRAP_ORGANIZER_TOKEN;
const participant = process.env.APP_BOOTSTRAP_PARTICIPANT_TOKEN;
assert.ok(organizer && participant && organizer !== participant, 'Two distinct local demo tokens are required');

async function request(path, { method = 'GET', token = organizer, body, expected = 200 } = {}) {
  const headers = token ? { Authorization: `Bearer ${token}` } : {};
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(body);
  }
  const response = await fetch(proxy + path, { method, headers, body, signal: AbortSignal.timeout(15000) });
  assert.equal(response.status, expected, `${method} ${path}`);
  if (expected >= 400) assert.equal(response.headers.get('content-disposition'), null);
  return response;
}

async function assertInvalidated(path) {
  const response = await request(path, { expected: 409 });
  assert.equal(response.headers.get('content-disposition'), null);
  assert.match(response.headers.get('content-type') || '', /application\/problem\+json/);
  assert.match((await response.json()).detail, /no longer valid/);
}

function readSmallTestZip(bytes) {
  // The server creates a ZIP with no trailing comment; use the central directory for entry offsets.
  const end = bytes.length - 22;
  assert.equal(bytes.readUInt32LE(end), 0x06054b50);
  const count = bytes.readUInt16LE(end + 10);
  let cursor = bytes.readUInt32LE(end + 16);
  const entries = [];
  for (let i = 0; i < count; i++) {
    assert.equal(bytes.readUInt32LE(cursor), 0x02014b50);
    const size = bytes.readUInt32LE(cursor + 20);
    const nameLength = bytes.readUInt16LE(cursor + 28);
    const local = bytes.readUInt32LE(cursor + 42);
    const name = bytes.toString('utf8', cursor + 46, cursor + 46 + nameLength);
    assert.equal(bytes.readUInt32LE(local), 0x04034b50);
    const data = local + 30 + bytes.readUInt16LE(local + 26) + bytes.readUInt16LE(local + 28);
    entries.push([name, inflateRawSync(bytes.subarray(data, data + size))]);
    cursor += 46 + nameLength + bytes.readUInt16LE(cursor + 30) + bytes.readUInt16LE(cursor + 32);
  }
  return entries;
}

const fixture = name => readFileSync(new URL(`./fixtures/dark-photo-viewer/${name}.png`, import.meta.url));
const x = fixture('group-v1');
const y = fixture('landscape');
const purpose = 'INTERNAL_SHARE';
const list = id => `/api/events/${id}/confirmed-selections`;
const download = selection => `${list(selection.eventId)}/${selection.selectionId}/export`;
const photoPath = photo => `/api/events/${photo.eventId}/photos/${photo.photoId}`;

async function json(path, options) {
  return (await request(path, options)).json();
}

async function createActivity(name) {
  const { id } = await json('/api/events', { method: 'POST', expected: 201, body: { name, desiredPhotoCount: 3 } });
  const root = '/api/events/' + id;
  await request(root + '/members', { token: participant, expected: 403 });
  const invitation = await json(root + '/invitations', { method: 'POST', expected: 201 });
  const joined = await json('/api/invitations/accept', {
    method: 'POST', token: participant, body: { token: invitation.token },
  });
  assert.equal(joined.eventId, id);
  const members = await json(root + '/members', { token: participant });
  assert.equal(members.find(m => m.userId === 'participant')?.role, 'PARTICIPANT');
  return id;
}

async function upload(id, bytes, previous) {
  const form = new FormData();
  form.set('file', new Blob([bytes], { type: 'image/png' }), 'synthetic.png');
  if (previous) form.set('baseVersionId', previous.photoVersionId);
  const path = previous ? `${photoPath(previous)}/versions` : `/api/events/${id}/photos`;
  const result = await json(path, { method: 'POST', body: form, expected: 201 });
  const photo = previous ? result.photo : result;
  if (previous) {
    assert.equal(photo.photoId, previous.photoId);
    assert.notEqual(photo.photoVersionId, previous.photoVersionId);
    assert.equal(photo.rosterConfirmed, false);
  }
  return json(`${photoPath(photo)}/versions/${photo.photoVersionId}/subjects`, {
    method: 'PUT', body: { subjectRevision: photo.subjectRevision, userIds: ['participant'] },
  });
}

async function decide(photo, decision, use = purpose) {
  await request(photoPath(photo) + '/consents/me', {
    method: 'PUT', token: participant, expected: 204,
    body: { photoVersionId: photo.photoVersionId, subjectRevision: photo.subjectRevision, purpose: use, decision },
  });
}

async function rate(photo, a, b) {
  for (const [token, value] of [[organizer, a], [participant, b]]) {
    await request(photoPath(photo) + '/preferences/me', {
      method: 'PUT', token, expected: 204, body: { photoVersionId: photo.photoVersionId, value },
    });
  }
}

const readResult = (id, token, expected = 200) => json(`/api/events/${id}/selections?purpose=${purpose}`, { token, expected });
const recommend = (id, count) => json(`/api/events/${id}/selections`, { method: 'POST', body: { count, purpose } });

async function confirm(id, photos, expected = 201) {
  const items = photos.map(({ photoId, photoVersionId, subjectRevision }) => ({ photoId, photoVersionId, subjectRevision }));
  const result = await json(list(id), { method: 'POST', expected, body: { purpose, items } });
  if (expected === 201) {
    assert.equal(result.eventId, id);
    assert.equal(result.purpose, purpose);
    assert.deepEqual(result.items, items);
  }
  return result;
}

async function checkZip(selection, originals) {
  const zip = await request(download(selection));
  assert.equal(zip.headers.get('content-type'), 'application/zip');
  assert.equal(zip.headers.get('cache-control'), 'no-store');
  assert.match(zip.headers.get('content-disposition') || '', /^attachment;/);
  const bytes = Buffer.from(await zip.arrayBuffer());
  const entries = readSmallTestZip(bytes);
  assert.equal(entries.length, originals.length);
  for (const [index, [name, data]] of entries.entries()) {
    assert.equal(name, selection.items[index].photoVersionId + '.png');
    assert.ok(data.equals(originals[index]), `Original bytes differ for ZIP entry ${index + 1}`);
  }
  return bytes;
}

async function createValid() {
  const id = await createActivity('Persisted selection smoke');
  const first = await upload(id, x);
  const second = await upload(id, y);
  await upload(id, y); // Z remains pending.
  const denied = await upload(id, x);
  for (const photo of [first, second]) {
    await decide(photo, 'ALLOW');
    await decide(photo, 'DENY', 'PUBLIC_POST');
  }
  await decide(denied, 'DENY');
  await rate(first, 1, 0);
  await rate(second, 0, 1);
  await rate(denied, 1, 1);
  await readResult(id, participant, 404);
  await request(`/api/events/${id}/selections`, {
    method: 'POST', token: participant, expected: 403, body: { count: 3, purpose },
  });
  const short = await recommend(id, 3);
  assert.equal(short.purpose, purpose);
  assert.equal(short.stale, false);
  assert.equal(short.complete, false);
  assert.equal(short.requestedCount, 3);
  assert.deepEqual(short.selectedPhotoVersionIds, [first.photoVersionId, second.photoVersionId].sort());
  assert.deepEqual(short.metrics, { eligiblePhotoCount: 2, minimumMemberUtility: 1, totalMemberUtility: 2 });
  assert.deepEqual(short.reasons, [
    { code: 'AUTHORIZATION_REQUIRED', photoCount: 2 }, { code: 'INSUFFICIENT_CANDIDATES', photoCount: 1 },
  ]);
  assert.deepEqual(await readResult(id, participant), short);
  const previous = await confirm(id, [second, first]);
  const result = await recommend(id, 2);
  assert.deepEqual(result, { ...short, complete: true, requestedCount: 2, reasons: short.reasons.slice(0, 1) });
  assert.deepEqual(await readResult(id, participant), result);
  assert.equal((await json('/api/events')).find(e => e.id === id)?.desiredPhotoCount, 3);
  assert.deepEqual(await json(list(id)), [previous]);
  const selection = await confirm(id, [first, second]);
  assert.notEqual(selection.selectionId, previous.selectionId);
  const archive = await checkZip(selection, [x, y]);
  writeFileSync(statePath + '.zip', archive, { mode: 0o600 });
  console.log('B1 / A1–A3: invitation accepted, 2 of 4 eligible, target 3 short by 1, target 2 complete, ordered ZIP verified.');
  return { selection, result };
}

async function createRevoked() {
  // An independent activity keeps a revoked list and a deliverable list across the same restart.
  const id = await createActivity('Revoked selection smoke');
  const photos = [await upload(id, x), await upload(id, y)];
  for (const photo of photos) {
    await decide(photo, 'ALLOW');
    await decide(photo, 'ALLOW', 'PUBLIC_POST');
  }
  const result = await recommend(id, 2);
  const selection = await confirm(id, photos);
  const path = download(selection);
  await checkZip(selection, [x, y]);
  await request(path, { token: null, expected: 401 });
  await request(path, { token: participant, expected: 403 });
  await decide(photos[1], 'DENY');
  for (const token of [organizer, participant]) {
    assert.deepEqual(await readResult(id, token), { ...result, stale: true });
  }
  await assertInvalidated(path);
  // Both versions have public permission. A query parameter cannot override the stored purpose.
  await assertInvalidated(path + '?purpose=PUBLIC_POST');
  assert.deepEqual((await recommend(id, 2)).selectedPhotoVersionIds, [photos[0].photoVersionId]);
  await assertInvalidated(path);
  console.log('A4 API: anonymous 401, participant 403, both see stale results, revoked ZIP 409 before and after recalculation.');
  return selection;
}

async function verifyAfterRestart({ selection, result }, revoked) {
  const id = selection.eventId;
  const saved = await json(list(id));
  assert.deepEqual(saved.find(item => item.selectionId === selection.selectionId), selection);
  assert.deepEqual(await readResult(id, participant), result);
  await checkZip(selection, [x, y]);
  await assertInvalidated(download(revoked));
  assert.deepEqual(await json(list(revoked.eventId)), [revoked]);
  assert.deepEqual(await json(list(revoked.eventId), { token: participant }),
    [{ ...revoked, items: revoked.items.slice(0, 1) }]);
  console.log('B2: recommendation and ordered selection retained. Valid ZIP 200 with exact originals, revoked ZIP 409.');

  const [first, second] = selection.items;
  const updatedX = fixture('group-v2');
  const next = await upload(id, updatedX, { ...first, eventId: id });
  await assertInvalidated(download(selection));
  const consent = await json(`${photoPath(next)}/consents/me?photoVersionId=${next.photoVersionId}&purpose=${purpose}`,
    { token: participant });
  assert.equal(consent.decision, 'PENDING');
  await confirm(id, [next, second], 409);
  await decide(next, 'ALLOW');
  await assertInvalidated(download(selection));
  const replacement = await confirm(id, [next, second]);
  assert.notEqual(replacement.selectionId, selection.selectionId);
  await checkZip(replacement, [updatedX, y]);
  await request(download(replacement), { token: participant, expected: 403 });
  console.log('B3 / B4 API: new X pending then allowed, original list 409 throughout, new ZIP contains only X v2 and Y.');
}

assert.equal((await json('/api/health', { token: null })).status, 'UP');
if (phase === 'create') {
  const valid = await createValid();
  const revoked = await createRevoked();
  writeFileSync(statePath, JSON.stringify({ valid, revoked }), { mode: 0o600 });
} else {
  const { valid, revoked } = JSON.parse(readFileSync(statePath, 'utf8'));
  await verifyAfterRestart(valid, revoked);
}
