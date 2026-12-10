import Keycloak from 'keycloak-js';

// Day 28: login with Keycloak (realm akiip, public client akiip-web, Authorization Code + PKCE).
// The access token lives in memory only (never in localStorage) and is refreshed before it expires.
export const keycloak = new Keycloak({
  url: import.meta.env.VITE_KEYCLOAK_URL ?? 'http://localhost:8180',
  realm: import.meta.env.VITE_KEYCLOAK_REALM ?? 'akiip',
  clientId: import.meta.env.VITE_KEYCLOAK_CLIENT ?? 'akiip-web',
});

export interface User {
  username: string;
  name: string;
  groups: string[];
  tenantId: string;
}

export async function login(): Promise<void> {
  await keycloak.init({ onLoad: 'login-required', pkceMethod: 'S256', checkLoginIframe: false });
}

export function currentUser(): User {
  const t = (keycloak.tokenParsed ?? {}) as Record<string, unknown>;
  return {
    username: String(t.preferred_username ?? ''),
    name: String(t.name ?? t.preferred_username ?? ''),
    // Keycloak sends full group paths ("/sre"); the services strip the slash the same way
    groups: Array.isArray(t.groups) ? (t.groups as string[]).map((g) => g.replace(/^\//, '')) : [],
    tenantId: String(t.tenant_id ?? ''),
  };
}

export const isAdmin = () => currentUser().groups.includes('platform-admins');

/** A valid access token: refreshed when it has less than 30 s left. */
export async function token(): Promise<string> {
  try {
    await keycloak.updateToken(30);
  } catch {
    await keycloak.login();
  }
  return keycloak.token ?? '';
}

export const logout = () => keycloak.logout({ redirectUri: window.location.origin });
