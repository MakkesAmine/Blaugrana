import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { api } from "../api/client";
import type { Session } from "../api/types";

interface AuthState {
  user: { id: string; email: string; role: string } | null;
  ready: boolean; // false until the first silent refresh has answered
}

const AuthContext = createContext<AuthState>({ user: null, ready: false });

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ user: null, ready: false });
  useEffect(() => {
    const apply = (s: Session | null) => setState({ user: s ? { id: s.userId, email: s.email, role: s.role ?? "USER" } : null, ready: true });
    const off = api.onSession(apply);
    void api.refresh(); // a visitor who logged in before keeps the session after a reload
    return () => {
      off();
    };
  }, []);
  return <AuthContext.Provider value={state}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  return useContext(AuthContext);
}
