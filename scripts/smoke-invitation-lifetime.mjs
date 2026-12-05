import assert from 'node:assert/strict';

const origin = `http://127.0.0.1:${process.env.FRONTEND_PORT || '5173'}`;
const organizer = process.env.APP_BOOTSTRAP_ORGANIZER_TOKEN;
assert.ok(organizer, 'The demo organizer token is required');

async function post(path, status, body) {
  const headers = { Authorization: `Bearer ${organizer}` };
  if (body) headers['Content-Type'] = 'application/json';
  const response = await fetch(origin + path, {
    method: 'POST', headers, body: body && JSON.stringify(body), signal: AbortSignal.timeout(15000),
  });
  assert.equal(response.status, status, path);
  return response.json();
}

const { id } = await post('/api/events', 201, { name: 'Invitation lifetime smoke test' });
const before = Date.now();
const { expiresAt } = await post(`/api/events/${id}/invitations`, 201);
const after = Date.now();
const expires = Date.parse(expiresAt);
// Bound invitation creation by the HTTP request, with room for timestamp precision and clock skew.
assert.ok(expires >= before + 19000 && expires <= after + 21000, 'Compose backend must apply the PT20S invite lifetime');
console.log('Invitation expires after the configured 20 seconds.');
