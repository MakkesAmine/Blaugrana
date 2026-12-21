import type { Session } from "./types";

export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    public body: unknown,
    public retryAfter?: number,
  ) {
    super(`${status} ${code}`);
  }
}

type Listener = (session: Session | null) => void;

/**
 * Talks to the server. The access token lives in memory only (never in storage); the refresh token is an
 * HttpOnly cookie the page cannot read. A 401 triggers one silent refresh, then the call is retried.
 */
export class ApiClient {
  private token: string | null = null;
  private refreshing: Promise<Session | null> | null = null;
  private listeners = new Set<Listener>();

  constructor(private fetchImpl: typeof fetch = (...a) => fetch(...a)) {}

  onSession(l: Listener) {
    this.listeners.add(l);
    return () => this.listeners.delete(l);
  }

  private setSession(s: Session | null) {
    this.token = s?.accessToken ?? null;
    this.listeners.forEach((l) => l(s));
  }

  async request<T>(method: string, path: string, body?: unknown, headers: Record<string, string> = {}, retry = true): Promise<T> {
    const h: Record<string, string> = { Accept: "application/json", ...headers };
    if (body !== undefined) h["Content-Type"] = "application/json";
    if (this.token) h["Authorization"] = `Bearer ${this.token}`;
    const res = await this.fetchImpl(path, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body), credentials: "same-origin" });
    if (res.status === 401 && retry && !path.startsWith("/api/auth/")) {
      const renewed = await this.refresh();
      if (renewed) return this.request<T>(method, path, body, headers, false);
    }
    if (!res.ok) {
      let parsed: unknown = null;
      try {
        parsed = await res.json();
      } catch {
        /* no body */
      }
      const code = (parsed as { error?: string } | null)?.error ?? `HTTP_${res.status}`;
      const retryAfter = Number(res.headers.get("Retry-After")) || undefined;
      throw new ApiError(res.status, code, parsed, retryAfter);
    }
    if (res.status === 204) return undefined as T;
    return (await res.json()) as T;
  }

  get<T>(path: string) {
    return this.request<T>("GET", path);
  }
  post<T>(path: string, body?: unknown, headers?: Record<string, string>) {
    return this.request<T>("POST", path, body ?? {}, headers);
  }
  put<T>(path: string, body: unknown) {
    return this.request<T>("PUT", path, body);
  }
  delete<T>(path: string, body?: unknown) {
    return this.request<T>("DELETE", path, body);
  }
  /** Drops the session in this tab, e.g. after the account was closed. */
  forget() {
    this.setSession(null);
  }

  /** Asks the server for a new access token using the refresh cookie. Several callers share one request. */
  refresh(): Promise<Session | null> {
    this.refreshing ??= this.fetchImpl("/api/auth/refresh", { method: "POST", credentials: "same-origin" })
      .then(async (r) => (r.ok ? ((await r.json()) as Session) : null))
      .catch(() => null)
      .then((s) => {
        this.setSession(s);
        return s;
      })
      .finally(() => {
        this.refreshing = null;
      });
    return this.refreshing;
  }

  async login(email: string, password: string): Promise<Session> {
    const s = await this.request<Session>("POST", "/api/auth/login", { email, password });
    this.setSession(s);
    return s;
  }
  async register(email: string, password: string): Promise<Session> {
    const s = await this.request<Session>("POST", "/api/auth/register", { email, password });
    this.setSession(s);
    return s;
  }
  async logout(): Promise<void> {
    await this.request<void>("POST", "/api/auth/logout", {}).catch(() => undefined);
    this.setSession(null);
  }
}

export const api = new ApiClient();
