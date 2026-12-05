import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const backend = `http://127.0.0.1:${process.env.BACKEND_PORT || '8080'}`;
const admin = process.env.APP_BOOTSTRAP_ORGANIZER_TOKEN;
const member = process.env.APP_BOOTSTRAP_PARTICIPANT_TOKEN;
assert.ok(admin && member && admin !== member, 'Two distinct local demo tokens are required');

async function request(path, { token, method = 'GET', body, status = 200 }) {
  const headers = { Authorization: `Bearer ${token}` };
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(body);
  }
  const response = await fetch(backend + path, { method, headers, body, signal: AbortSignal.timeout(15000) });
  assert.equal(response.status, status, `${method} ${path}`);
  return response;
}

const created = await request('/api/events', {
  token: member, method: 'POST', body: { name: 'Account suspension smoke test' }, status: 201,
});
const { id: eventId } = await created.json();
const photoBody = new FormData();
const pixels = readFileSync(new URL('./fixtures/dark-photo-viewer/group-v1.png', import.meta.url));
photoBody.set('file', new Blob([pixels], { type: 'image/png' }), 'synthetic.png');
const photo = await request(`/api/events/${eventId}/photos`, {
  token: member, method: 'POST', body: photoBody, status: 201,
});
const { thumbnailUrl } = await photo.json();
await request(thumbnailUrl, { token: member });
await request(thumbnailUrl, { token: admin, status: 403 });

const suspension = '/api/admin/accounts/participant/suspension';
await request(suspension, { token: member, method: 'PUT', status: 403 });
const saved = await (await request(suspension, { token: admin, method: 'PUT' })).json();
assert.equal(saved.actorUserId, 'organizer');
assert.equal(saved.targetUserId, 'participant');
assert.equal(saved.action, 'SUSPEND');
assert.equal(saved.result, 'SUSPENDED');
assert.deepEqual(await (await request(suspension, { token: admin })).json(), saved);
await request(thumbnailUrl, { token: member, status: 403 });
await request(thumbnailUrl, { token: admin, status: 403 });
console.log('Configured administrator suspended the account and read the audit record. Activity isolation remains in effect.');
