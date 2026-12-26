import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { fetchCurrentUser } from '../api/auth';
import {
  clearStoredToken,
  getStoredToken,
  registerUnauthorizedHandler,
  setStoredToken,
} from '../lib/apiClient';
import { getPrimaryRole } from '../lib/format';
import type { AuthResponse, RoleName, UserProfileResponse } from '../types/api';

const ACTIVE_ROLE_KEY = 'tomato_live_active_role';

function readStoredActiveRole(): RoleName | null {
  try {
    const val = window.sessionStorage.getItem(ACTIVE_ROLE_KEY);
    if (val === 'CUSTOMER' || val === 'RESTAURANT' || val === 'RIDER' || val === 'ADMIN') {
      return val;
    }
    return null;
  } catch {
    return null;
  }
}

function saveStoredActiveRole(role: RoleName | null): void {
  try {
    if (role) {
      window.sessionStorage.setItem(ACTIVE_ROLE_KEY, role);
    } else {
      window.sessionStorage.removeItem(ACTIVE_ROLE_KEY);
    }
  } catch {
    // Ignore storage issues
  }
}

interface AuthContextValue {
  user: UserProfileResponse | null;
  token: string | null;
  activeRole: RoleName;
  isRestoring: boolean;
  isAuthenticated: boolean;
  setSession: (auth: AuthResponse) => void;
  setActiveRole: (role: RoleName) => void;
  refreshUser: () => Promise<UserProfileResponse | null>;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getStoredToken());
  const [user, setUser] = useState<UserProfileResponse | null>(null);
  const [activeRole, setActiveRoleState] = useState<RoleName>(
    () => readStoredActiveRole() ?? 'CUSTOMER'
  );
  const [isRestoring, setIsRestoring] = useState<boolean>(() => Boolean(getStoredToken()));

  const resolveRoleForUser = useCallback((profile: UserProfileResponse, preferred?: RoleName | null): RoleName => {
    if (preferred && profile.roles.includes(preferred)) {
      return preferred;
    }
    return getPrimaryRole(profile.roles);
  }, []);

  const logout = useCallback(() => {
    clearStoredToken();
    saveStoredActiveRole(null);
    setToken(null);
    setUser(null);
    setActiveRoleState('CUSTOMER');
    setIsRestoring(false);
  }, []);

  useEffect(() => {
    registerUnauthorizedHandler(logout);
    return () => registerUnauthorizedHandler(null);
  }, [logout]);

  const setActiveRole = useCallback(
    (role: RoleName) => {
      if (user && user.roles.includes(role)) {
        setActiveRoleState(role);
        saveStoredActiveRole(role);
      }
    },
    [user]
  );

  const setSession = useCallback(
    (auth: AuthResponse) => {
      setStoredToken(auth.accessToken);
      setToken(auth.accessToken);
      setUser(auth.user);
      const nextRole = resolveRoleForUser(auth.user, null);
      setActiveRoleState(nextRole);
      saveStoredActiveRole(nextRole);
      setIsRestoring(false);
    },
    [resolveRoleForUser]
  );

  const refreshUser = useCallback(async (): Promise<UserProfileResponse | null> => {
    const activeToken = getStoredToken();
    if (!activeToken) {
      setUser(null);
      setToken(null);
      return null;
    }
    try {
      const profile = await fetchCurrentUser();
      setUser(profile);
      setToken(activeToken);
      setActiveRoleState((prev) => {
        const resolved = resolveRoleForUser(profile, prev);
        saveStoredActiveRole(resolved);
        return resolved;
      });
      return profile;
    } catch {
      return null;
    }
  }, [resolveRoleForUser]);

  useEffect(() => {
    const initialToken = getStoredToken();
    if (!initialToken) {
      setIsRestoring(false);
      return;
    }

    const controller = new AbortController();
    fetchCurrentUser(controller.signal)
      .then((profile) => {
        setUser(profile);
        setToken(initialToken);
        const resolved = resolveRoleForUser(profile, readStoredActiveRole());
        setActiveRoleState(resolved);
        saveStoredActiveRole(resolved);
      })
      .catch((err) => {
        if (err instanceof DOMException && err.name === 'AbortError') return;
        clearStoredToken();
        saveStoredActiveRole(null);
        setToken(null);
        setUser(null);
        setActiveRoleState('CUSTOMER');
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setIsRestoring(false);
        }
      });

    return () => controller.abort();
  }, [resolveRoleForUser]);

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      token,
      activeRole,
      isRestoring,
      isAuthenticated: Boolean(user && token),
      setSession,
      setActiveRole,
      refreshUser,
      logout,
    }),
    [user, token, activeRole, isRestoring, setSession, setActiveRole, refreshUser, logout]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
