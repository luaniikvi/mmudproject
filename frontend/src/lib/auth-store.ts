// ============================================================================
// Auth Store — client-side auth state management
// ============================================================================

type UserSession = {
  userId: string;
  email: string;
  role: string;
};

type AuthState = {
  isAuthenticated: boolean;
  user: UserSession | null;
  isLoading: boolean;
};

let state: AuthState = {
  isAuthenticated: false,
  user: null,
  isLoading: true,
};

const listeners = new Set<() => void>();

function notify() {
  listeners.forEach((fn) => fn());
}

export const authStore = {
  getState(): AuthState {
    return state;
  },

  subscribe(listener: () => void) {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },

  setUser(user: UserSession) {
    state = { ...state, isAuthenticated: true, user, isLoading: false };
    notify();
  },

  clearUser() {
    state = { isAuthenticated: false, user: null, isLoading: false };
    notify();
  },

  setLoading(loading: boolean) {
    state = { ...state, isLoading: loading };
    notify();
  },
};
