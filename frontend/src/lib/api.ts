// ============================================================================
// API Client — handles auth tokens, auto-refresh, error handling
// ============================================================================

const BASE_URL = '/api';

interface Tokens {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

let memoryTokens: { accessToken: string; expiresAt: number } | null = null;
let refreshPromise: Promise<void> | null = null;

export function setTokens(tokens: Tokens) {
  memoryTokens = {
    accessToken: tokens.accessToken,
    expiresAt: Date.now() + tokens.expiresIn * 1000,
  };
  // Store refresh token in HttpOnly cookie via server
  if (tokens.refreshToken) {
    document.cookie = `refresh_token=${tokens.refreshToken}; Path=/; Secure; SameSite=Strict; Max-Age=2592000`;
  }
}

export function getAccessToken(): string | null {
  if (memoryTokens && Date.now() < memoryTokens.expiresAt - 60000) {
    return memoryTokens.accessToken;
  }
  return null;
}

export function clearTokens() {
  memoryTokens = null;
  document.cookie = 'refresh_token=; Path=/; Max-Age=0';
}

function getRefreshToken(): string | null {
  const match = document.cookie.match(/refresh_token=([^;]+)/);
  return match ? match[1] : null;
}

async function doRefresh(): Promise<void> {
  const refreshToken = getRefreshToken();
  if (!refreshToken) throw new Error('No refresh token');

  const res = await fetch(`${BASE_URL}/auth/refresh`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${refreshToken}`,
    },
  });

  if (!res.ok) {
    clearTokens();
    throw new Error('Refresh failed');
  }

  const data = await res.json();
  memoryTokens = {
    accessToken: data.accessToken,
    expiresAt: Date.now() + data.expiresIn * 1000,
  };
}

async function ensureValidToken(): Promise<string> {
  const token = getAccessToken();
  if (token) return token;

  // Deduplicate concurrent refresh calls
  if (!refreshPromise) {
    refreshPromise = doRefresh().finally(() => {
      refreshPromise = null;
    });
  }

  await refreshPromise;

  const newToken = getAccessToken();
  if (!newToken) throw new Error('Authentication required');
  return newToken;
}

async function apiFetch<T = unknown>(
  path: string,
  options: RequestInit = {},
  authRequired = true
): Promise<T> {
  const url = `${BASE_URL}${path}`;
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string> || {}),
  };

  if (authRequired) {
    try {
      const token = await ensureValidToken();
      headers['Authorization'] = `Bearer ${token}`;
    } catch {
      // Redirect to login
      if (typeof window !== 'undefined') {
        window.location.href = '/login';
      }
      throw new Error('Authentication required');
    }
  }

  const res = await fetch(url, { ...options, headers });

  if (res.status === 401 && authRequired) {
    // Token might be blacklisted, try refresh once
    clearTokens();
    try {
      const token = await ensureValidToken();
      headers['Authorization'] = `Bearer ${token}`;
      const retryRes = await fetch(url, { ...options, headers });
      if (!retryRes.ok) throw await retryRes.json();
      return retryRes.json();
    } catch {
      window.location.href = '/login';
      throw new Error('Authentication required');
    }
  }

  if (!res.ok) {
    throw await res.json().catch(() => ({ error: res.statusText }));
  }

  return res.json();
}

// --- Public API ---
export const api = {
  get: <T = unknown>(path: string) => apiFetch<T>(path),
  post: <T = unknown>(path: string, data?: unknown, auth?: boolean) =>
    apiFetch<T>(path, {
      method: 'POST',
      body: JSON.stringify(data),
    }, auth),
  put: <T = unknown>(path: string, data: unknown) =>
    apiFetch<T>(path, {
      method: 'PUT',
      body: JSON.stringify(data),
    }),
  delete: <T = unknown>(path: string) =>
    apiFetch<T>(path, { method: 'DELETE' }),
};
