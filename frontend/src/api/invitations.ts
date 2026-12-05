import { albumRequest, eventPath, type EventMember } from './album'

export interface Invitation {
  id: string
  expiresAt: string
  status: 'ACTIVE' | 'REVOKED' | 'EXPIRED' | 'ACCEPTED'
}

function invitationsPath(eventId: string) {
  return `${eventPath(eventId)}/invitations`
}

export async function listInvitations(eventId: string, token: string, signal: AbortSignal): Promise<Invitation[]> {
  return (await albumRequest(invitationsPath(eventId), token, { signal })).json()
}

export async function createInvitation(eventId: string, token: string, signal: AbortSignal):
Promise<Omit<Invitation, 'status'> & { token: string }> {
  return (await albumRequest(invitationsPath(eventId), token, { method: 'POST', signal })).json()
}

export async function revokeInvitation(eventId: string, id: string, token: string, signal: AbortSignal): Promise<Invitation> {
  const path = `${invitationsPath(eventId)}/${encodeURIComponent(id)}`
  return (await albumRequest(path, token, { method: 'DELETE', signal })).json()
}

export async function acceptInvitation(invitation: string, token: string, signal: AbortSignal):
Promise<{ eventId: string; member: EventMember }> {
  return (await albumRequest('/api/invitations/accept', token, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ token: invitation }), signal,
  })).json()
}
